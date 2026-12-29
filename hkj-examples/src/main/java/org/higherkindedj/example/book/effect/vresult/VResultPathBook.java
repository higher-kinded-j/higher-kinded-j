// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vresult;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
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
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.CircuitBreaker;

/**
 * The code the VResultPath page shows: the order service's pay step as work that waits to be run,
 * with a time limit and a circuit breaker that each land as the service's own error. {@code
 * VResultPathBookTest} holds the claims the page makes, and the book's output gate runs {@link
 * #main} against the comments in the regions.
 */
public final class VResultPathBook {

  private VResultPathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: pay
  static VResultPath<OrderError, PaymentReceipt> pay(
      JpaOrders orders, PaymentGateway gateway, CircuitBreaker breaker, Duration limit, UUID id) {
    return payable(orders, id).via(order -> charge(gateway, breaker, limit, order));
  }

  // The charge is guarded, and never retried: a call that threw may still have taken the money
  static VResultPath<OrderError, PaymentReceipt> charge(
      PaymentGateway gateway, CircuitBreaker breaker, Duration limit, Order order) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(
            () -> gateway.charge(order, total(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withCircuitBreaker(breaker, rejected -> CheckoutError.paymentUnavailable(order.id()))
        .withTimeout(limit, () -> CheckoutError.paymentUnavailable(order.id()));
  }

  // ANCHOR_END: pay

  // ANCHOR: payable
  // An order that exists and has not shipped, looked up when the path is run
  static VResultPath<OrderError, Order> payable(JpaOrders orders, UUID id) {
    return Path.vresultDefer(
        () ->
            Path.maybe(orders.findById(id))
                .toEitherPath(OrderError.notFound(id))
                .via(VResultPathBook::requireNotShipped)
                .run());
  }

  // ANCHOR_END: payable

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
    Duration limit = Duration.ofSeconds(2);
    CircuitBreaker breaker = CircuitBreaker.withDefaults();

    // ANCHOR: outcomes
    Either<OrderError, PaymentReceipt> paid =
        pay(orders, gateway, breaker, limit, PLACED).unsafeRun();
    // Right(PaymentReceipt[orderId=00000000-0000-0000-0000-000000000001, amount=40.00,
    //   reference=ch_00000000])
    Either<OrderError, PaymentReceipt> declined =
        pay(orders, refusing, breaker, limit, PLACED).unsafeRun();
    // Left(PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001,
    //   code=insufficient_funds])
    Either<OrderError, PaymentReceipt> shipped =
        pay(orders, gateway, breaker, limit, SHIPPED).unsafeRun();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: outcomes
    System.out.println(paid);
    System.out.println(declined);
    System.out.println(shipped);

    // ANCHOR: breaker
    CircuitBreaker tripped = CircuitBreaker.withDefaults();
    tripped.tripOpen();

    // An open circuit turns the charge away before the gateway is asked
    Either<OrderError, PaymentReceipt> turnedAway =
        pay(orders, gateway, tripped, limit, PLACED).unsafeRun();
    // Left(PaymentUnavailable[orderId=00000000-0000-0000-0000-000000000001])
    // ANCHOR_END: breaker
    System.out.println(turnedAway);
  }
}
