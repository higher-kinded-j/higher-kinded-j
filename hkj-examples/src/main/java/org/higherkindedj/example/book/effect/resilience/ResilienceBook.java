// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.resilience;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.resilience.Saga;
import org.higherkindedj.hkt.resilience.SagaBuilder;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * The code the Resilience pages show: the order service's calls to its courier and its payment
 * gateway, each with the guard its page teaches. {@code ResilienceBookTest} holds the claims the
 * pages make about how many times each service is asked.
 */
public final class ResilienceBook {

  private ResilienceBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");

  // ANCHOR: retry
  // A quote is safe to ask for again, so it earns a retry: three attempts, a moment apart
  static VTaskPath<BigDecimal> quote(Courier courier, Order order) {
    return Path.vtask(() -> courier.quote(order))
        .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(20)).retryOn(IOException.class));
  }

  // ANCHOR_END: retry

  // ANCHOR: breaker
  // One breaker for the courier, shared by every call to it
  static VTaskPath<BigDecimal> quoteGuarded(Courier courier, CircuitBreaker breaker, Order order) {
    return Path.vtask(() -> courier.quote(order)).withCircuitBreaker(breaker);
  }

  // ANCHOR_END: breaker

  // ANCHOR: bulkhead
  // At most as many charges at once as the bulkhead allows; one too many is told so, as a Left
  static VResultPath<OrderError, PaymentReceipt> chargeLimited(
      PaymentGateway gateway, Bulkhead bulkhead, Order order) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(
            () -> gateway.charge(order, total(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withBulkhead(bulkhead, full -> CheckoutError.paymentUnavailable(order.id()));
  }

  // ANCHOR_END: bulkhead

  // ANCHOR: layered
  // All four on the quote, innermost first: breaker, retry, bulkhead, timeout
  static VTaskPath<BigDecimal> quoteLayered(
      Courier courier, CircuitBreaker breaker, Bulkhead bulkhead, Order order) {
    return Path.vtask(() -> courier.quote(order))
        .withCircuitBreaker(breaker) // each attempt is counted
        .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(20)).retryIf(ResilienceBook::unreachable))
        .withBulkhead(bulkhead) // one permit for the whole retry
        .withTimeout(Duration.ofSeconds(2)); // bounds it all, waits included
  }

  static boolean unreachable(Throwable thrown) {
    return thrown instanceof IOException || thrown.getCause() instanceof IOException;
  }

  // ANCHOR_END: layered

  // ANCHOR: pay
  // The charge is not safe to repeat, so it gets a breaker and a time limit, and no retry
  static VResultPath<OrderError, PaymentReceipt> charge(
      PaymentGateway gateway, CircuitBreaker breaker, Duration limit, Order order) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(
            () -> gateway.charge(order, total(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withCircuitBreaker(breaker, rejected -> CheckoutError.paymentUnavailable(order.id()))
        .withTimeout(limit, () -> CheckoutError.paymentUnavailable(order.id()));
  }

  // ANCHOR_END: pay

  /** The gateway's refunds, counted so a test can say what was undone. */
  static final class Refunds {
    private final List<PaymentReceipt> refunded = new ArrayList<>();

    void refund(PaymentReceipt receipt) {
      refunded.add(receipt);
    }

    List<PaymentReceipt> refunded() {
      return List.copyOf(refunded);
    }
  }

  // ANCHOR: saga
  // Charge, then store the order as paid. If the store fails, the charge is refunded
  static Saga<Order> payAndStore(
      PaymentGateway gateway, Refunds refunds, JpaOrders orders, Order order) {
    return SagaBuilder.start()
        .step("charge", VTask.of(() -> chargeOrThrow(gateway, order)), refunds::refund)
        .step(
            "store",
            receipt -> VTask.of(() -> orders.save(paid(order))),
            stored -> orders.save(order))
        .build();
  }

  // ANCHOR_END: saga

  static PaymentReceipt chargeOrThrow(PaymentGateway gateway, Order order) {
    return gateway
        .charge(order, total(order))
        .fold(
            refused -> {
              throw new IllegalStateException("declined: " + refused.code());
            },
            receipt -> receipt);
  }

  static Order paid(Order order) {
    return new Order(
        order.id(),
        order.customer(),
        order.lines(),
        order.placedAt(),
        order.currency(),
        OrderStatus.PAID);
  }

  /** A courier that cannot be reached for its first calls, and answers 3.50 after that. */
  static final class FlakyCourier implements Courier {
    private final int failures;
    private final AtomicInteger asked = new AtomicInteger();

    FlakyCourier(int failures) {
      this.failures = failures;
    }

    @Override
    public BigDecimal quote(Order order) throws IOException {
      if (asked.incrementAndGet() <= failures) {
        throw new IOException("courier unreachable");
      }
      return new BigDecimal("3.50");
    }

    int asked() {
      return asked.get();
    }
  }

  static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order() {
    return new Order(
        PLACED,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }
}
