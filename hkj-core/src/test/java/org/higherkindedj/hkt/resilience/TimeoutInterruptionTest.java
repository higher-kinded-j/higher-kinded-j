// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.higherkindedj.hkt.test.fixtures.TimedWait.awaitTimedWait;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.test.fixtures.TimedWait;
import org.higherkindedj.hkt.vtask.HeldTimer;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("Timeout and resilience interruption")
@Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class TimeoutInterruptionTest {

  private static final Duration GUARD_WAIT = Duration.ofMinutes(1);
  private static final RetryPolicy POLICY = RetryPolicy.fixed(3, GUARD_WAIT);

  @Test
  @DisplayName("Timeout waiting for a permit keeps no bulkhead rejection")
  void timeoutInBulkheadWait() throws Exception {
    withHeldPermit(
        bulkhead -> {
          TimeoutException failure = TimedWait.expire(bulkhead.protect(VTask.succeed("value")));

          assertThat(failure.getSuppressed()).isEmpty();
        });
  }

  @Test
  @DisplayName("A caller interrupted in back-off gets the last attempt and an interrupt status")
  void directRetry() throws Exception {
    IOException last = new IOException("connection reset");

    Observed observed = interruptWhileWaiting(Retry.retryTask(VTask.<String>fail(last), POLICY));

    assertRetryReport(observed, last);
  }

  @Test
  @DisplayName("A caller interrupted waiting for a permit gets a bulkhead rejection and status")
  void directBulkhead() throws Exception {
    withHeldPermit(
        bulkhead -> {
          Observed observed = interruptWhileWaiting(bulkhead.protect(VTask.succeed("value")));

          assertThat(observed.failure()).isExactlyInstanceOf(BulkheadFullException.class);
          assertThat(observed.interrupted()).isTrue();
        });
  }

  @Test
  @DisplayName("The builder fallback still handles a stopped retry and preserves the status")
  void builderRetryFallback() throws Exception {
    IOException last = new IOException("connection reset");
    AtomicReference<Throwable> fallbackSaw = new AtomicReference<>();
    VTask<String> resilient =
        Resilience.builder(VTask.<String>fail(last))
            .withRetry(POLICY)
            .withFallback(
                failure -> {
                  fallbackSaw.set(failure);
                  return "fallback";
                })
            .build();

    Observed observed = interruptWhileWaiting(resilient);

    assertThat(observed.value()).isEqualTo("fallback");
    assertThat(observed.failure()).isNull();
    assertThat(observed.interrupted()).isTrue();
    assertThat(fallbackSaw.get()).isExactlyInstanceOf(RetryExhaustedException.class);
  }

  @Test
  @DisplayName(
      "The builder fallback still handles an interrupted permit wait and preserves the status")
  void builderBulkheadFallback() throws Exception {
    withHeldPermit(
        bulkhead -> {
          AtomicReference<Throwable> fallbackSaw = new AtomicReference<>();
          VTask<String> resilient =
              Resilience.builder(VTask.succeed("value"))
                  .withBulkhead(bulkhead)
                  .withFallback(
                      failure -> {
                        fallbackSaw.set(failure);
                        return "fallback";
                      })
                  .build();

          Observed observed = interruptWhileWaiting(resilient);

          assertThat(observed.value()).isEqualTo("fallback");
          assertThat(observed.failure()).isNull();
          assertThat(observed.interrupted()).isTrue();
          assertThat(fallbackSaw.get()).isExactlyInstanceOf(BulkheadFullException.class);
        });
  }

  @Test
  @DisplayName("The value fallback for a stopped retry receives the last attempt's failure")
  void retryValueFallback() throws Exception {
    IOException last = new IOException("connection reset");
    AtomicReference<Throwable> fallbackSaw = new AtomicReference<>();
    VTask<String> resilient =
        Retry.retryTaskWithFallback(
            VTask.fail(last),
            POLICY,
            failure -> {
              fallbackSaw.set(failure);
              return "fallback";
            });

    Observed observed = interruptWhileWaiting(resilient);

    assertThat(observed.value()).isEqualTo("fallback");
    assertThat(observed.failure()).isNull();
    assertThat(observed.interrupted()).isTrue();
    assertThat(fallbackSaw.get()).isSameAs(last);
  }

  @Test
  @DisplayName("A stopped retry keeps its report and never starts the recovery task")
  void retryRecovery() throws Exception {
    IOException last = new IOException("connection reset");
    AtomicBoolean startedRecovery = new AtomicBoolean();
    VTask<String> resilient =
        Retry.retryTaskWithRecovery(
            VTask.fail(last),
            POLICY,
            failure -> {
              startedRecovery.set(true);
              return VTask.succeed("recovered");
            });

    Observed observed = interruptWhileWaiting(resilient);

    assertThat(startedRecovery).isFalse();
    assertRetryReport(observed, last);
  }

  @Test
  @DisplayName("A typed bulkhead path maps a stopped permit wait to Left and keeps the status")
  void typedBulkhead() throws Exception {
    withHeldPermit(
        bulkhead -> {
          VResultPath<String, String> path =
              VResultPath.<String, String>pure("value")
                  .withBulkhead(bulkhead, failure -> "no permit");

          Observed observed = interruptWhileWaiting(path.run());

          assertThat(observed.value()).isEqualTo(Either.left("no permit"));
          assertThat(observed.failure()).isNull();
          assertThat(observed.interrupted()).isTrue();
        });
  }

  @Test
  @DisplayName("A rollback failure caused by an interrupt is kept on the timeout")
  void rollbackCausedByInterrupt() throws Exception {
    AtomicReference<IllegalStateException> rollback = new AtomicReference<>();
    VTask<String> rollingBack =
        () -> {
          try {
            Thread.sleep(GUARD_WAIT);
            return "rolled back";
          } catch (InterruptedException cause) {
            IllegalStateException failed = new IllegalStateException("rollback failed", cause);
            rollback.set(failed);
            throw failed;
          }
        };

    TimeoutException failure = TimedWait.expire(rollingBack);

    assertThat(rollback.get()).isNotNull();
    assertThat(failure.getSuppressed()).containsExactly(rollback.get());
  }

  @Test
  @DisplayName("A failed rollback on the last attempt remains reachable from the timeout")
  void rollbackOnLastAttempt() throws Exception {
    IOException last = new IOException("connection reset");
    IllegalStateException rollback = new IllegalStateException("rollback failed");
    last.addSuppressed(rollback);

    TimeoutException failure = TimedWait.expire(Retry.retryTask(VTask.<String>fail(last), POLICY));

    assertThat(failure.getSuppressed()).containsExactly(last);
    assertThat(failure.getSuppressed()[0].getSuppressed()).containsExactly(rollback);
  }

  @Test
  @DisplayName("A doubly wrapped retry report leaves every real failure on the timeout")
  void timeoutKeepsFailuresFromDoublyWrappedRetry() throws Exception {
    IOException last = new IOException("connection reset");
    IllegalStateException rollback = new IllegalStateException("rollback failed");
    IllegalStateException release = new IllegalStateException("release failed");
    IllegalStateException close = new IllegalStateException("close failed");
    VTask<String> retried = Retry.retryTask(VTask.fail(last), POLICY);
    VTask<String> wrapped =
        () -> {
          try {
            return retried.execute();
          } catch (RetryExhaustedException report) {
            report.addSuppressed(rollback);
            VTaskExecutionException inner = new VTaskExecutionException(report);
            inner.addSuppressed(release);
            VTaskExecutionException outer = new VTaskExecutionException(inner);
            outer.addSuppressed(close);
            throw outer;
          }
        };

    TimeoutException failure = TimedWait.expire(wrapped);

    assertThat(failure.getSuppressed()).containsExactly(close, release, last, rollback);
  }

  @Test
  @DisplayName("An outer timeout keeps the last attempt when it stops an inner retry")
  void outerTimeoutKeepsLastFailureFromInnerRetry() throws Exception {
    CompletableFuture<Thread> backoffWorker = new CompletableFuture<>();
    IOException last = new IOException("connection reset");
    RetryPolicy policy = POLICY.onRetry(event -> backoffWorker.complete(Thread.currentThread()));
    VTask<String> inner = Retry.retryTask(VTask.<String>fail(last), policy).timeout(GUARD_WAIT);

    TimeoutException failure =
        TimedWait.expireAfterInnerWait(wrapTimeoutFailure(inner), backoffWorker);

    assertThat(failure.getSuppressed()).containsExactly(last);
  }

  @Test
  @DisplayName("An outer timeout treats a stopped permit wait as part of its cancellation")
  void outerTimeoutFiltersInnerPermitWait() throws Exception {
    withHeldPermit(
        bulkhead -> {
          CompletableFuture<Thread> permitWorker = new CompletableFuture<>();
          VTask<String> guarded = bulkhead.protect(VTask.succeed("value"));
          VTask<String> waiting =
              () -> {
                permitWorker.complete(Thread.currentThread());
                return guarded.execute();
              };
          VTask<String> inner = waiting.timeout(GUARD_WAIT);

          TimeoutException failure =
              TimedWait.expireAfterInnerWait(wrapTimeoutFailure(inner), permitWorker);

          assertThat(failure.getSuppressed()).isEmpty();
        });
  }

  @Test
  @DisplayName("A wrapper with a cyclic cause is kept as a failure")
  void timeoutKeepsCyclicWrapper() throws Exception {
    VTaskExecutionException wrapper =
        new VTaskExecutionException(new IOException("cyclic cause")) {
          @Override
          public synchronized Throwable getCause() {
            return this;
          }
        };
    VTask<String> failsWhenCancelled =
        () -> {
          try {
            Thread.sleep(GUARD_WAIT);
            return "completed";
          } catch (InterruptedException cancellation) {
            throw wrapper;
          }
        };

    TimeoutException failure = TimedWait.expire(failsWhenCancelled);

    assertThat(failure.getSuppressed()).containsExactly(wrapper);
  }

  @Test
  @DisplayName("A caller interrupt that stops a timed retry keeps the retry's report whole")
  void callerInterruptKeepsTheReportWhole() throws Exception {
    IOException last = new IOException("connection reset");

    Observed observed =
        interruptWhileWaiting(
            Retry.retryTask(VTask.<String>fail(last), POLICY).timeout(GUARD_WAIT));

    assertThat(observed.failure())
        .isExactlyInstanceOf(InterruptedException.class)
        .satisfies(
            failure ->
                assertThat(failure.getSuppressed())
                    .singleElement()
                    .isInstanceOf(RetryExhaustedException.class)
                    .satisfies(report -> assertThat(report).hasCause(last)));
    assertThat(observed.interrupted()).as("the exception carries the interrupt").isFalse();
  }

  @Test
  @DisplayName("A caller interrupt pending as the time runs out keeps the retry's report whole")
  void callerInterruptPendingAtExpiryKeepsTheReportWhole() {
    IOException last = new IOException("connection reset");
    RetryPolicy interruptedWhileAnnouncing =
        POLICY.onRetry(
            event -> {
              // An interrupt from elsewhere arrives as the listener runs, which outlasts the time
              Thread.currentThread().interrupt();
              long end = System.nanoTime() + Duration.ofMillis(40).toNanos();
              while (System.nanoTime() - end < 0) {
                Thread.onSpinWait();
              }
            });
    VTask<String> retried = Retry.retryTask(VTask.fail(last), interruptedWhileAnnouncing);

    try {
      assertThat(catchThrowable(retried.timeout(Duration.ofMillis(10))::execute))
          .isExactlyInstanceOf(InterruptedException.class)
          .satisfies(
              failure ->
                  assertThat(failure.getSuppressed())
                      .singleElement()
                      .isExactlyInstanceOf(RetryExhaustedException.class)
                      .satisfies(
                          report -> {
                            assertThat(report).hasCause(last);
                            assertThat(((RetryExhaustedException) report).getAttempts()).isOne();
                          }));
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("A report made before the timeout starts cancelling is kept as a failure")
  void keepsReportMadeBeforeCancelling() throws Exception {
    IOException last = new IOException("connection reset");
    AtomicReference<Throwable> reported = new AtomicReference<>();
    VTask<String> retried = Retry.retryTask(VTask.fail(last), POLICY);
    // The time runs out while the timer is held, so it fires only once the report is made
    HeldTimer held = HeldTimer.hold();
    VTask<String> failsWhenCancelled =
        () -> {
          Throwable previous;
          Thread.currentThread().interrupt();
          try {
            previous = catchThrowable(retried::execute);
          } finally {
            Thread.interrupted();
          }
          reported.set(previous);
          held.close();
          try {
            Thread.sleep(Duration.ofSeconds(5));
          } catch (InterruptedException cancellation) {
            throw previous;
          }
          throw new AssertionError("The timer did not interrupt the wait");
        };

    Throwable failure;
    try {
      failure = catchThrowable(failsWhenCancelled.timeout(Duration.ofMillis(1))::execute);
    } finally {
      held.close();
    }

    assertThat(reported.get()).isExactlyInstanceOf(RetryExhaustedException.class).hasCause(last);
    assertThat(failure)
        .isExactlyInstanceOf(TimeoutException.class)
        .satisfies(timeout -> assertThat(timeout.getSuppressed()).containsExactly(reported.get()));
  }

  private static void assertRetryReport(Observed observed, Throwable last) {
    assertThat(observed.failure())
        .isExactlyInstanceOf(RetryExhaustedException.class)
        .hasCause(last)
        .satisfies(
            failure -> assertThat(((RetryExhaustedException) failure).getAttempts()).isOne());
    assertThat(observed.interrupted()).isTrue();
  }

  private static <A> VTask<A> wrapTimeoutFailure(VTask<A> timed) {
    return () -> {
      try {
        // run() wraps the inner timeout's interrupt before the caller adds its own wrapper.
        return timed.run();
      } catch (VTaskExecutionException failure) {
        throw new VTaskExecutionException(failure);
      }
    };
  }

  private static Observed interruptWhileWaiting(VTask<?> task) throws Exception {
    FutureTask<Observed> result =
        new FutureTask<>(
            () -> {
              try {
                Object value = task.execute();
                return new Observed(value, null, Thread.currentThread().isInterrupted());
              } catch (Throwable failure) {
                return new Observed(null, failure, Thread.currentThread().isInterrupted());
              }
            });
    Thread worker = Thread.ofVirtual().start(result);
    try {
      awaitTimedWait(worker);
      worker.interrupt();
      return result.get(5, TimeUnit.SECONDS);
    } finally {
      if (worker.isAlive()) {
        worker.interrupt();
      }
    }
  }

  private static void withHeldPermit(Experiment experiment) throws Exception {
    Bulkhead bulkhead =
        Bulkhead.create(BulkheadConfig.builder().maxConcurrent(1).waitTimeout(GUARD_WAIT).build());
    CountDownLatch occupying = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    VTask<String> holder =
        bulkhead.protect(
            VTask.of(
                () -> {
                  occupying.countDown();
                  release.await();
                  return "released";
                }));
    FutureTask<String> finished = new FutureTask<>(holder::run);
    Thread.ofVirtual().start(finished);
    try {
      assertThat(occupying.await(5, TimeUnit.SECONDS)).isTrue();
      experiment.run(bulkhead);
    } finally {
      release.countDown();
      finished.get(5, TimeUnit.SECONDS);
    }
  }

  private record Observed(
      @Nullable Object value, @Nullable Throwable failure, boolean interrupted) {}

  @FunctionalInterface
  private interface Experiment {
    void run(Bulkhead bulkhead) throws Exception;
  }
}
