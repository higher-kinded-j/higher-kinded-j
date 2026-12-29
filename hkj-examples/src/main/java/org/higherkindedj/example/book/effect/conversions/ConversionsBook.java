// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.conversions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.FieldError;

/**
 * The code the Type Conversions page shows: the order service crossing from one Path type to
 * another where a conversion needs explaining. {@code ConversionsBookTest} holds the claims the
 * page makes, and the book's output gate runs {@link #main} against the comments in the regions.
 */
public final class ConversionsBook {

  private ConversionsBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: maybe_to_either
  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  // The supplier runs only when no order was found. Without <OrderError>, javac would
  // take the lambda's NotFound as the chain's error type
  static EitherPath<OrderError, String> customerOf(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id))
        .<OrderError>toEitherPath(() -> new OrderError.NotFound(id))
        .map(order -> order.customer().name());
  }

  // ANCHOR_END: maybe_to_either

  // ANCHOR: try_to_either
  static EitherPath<String, BigDecimal> quote(
      Courier courier, Order order, Consumer<Throwable> log) {
    return Path.tryPath(Try.attempt(() -> courier.quote(order)))
        .peekFailure(log)
        .toEitherPath(Throwable::toString);
  }

  // ANCHOR_END: try_to_either

  // ANCHOR: either_to_validation
  static EitherPath<String, String> sku(String raw) {
    return raw.isBlank() ? Path.left("an item code is required") : Path.right(raw);
  }

  static EitherPath<String, Integer> quantity(int raw) {
    return raw < 1 ? Path.left("the quantity must be at least 1") : Path.right(raw);
  }

  // The Semigroup says how two errors become one
  static final Semigroup<String> JOINED = Semigroups.string("; ");

  static ValidationPath<String, LineItem> line(String sku, int quantity, BigDecimal price) {
    return sku(sku)
        .toValidationPath(JOINED)
        .zipWithAccum(
            quantity(quantity).toValidationPath(JOINED),
            (checkedSku, checkedQuantity) -> new LineItem(checkedSku, checkedQuantity, price));
  }

  // The next step needs the line, so convert back to chain it
  static EitherPath<String, BigDecimal> lineTotal(String sku, int quantity, BigDecimal price) {
    return line(sku, quantity, price).toEitherPath().via(ConversionsBook::total);
  }

  // ANCHOR_END: either_to_validation

  // ANCHOR: typed_errors
  static ValidationPath<NonEmptyList<OrderError>, Order> findChecked(JpaOrders orders, UUID id) {
    return find(orders, id)
        .mapError(NonEmptyList::of) // a list of this one error
        .toValidationPath(NonEmptyList.semigroup()); // joins two lists
  }

  static ValidationPath<NonEmptyList<OrderError>, List<Order>> pair(
      JpaOrders orders, UUID one, UUID other) {
    return findChecked(orders, one)
        .zipWithAccum(findChecked(orders, other), (first, second) -> List.of(first, second));
  }

  // ANCHOR_END: typed_errors

  static EitherPath<String, BigDecimal> total(LineItem line) {
    return Path.right(line.price().multiply(BigDecimal.valueOf(line.quantity())));
  }

  // ANCHOR: maybe_to_validation
  static ValidationPath<NonEmptyList<FieldError>, Order> checked(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id))
        .toValidationPath(
            NonEmptyList.of(FieldError.of("no such order")), // the error, if it is empty
            NonEmptyList.semigroup()); // joins two lists of errors, and drops none
  }

  // ANCHOR_END: maybe_to_validation

  // ANCHOR: to_vresult
  static VResultPath<OrderError, Order> fromEither(EitherPath<OrderError, Order> found) {
    return Path.vresultEither(found.run());
  }

  // Still deferred: the task runs when the VResultPath does
  static VResultPath<String, BigDecimal> fromTask(VTaskPath<BigDecimal> quote) {
    return Path.vresult(quote.catching(Throwable::toString).run());
  }

  // ANCHOR_END: to_vresult

  // ANCHOR: chain
  static EitherPath<OrderError, PaymentReceipt> pay(
      JpaOrders orders, PaymentGateway gateway, UUID id, Consumer<Throwable> log) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .via(order -> charge(gateway, order, goods(order), log));
  }

  // The TryPath holds a throw, and the answer inside it is the gateway's own Either
  static EitherPath<OrderError, PaymentReceipt> charge(
      PaymentGateway gateway, Order order, BigDecimal amount, Consumer<Throwable> log) {
    return Path.tryOf(() -> gateway.charge(order, amount))
        .peekFailure(log)
        .toEitherPath(thrown -> CheckoutError.paymentUnavailable(order.id()))
        .via(
            answer ->
                Path.either(answer)
                    .mapError(
                        refused -> CheckoutError.paymentDeclined(order.id(), refused.code())));
  }

  // ANCHOR_END: chain

  // ANCHOR: long_way_round
  // The mistake: the first error is dropped, and an equal one is built again
  static EitherPath<OrderError, Order> findTheLongWayRound(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .toMaybePath()
        .toEitherPath(OrderError.notFound(id));
  }

  // ANCHOR_END: long_way_round

  static BigDecimal goods(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order(UUID id) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 2, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(order(PLACED));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    Order order = order(PLACED);
    BigDecimal price = new BigDecimal("40.00");
    Consumer<Throwable> log = thrown -> System.out.println("log: " + thrown);

    // ANCHOR: maybe_to_either_outcomes
    Either<OrderError, String> ada = customerOf(orders, PLACED).run();
    // Right(Ada)
    Either<OrderError, String> nobody = customerOf(orders, UNKNOWN).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: maybe_to_either_outcomes
    System.out.println(ada);
    System.out.println(nobody);

    // ANCHOR: try_to_either_outcomes
    Either<String, BigDecimal> quoted = quote(StubCourier.quoting(), order, log).run();
    // Right(3.50)
    Either<String, BigDecimal> unreachable = quote(StubCourier.down(), order, log).run();
    // Left(java.io.IOException: courier unreachable)
    // ANCHOR_END: try_to_either_outcomes
    System.out.println(quoted);
    System.out.println(unreachable);

    // ANCHOR: either_to_validation_outcomes
    Either<String, BigDecimal> twoLamps = lineTotal("LAMP", 2, price).run();
    // Right(80.00)
    Either<String, BigDecimal> bothWrong = lineTotal(" ", 0, price).run();
    // Left(an item code is required; the quantity must be at least 1)
    // ANCHOR_END: either_to_validation_outcomes
    System.out.println(twoLamps);
    System.out.println(bothWrong);

    System.out.println(find(orders, PLACED).run().isRight());
    System.out.println(checked(orders, UNKNOWN).run());
    System.out.println(findTheLongWayRound(orders, UNKNOWN).run());

    // ANCHOR: chain_outcomes
    Either<OrderError, PaymentReceipt> refused =
        pay(orders, StubGateway.declining("card_expired"), PLACED, log).run();
    // Left(PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001, code=card_expired])
    // ANCHOR_END: chain_outcomes
    System.out.println(pay(orders, StubGateway.accepting(), PLACED, log).run().isRight());
    System.out.println(refused);
  }
}
