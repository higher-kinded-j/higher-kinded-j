// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for RetryPolicy.
 *
 * <p>Tests cover factory methods, configuration methods, delay calculations, and the builder.
 */
@DisplayName("RetryPolicy Test Suite")
class RetryPolicyTest {

  @Nested
  @DisplayName("Factory Methods")
  class FactoryMethodsTests {

    @Test
    @DisplayName("fixed() creates policy with fixed delay")
    void fixedCreatesFixedDelayPolicy() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(100));

      assertThat(policy.maxAttempts()).isEqualTo(3);
      assertThat(policy.initialDelay()).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.backoffMultiplier()).isEqualTo(1.0);
      assertThat(policy.useJitter()).isFalse();
    }

    @Test
    @DisplayName("fixed() validates arguments")
    void fixedValidatesArguments() {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> RetryPolicy.fixed(0, Duration.ofMillis(100)))
          .withMessageContaining("maxAttempts must be at least 1");

      assertThatNullPointerException()
          .isThrownBy(() -> RetryPolicy.fixed(3, null))
          .withMessageContaining("delay must not be null");
    }

    @Test
    @DisplayName("fixed() caps at 5 minutes, or at its delay when that is longer")
    void fixedMaxDelayAdmitsLongerHints() {
      assertThat(RetryPolicy.fixed(3, Duration.ofMillis(100)).maxDelay())
          .isEqualTo(Duration.ofMinutes(5));
      assertThat(RetryPolicy.fixed(3, Duration.ofMinutes(5)).maxDelay())
          .isEqualTo(Duration.ofMinutes(5));
      assertThat(RetryPolicy.fixed(3, Duration.ofMinutes(10)).maxDelay())
          .isEqualTo(Duration.ofMinutes(10));
      // A server's 30 seconds is honoured by a fixed 100 ms policy
      assertThat(
              RetryPolicy.fixed(3, Duration.ofMillis(100))
                  .delayFrom(_ -> Optional.of(Duration.ofSeconds(30)))
                  .hintedDelay(new IOException()))
          .contains(Duration.ofSeconds(30));
      // The schedule itself is unchanged
      assertThat(RetryPolicy.fixed(3, Duration.ofMinutes(10)).delayForAttempt(2))
          .isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    @DisplayName("exponentialBackoff() creates policy with exponential delays")
    void exponentialBackoffCreatesExponentialPolicy() {
      RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100));

      assertThat(policy.maxAttempts()).isEqualTo(5);
      assertThat(policy.initialDelay()).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.backoffMultiplier()).isEqualTo(2.0);
      assertThat(policy.useJitter()).isFalse();
    }

    @Test
    @DisplayName("exponentialBackoff() validates arguments")
    void exponentialBackoffValidatesArguments() {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> RetryPolicy.exponentialBackoff(0, Duration.ofMillis(100)))
          .withMessageContaining("maxAttempts must be at least 1");

      assertThatNullPointerException()
          .isThrownBy(() -> RetryPolicy.exponentialBackoff(3, null))
          .withMessageContaining("initialDelay must not be null");
    }

    @Test
    @DisplayName("exponentialBackoff() default predicate retries all exceptions")
    void exponentialBackoffDefaultPredicateRetriesAll() {
      // This test covers the default predicate (_ -> true) at line 93
      RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100));

      // Default predicate should return true for any exception
      assertThat(policy.shouldRetry(new RuntimeException())).isTrue();
      assertThat(policy.shouldRetry(new IllegalArgumentException())).isTrue();
      assertThat(policy.shouldRetry(new Exception())).isTrue();
    }

    @Test
    @DisplayName("exponentialBackoffWithJitter() creates policy with jitter")
    void exponentialBackoffWithJitterCreatesJitterPolicy() {
      RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100));

      assertThat(policy.maxAttempts()).isEqualTo(5);
      assertThat(policy.initialDelay()).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.backoffMultiplier()).isEqualTo(2.0);
      assertThat(policy.useJitter()).isTrue();
    }

    @Test
    @DisplayName("noRetry() creates policy that doesn't retry")
    void noRetryCreatesNoRetryPolicy() {
      RetryPolicy policy = RetryPolicy.noRetry();

      assertThat(policy.maxAttempts()).isEqualTo(1);
      assertThat(policy.shouldRetry(new RuntimeException())).isFalse();
    }
  }

  @Nested
  @DisplayName("Configuration Methods")
  class ConfigurationMethodsTests {

    @Test
    @DisplayName("stoppingAtOpenCircuit() declines a CircuitOpenException and keeps the rest")
    void stoppingAtOpenCircuitDeclinesOnlyAnOpenCircuit() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy original =
          RetryPolicy.exponentialBackoff(4, Duration.ofMillis(10))
              .retryOn(IOException.class)
              .onRetry(events::add);
      RetryPolicy stopping = original.stoppingAtOpenCircuit();

      CircuitOpenException open =
          new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(1));
      assertThat(stopping.shouldRetry(open)).isFalse();
      assertThat(stopping.shouldRetry(new IOException("io"))).isTrue();
      assertThat(stopping.shouldRetry(new IllegalStateException("other"))).isFalse();

      assertThat(stopping.maxAttempts()).isEqualTo(original.maxAttempts());
      assertThat(stopping.delayForAttempt(2)).isEqualTo(original.delayForAttempt(2));
      assertThat(stopping.retryListener()).isSameAs(original.retryListener());
      // A policy that retries anything still declines an open circuit once stopping
      RetryPolicy anything = RetryPolicy.fixed(3, Duration.ZERO);
      assertThat(anything.shouldRetry(open)).isTrue();
      assertThat(anything.stoppingAtOpenCircuit().shouldRetry(open)).isFalse();
    }

    @Test
    @DisplayName("withMaxAttempts() creates new policy with updated attempts")
    void withMaxAttemptsCreatesNewPolicy() {
      RetryPolicy original = RetryPolicy.fixed(3, Duration.ofMillis(100));
      RetryPolicy updated = original.withMaxAttempts(5);

      assertThat(updated.maxAttempts()).isEqualTo(5);
      assertThat(original.maxAttempts()).isEqualTo(3); // Original unchanged
    }

    @Test
    @DisplayName("withMaxAttempts() validates argument")
    void withMaxAttemptsValidatesArgument() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(100));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> policy.withMaxAttempts(0))
          .withMessageContaining("maxAttempts must be at least 1");
    }

    @Test
    @DisplayName("withInitialDelay() creates new policy with updated delay")
    void withInitialDelayCreatesNewPolicy() {
      RetryPolicy original = RetryPolicy.fixed(3, Duration.ofMillis(100));
      RetryPolicy updated = original.withInitialDelay(Duration.ofMillis(200));

      assertThat(updated.initialDelay()).isEqualTo(Duration.ofMillis(200));
      assertThat(original.initialDelay()).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    @DisplayName("withBackoffMultiplier() creates new policy with updated multiplier")
    void withBackoffMultiplierCreatesNewPolicy() {
      RetryPolicy original = RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100));
      RetryPolicy updated = original.withBackoffMultiplier(3.0);

      assertThat(updated.backoffMultiplier()).isEqualTo(3.0);
      assertThat(original.backoffMultiplier()).isEqualTo(2.0);
    }

    @Test
    @DisplayName("withBackoffMultiplier() validates argument")
    void withBackoffMultiplierValidatesArgument() {
      RetryPolicy policy = RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> policy.withBackoffMultiplier(0.5))
          .withMessageContaining("backoffMultiplier must be at least 1.0");
    }

    @Test
    @DisplayName("withMaxDelay() creates new policy with updated max delay")
    void withMaxDelayCreatesNewPolicy() {
      RetryPolicy original = RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100));
      RetryPolicy updated = original.withMaxDelay(Duration.ofSeconds(30));

      assertThat(updated.maxDelay()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("retryOn() creates policy that only retries specific exception type")
    void retryOnCreatesFilteredPolicy() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(100)).retryOn(IOException.class);

      assertThat(policy.shouldRetry(new IOException())).isTrue();
      assertThat(policy.shouldRetry(new RuntimeException())).isFalse();
    }

    @Test
    @DisplayName("retryIf() creates policy with custom predicate")
    void retryIfCreatesPredicatePolicy() {
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ofMillis(100))
              .retryIf(ex -> ex.getMessage().contains("retry"));

      assertThat(policy.shouldRetry(new RuntimeException("please retry"))).isTrue();
      assertThat(policy.shouldRetry(new RuntimeException("fail"))).isFalse();
    }
  }

  @Nested
  @DisplayName("Delay Calculations")
  class DelayCalculationsTests {

    @Test
    @DisplayName("delayForAttempt() backs off under an unbounded maxDelay")
    void delayForAttemptUnderAnUnboundedMaxDelay() {
      RetryPolicy policy =
          RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100))
              .withMaxDelay(ChronoUnit.FOREVER.getDuration());

      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ofMillis(400));
    }

    @Test
    @DisplayName("delayForAttempt() caps a delay too long for a long rather than overflowing")
    void delayForAttemptCapsAHugeDelay() {
      Duration huge = Duration.ofMillis(Long.MAX_VALUE / 2 + 1);
      RetryPolicy linear =
          RetryPolicy.linear(5, huge).withMaxDelay(ChronoUnit.FOREVER.getDuration());
      RetryPolicy jittered =
          RetryPolicy.exponentialBackoffWithJitter(5, huge)
              .withMaxDelay(ChronoUnit.FOREVER.getDuration());

      assertThat(linear.delayForAttempt(3)).isEqualTo(Duration.ofNanos(Long.MAX_VALUE - 1));
      assertThat(jittered.delayForAttempt(3))
          .isBetween(Duration.ZERO, Duration.ofNanos(Long.MAX_VALUE - 1));
    }

    @Test
    @DisplayName("delayForAttempt() keeps a sub-millisecond delay for every attempt")
    void delayForAttemptKeepsSubMillisecondDelays() {
      Duration halfMillisecond = Duration.ofNanos(500_000);
      RetryPolicy fixed = RetryPolicy.fixed(4, halfMillisecond);
      RetryPolicy exponential = RetryPolicy.exponentialBackoff(4, Duration.ofNanos(1_500_000));

      assertThat(fixed.delayForAttempt(2)).isEqualTo(halfMillisecond);
      assertThat(fixed.delayForAttempt(3)).isEqualTo(halfMillisecond);
      assertThat(exponential.delayForAttempt(2)).isEqualTo(Duration.ofNanos(3_000_000));
    }

    @Test
    @DisplayName("delayForAttempt() returns initial delay for first attempt")
    void delayForAttemptReturnsInitialDelayForFirst() {
      RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100));

      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    @DisplayName("delayForAttempt() calculates exponential delay")
    void delayForAttemptCalculatesExponentialDelay() {
      RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100));

      // First attempt: 100ms
      // Second attempt: 100 * 2 = 200ms
      // Third attempt: 100 * 4 = 400ms
      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.delayForAttempt(2)).isEqualTo(Duration.ofMillis(200));
      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ofMillis(400));
    }

    @Test
    @DisplayName("delayForAttempt() respects maxDelay")
    void delayForAttemptRespectsMaxDelay() {
      RetryPolicy policy =
          RetryPolicy.exponentialBackoff(10, Duration.ofMillis(100))
              .withMaxDelay(Duration.ofMillis(500));

      // Attempt 4 would be 100 * 8 = 800ms, but capped at 500ms
      assertThat(policy.delayForAttempt(4)).isEqualTo(Duration.ofMillis(500));
    }

    @Test
    @DisplayName("delayForAttempt() caps the first delay at maxDelay too")
    void delayForAttemptCapsTheFirstDelay() {
      RetryPolicy policy =
          RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(10))
              .withMaxDelay(Duration.ofSeconds(1));

      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ofSeconds(1));
      assertThat(policy.delayForAttempt(0)).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    @DisplayName("delayForAttempt() with jitter returns value within range")
    void delayForAttemptWithJitterReturnsValueInRange() {
      RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100));

      // With jitter, delay should be between 0 and the calculated value
      for (int i = 0; i < 100; i++) {
        Duration delay = policy.delayForAttempt(2);
        assertThat(delay.toMillis()).isBetween(0L, 200L);
      }
    }

    @Test
    @DisplayName("fixed delay doesn't increase")
    void fixedDelayDoesNotIncrease() {
      RetryPolicy policy = RetryPolicy.fixed(5, Duration.ofMillis(100));

      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.delayForAttempt(2)).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ofMillis(100));
    }

    @Test
    @DisplayName("delayForAttempt() with zero initial delay returns zero")
    void delayForAttemptWithZeroDelayReturnsZero() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ZERO);

      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ZERO);
      assertThat(policy.delayForAttempt(2)).isEqualTo(Duration.ZERO);
    }

    @Test
    @DisplayName("delayForAttempt() with zero maxDelay caps to zero")
    void delayForAttemptWithZeroMaxDelayCapsToZero() {
      RetryPolicy policy =
          RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100)).withMaxDelay(Duration.ZERO);

      // Should be capped at 0
      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ZERO);
    }

    @Test
    @DisplayName("delayForAttempt() with jitter and zero delay returns zero")
    void delayForAttemptWithJitterAndZeroDelayReturnsZero() {
      // Create policy with jitter enabled but zero maxDelay - this tests the delayMillis > 0 branch
      RetryPolicy policy =
          RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100))
              .withMaxDelay(Duration.ZERO);

      // When delayMillis is 0, jitter should not be applied and should return 0
      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ZERO);
    }

    @Test
    @DisplayName("delayForAttempt() handles attempt number 0 or negative")
    void delayForAttemptHandlesZeroOrNegativeAttempt() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(100));

      // Attempt 0 or negative should return initial delay (treated as first attempt)
      assertThat(policy.delayForAttempt(0)).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.delayForAttempt(-1)).isEqualTo(Duration.ofMillis(100));
    }
  }

  @Nested
  @DisplayName("Builder Tests")
  class BuilderTests {

    @Test
    @DisplayName("builder() creates policy with all options")
    void builderCreatesCompletePolicy() {
      RetryPolicy policy =
          RetryPolicy.builder()
              .maxAttempts(5)
              .initialDelay(Duration.ofMillis(100))
              .backoffMultiplier(3.0)
              .maxDelay(Duration.ofSeconds(30))
              .useJitter(true)
              .retryOn(IOException.class)
              .build();

      assertThat(policy.maxAttempts()).isEqualTo(5);
      assertThat(policy.initialDelay()).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.backoffMultiplier()).isEqualTo(3.0);
      assertThat(policy.maxDelay()).isEqualTo(Duration.ofSeconds(30));
      assertThat(policy.useJitter()).isTrue();
      assertThat(policy.shouldRetry(new IOException())).isTrue();
      assertThat(policy.shouldRetry(new RuntimeException())).isFalse();
    }

    @Test
    @DisplayName("builder() uses defaults when not specified")
    void builderUsesDefaults() {
      RetryPolicy policy = RetryPolicy.builder().build();

      assertThat(policy.maxAttempts()).isEqualTo(3);
      assertThat(policy.initialDelay()).isEqualTo(Duration.ofMillis(100));
      assertThat(policy.backoffMultiplier()).isEqualTo(2.0);
      assertThat(policy.useJitter()).isFalse();
    }

    @Test
    @DisplayName("builder() default predicate retries all exceptions")
    void builderDefaultPredicateRetriesAll() {
      // This test covers the default predicate (_ -> true) at line 335 in Builder
      RetryPolicy policy = RetryPolicy.builder().build();

      // Default predicate should return true for any exception
      assertThat(policy.shouldRetry(new RuntimeException())).isTrue();
      assertThat(policy.shouldRetry(new IllegalArgumentException())).isTrue();
      assertThat(policy.shouldRetry(new Exception())).isTrue();
    }

    @Test
    @DisplayName("builder validates arguments")
    void builderValidatesArguments() {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> RetryPolicy.builder().maxAttempts(0))
          .withMessageContaining("maxAttempts must be at least 1");

      assertThatIllegalArgumentException()
          .isThrownBy(() -> RetryPolicy.builder().backoffMultiplier(0.5))
          .withMessageContaining("backoffMultiplier must be at least 1.0");

      assertThatNullPointerException()
          .isThrownBy(() -> RetryPolicy.builder().initialDelay(null))
          .withMessageContaining("initialDelay must not be null");
    }

    @Test
    @DisplayName("builder retryIf() sets custom predicate")
    void builderRetryIfSetsCustomPredicate() {
      RetryPolicy policy =
          RetryPolicy.builder()
              .retryIf(ex -> ex.getMessage() != null && ex.getMessage().contains("transient"))
              .build();

      assertThat(policy.shouldRetry(new RuntimeException("transient error"))).isTrue();
      assertThat(policy.shouldRetry(new RuntimeException("permanent error"))).isFalse();
    }

    @Test
    @DisplayName("builder onRetry() sets retry listener")
    void builderOnRetrySetsListener() {
      List<RetryEvent> events = new ArrayList<>();

      RetryPolicy policy =
          RetryPolicy.builder()
              .maxAttempts(3)
              .initialDelay(Duration.ofMillis(1))
              .onRetry(events::add)
              .build();

      assertThat(policy.retryListener()).isNotNull();

      // Use it with Retry.execute to verify the listener is invoked
      AtomicInteger counter = new AtomicInteger(0);
      Retry.execute(
          policy,
          () -> {
            if (counter.incrementAndGet() < 3) {
              throw new RuntimeException("transient");
            }
            return "ok";
          });

      assertThat(events).hasSize(2);
      assertThat(events.get(0).attemptNumber()).isEqualTo(1);
      assertThat(events.get(1).attemptNumber()).isEqualTo(2);
    }

    @Test
    @DisplayName("builder linearBackoff() uses linear backoff strategy")
    void builderLinearBackoffUsesLinearStrategy() {
      RetryPolicy policy =
          RetryPolicy.builder()
              .maxAttempts(5)
              .initialDelay(Duration.ofMillis(10))
              .linearBackoff()
              .build();

      // Linear backoff: delay = initialDelay * attempt
      // Attempt 1: 10ms, Attempt 2: 20ms, Attempt 3: 30ms
      assertThat(policy.delayForAttempt(1)).isEqualTo(Duration.ofMillis(10));
      assertThat(policy.delayForAttempt(2)).isEqualTo(Duration.ofMillis(20));
      assertThat(policy.delayForAttempt(3)).isEqualTo(Duration.ofMillis(30));
    }
  }

  @Nested
  @DisplayName("Delay Hints")
  class DelayHintTests {

    private final Function<Throwable, Optional<Duration>> fiveSeconds =
        _ -> Optional.of(Duration.ofSeconds(5));

    @Test
    @DisplayName("a policy given no hint reads none, so the schedule decides")
    void noHintByDefault() {
      assertThat(RetryPolicy.fixed(3, Duration.ofMillis(100)).hintedDelay(new IOException()))
          .isEmpty();
      assertThat(RetryPolicy.builder().build().hintedDelay(new IOException())).isEmpty();
    }

    @Test
    @DisplayName("delayFrom() returns a copy that reads the failure's hint, leaving the original")
    void delayFromReturnsCopy() {
      RetryPolicy original = RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100));
      RetryPolicy hinted = original.delayFrom(RetryAfterHint::read);

      CircuitOpenException open =
          new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(7));
      assertThat(hinted.hintedDelay(open)).contains(Duration.ofSeconds(7));
      assertThat(hinted.hintedDelay(new IOException())).isEmpty();
      assertThat(original.hintedDelay(open)).isEmpty();
    }

    @Test
    @DisplayName("delayFrom() keeps every other setting")
    void delayFromKeepsTheRest() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy original =
          RetryPolicy.builder()
              .maxAttempts(4)
              .initialDelay(Duration.ofMillis(10))
              .maxDelay(Duration.ofMillis(25))
              .useJitter(false)
              .retryOn(IOException.class)
              .onRetry(events::add)
              .linearBackoff()
              .build();

      RetryPolicy hinted = original.delayFrom(fiveSeconds);

      assertThat(hinted.maxAttempts()).isEqualTo(4);
      assertThat(hinted.initialDelay()).isEqualTo(Duration.ofMillis(10));
      assertThat(hinted.backoffMultiplier()).isEqualTo(original.backoffMultiplier());
      assertThat(hinted.maxDelay()).isEqualTo(Duration.ofMillis(25));
      assertThat(hinted.useJitter()).isFalse();
      assertThat(hinted.shouldRetry(new IOException())).isTrue();
      assertThat(hinted.shouldRetry(new IllegalStateException())).isFalse();
      assertThat(hinted.retryListener()).isSameAs(original.retryListener());
      // Linear: 10, 20, then 30 capped at 25
      assertThat(hinted.delayForAttempt(2)).isEqualTo(Duration.ofMillis(20));
      assertThat(hinted.delayForAttempt(3)).isEqualTo(Duration.ofMillis(25));
    }

    @Test
    @DisplayName("delayFrom() replaces any hint given before")
    void delayFromReplaces() {
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ofMillis(100))
              .delayFrom(fiveSeconds)
              .delayFrom(_ -> Optional.empty());

      assertThat(policy.hintedDelay(new IOException())).isEmpty();
    }

    @Test
    @DisplayName("every copy method keeps the hint")
    void copyMethodsKeepTheHint() {
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ofMillis(100))
              .delayFrom(fiveSeconds)
              .withMaxAttempts(4)
              .withInitialDelay(Duration.ofMillis(10))
              .withBackoffMultiplier(2.0)
              .withMaxDelay(Duration.ofMinutes(1))
              .retryOn(IOException.class)
              .retryIf(_ -> true)
              .onRetry(_ -> {})
              .stoppingAtOpenCircuit();

      assertThat(policy.hintedDelay(new IOException())).contains(Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("the builder's delayFrom() sets the hint")
    void builderDelayFrom() {
      RetryPolicy policy = RetryPolicy.builder().delayFrom(fiveSeconds).build();

      assertThat(policy.hintedDelay(new IOException())).contains(Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("delayFrom(), hintedDelay() and a hint that returns null are refused")
    void nullsRefused() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(100));

      assertThatNullPointerException()
          .isThrownBy(() -> policy.delayFrom(null))
          .withMessage("hint must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> RetryPolicy.builder().delayFrom(null))
          .withMessage("hint must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> policy.hintedDelay(null))
          .withMessage("failure must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> policy.delayFrom(_ -> null).hintedDelay(new IOException()))
          .withMessage("delayFrom hint must not return null");
    }

    @Test
    @DisplayName("a hinted wait is capped at maxDelay and is never negative")
    void cappedHint() {
      RetryPolicy policy =
          RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100))
              .withMaxDelay(Duration.ofSeconds(30));
      Function<Duration, Optional<Duration>> hinted =
          wait -> policy.delayFrom(_ -> Optional.of(wait)).hintedDelay(new IOException());

      assertThat(hinted.apply(Duration.ofSeconds(10))).contains(Duration.ofSeconds(10));
      assertThat(hinted.apply(Duration.ofSeconds(30))).contains(Duration.ofSeconds(30));
      assertThat(hinted.apply(Duration.ofHours(1))).contains(Duration.ofSeconds(30));
      assertThat(hinted.apply(Duration.ZERO)).contains(Duration.ZERO);
      assertThat(hinted.apply(Duration.ofSeconds(-3))).contains(Duration.ZERO);
    }
  }

  @Nested
  @DisplayName("toString Tests")
  class ToStringTests {

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      RetryPolicy policy = RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100));

      String str = policy.toString();

      assertThat(str).contains("RetryPolicy");
      assertThat(str).contains("maxAttempts=3");
      assertThat(str).contains("backoffMultiplier=2.0");
    }
  }
}
