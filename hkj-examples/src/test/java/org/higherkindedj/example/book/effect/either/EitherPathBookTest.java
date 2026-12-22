// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.either;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.PLACED;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.SHIPPED;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.order;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.orders;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.pay;
import static org.higherkindedj.example.book.effect.either.EitherPathBook.total;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.RailTrace;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the EitherPath page makes about the order service's pay step. */
@DisplayName("EitherPath: the pay step, its errors and when it charges")
class EitherPathBookTest {

  private static final BigDecimal AMOUNT = new BigDecimal("40.00");

  @Test
  @DisplayName("an order that can be paid gives the gateway's receipt")
  void paysAnOrder() {
    StubGateway gateway = StubGateway.accepting();

    assertThatEither(pay(orders(), gateway, PLACED).run())
        .isRight()
        .hasRight(new PaymentReceipt(PLACED, AMOUNT, "ch_00000000"));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("the gateway's refusal arrives as the service's PaymentDeclined, with its code")
  void turnsTheGatewaysRefusalIntoTheServicesError() {
    assertThatEither(pay(orders(), StubGateway.declining("insufficient_funds"), PLACED).run())
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  @Test
  @DisplayName("a shipped order is refused before the gateway is asked")
  void refusesAShippedOrderWithoutCharging() {
    StubGateway gateway = StubGateway.accepting();

    assertThatEither(pay(orders(), gateway, SHIPPED).run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("checkpoint: Path.either(gateway.charge(...)) has charged the card on that line")
  void chargesOnTheLineThatBuildsThePath() {
    StubGateway gateway = StubGateway.accepting();
    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: charged_at_once
    EitherPath<GatewayDeclined, PaymentReceipt> charge =
        Path.either(gateway.charge(order, total(order)));

    // Nothing has called run(), and the gateway has been charged once
    assertThat(gateway.charges()).isEqualTo(1);

    charge.run();
    charge.run();
    assertThat(gateway.charges()).isEqualTo(1);
    // ANCHOR_END: charged_at_once
  }

  @Test
  @DisplayName(
      "checkpoint: an unknown id gives NotFound, and neither the rule nor the gateway runs")
  void firstErrorWinsAndLaterStepsDoNotRun() {
    StubGateway gateway = StubGateway.accepting();
    AtomicInteger rules = new AtomicInteger();
    JpaOrders orders = orders();

    EitherPath<OrderError, PaymentReceipt> result =
        EitherPathBook.find(orders, UNKNOWN)
            .via(
                order -> {
                  rules.incrementAndGet();
                  return EitherPathBook.requireNotShipped(order);
                })
            .via(order -> EitherPathBook.charge(gateway, order));

    assertThatEither(result.run()).isLeft().hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(rules).hasValue(0);
    assertThat(gateway.charges()).isZero();

    assertThatEither(pay(orders, gateway, UNKNOWN).run())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("the page's railway is the one a shipped order draws through pay's three steps")
  void drawsTheShippedOrder() {
    StubGateway gateway = StubGateway.accepting();
    JpaOrders orders = orders();
    RailTrace trace = RailTrace.start();

    trace
        .observe("find", EitherPathBook.find(orders, SHIPPED))
        .via(trace.step("requireNotShipped", EitherPathBook::requireNotShipped))
        .via(trace.step("charge", order -> EitherPathBook.charge(gateway, order)));

    assertThat(trace.html())
        .as(
            "the railway the EitherPath page includes; if the change is intended, replace"
                + " hkj-examples/src/test/resources/golden/effect-eitherpath-railway.html.golden"
                + " with:%n%s",
            trace.html())
        .isEqualTo(golden("effect-eitherpath-railway.html.golden"));
  }

  @Test
  @DisplayName("a chained step has run by the time the path exists: run() charges nothing")
  void chainedStepRunsAtOnce() {
    StubGateway gateway = StubGateway.accepting();
    JpaOrders orders = orders();

    // ANCHOR: eager
    EitherPath<OrderError, PaymentReceipt> paid =
        EitherPathBook.find(orders, PLACED).via(order -> EitherPathBook.charge(gateway, order));

    // Nothing has called run(), and the via step has charged the card
    assertThat(gateway.charges()).isEqualTo(1);

    paid.run();
    assertThat(gateway.charges()).isEqualTo(1);
    // ANCHOR_END: eager
  }

  @Test
  @DisplayName("fold gives a message from whichever side is there")
  void describesEitherSide() {
    assertThat(EitherPathBook.describe(pay(orders(), StubGateway.accepting(), PLACED)))
        .isEqualTo("paid, reference ch_00000000");
    assertThat(EitherPathBook.describe(pay(orders(), StubGateway.accepting(), SHIPPED)))
        .isEqualTo("not paid: AlreadyShipped[orderId=" + SHIPPED + "]");
  }

  @Test
  @Timeout(value = 5, unit = TimeUnit.SECONDS)
  @DisplayName("a charge that runs out of time lands as Left(PaymentUnavailable), not an exception")
  void timeLimitLandsAsATypedError() {
    StubGateway stalled = StubGateway.stalled(new CountDownLatch(1));

    // ANCHOR: time_limit
    EitherPath<OrderError, PaymentReceipt> charged =
        EitherPathBook.chargeWithin(stalled, order(PLACED, OrderStatus.NEW), Duration.ofMillis(20));

    assertThatEither(charged.run()).isLeft().hasLeft(CheckoutError.paymentUnavailable(PLACED));
    // The gateway was asked, and what it did with the charge is not known
    assertThat(stalled.charges()).isEqualTo(1);
    // ANCHOR_END: time_limit
  }

  @Test
  @DisplayName(
      "a thrown failure is retried as the policy says, and the answer is the one that worked")
  void retriesAThrownFailure() {
    AtomicInteger attempts = new AtomicInteger();
    Courier flaky =
        order -> {
          if (attempts.incrementAndGet() < 3) {
            throw new IOException("the courier is down");
          }
          return new BigDecimal("7.99");
        };

    EitherPath<OrderError, BigDecimal> quoted =
        EitherPathBook.quote(
            flaky, order(PLACED, OrderStatus.NEW), RetryPolicy.fixed(3, Duration.ofMillis(1)));

    assertThatEither(quoted.run()).isRight().hasRight(new BigDecimal("7.99"));
    assertThat(attempts).hasValue(3);
  }

  @Test
  @DisplayName("a Left is an answer: withRetry returns it after one attempt")
  void doesNotRetryALeft() {
    AtomicInteger attempts = new AtomicInteger();

    // ANCHOR: left_not_retried
    EitherPath<OrderError, PaymentReceipt> refused =
        EitherPath.withRetry(
            () -> {
              attempts.incrementAndGet();
              return Path.left(OrderError.alreadyShipped(SHIPPED));
            },
            RetryPolicy.fixed(3, Duration.ofMillis(1)));

    assertThatEither(refused.run()).isLeft();
    assertThat(attempts).hasValue(1);
    // ANCHOR_END: left_not_retried
  }

  private static String golden(String name) {
    try (InputStream in = EitherPathBookTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("golden file " + name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
