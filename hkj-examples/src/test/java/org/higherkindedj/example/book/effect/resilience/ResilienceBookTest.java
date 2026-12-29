// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.PLACED;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.charge;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.chargeLimited;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.order;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.payAndStore;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.quote;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.quoteGuarded;
import static org.higherkindedj.example.book.effect.resilience.ResilienceBook.quoteLayered;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.resilience.ResilienceBook.FlakyCourier;
import org.higherkindedj.example.book.effect.resilience.ResilienceBook.Refunds;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadConfig;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.SagaError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the Resilience pages make about the order service's guarded calls. */
@DisplayName("Resilience: how many times each service is asked")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class ResilienceBookTest {

  private static final Order ORDER = order();

  private static CircuitBreaker breakerOpeningAfter(int failures) {
    return CircuitBreaker.create(
        CircuitBreakerConfig.builder()
            .failureThreshold(failures)
            .openDuration(Duration.ofMinutes(1))
            .build());
  }

  private static CircuitBreaker breakerTimingOutAfter(Duration callTimeout) {
    return CircuitBreaker.create(CircuitBreakerConfig.builder().callTimeout(callTimeout).build());
  }

  @Test
  @DisplayName("a courier that fails twice is asked three times, and the third answer is returned")
  void retriesUntilTheCourierAnswers() {
    // ANCHOR: retried
    FlakyCourier courier = new FlakyCourier(2); // unreachable twice, then answers

    assertThat(quote(courier, ORDER).unsafeRun()).isEqualByComparingTo("3.50");
    assertThat(courier.asked()).isEqualTo(3);
    // ANCHOR_END: retried
  }

  @Test
  @DisplayName("a courier that never answers is asked three times, then the retry gives up")
  void givesUpWhenTheAttemptsRunOut() {
    // ANCHOR: exhausted
    FlakyCourier courier = new FlakyCourier(Integer.MAX_VALUE);

    assertThatThrownBy(() -> quote(courier, ORDER).unsafeRun())
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(courier.asked()).isEqualTo(3); // three attempts in all, not three retries
    // ANCHOR_END: exhausted
  }

  @Test
  @DisplayName("an open circuit turns a call away without asking the courier")
  void turnsCallsAwayOnceOpen() {
    // ANCHOR: opened
    CircuitBreaker breaker =
        CircuitBreaker.create(
            CircuitBreakerConfig.builder()
                .failureThreshold(2) // open after two failures in a row
                .openDuration(Duration.ofMinutes(1)) // and stay open for a minute
                .build());
    FlakyCourier courier = new FlakyCourier(Integer.MAX_VALUE);

    quoteGuarded(courier, breaker, ORDER).runSafe(); // first failure
    quoteGuarded(courier, breaker, ORDER).runSafe(); // second failure: the circuit opens

    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
    assertThatThrownBy(() -> quoteGuarded(courier, breaker, ORDER).unsafeRun())
        .isInstanceOf(CircuitOpenException.class);
    assertThat(courier.asked()).isEqualTo(2); // the third call never reached the courier
    // ANCHOR_END: opened
  }

  @Test
  @DisplayName("a refused card is an answer: it does not count against the circuit")
  void doesNotCountADeclineAsAFailure() {
    // ANCHOR: decline_not_counted
    CircuitBreaker breaker = breakerOpeningAfter(2);
    StubGateway refusing = StubGateway.declining("insufficient_funds");

    for (int i = 0; i < 5; i++) {
      charge(refusing, breaker, Duration.ofSeconds(5), ORDER).run().run();
    }

    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
    assertThat(refusing.charges()).isEqualTo(5); // every call reached the gateway
    // ANCHOR_END: decline_not_counted
  }

  @Test
  @DisplayName("an open circuit on the charge arrives as the service's typed error")
  void landsAnOpenCircuitAsALeft() {
    CircuitBreaker breaker = breakerOpeningAfter(1);
    breaker.tripOpen();
    StubGateway gateway = StubGateway.accepting();

    Either<OrderError, PaymentReceipt> result =
        charge(gateway, breaker, Duration.ofSeconds(5), ORDER).run().run();

    assertThatEither(result).hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("a slow charge that the time limit ends counts neither for nor against the circuit")
  void countsNothingWhenTheTimeLimitEndsTheCharge() {
    CircuitBreaker breaker = breakerTimingOutAfter(Duration.ofSeconds(20));
    StubGateway slow = StubGateway.stalled(new CountDownLatch(1));

    Either<OrderError, PaymentReceipt> result =
        charge(slow, breaker, Duration.ofMillis(50), ORDER).run().run();

    assertThatEither(result).hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(breaker.metrics().failedCalls()).isZero();
    assertThat(breaker.metrics().successfulCalls()).isZero();
  }

  @Test
  @DisplayName("a slow charge that the breaker's callTimeout ends counts as a failure")
  void countsAFailureWhenTheBreakerEndsTheCharge() {
    CircuitBreaker breaker = breakerTimingOutAfter(Duration.ofMillis(50));
    StubGateway slow = StubGateway.stalled(new CountDownLatch(1));

    Either<OrderError, PaymentReceipt> result =
        charge(slow, breaker, Duration.ofSeconds(20), ORDER).run().run();

    assertThatEither(result).hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(breaker.metrics().failedCalls()).isEqualTo(1);
  }

  @Test
  @DisplayName("a full bulkhead turns the next charge away as a typed error, and it is never made")
  void turnsAwayOneChargeTooMany() throws Exception {
    // ANCHOR: full
    Bulkhead oneAtATime =
        Bulkhead.create(
            BulkheadConfig.builder().maxConcurrent(1).waitTimeout(Duration.ofMillis(50)).build());
    CountDownLatch release = new CountDownLatch(1);
    StubGateway slow = StubGateway.stalled(release); // holds each charge until released

    CompletableFuture<Either<OrderError, PaymentReceipt>> first =
        chargeLimited(slow, oneAtATime, ORDER).run().runAsync();
    while (slow.charges() == 0 && !first.isDone()) {
      Thread.onSpinWait(); // wait until the first charge holds the only permit
    }

    Either<OrderError, PaymentReceipt> second = chargeLimited(slow, oneAtATime, ORDER).run().run();

    assertThatEither(second).hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(slow.charges()).isEqualTo(1); // the second charge never reached the gateway
    release.countDown();
    assertThatEither(first.get(10, TimeUnit.SECONDS)).isRight();
    // ANCHOR_END: full
  }

  @Test
  @DisplayName("the layered quote retries through the breaker and answers on the third attempt")
  void layersAllFour() {
    FlakyCourier courier = new FlakyCourier(2);
    CircuitBreaker breaker = breakerOpeningAfter(5);

    assertThat(quoteLayered(courier, breaker, Bulkhead.withMaxConcurrent(2), ORDER).unsafeRun())
        .isEqualByComparingTo("3.50");
    assertThat(courier.asked()).isEqualTo(3);
    assertThat(breaker.metrics().failedCalls()).isEqualTo(2); // the breaker saw each attempt
  }

  @Test
  @DisplayName("when the store fails, the charge is refunded")
  void refundsTheChargeWhenTheStoreFails() {
    // ANCHOR: compensated
    StubGateway gateway = StubGateway.accepting();
    Refunds refunds = new Refunds();
    JpaOrders failingStore = new FailingStore();

    Either<SagaError, Order> result =
        payAndStore(gateway, refunds, failingStore, ORDER).runSafe().run();

    assertThat(result.isLeft()).isTrue();
    assertThat(result.getLeft().failedStep()).isEqualTo("store");
    assertThat(result.getLeft().allCompensationsSucceeded()).isTrue();
    assertThat(gateway.charges()).isEqualTo(1);
    assertThat(refunds.refunded()).hasSize(1); // the one charge, given back
    // ANCHOR_END: compensated
  }

  @Test
  @DisplayName("when both steps succeed, nothing is refunded")
  void refundsNothingWhenAllSucceeds() {
    Refunds refunds = new Refunds();
    JpaOrders orders = InMemoryJpaOrders.of(ORDER);

    Either<SagaError, Order> result =
        payAndStore(StubGateway.accepting(), refunds, orders, ORDER).runSafe().run();

    assertThat(result.isRight()).isTrue();
    assertThat(refunds.refunded()).isEmpty();
  }

  /** A store that cannot be written to. */
  private static final class FailingStore implements JpaOrders {
    @Override
    public Optional<Order> findById(UUID id) {
      return Optional.empty();
    }

    @Override
    public Order save(Order order) {
      throw new IllegalStateException("store unavailable");
    }
  }
}
