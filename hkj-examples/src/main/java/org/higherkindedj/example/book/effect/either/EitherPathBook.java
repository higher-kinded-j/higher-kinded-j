// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.either;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.RetryPolicy;

/**
 * The code the EitherPath page shows: the order service's pay step, which can fail with the
 * service's own errors or with the payment gateway's, and each operation the page lists, run on
 * that step's values. {@code EitherPathBookTest} holds the claims the page makes, and the book's
 * output gate runs {@link #main} against the comments in the regions.
 */
public final class EitherPathBook {

  private EitherPathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: pay
  static EitherPath<OrderError, PaymentReceipt> pay(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return find(orders, id)
        .via(EitherPathBook::requireNotShipped)
        .via(order -> charge(gateway, order));
  }

  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }

  // The gateway answers with its own refusal: mapError turns it into the service's error
  static EitherPath<OrderError, PaymentReceipt> charge(PaymentGateway gateway, Order order) {
    return Path.either(gateway.charge(order, total(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()));
  }

  // ANCHOR_END: pay

  // ANCHOR: resilience
  // A time limit on the charge: running out of time is a typed error, not an exception
  static EitherPath<OrderError, PaymentReceipt> chargeWithin(
      PaymentGateway gateway, Order order, Duration limit) {
    return EitherPath.withTimeout(
        () -> charge(gateway, order), limit, () -> CheckoutError.paymentUnavailable(order.id()));
  }

  // A retry on the courier's quote: a thrown failure is tried again, as the policy says
  static EitherPath<OrderError, BigDecimal> quote(
      Courier courier, Order order, RetryPolicy policy) {
    return EitherPath.withRetry(() -> Path.right(quoteOrThrow(courier, order)), policy);
  }

  // ANCHOR_END: resilience

  static BigDecimal quoteOrThrow(Courier courier, Order order) {
    try {
      return courier.quote(order);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // ANCHOR: describe
  static String describe(EitherPath<OrderError, PaymentReceipt> result) {
    return result.fold(
        error -> "not paid: " + error, receipt -> "paid, reference " + receipt.reference());
  }

  // ANCHOR_END: describe

  static String line(Order order, PaymentReceipt receipt) {
    return order.customer().name() + " paid " + receipt.amount();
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
    Either<OrderError, PaymentReceipt> paid = pay(orders, gateway, PLACED).run();
    // Right(PaymentReceipt[orderId=00000000-0000-0000-0000-000000000001, amount=40.00,
    //   reference=ch_00000000])
    Either<OrderError, PaymentReceipt> declined = pay(orders, refusing, PLACED).run();
    // Left(PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001,
    //   code=insufficient_funds])
    Either<OrderError, PaymentReceipt> shipped = pay(orders, gateway, SHIPPED).run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: outcomes
    System.out.println(paid);
    System.out.println(declined);
    System.out.println(shipped);

    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: creation
    // A success, and a failure
    EitherPath<OrderError, Order> found = Path.right(order);
    EitherPath<OrderError, Order> missing = Path.left(OrderError.notFound(UNKNOWN));

    // From an Either that a method already returned
    EitherPath<GatewayDeclined, PaymentReceipt> answer =
        Path.either(gateway.charge(order, total(order)));

    // From an Optional or a nullable value, naming the error for "nothing there"
    EitherPath<OrderError, Order> searched =
        Path.maybe(orders.findById(PLACED)).toEitherPath(OrderError.notFound(PLACED));
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes the value on the success track
    Either<OrderError, OrderStatus> status = found.map(Order::status).run();
    // Right(NEW)

    // via runs a step that can fail, and takes its error if it does
    Either<OrderError, String> reference =
        found.via(o -> charge(gateway, o)).map(PaymentReceipt::reference).run();
    // Right(ch_00000000)

    // zipWith joins two results that do not depend on each other
    Either<OrderError, String> joined =
        searched.zipWith(charge(gateway, order), EitherPathBook::line).run();
    // Right(Ada paid 40.00)

    // When both have failed, zipWith keeps the error of the path it was called on
    EitherPath<OrderError, PaymentReceipt> refusedShipped =
        Path.left(OrderError.alreadyShipped(SHIPPED));
    Either<OrderError, String> stopped =
        missing.zipWith(refusedShipped, EitherPathBook::line).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: core
    System.out.println(status);
    System.out.println(reference);
    System.out.println(joined);
    System.out.println(stopped);

    // ANCHOR: errors
    // recover puts a value in place of the error
    Either<OrderError, OrderStatus> assumed =
        missing.map(Order::status).recover(error -> OrderStatus.NEW).run();
    // Right(NEW)

    // recoverWith puts another Path in place of the error, and that Path may fail in its turn
    Either<OrderError, OrderStatus> secondLook =
        missing.recoverWith(error -> find(orders, PLACED)).map(Order::status).run();
    // Right(NEW)

    // orElse does the same, when the error itself is not needed
    Either<OrderError, OrderStatus> fallback = missing.orElse(() -> found).map(Order::status).run();
    // Right(NEW)

    // mapError changes the error's type, and leaves a success as it is
    Either<String, Order> described = missing.mapError(error -> "no such order").run();
    // Left(no such order)

    // ensure keeps a success only if it passes a check
    Either<OrderError, Order> open =
        find(orders, SHIPPED)
            .ensure(o -> o.status() != OrderStatus.SHIPPED, o -> OrderError.alreadyShipped(o.id()))
            .run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: errors
    System.out.println(assumed);
    System.out.println(secondLook);
    System.out.println(fallback);
    System.out.println(described);
    System.out.println(open);

    // ANCHOR: bimap
    // bimap changes both sides: the gateway's refusal becomes ours, and the receipt its reference
    Either<OrderError, String> both =
        answer
            .bimap(
                refused -> CheckoutError.paymentDeclined(PLACED, refused.code()),
                PaymentReceipt::reference)
            .run();
    // Right(ch_00000000)
    // ANCHOR_END: bimap
    System.out.println(both);

    // ANCHOR: extraction
    EitherPath<OrderError, PaymentReceipt> result = pay(orders, refusing, PLACED);

    // run() gives the Either itself, to return or to switch over
    Either<OrderError, PaymentReceipt> either = result.run();

    // fold gives one value, from whichever side is there
    String message = describe(result);

    // getOrElse gives the success, or a fallback
    BigDecimal taken = result.map(PaymentReceipt::amount).getOrElse(BigDecimal.ZERO);
    // 0
    // ANCHOR_END: extraction
    System.out.println(taken);

    // ANCHOR: lift
    Either<GatewayDeclined, PaymentReceipt> fromGateway = gateway.charge(order, total(order));

    Either<GatewayDeclined, PaymentReceipt> checked =
        Path.either(fromGateway)
            .peek(receipt -> System.out.println("charged " + receipt.amount()))
            .ensure(
                receipt -> receipt.amount().signum() > 0,
                receipt -> new GatewayDeclined("zero_amount"))
            .peekLeft(refused -> System.out.println("refused: " + refused.code()))
            .run();
    // ANCHOR_END: lift
    if (either.isLeft() && checked.isRight()) {
      System.out.println(message);
    }
  }
}
