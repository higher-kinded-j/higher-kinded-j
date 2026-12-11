// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.context.VTaskContext;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every retry round a breaker, fluent, built or written by hand, stops at an open circuit's
 * rejection and rethrows it, unless its policy both retries the rejection and reads its wait.
 */
@DisplayName("A retry round a breaker stops at an open circuit")
class OpenCircuitRetryTest {

  /** One retry round one breaker: runs the call through them and gives its value. */
  @FunctionalInterface
  interface Route {
    String run(Supplier<String> call, CircuitBreaker breaker, RetryPolicy policy) throws Throwable;
  }

  static Stream<Arguments> routes() {
    return Stream.of(
        route(
            "IOPath",
            (call, breaker, policy) ->
                Path.io(call).withCircuitBreaker(breaker).withRetry(policy).unsafeRun()),
        route(
            "VTaskPath",
            (call, breaker, policy) ->
                Path.vtask(call::get).withCircuitBreaker(breaker).withRetry(policy).unsafeRun()),
        route(
            "VTaskContext",
            (call, breaker, policy) ->
                VTaskContext.of(call::get)
                    .withCircuitBreaker(breaker)
                    .withRetry(policy)
                    .runOrThrow()),
        route(
            "VResultPath",
            (call, breaker, policy) ->
                right(typed(call).withCircuitBreaker(breaker).withRetry(policy).unsafeRun())),
        route(
            "VResultPath, retryOn",
            (call, breaker, policy) ->
                right(
                    typed(call)
                        .withCircuitBreaker(breaker)
                        .withRetry(_ -> false, policy)
                        .unsafeRun())),
        route(
            "VResultPath, retryOn and delayHint",
            (call, breaker, policy) ->
                right(
                    typed(call)
                        .withCircuitBreaker(breaker)
                        .withRetry(_ -> false, _ -> Optional.empty(), policy)
                        .unsafeRun())),
        route(
            "EitherPath",
            (call, breaker, policy) ->
                right(EitherPath.withRetry(() -> guarded(call, breaker), policy).run())),
        route(
            "EitherPath, retryOn",
            (call, breaker, policy) ->
                right(
                    EitherPath.withRetry(() -> guarded(call, breaker), _ -> false, policy).run())),
        route(
            "EitherPath, retryOn and delayHint",
            (call, breaker, policy) ->
                right(
                    EitherPath.withRetry(
                            () -> guarded(call, breaker), _ -> false, _ -> Optional.empty(), policy)
                        .run())),
        route(
            "ResilienceBuilder",
            (call, breaker, policy) ->
                Resilience.<String>builder(VTask.of(call::get))
                    .withCircuitBreaker(breaker)
                    .withRetry(policy)
                    .build()
                    .run()),
        route(
            "Resilience.protect",
            (call, breaker, policy) ->
                Resilience.protect(
                        VTask.of(call::get), breaker, policy, Bulkhead.withMaxConcurrent(4))
                    .run()),
        route(
            "Resilience.withCircuitBreakerAndRetry",
            (call, breaker, policy) ->
                Resilience.withCircuitBreakerAndRetry(VTask.of(call::get), breaker, policy).run()),
        route(
            "Retry.retryTask",
            (call, breaker, policy) ->
                Retry.retryTask(breaker.protect(VTask.of(call::get)), policy).run()),
        route(
            "Resilience.withRetryPerElement",
            (call, breaker, policy) ->
                Resilience.withRetryPerElement(
                        Resilience.withCircuitBreakerPerElement(
                            (String _) -> VTask.of(call::get), breaker),
                        policy)
                    .apply("element")
                    .run()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName("stops at the first rejection, which the caller gets as it was thrown")
  void stopsAtAnOpenCircuit(String name, Route route) {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));
    AtomicInteger calls = new AtomicInteger();

    assertThatExceptionOfType(CircuitOpenException.class)
        .isThrownBy(
            () -> route.run(counting(calls), breaker, RetryPolicy.fixed(3, Duration.ofMillis(1))));
    assertThat(calls).hasValue(0);
    assertThat(breaker.metrics().rejectedCalls())
        .as("the attempts the circuit turned away")
        .isOne();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName("waits as long as the rejection says when the policy reads its wait")
  void waitsWhenThePolicyReadsTheWait(String name, Route route) throws Throwable {
    // A rejection from a breaker the call reaches, so no clock decides when the circuit half-opens
    AtomicInteger calls = new AtomicInteger();
    Supplier<String> rejectedOnce =
        () -> {
          if (calls.incrementAndGet() == 1) {
            throw new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofMillis(2));
          }
          return "ok";
        };
    List<RetryEvent> retries = new CopyOnWriteArrayList<>();
    RetryPolicy policy =
        RetryPolicy.fixed(5, Duration.ofMillis(1))
            .delayFrom(RetryAfterHint::read)
            .onRetry(retries::add);

    assertThat(route.run(rejectedOnce, CircuitBreaker.withDefaults(), policy)).isEqualTo("ok");
    assertThat(calls).hasValue(2);
    assertThat(retries)
        .singleElement()
        .satisfies(
            retry -> {
              assertThat(retry.nextDelay()).isEqualTo(Duration.ofMillis(2));
              assertThat(retry.delaySource()).isEqualTo(RetryEvent.DelaySource.HINT);
            });
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName("still retries any other failure the policy selects")
  void stillRetriesOtherFailures(String name, Route route) throws Throwable {
    CircuitBreaker breaker = CircuitBreaker.withDefaults();
    AtomicInteger calls = new AtomicInteger();
    Supplier<String> flaky =
        () -> {
          if (calls.incrementAndGet() == 1) {
            throw new IllegalStateException("transient");
          }
          return "ok";
        };

    assertThat(route.run(flaky, breaker, RetryPolicy.fixed(3, Duration.ofMillis(1))))
        .isEqualTo("ok");
    assertThat(calls).hasValue(2);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName("lets a policy that declines the rejection decide")
  void aPolicyThatDeclinesTheRejectionDecides(String name, Route route) {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));
    AtomicInteger calls = new AtomicInteger();
    RetryPolicy policy =
        RetryPolicy.fixed(5, Duration.ofMillis(1))
            .retryOn(IOException.class)
            .delayFrom(RetryAfterHint::read);

    assertThatExceptionOfType(CircuitOpenException.class)
        .isThrownBy(() -> route.run(counting(calls), breaker, policy));
    assertThat(calls).hasValue(0);
    assertThat(breaker.metrics().rejectedCalls()).isOne();
  }

  @Test
  @DisplayName("reads the wait only for a rejection it would retry, once each")
  void readsTheWaitOnlyWhenRetrying() {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));
    AtomicInteger reads = new AtomicInteger();
    RetryPolicy policy =
        RetryPolicy.fixed(3, Duration.ofMillis(1))
            .delayFrom(
                failure -> {
                  reads.incrementAndGet();
                  return Optional.empty();
                });

    assertThatExceptionOfType(CircuitOpenException.class)
        .isThrownBy(() -> Retry.retryTask(breaker.protect(VTask.succeed("ok")), policy).run());
    assertThat(reads).hasValue(1);

    reads.set(0);
    assertThatExceptionOfType(CircuitOpenException.class)
        .isThrownBy(
            () ->
                Retry.retryTask(breaker.protect(VTask.succeed("ok")), policy.withMaxAttempts(1))
                    .run());
    assertThat(reads).hasValue(0);
  }

  @Test
  @DisplayName("retryTaskWithRecovery recovers from the rejection that stopped it")
  void recoveryRunsForAnOpenCircuit() throws Throwable {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));

    String recovered =
        Retry.retryTaskWithRecovery(
                breaker.protect(VTask.succeed("primary")),
                RetryPolicy.fixed(3, Duration.ofMillis(1)),
                failure ->
                    VTask.succeed(failure instanceof CircuitOpenException ? "backup" : "other"))
            .run();

    assertThat(recovered).isEqualTo("backup");
  }

  @Test
  @DisplayName("retryTaskWithFallback falls back from the rejection that stopped it")
  void fallbackRunsForAnOpenCircuit() throws Throwable {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));

    String fellBack =
        Retry.retryTaskWithFallback(
                breaker.protect(VTask.succeed("primary")),
                RetryPolicy.fixed(3, Duration.ofMillis(1)),
                failure -> failure instanceof CircuitOpenException ? "default" : "other")
            .run();

    assertThat(fellBack).isEqualTo("default");
    assertThat(breaker.metrics().rejectedCalls()).isOne();
  }

  @Test
  @DisplayName(
      "an interrupted caller with attempts left gets the interrupted report, as for any failure")
  void anInterruptedCallerGetsTheInterruptedReport() {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));
    VTask<String> retrying =
        Retry.retryTask(
            breaker.protect(VTask.succeed("ok")), RetryPolicy.fixed(3, Duration.ofMillis(1)));

    Thread.currentThread().interrupt();
    try {
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(retrying::run)
          .withCauseInstanceOf(CircuitOpenException.class)
          .withMessageContaining("interrupted");
    } finally {
      assertThat(Thread.interrupted()).isTrue();
    }
  }

  @Test
  @DisplayName(
      "a last rejection that wraps an interrupt sets the status again, so no recovery runs")
  void aLastRejectionWrappingAnInterruptStartsNoRecovery() {
    CircuitOpenException rejection =
        new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(30));
    rejection.initCause(new InterruptedException("cancelled"));
    AtomicInteger recoveries = new AtomicInteger();
    VTask<String> recovering =
        Retry.retryTaskWithRecovery(
            VTask.fail(rejection),
            RetryPolicy.fixed(1, Duration.ofMillis(1)),
            failure -> {
              recoveries.incrementAndGet();
              return VTask.succeed("backup");
            });

    try {
      assertThatThrownBy(recovering::run).isSameAs(rejection);
      assertThat(recoveries).hasValue(0);
    } finally {
      assertThat(Thread.interrupted()).isTrue();
    }
  }

  @Test
  @DisplayName("retryTaskWithRecovery starts no recovery for an interrupted caller")
  void noRecoveryForAnInterruptedCaller() {
    CircuitBreaker breaker = openBreaker(Duration.ofSeconds(30));
    VTask<String> recovering =
        Retry.retryTaskWithRecovery(
            breaker.protect(VTask.succeed("primary")),
            RetryPolicy.fixed(1, Duration.ofMillis(1)),
            failure -> VTask.succeed("backup"));

    Thread.currentThread().interrupt();
    try {
      assertThatExceptionOfType(CircuitOpenException.class).isThrownBy(recovering::run);
    } finally {
      assertThat(Thread.interrupted()).isTrue();
    }
  }

  private static Arguments route(String name, Route route) {
    return Arguments.of(name, route);
  }

  private static Supplier<String> counting(AtomicInteger calls) {
    return () -> {
      calls.incrementAndGet();
      return "ok";
    };
  }

  private static VResultPath<String, String> typed(Supplier<String> call) {
    return Path.vresultDefer(() -> Either.right(call.get()));
  }

  private static EitherPath<String, String> guarded(Supplier<String> call, CircuitBreaker breaker) {
    return EitherPath.withCircuitBreaker(() -> Path.<String, String>right(call.get()), breaker);
  }

  private static String right(Either<String, String> outcome) {
    return outcome.fold(
        error -> {
          throw new AssertionError("unexpected Left: " + error);
        },
        value -> value);
  }

  /** A breaker that one failure has opened, which half-opens after {@code openFor}. */
  private static CircuitBreaker openBreaker(Duration openFor) {
    CircuitBreaker breaker =
        CircuitBreaker.create(
            CircuitBreakerConfig.builder().failureThreshold(1).openDuration(openFor).build());
    Path.<String>vtask(
            () -> {
              throw new IllegalStateException("down");
            })
        .withCircuitBreaker(breaker)
        .runSafe();
    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
    return breaker;
  }
}
