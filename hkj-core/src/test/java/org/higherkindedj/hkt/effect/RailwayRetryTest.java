// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryEvent.DelaySource;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Test suite for {@link RailwayRetry}, the typed-error retry lowering shared by {@link EitherPath}
 * and {@link VResultPath}.
 */
@DisplayName("RailwayRetry Test Suite")
class RailwayRetryTest {

  @Nested
  @DisplayName("executeEither() - railway-aware retry")
  class ExecuteEitherTests {

    private final RetryPolicy immediate = RetryPolicy.fixed(3, Duration.ZERO);

    @Test
    @DisplayName("returns a Right immediately without retrying")
    void rightReturnsImmediately() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate,
              e -> true,
              () -> {
                attempts.incrementAndGet();
                return Either.right(42);
              });
      assertThat(result.getRight()).isEqualTo(42);
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("a Left the predicate does not select is returned immediately - never retried")
    void unselectedLeftNeverRetried() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate,
              "transient"::equals,
              () -> {
                attempts.incrementAndGet();
                return Either.left("card declined");
              });
      assertThat(result.getLeft()).isEqualTo("card declined");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("a selected Left is retried until a Right appears")
    void selectedLeftRetriedUntilRight() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate,
              "transient"::equals,
              () -> attempts.incrementAndGet() < 3 ? Either.left("transient") : Either.right(7));
      assertThat(result.getRight()).isEqualTo(7);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("exhaustion while retrying a selected Left returns the last Left, not a throw")
    void selectedLeftExhaustionReturnsLastLeft() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate, e -> true, () -> Either.left("attempt-" + attempts.incrementAndGet()));
      assertThat(result.getLeft()).isEqualTo("attempt-3");
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("thrown exceptions still retry per the policy predicate")
    void thrownExceptionRetries() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate,
              e -> false,
              () -> {
                if (attempts.incrementAndGet() < 2) {
                  throw new IllegalStateException("flaky");
                }
                return Either.right(1);
              });
      assertThat(result.getRight()).isEqualTo(1);
      assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("a non-retryable thrown exception is rethrown immediately")
    void nonRetryableExceptionRethrown() {
      RetryPolicy noIse = immediate.retryIf(t -> !(t instanceof IllegalStateException));
      AtomicInteger attempts = new AtomicInteger();
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(
              () ->
                  RailwayRetry.executeEither(
                      noIse,
                      e -> true,
                      () -> {
                        attempts.incrementAndGet();
                        throw new IllegalStateException("fatal");
                      }));
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("exhaustion on a thrown exception still throws RetryExhaustedException")
    void exceptionExhaustionStillThrows() {
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(
              () ->
                  RailwayRetry.executeEither(
                      immediate,
                      e -> true,
                      () -> {
                        throw new RuntimeException("always down");
                      }))
          .withCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("channels interleave: selected Left, then exception, then Right")
    void channelsInterleave() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          RailwayRetry.executeEither(
              immediate,
              "transient"::equals,
              () ->
                  switch (attempts.incrementAndGet()) {
                    case 1 -> Either.left("transient");
                    case 2 -> throw new IllegalStateException("blip");
                    default -> Either.right(99);
                  });
      assertThat(result.getRight()).isEqualTo(99);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("retry listeners fire for typed retries, naming the selected error")
    void listenerSeesTypedRetries() {
      List<String> messages = new ArrayList<>();
      RetryPolicy listening =
          immediate.onRetry(event -> messages.add(event.lastException().getMessage()));
      RailwayRetry.executeEither(listening, e -> true, () -> Either.left("boom"));
      assertThat(messages)
          .hasSize(2)
          .allMatch(m -> m.contains("typed error selected for retry: boom"));
    }

    @Test
    @DisplayName("a listener that rethrows the signal never leaks it - the typed Left is restored")
    void listenerRethrowingSignalRestoresTypedLeft() {
      RetryPolicy aborting =
          immediate.onRetry(
              event -> {
                if (event.lastException() instanceof RuntimeException rethrown) {
                  throw rethrown; // the plausible abort-by-rethrow idiom
                }
              });
      Either<String, Integer> result =
          RailwayRetry.executeEither(aborting, e -> true, () -> Either.left("typed"));
      assertThat(result.getLeft()).isEqualTo("typed");
    }

    @Test
    @DisplayName("interruption mid-typed-retry returns the last Left with the flag restored")
    void interruptionMidTypedRetryReturnsLastLeft() throws InterruptedException {
      AtomicInteger attempts = new AtomicInteger();
      RetryPolicy slow = RetryPolicy.fixed(3, Duration.ofSeconds(5));
      // Capture the spawned thread's outcome and assert on the main thread - an assertion
      // inside the Runnable would die silently with the thread.
      AtomicReference<Either<String, Integer>> outcome = new AtomicReference<>();
      AtomicReference<Throwable> unexpected = new AtomicReference<>();
      AtomicBoolean flagRestored = new AtomicBoolean(false);
      Thread testThread =
          new Thread(
              () -> {
                try {
                  outcome.set(
                      RailwayRetry.executeEither(
                          slow,
                          e -> true,
                          () -> {
                            attempts.incrementAndGet();
                            return Either.left("typed");
                          }));
                  flagRestored.set(Thread.currentThread().isInterrupted());
                } catch (Throwable t) {
                  unexpected.set(t);
                }
              });
      testThread.start();
      Thread.sleep(100);
      testThread.interrupt();
      testThread.join(5000);
      assertThat(testThread.isAlive()).isFalse();
      assertThat(unexpected.get()).isNull();
      assertThat(outcome.get()).isNotNull();
      assertThat(outcome.get().getLeft()).isEqualTo("typed");
      assertThat(flagRestored).isTrue();
      assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("a null outcome from the supplier is rejected (via the retry loop)")
    void nullOutcomeRejected() {
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(() -> RailwayRetry.executeEither(immediate, e -> true, () -> null))
          .withCauseInstanceOf(NullPointerException.class)
          .satisfies(e -> assertThat(e.getCause()).hasMessage("supplier returned null"));
    }

    @Test
    @DisplayName("null arguments are rejected")
    void nullArgumentsRejected() {
      Supplier<Either<String, Integer>> step = () -> Either.right(1);
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.executeEither(null, e -> true, step))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.executeEither(immediate, null, step))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.executeEither(immediate, e -> true, null))
          .withMessage("supplier must not be null");
    }
  }

  @Nested
  @DisplayName("retryTaskEither() - lazy railway-aware retry")
  class RetryTaskEitherTests {

    private final RetryPolicy immediate = RetryPolicy.fixed(3, Duration.ZERO);

    @Test
    @DisplayName("is lazy: nothing runs until the task is run")
    void isLazy() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              VTask.of(
                  () -> {
                    attempts.incrementAndGet();
                    return Either.right(1);
                  }),
              e -> true,
              immediate);
      assertThat(attempts).hasValue(0);
      assertThat(task.run().getRight()).isEqualTo(1);
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("retries a selected Left through the task channel")
    void retriesSelectedLeft() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              VTask.of(
                  () ->
                      attempts.incrementAndGet() < 2 ? Either.left("transient") : Either.right(5)),
              "transient"::equals,
              immediate);
      assertThat(task.run().getRight()).isEqualTo(5);
      assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("exhaustion while retrying a selected Left returns the last Left")
    void selectedLeftExhaustionReturnsLastLeft() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              VTask.of(() -> Either.left("transient-" + attempts.incrementAndGet())),
              e -> true,
              immediate);
      assertThat(task.run().getLeft()).isEqualTo("transient-3");
    }

    @Test
    @DisplayName("a listener that rethrows the signal never leaks it - the typed Left is restored")
    void listenerRethrowingSignalRestoresTypedLeft() {
      RetryPolicy aborting =
          immediate.onRetry(
              event -> {
                if (event.lastException() instanceof RuntimeException rethrown) {
                  throw rethrown;
                }
              });
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(VTask.succeed(Either.left("typed")), e -> true, aborting);
      assertThat(task.run().getLeft()).isEqualTo("typed");
    }

    @Test
    @DisplayName("a task's checked exception reaches the policy's predicate as thrown")
    void checkedExceptionReachesThePredicate() {
      AtomicInteger attempts = new AtomicInteger();
      IOException disk = new IOException("disk");
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              () -> {
                attempts.incrementAndGet();
                throw disk;
              },
              e -> false,
              immediate.retryOn(IOException.class));
      assertThatThrownBy(task::execute)
          .isInstanceOf(RetryExhaustedException.class)
          .satisfies(e -> assertThat(e.getCause()).isSameAs(disk));
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName(
        "a task that throws InterruptedException runs once, and the exception passes through")
    void interruptedTaskRunsOnce() {
      AtomicInteger attempts = new AtomicInteger();
      InterruptedException cancelled = new InterruptedException("cancelled");
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              () -> {
                attempts.incrementAndGet();
                throw cancelled;
              },
              e -> true,
              immediate);
      try {
        assertThatThrownBy(task::execute).isSameAs(cancelled);
        assertThat(attempts).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("a selected Left from an attempt that sets the interrupt status is returned")
    void selectedLeftWithTheStatusSetIsReturned() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<Either<String, Integer>> task =
          RailwayRetry.retryTaskEither(
              VTask.of(
                  () -> {
                    attempts.incrementAndGet();
                    Thread.currentThread().interrupt(); // caught a cancellation
                    return Either.left("transient");
                  }),
              e -> true,
              immediate);
      try {
        assertThat(task.run().getLeft()).isEqualTo("transient");
        assertThat(attempts).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("null arguments are rejected")
    void nullArgumentsRejected() {
      VTask<Either<String, Integer>> task = VTask.succeed(Either.right(1));
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.retryTaskEither(null, e -> true, immediate))
          .withMessage("task must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.retryTaskEither(task, null, immediate))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> RailwayRetry.retryTaskEither(task, e -> true, null))
          .withMessage("policy must not be null");
    }
  }

  @Nested
  @DisplayName("executeEither() and retryTaskEither() - typed delay hints")
  @Timeout(
      value = 10,
      threadMode =
          Timeout.ThreadMode.SEPARATE_THREAD) // a hint that is ignored waits out a long schedule
  class TypedDelayHintTests {

    /** A typed error that says how long to wait, as a decoded 503 would. */
    record Unavailable(Duration retryAfter) implements RetryAfterHint {
      @Override
      public Optional<Duration> retryAfterHint() {
        return Optional.of(retryAfter);
      }
    }

    @Test
    @DisplayName("a selected Left's hint sets the wait, capped at maxDelay")
    void selectedLeftHintSetsTheWait() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ofMinutes(1))
              .withMaxDelay(Duration.ofMillis(3))
              .onRetry(events::add);
      AtomicInteger attempts = new AtomicInteger();

      Either<Object, Integer> result =
          RailwayRetry.executeEither(
              policy,
              e -> e instanceof Unavailable,
              RetryAfterHint::read,
              () ->
                  switch (attempts.incrementAndGet()) {
                    case 1 -> Either.left(new Unavailable(Duration.ofMillis(2)));
                    case 2 -> Either.left(new Unavailable(Duration.ofHours(1)));
                    default -> Either.right(9);
                  });

      assertThat(result.getRight()).isEqualTo(9);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(
              tuple(Duration.ofMillis(2), DelaySource.HINT),
              tuple(Duration.ofMillis(3), DelaySource.HINT));
    }

    @Test
    @DisplayName("an empty typed hint leaves the wait to the schedule")
    void emptyTypedHintFollowsTheSchedule() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy = RetryPolicy.fixed(2, Duration.ofMillis(1)).onRetry(events::add);

      RailwayRetry.executeEither(
          policy, e -> true, e -> Optional.empty(), () -> Either.left("transient"));

      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(1), DelaySource.BACKOFF));
    }

    @Test
    @DisplayName("a thrown exception is read by the policy's hint, never by the typed one")
    void thrownExceptionReadsThePolicyHint() {
      List<RetryEvent> events = new ArrayList<>();
      AtomicInteger typedAsked = new AtomicInteger();
      RetryPolicy policy =
          RetryPolicy.fixed(2, Duration.ofMinutes(1))
              .delayFrom(t -> Optional.of(Duration.ofMillis(4)))
              .onRetry(events::add);
      AtomicInteger attempts = new AtomicInteger();

      Either<String, Integer> result =
          RailwayRetry.executeEither(
              policy,
              e -> true,
              e -> {
                typedAsked.incrementAndGet();
                return Optional.of(Duration.ofMinutes(1));
              },
              () -> {
                if (attempts.incrementAndGet() < 2) {
                  throw new IllegalStateException("flaky");
                }
                return Either.right(1);
              });

      assertThat(result.getRight()).isEqualTo(1);
      assertThat(typedAsked).hasValue(0);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(4), DelaySource.HINT));
    }

    @Test
    @DisplayName("a policy that reads hints reads a selected Left that carries one")
    void policyHintReadsAHintingLeft() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ofMillis(1))
              .delayFrom(RetryAfterHint::read)
              .onRetry(events::add);
      AtomicInteger attempts = new AtomicInteger();

      Either<Object, Integer> result =
          RailwayRetry.executeEither(
              policy,
              e -> true,
              () ->
                  switch (attempts.incrementAndGet()) {
                    case 1 -> Either.left(new Unavailable(Duration.ofMillis(2)));
                    case 2 -> Either.left("no hint here");
                    default -> Either.right(6);
                  });

      assertThat(result.getRight()).isEqualTo(6);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(
              tuple(Duration.ofMillis(2), DelaySource.HINT),
              tuple(Duration.ofMillis(1), DelaySource.BACKOFF));
      // A listener reads the same hint from the event's internal signal
      assertThat(RetryAfterHint.read(events.getFirst().lastException()))
          .contains(Duration.ofMillis(2));
    }

    @Test
    @DisplayName("a typed hint, not the policy's, reads a selected Left")
    void typedHintAloneReadsALeft() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy =
          RetryPolicy.fixed(2, Duration.ofMillis(1))
              .delayFrom(t -> Optional.of(Duration.ofMinutes(1)))
              .onRetry(events::add);

      RailwayRetry.executeEither(
          policy,
          e -> true,
          e -> Optional.empty(),
          () -> Either.left(new Unavailable(Duration.ofMinutes(1))));

      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(1), DelaySource.BACKOFF));
    }

    @Test
    @DisplayName("the lazy form reads a selected Left's hint when run")
    void lazyFormReadsTheHint() {
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy = RetryPolicy.fixed(2, Duration.ofMinutes(1)).onRetry(events::add);
      AtomicInteger attempts = new AtomicInteger();

      VTask<Either<Unavailable, Integer>> task =
          RailwayRetry.retryTaskEither(
              VTask.of(
                  () ->
                      attempts.incrementAndGet() < 2
                          ? Either.left(new Unavailable(Duration.ofMillis(2)))
                          : Either.right(3)),
              e -> true,
              RetryAfterHint::read,
              policy);

      assertThat(events).isEmpty();
      assertThat(task.run().getRight()).isEqualTo(3);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(2), DelaySource.HINT));
    }

    @Test
    @DisplayName("a typed hint that returns null fails the retry")
    void nullTypedHintFails() {
      AtomicInteger attempts = new AtomicInteger();

      assertThatNullPointerException()
          .isThrownBy(
              () ->
                  RailwayRetry.executeEither(
                      RetryPolicy.fixed(3, Duration.ZERO),
                      e -> true,
                      e -> null,
                      () -> {
                        attempts.incrementAndGet();
                        return Either.left("transient");
                      }))
          .withMessage("delayHint must not return null");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("a null delayHint is rejected")
    void nullDelayHintRejected() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ZERO);
      assertThatNullPointerException()
          .isThrownBy(
              () -> RailwayRetry.executeEither(policy, e -> true, null, () -> Either.right(1)))
          .withMessage("delayHint must not be null");
      assertThatNullPointerException()
          .isThrownBy(
              () ->
                  RailwayRetry.retryTaskEither(
                      VTask.succeed(Either.right(1)), e -> true, null, policy))
          .withMessage("delayHint must not be null");
    }
  }
}
