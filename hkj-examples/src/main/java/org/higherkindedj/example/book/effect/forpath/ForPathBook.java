// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.forpath;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The code the ForPath page shows: the order service's pay step, whose last line needs the order,
 * the amount and the gateway's receipt together, written as a nested chain and then as a
 * comprehension; and its price step, whose two calls need nothing from each other and are asked at
 * once with {@code par()}. {@code ForPathBookTest} holds the claims the page makes, and the book's output
 * gate runs {@link #main} against the comments in the regions.
 */
public final class ForPathBook {

  private ForPathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: confirmation
  /** What the customer is sent once the order is paid for. */
  record Confirmation(String customer, BigDecimal amount, String reference) {}

  // ANCHOR_END: confirmation

  // ANCHOR: nested
  static EitherPath<OrderError, Confirmation> payNested(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return open(orders, id)
        .via(
            order ->
                charge(gateway, order, total(order))
                    .map(
                        receipt ->
                            new Confirmation(
                                order.customer().name(), total(order), receipt.reference())));
  }

  // ANCHOR_END: nested

  // ANCHOR: pay
  static EitherPath<OrderError, Confirmation> pay(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return ForPath.from(open(orders, id))
        .let(order -> total(order))
        .from(bound -> charge(gateway, bound._1(), bound._2()))
        .yield(
            (order, amount, receipt) ->
                new Confirmation(order.customer().name(), amount, receipt.reference()));
  }

  // ANCHOR_END: pay

  // ANCHOR: steps
  // An order that exists and has not shipped
  static EitherPath<OrderError, Order> open(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .via(ForPathBook::requireNotShipped);
  }

  static EitherPath<OrderError, PaymentReceipt> charge(
      PaymentGateway gateway, Order order, BigDecimal amount) {
    return Path.either(gateway.charge(order, amount))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()));
  }

  // ANCHOR_END: steps

  // ANCHOR: deferred
  // The same three lines on a Path that waits to be run: nothing is charged until it is
  static VResultPath<OrderError, Confirmation> payWhenRun(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return ForPath.from(Path.vresultDefer(() -> open(orders, id).run()))
        .let(order -> total(order))
        .from(bound -> Path.vresultDefer(() -> charge(gateway, bound._1(), bound._2()).run()))
        .yield(
            (order, amount, receipt) ->
                new Confirmation(order.customer().name(), amount, receipt.reference()));
  }

  // ANCHOR_END: deferred

  // ANCHOR: quote
  record Quote(BigDecimal rate, BigDecimal delivery, BigDecimal euros) {}

  // The rate and the courier's quote need nothing from each other, so par() asks for both at once
  static VTaskPath<Quote> quote(Rates rates, Courier courier, Order order) {
    return ForPath.par(Path.vtask(rates::toEuros), Path.vtask(() -> courier.quote(order)))
        .let(bound -> inEuros(total(order).add(bound._2()), bound._1()))
        .yield((rate, delivery, euros) -> new Quote(rate, delivery, euros));
  }

  // ANCHOR_END: quote

  static BigDecimal inEuros(BigDecimal pounds, BigDecimal rate) {
    return pounds.multiply(rate).setScale(2, RoundingMode.HALF_UP);
  }

  /** A rate service that answers 1.17 euros to the pound. */
  static Rates liveRates() {
    return () -> new BigDecimal("1.17");
  }

  /** A rate service that cannot be reached. */
  static Rates ratesDown() {
    return () -> {
      throw new IOException("rates unreachable");
    };
  }

  /** A courier that quotes 3.50 for every order. */
  static Courier courier() {
    return order -> new BigDecimal("3.50");
  }

  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }

  static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order(UUID id, OrderStatus status) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(
        order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    PaymentGateway gateway = StubGateway.accepting();
    PaymentGateway refusing = StubGateway.declining("insufficient_funds");

    // ANCHOR: outcomes
    Either<OrderError, Confirmation> paid = pay(orders, gateway, PLACED).run();
    // Right(Confirmation[customer=Ada, amount=40.00, reference=ch_00000000])
    Either<OrderError, Confirmation> declined = pay(orders, refusing, PLACED).run();
    // Left(PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001,
    //   code=insufficient_funds])
    Either<OrderError, Confirmation> missing = pay(orders, gateway, UNKNOWN).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: outcomes
    System.out.println(paid);
    System.out.println(declined);
    System.out.println(missing);

    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: from
    // Each from runs a step that returns a Path, and is given every value bound so far
    Either<OrderError, String> reference =
        ForPath.from(open(orders, PLACED))
            .from(found -> charge(gateway, found, total(found)))
            .yield((found, receipt) -> receipt.reference())
            .run();
    // Right(ch_00000000)
    // ANCHOR_END: from
    System.out.println(reference);

    // ANCHOR: let
    // let binds a plain value: no Path, and nothing that can fail
    Either<OrderError, BigDecimal> withDelivery =
        ForPath.from(open(orders, PLACED))
            .let(found -> total(found))
            .let(bound -> bound._2().add(new BigDecimal("4.99")))
            .yield((found, goods, all) -> all)
            .run();
    // Right(44.99)
    // ANCHOR_END: let
    System.out.println(withDelivery);

    // ANCHOR: when
    // when keeps the value only if the test passes; a MaybePath has Nothing to fall to
    MaybePath<Order> search = Path.maybe(orders.findById(PLACED));
    Maybe<OrderStatus> open =
        ForPath.from(search)
            .when(found -> found.status() == OrderStatus.NEW)
            .yield(Order::status)
            .run();
    // Just(NEW)
    Maybe<OrderStatus> none =
        ForPath.from(search)
            .when(found -> found.status() == OrderStatus.SHIPPED)
            .yield(Order::status)
            .run();
    // Nothing
    // ANCHOR_END: when
    System.out.println(open);
    System.out.println(none);

    // ANCHOR: yield
    // yield takes the bound values one by one
    Either<OrderError, String> byName =
        ForPath.from(Path.<OrderError, Order>right(order))
            .let(found -> total(found))
            .yield((found, amount) -> found.customer().name() + " owes " + amount)
            .run();
    // Right(Ada owes 40.00)

    // Or as one tuple, which reads better once there are many
    Either<OrderError, String> byTuple =
        ForPath.from(Path.<OrderError, Order>right(order))
            .let(found -> total(found))
            .yield(bound -> bound._1().customer().name() + " owes " + bound._2())
            .run();
    // Right(Ada owes 40.00)
    // ANCHOR_END: yield
    System.out.println(byName);
    System.out.println(byTuple);

    // ANCHOR: quoted
    // Nothing is asked until the path is run
    Try<Quote> quoted = quote(liveRates(), courier(), order).runSafe();
    // Success(Quote[rate=1.17, delivery=3.50, euros=50.90])
    // ANCHOR_END: quoted
    System.out.println(quoted);
  }
}
