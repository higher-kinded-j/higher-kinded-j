// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.composition;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.PathOps;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The code the Composition Patterns page shows: the order service's steps joined one after another,
 * side by side and at the same time. {@code CompositionBookTest} holds the claims the page makes,
 * and the book's output gate runs {@link #main} against the comments in the regions.
 */
public final class CompositionBook {

  private CompositionBook() {}

  static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");
  static final BigDecimal STANDARD_DELIVERY = new BigDecimal("4.99");

  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  static EitherPath<OrderError, PaymentReceipt> charge(PaymentGateway gateway, Order order) {
    return Path.either(gateway.charge(order, total(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()));
  }

  // ANCHOR: then
  // then runs the next step and takes nothing from the one before
  static IOPath<BigDecimal> quoteLogged(Courier courier, Order order, List<String> log) {
    return Path.ioRunnable(() -> log.add("asking the courier"))
        .then(() -> Path.ioCallable(() -> courier.quote(order)))
        .peek(quote -> log.add("quoted " + quote));
  }

  // ANCHOR_END: then

  // ANCHOR: independent
  // Neither search needs the other's result, so zipWith joins them
  static EitherPath<OrderError, BigDecimal> combinedTotal(JpaOrders orders, UUID one, UUID other) {
    return find(orders, one).zipWith(find(orders, other), (a, b) -> total(a).add(total(b)));
  }

  // ANCHOR_END: independent

  // ANCHOR: misleading
  // This compiles and gives the same answer, but says the second search depends on the first
  static EitherPath<OrderError, BigDecimal> combinedTotalChained(
      JpaOrders orders, UUID one, UUID other) {
    return find(orders, one).via(a -> find(orders, other).map(b -> total(a).add(total(b))));
  }

  // ANCHOR_END: misleading

  // ANCHOR: par_two
  static IOPath<BigDecimal> rate(Rates rates) {
    return Path.ioCallable(rates::toEuros);
  }

  static IOPath<BigDecimal> quote(Courier courier, Order order) {
    return Path.ioCallable(() -> courier.quote(order));
  }

  // The rate and the quote are two calls to two services: parZipWith makes them at the same time
  static IOPath<BigDecimal> deliveryInEuros(Rates rates, Courier courier, Order order) {
    return rate(rates)
        .parZipWith(
            quote(courier, order),
            (euros, delivery) -> delivery.multiply(euros).setScale(2, RoundingMode.HALF_UP));
  }

  // ANCHOR_END: par_two

  // ANCHOR: par_three
  // Three couriers asked at the same time, and the cheapest quote kept
  static IOPath<BigDecimal> cheapest(Courier a, Courier b, Courier c, Order order) {
    return PathOps.parZip3(
        quote(a, order), quote(b, order), quote(c, order), (x, y, z) -> x.min(y).min(z));
  }

  // ANCHOR_END: par_three

  // ANCHOR: par_list
  // One quote for each order, however many there are, all asked for at the same time
  static IOPath<List<BigDecimal>> quotes(Courier courier, List<Order> orders) {
    return PathOps.parSequenceIO(orders.stream().map(order -> quote(courier, order)).toList());
  }

  // ANCHOR_END: par_list

  // ANCHOR: race
  // Two couriers asked at the same time: the first to answer wins, and a failure does not
  static IOPath<BigDecimal> firstQuote(Courier one, Courier other, Order order) {
    return quote(one, order).race(quote(other, order));
  }

  // ANCHOR_END: race

  // ANCHOR: traced
  static <A> EitherPath<OrderError, A> traced(
      EitherPath<OrderError, A> path, String step, List<String> log) {
    return path.peek(value -> log.add(step + ": ok"));
  }

  static EitherPath<OrderError, PaymentReceipt> payTraced(
      JpaOrders orders, PaymentGateway gateway, UUID id, List<String> log) {
    return traced(find(orders, id), "find", log)
        .via(order -> traced(charge(gateway, order), "charge", log));
  }

  // ANCHOR_END: traced

  // ANCHOR: fallback
  static TryPath<BigDecimal> quoteNow(Courier courier, Order order) {
    return Path.tryPath(Try.attempt(() -> courier.quote(order)));
  }

  // Each recoverWith runs only if everything before it failed
  static TryPath<BigDecimal> delivery(Courier first, Courier second, Order order) {
    return quoteNow(first, order)
        .recoverWith(thrown -> quoteNow(second, order))
        .recoverWith(thrown -> Path.success(STANDARD_DELIVERY));
  }

  // ANCHOR_END: fallback

  static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order(UUID id, String price) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal(price))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(order(FIRST, "40.00"), order(SECOND, "25.00"));
  }

  /** A courier that quotes the given amount for every order. */
  static Courier quoting(String amount) {
    return order -> new BigDecimal(amount);
  }

  public static void main(String[] args) throws IOException {
    JpaOrders orders = orders();
    Order order = order(FIRST, "40.00");
    Courier courier = StubCourier.quoting();
    Courier down = StubCourier.down();

    // ANCHOR: then_outcome
    List<String> log = new ArrayList<>();
    BigDecimal quoted = quoteLogged(courier, order, log).unsafeRun();
    // 3.50
    // ANCHOR_END: then_outcome
    System.out.println(quoted);
    System.out.println(log);

    // ANCHOR: independent_outcomes
    Either<OrderError, BigDecimal> both = combinedTotal(orders, FIRST, SECOND).run();
    // Right(65.00)
    Either<OrderError, BigDecimal> oneMissing = combinedTotal(orders, FIRST, UNKNOWN).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: independent_outcomes
    System.out.println(both);
    System.out.println(oneMissing);

    // ANCHOR: par_outcomes
    BigDecimal euros = deliveryInEuros(StubRates.live(), courier, order).unsafeRun();
    // 4.10
    BigDecimal best =
        cheapest(quoting("3.50"), quoting("2.95"), quoting("4.20"), order).unsafeRun();
    // 2.95
    List<BigDecimal> each = quotes(courier, List.of(order, order(SECOND, "25.00"))).unsafeRun();
    // [3.50, 3.50]
    BigDecimal answered = firstQuote(down, courier, order).unsafeRun();
    // 3.50
    // ANCHOR_END: par_outcomes
    System.out.println(euros);
    System.out.println(best);
    System.out.println(each);
    System.out.println(answered);

    // ANCHOR: fallback_outcomes
    Try<BigDecimal> fromSecond = delivery(down, quoting("2.95"), order).run();
    // Success(2.95)
    Try<BigDecimal> standard = delivery(down, down, order).run();
    // Success(4.99)
    // ANCHOR_END: fallback_outcomes
    System.out.println(fromSecond);
    System.out.println(standard);

    List<String> steps = new ArrayList<>();
    System.out.println(payTraced(orders, StubGateway.accepting(), FIRST, steps).run().isRight());
    System.out.println(steps);
    System.out.println(combinedTotalChained(orders, FIRST, SECOND).run());
  }
}
