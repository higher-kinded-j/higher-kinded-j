// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.capstone;

import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.validate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.Notifier;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.NewOrder;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.resilience.CircuitBreaker;

/**
 * The order service the Effect chapter's capstone builds: one method that takes an order through
 * every step the chapter's pages taught, with one step to a line. {@code OrderServiceTest} holds
 * what each outcome is and what each one has and has not done.
 *
 * <p>Each step is a method of its own, which a class in this package may override. The test does so
 * to name each step's path on a trace, and leaves {@code place} as it is.
 */
public class OrderService {

  /** The rate used when the rate service cannot be reached. */
  static final BigDecimal CACHED_RATE = new BigDecimal("1.15");

  /** The delivery charge used when the courier cannot be reached, or does not answer in time. */
  static final BigDecimal STANDARD_DELIVERY = new BigDecimal("4.99");

  private final JpaOrders orders;
  private final Rates rates;
  private final Courier courier;
  private final PaymentGateway gateway;
  private final Notifier notifier;
  private final CircuitBreaker breaker;
  private final Duration limit;

  public OrderService(
      JpaOrders orders,
      Rates rates,
      Courier courier,
      PaymentGateway gateway,
      Notifier notifier,
      CircuitBreaker breaker,
      Duration limit) {
    this.orders = orders;
    this.rates = rates;
    this.courier = courier;
    this.gateway = gateway;
    this.notifier = notifier;
    this.breaker = breaker;
    this.limit = limit;
  }

  // ANCHOR: records
  /** What the order costs: the amount charged, and the same in euros for the customer. */
  public record Priced(BigDecimal amount, BigDecimal euros) {}

  /** A paid order, and whether its customer has been told. */
  public record Placed(
      UUID orderId,
      String customer,
      BigDecimal amount,
      BigDecimal euros,
      String reference,
      boolean notified) {}

  // ANCHOR_END: records

  // ANCHOR: place
  public VResultPath<OrderError, Placed> place(UUID id, OrderRequest request) {
    return ForPath.from(accepted(id, request)) // validate
        .from(customer -> payable(id)) // find
        .from(bound -> priced(bound._2())) // price
        .from(bound -> charged(bound._2(), bound._3())) // pay
        .from(bound -> saved(bound._2())) // save
        .from(bound -> notified(bound._1(), bound._4())) // notify
        .yield(
            (customer, order, price, receipt, stored, told) ->
                new Placed(
                    stored.id(),
                    customer.name(),
                    price.amount(),
                    price.euros(),
                    receipt.reference(),
                    told));
  }

  // ANCHOR_END: place

  // ANCHOR: validate
  // Checked when place is called, since checking calls no service: every fault in the request,
  // as one case of the service's error
  VResultPath<OrderError, Customer> accepted(UUID id, OrderRequest request) {
    EitherPath<OrderError, Customer> checked =
        validate(request)
            .toEitherPath()
            .mapError(faults -> CheckoutError.rejected(id, faults))
            .map(NewOrder::customer);
    return Path.vresultEither(checked.run());
  }

  // ANCHOR_END: validate

  // ANCHOR: find
  // An order that exists, and is still waiting to be paid for. The check is not a lock: two calls
  // at the same moment both pass it, which an idempotency key on the charge would catch
  VResultPath<OrderError, Order> payable(UUID id) {
    return Path.vresultDefer(
        () ->
            Path.maybe(orders.findById(id))
                .toEitherPath(OrderError.notFound(id))
                .via(OrderService::requireNew)
                .run());
  }

  static EitherPath<OrderError, Order> requireNew(Order order) {
    return switch (order.status()) {
      case NEW -> Path.right(order);
      case PAID -> Path.left(CheckoutError.alreadyPaid(order.id()));
      case SHIPPED -> Path.left(OrderError.alreadyShipped(order.id()));
    };
  }

  // ANCHOR_END: find

  // ANCHOR: price
  // Two services asked at once, each with a time limit and a fallback, so this step neither
  // fails the order nor holds it up. Each call is detached before its limit, so one that ignores
  // the interrupt is left behind at the limit, not waited for
  VResultPath<OrderError, Priced> priced(Order order) {
    VTaskPath<BigDecimal> rate =
        Path.vtask(rates::toEuros)
            .detachOnCancel()
            .withTimeout(limit)
            .handleError(thrown -> CACHED_RATE);
    VTaskPath<BigDecimal> delivery =
        Path.vtask(() -> courier.quote(order))
            .detachOnCancel()
            .withTimeout(limit)
            .handleError(thrown -> STANDARD_DELIVERY);

    return handled(rate.parZipWith(delivery, (euros, quote) -> price(order, euros, quote)));
  }

  // ANCHOR_END: price

  // ANCHOR: pay
  // One attempt, inside a time limit: a charge is never retried, nor detached, so the step does
  // not answer while its call is still running
  VResultPath<OrderError, PaymentReceipt> charged(Order order, Priced price) {
    return Path.<GatewayDeclined, PaymentReceipt>vresultDefer(
            () -> gateway.charge(order, price.amount()))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()))
        .withCircuitBreaker(breaker, rejected -> CheckoutError.paymentUnavailable(order.id()))
        .withTimeout(limit, () -> CheckoutError.paymentUnavailable(order.id()));
  }

  // ANCHOR_END: pay

  // ANCHOR: save
  // The card has been charged by now. A save that throws before it writes leaves the order unpaid
  // on record, and the run throws without the receipt: matching the charge to the order then
  // takes the gateway's own record of its charges, which PaymentGateway does not offer
  VResultPath<OrderError, Order> saved(Order order) {
    return Path.vresultDefer(() -> Either.right(orders.save(paid(order))));
  }

  // ANCHOR_END: save

  // ANCHOR: notify
  // A notice that cannot be sent, or is not sent in time, is reported as notified=false, and
  // does not fail an order that has been paid for. Like the price step's calls it is detached, so
  // a notice past its limit may still arrive: false means it is not known to have been sent
  VResultPath<OrderError, Boolean> notified(Customer customer, PaymentReceipt receipt) {
    VTaskPath<Boolean> told =
        Path.vtask(
                () -> {
                  notifier.confirm(customer.email(), receipt);
                  return true;
                })
            .detachOnCancel()
            .withTimeout(limit)
            .handleError(thrown -> false);

    return handled(told);
  }

  // ANCHOR_END: notify

  // ANCHOR: handled
  // A VTaskPath whose failures have been handled joins the typed railway on its success track.
  // One that still failed would throw when the path is run, as any exception does
  static <A> VResultPath<OrderError, A> handled(VTaskPath<A> path) {
    return Path.vresult(path.run().map(value -> Either.<OrderError, A>right(value)));
  }

  // ANCHOR_END: handled

  static Priced price(Order order, BigDecimal euros, BigDecimal delivery) {
    BigDecimal amount = goods(order).add(delivery);
    return new Priced(amount, amount.multiply(euros).setScale(2, RoundingMode.HALF_UP));
  }

  static BigDecimal goods(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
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
}
