// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.selfcheck;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.LineRequest;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.validated.FieldError;

/**
 * The code the Effect chapter's <a
 * href="https://higher-kinded-j.github.io/latest/effect/self_check.html">Check Your
 * Understanding</a> page shows: a colleague's attempts that its questions ask about, and the
 * answers to the questions that ask for code. The page {@code {{#include}}}s the anchored regions,
 * and {@code SelfCheckBookTest} proves each answer.
 */
public final class SelfCheckBook {

  private SelfCheckBook() {}

  /** The rate used when the rate service cannot be reached. */
  static final BigDecimal STORED_RATE = new BigDecimal("1.15");

  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }

  static ValidationPath<NonEmptyList<FieldError>, String> sku(String raw) {
    return raw.isBlank() ? Path.invalidNel(FieldError.of("is required")) : Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, Integer> quantity(int raw) {
    return raw < 1 ? Path.invalidNel(FieldError.of("must be at least 1")) : Path.validNel(raw);
  }

  // ANCHOR: line_chained
  static ValidationPath<NonEmptyList<FieldError>, LineRequest> chained(LineRequest line) {
    return sku(line.sku())
        .via(sku -> quantity(line.quantity()).map(quantity -> new LineRequest(sku, quantity)));
  }

  // ANCHOR_END: line_chained

  // ANCHOR: line_assembled
  static ValidationPath<NonEmptyList<FieldError>, LineRequest> assembled(LineRequest line) {
    return Path.fields()
        .field("sku", sku(line.sku()))
        .field("quantity", quantity(line.quantity()))
        .apply(LineRequest::new);
  }

  // ANCHOR_END: line_assembled

  /**
   * A colleague's attempt: a retry round a charge. A call that threw may still have taken the
   * money, and this asks again.
   */
  // ANCHOR: retried
  static VResultPath<OrderError, PaymentReceipt> chargeWithRetry(
      PaymentGateway gateway, Order order, BigDecimal amount) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(() -> gateway.charge(order, amount))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withRetry(RetryPolicy.fixed(2, Duration.ofMillis(10)));
  }

  // ANCHOR_END: retried

  // ANCHOR: both_orders
  static VResultPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.vresultDefer(
        () -> Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id)).run());
  }

  // Both searches start when the path is run, each on a virtual thread of its own
  static VResultPath<OrderError, List<Order>> both(JpaOrders orders, UUID first, UUID second) {
    return ForPath.par(find(orders, first), find(orders, second))
        .yield((one, other) -> List.of(one, other));
  }

  // ANCHOR_END: both_orders

  // ANCHOR: status_or_new
  static EitherPath<OrderError, OrderStatus> statusOrNew(EitherPath<OrderError, Order> found) {
    return found
        .map(Order::status)
        .recoverWith(
            error ->
                error instanceof OrderError.NotFound
                    ? Path.right(OrderStatus.NEW)
                    : Path.left(error));
  }

  // ANCHOR_END: status_or_new

  // ANCHOR: delivery_in_euros
  static VTaskPath<BigDecimal> deliveryInEuros(Rates rates, Courier courier, Order order) {
    VTaskPath<BigDecimal> rate = Path.vtask(rates::toEuros).handleError(thrown -> STORED_RATE);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> courier.quote(order));
    return rate.parZipWith(
        quote, (euros, delivery) -> delivery.multiply(euros).setScale(2, RoundingMode.HALF_UP));
  }

  // ANCHOR_END: delivery_in_euros

  // ANCHOR: charge_within
  static VResultPath<OrderError, PaymentReceipt> chargeWithin(
      PaymentGateway gateway, Order order, BigDecimal amount, Duration limit) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(() -> gateway.charge(order, amount))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withTimeout(limit, () -> CheckoutError.paymentUnavailable(order.id()));
  }

  // ANCHOR_END: charge_within
}
