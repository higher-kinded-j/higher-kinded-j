// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vresult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.PLACED;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.SHIPPED;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.charge;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.order;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.orders;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.pay;
import static org.higherkindedj.example.book.effect.vresult.VResultPathBook.payable;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.RailTrace;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the VResultPath page makes about the order service's pay step. */
@DisplayName("VResultPath: the pay step, with a time limit that lands as a typed error")
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class VResultPathBookTest {

  private static final Duration LIMIT = Duration.ofSeconds(5);

  @Test
  @DisplayName("nothing is looked up or charged until the path is run")
  void waitsToBeRun() {
    StubGateway gateway = StubGateway.accepting();

    // ANCHOR: waits
    VResultPath<OrderError, PaymentReceipt> later =
        pay(orders(), gateway, CircuitBreaker.withDefaults(), LIMIT, PLACED);
    assertThat(gateway.charges()).isZero();

    Either<OrderError, PaymentReceipt> result = later.unsafeRun();
    assertThat(gateway.charges()).isEqualTo(1);
    // ANCHOR_END: waits

    assertThatEither(result)
        .isRight()
        .hasRight(new PaymentReceipt(PLACED, new BigDecimal("40.00"), "ch_00000000"));
  }

  @Test
  @DisplayName("a typed failure skips the charge: nothing is taken for a missing or shipped order")
  void aTypedFailureSkipsTheCharge() {
    StubGateway gateway = StubGateway.accepting();
    CircuitBreaker breaker = CircuitBreaker.withDefaults();

    assertThatEither(pay(orders(), gateway, breaker, LIMIT, UNKNOWN).unsafeRun())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThatEither(pay(orders(), gateway, breaker, LIMIT, SHIPPED).unsafeRun())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("checkpoint: a gateway that does not answer in time gives a Left, not an exception")
  void aTimeoutLandsOnTheLeft() {
    CountDownLatch never = new CountDownLatch(1);
    StubGateway stalled = StubGateway.stalled(never);

    // ANCHOR: time_limit
    Either<OrderError, PaymentReceipt> result =
        pay(orders(), stalled, CircuitBreaker.withDefaults(), Duration.ofMillis(50), PLACED)
            .unsafeRun();

    assertThatEither(result).isLeft().hasLeft(CheckoutError.paymentUnavailable(PLACED));
    // ANCHOR_END: time_limit
  }

  @Test
  @DisplayName("checkpoint: a declined card is one attempt, even under a retry")
  void aBusinessLeftIsNotRetried() {
    StubGateway refusing = StubGateway.declining("insufficient_funds");
    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: one_attempt
    Either<OrderError, PaymentReceipt> result =
        charge(refusing, CircuitBreaker.withDefaults(), LIMIT, order)
            // the mistake: a retry around a charge
            .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(1)))
            .unsafeRun();

    assertThatEither(result)
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
    assertThat(refusing.charges()).isEqualTo(1);
    // ANCHOR_END: one_attempt
  }

  @Test
  @DisplayName("an open circuit gives PaymentUnavailable without asking the gateway")
  void anOpenCircuitTurnsTheChargeAway() {
    StubGateway gateway = StubGateway.accepting();
    CircuitBreaker breaker = CircuitBreaker.withDefaults();
    breaker.tripOpen();

    assertThatEither(pay(orders(), gateway, breaker, LIMIT, PLACED).unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("a declined card does not count against the breaker")
  void aLeftDoesNotTripTheBreaker() {
    CircuitBreaker breaker = CircuitBreaker.withDefaults();
    StubGateway refusing = StubGateway.declining("insufficient_funds");

    for (int attempt = 0; attempt < 20; attempt++) {
      pay(orders(), refusing, breaker, LIMIT, PLACED).unsafeRun();
    }

    assertThat(refusing.charges()).isEqualTo(20);
    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
  }

  @Test
  @DisplayName("a charge the time limit cuts short does not count against the breaker")
  void aCallCutShortDoesNotCountAgainstTheBreaker() {
    CircuitBreaker breaker = CircuitBreaker.withDefaults();
    StubGateway stalled = StubGateway.stalled(new CountDownLatch(1));

    for (int attempt = 0; attempt < 8; attempt++) {
      assertThatEither(pay(orders(), stalled, breaker, Duration.ofMillis(20), PLACED).unsafeRun())
          .isLeft()
          .hasLeft(CheckoutError.paymentUnavailable(PLACED));
    }

    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
  }

  @Test
  @DisplayName("the page's railway is the one a stalled gateway draws through pay's two steps")
  void drawsTheTimeout() {
    CountDownLatch never = new CountDownLatch(1);
    StubGateway stalled = StubGateway.stalled(never);
    RailTrace trace = RailTrace.start();

    trace
        .observe("payable", payable(orders(), PLACED))
        .via(
            trace.stepWhenRun(
                "charge",
                order ->
                    charge(stalled, CircuitBreaker.withDefaults(), Duration.ofMillis(50), order)))
        .unsafeRun();

    assertThat(trace.html())
        .as(
            "the railway the VResultPath page includes; if the change is intended, replace"
                + " hkj-examples/src/test/resources/golden/effect-vresultpath-railway.html.golden"
                + " with:%n%s",
            trace.html())
        .isEqualTo(golden("effect-vresultpath-railway.html.golden"));
  }

  private static String golden(String name) {
    try (InputStream in = VResultPathBookTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("golden file " + name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
