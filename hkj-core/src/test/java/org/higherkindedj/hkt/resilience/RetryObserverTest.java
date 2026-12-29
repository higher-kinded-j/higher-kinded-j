// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Retry.observe")
class RetryObserverTest {

  private static final RetryPolicy THREE_TIMES = RetryPolicy.fixed(3, Duration.ZERO);

  /** What one observer was told by this test's thread: the registry is one for the whole JVM. */
  private static final class Recorder implements RetryObserver {
    private final Thread testThread = Thread.currentThread();
    private final List<RetryEvent> retries = new ArrayList<>();
    private final List<Throwable> exhausted = new ArrayList<>();
    private final List<Integer> attemptsMade = new ArrayList<>();

    @Override
    public void onRetry(RetryEvent event) {
      if (Thread.currentThread() == testThread) {
        retries.add(event);
      }
    }

    @Override
    public void onExhausted(int attempts, Throwable lastException) {
      if (Thread.currentThread() == testThread) {
        exhausted.add(lastException);
        attemptsMade.add(attempts);
      }
    }
  }

  private final IllegalStateException failure = new IllegalStateException("down");
  private final Supplier<String> failing =
      () -> {
        throw failure;
      };

  private Recorder recorder;
  private Retry.Observation observation;

  @BeforeEach
  void observe() {
    recorder = new Recorder();
    observation = Retry.observe(recorder);
  }

  @AfterEach
  void stop() {
    observation.close();
  }

  @Test
  @DisplayName("tells of each retry, then that the attempts ran out")
  void tellsOfRetriesAndExhaustion() {
    assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
        .isInstanceOf(RetryExhaustedException.class);

    assertThat(recorder.retries).extracting(RetryEvent::attemptNumber).containsExactly(1, 2);
    assertThat(recorder.retries).extracting(RetryEvent::lastException).containsOnly(failure);
    assertThat(recorder.exhausted).containsExactly(failure);
    assertThat(recorder.attemptsMade).containsExactly(3);
  }

  @Test
  @DisplayName("tells nothing of a success or of a failure the policy does not retry")
  void silentWithoutARetry() {
    Retry.execute(THREE_TIMES, () -> "ok");
    assertThatThrownBy(() -> Retry.execute(RetryPolicy.noRetry(), failing)).isSameAs(failure);

    assertThat(recorder.retries).isEmpty();
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("tells of exhaustion that a fallback then hides from the caller")
  void tellsOfExhaustionBehindAFallback() {
    VTask<String> task =
        Retry.retryTaskWithFallback(VTask.fail(failure), THREE_TIMES, _ -> "default");

    assertThat(task.run()).isEqualTo("default");
    assertThat(recorder.exhausted).containsExactly(failure);
  }

  @Test
  @DisplayName("tells of a selected Left through a RetrySignal that gives the typed error")
  void typedErrorIsReadThroughTheSignal() {
    EitherPath<String, Integer> result =
        EitherPath.withRetry(() -> Path.<String, Integer>left("busy"), _ -> true, THREE_TIMES);

    assertThat(result.run().getLeft()).isEqualTo("busy");
    assertThat(recorder.retries).hasSize(2);
    assertThat(recorder.exhausted)
        .singleElement()
        .isInstanceOfSatisfying(
            RetrySignal.class, signal -> assertThat(signal.selected()).isEqualTo("busy"));
  }

  @Test
  @DisplayName("tells nothing of an open circuit's rejection with attempts left")
  void openCircuitWithAttemptsLeftIsNotExhaustion() {
    CircuitOpenException open =
        new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(30));

    assertThatThrownBy(
            () ->
                Retry.execute(
                    THREE_TIMES,
                    () -> {
                      throw open;
                    }))
        .isSameAs(open);
    assertThat(recorder.retries).isEmpty();
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("tells of an open circuit's rejection on the last attempt, which is rethrown as is")
  void openCircuitOnTheLastAttemptIsExhaustion() {
    CircuitOpenException open =
        new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(30));

    assertThatThrownBy(
            () ->
                Retry.execute(
                    RetryPolicy.fixed(1, Duration.ZERO),
                    () -> {
                      throw open;
                    }))
        .isSameAs(open);
    assertThat(recorder.exhausted).containsExactly(open);
  }

  @Test
  @DisplayName("tells nothing of a bare InterruptedException on the last attempt")
  void bareInterruptOnTheLastAttemptIsNotExhaustion() {
    InterruptedException interrupt = new InterruptedException("stop");
    VTask<String> task =
        Retry.retryTask(
            () -> {
              throw interrupt;
            },
            RetryPolicy.fixed(1, Duration.ZERO));

    assertThatThrownBy(task::execute).isSameAs(interrupt);
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("tells nothing of an interrupt VTask.run() wrapped on the last attempt")
  void interruptWrappedByRunIsNotExhaustion() {
    VTaskExecutionException interrupt = new VTaskExecutionException(new InterruptedException());

    assertThatThrownBy(
            () ->
                Retry.execute(
                    RetryPolicy.fixed(1, Duration.ZERO),
                    () -> {
                      throw interrupt;
                    }))
        .isSameAs(interrupt);
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("tells of a wrapped interrupt on the last attempt, whose status an Error leaves set")
  void wrappedInterruptOnTheLastAttempt() {
    IllegalStateException wrapping =
        new IllegalStateException("stopped", new InterruptedException());
    RetryObserver broken =
        onTestThread(
            () -> {
              throw new NoClassDefFoundError("missing");
            });

    try (Retry.Observation _ = Retry.observe(broken)) {
      assertThatThrownBy(
              () ->
                  Retry.execute(
                      RetryPolicy.fixed(1, Duration.ZERO),
                      () -> {
                        throw wrapping;
                      }))
          .isInstanceOf(NoClassDefFoundError.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
    assertThat(recorder.exhausted).containsExactly(wrapping);
  }

  @Test
  @DisplayName("tells nothing of an interrupt with attempts left")
  void interruptIsNotExhaustion() {
    try {
      assertThatThrownBy(
              () ->
                  Retry.execute(
                      THREE_TIMES,
                      () -> {
                        Thread.currentThread().interrupt();
                        throw failure;
                      }))
          .isInstanceOf(RetryExhaustedException.class);
    } finally {
      Thread.interrupted();
    }
    assertThat(recorder.retries).isEmpty();
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("gives the observer the event the policy's listener gets, after the listener")
  void observerFollowsTheListener() {
    List<RetryEvent> heard = new ArrayList<>();
    RetryPolicy listening =
        THREE_TIMES.onRetry(
            event -> {
              assertThat(recorder.retries).hasSameSizeAs(heard);
              heard.add(event);
            });

    assertThatThrownBy(() -> Retry.execute(listening, failing))
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(heard).hasSize(2);
    assertThat(recorder.retries).containsExactlyElementsOf(heard);
  }

  @Test
  @DisplayName("tells nothing to an observer the policy's listener closed")
  void observerTheListenerClosed() {
    RetryPolicy closing = THREE_TIMES.onRetry(_ -> observation.close());

    assertThatThrownBy(() -> Retry.execute(closing, failing))
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(recorder.retries).isEmpty();
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("tells nothing of a retry the policy's listener stopped by throwing")
  void listenerThatStopsTheRetry() {
    RetryPolicy stopping =
        THREE_TIMES.onRetry(
            _ -> {
              throw failure;
            });

    assertThatThrownBy(() -> Retry.execute(stopping, failing)).isSameAs(failure);
    assertThat(recorder.retries).isEmpty();
    assertThat(recorder.exhausted).isEmpty();
  }

  @Test
  @DisplayName("drops what an observer throws, and still tells the next")
  void throwingObserverChangesNothing() {
    RetryObserver throwing =
        onTestThread(
            () -> {
              throw new IllegalArgumentException("broken observer");
            });
    observation.close();

    try (Retry.Observation _ = Retry.observe(throwing);
        Retry.Observation _ = Retry.observe(recorder)) {
      assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
          .isInstanceOf(RetryExhaustedException.class)
          .hasCause(failure);
    }
    assertThat(recorder.retries).hasSize(2);
    assertThat(recorder.exhausted).containsExactly(failure);
  }

  /** Runs {@code action} each time it is told, on this test's thread only. */
  private static RetryObserver onTestThread(Runnable action) {
    Thread testThread = Thread.currentThread();
    return new RetryObserver() {
      @Override
      public void onRetry(RetryEvent event) {
        run();
      }

      @Override
      public void onExhausted(int attempts, Throwable lastException) {
        run();
      }

      private void run() {
        if (Thread.currentThread() == testThread) {
          action.run();
        }
      }
    };
  }

  // Reports an interrupt whose status is clear
  private static RetryObserver reportingAnInterrupt() {
    return onTestThread(
        () -> {
          throw new IllegalStateException(new InterruptedException("stop"));
        });
  }

  private void assertStoppedAfterOneAttempt(RetryPolicy policy) {
    assertThatThrownBy(() -> Retry.execute(policy, failing))
        .isInstanceOfSatisfying(
            RetryExhaustedException.class, e -> assertThat(e.getAttempts()).isEqualTo(1))
        .hasCause(failure);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  @Test
  @DisplayName("stops the retry at an interrupt an observer's exception reports")
  void observerInterruptedBeforeTheNextAttempt() {
    try (Retry.Observation _ = Retry.observe(reportingAnInterrupt())) {
      assertStoppedAfterOneAttempt(THREE_TIMES);
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("stops the retry at an interrupt one observer reports and the next one clears")
  void laterObserverClearsTheInterrupt() {
    try (Retry.Observation _ = Retry.observe(reportingAnInterrupt());
        Retry.Observation _ = Retry.observe(onTestThread(Thread::interrupted))) {
      assertStoppedAfterOneAttempt(THREE_TIMES);
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("stops the retry at an interrupt one observer sets itself and the next one clears")
  void laterObserverClearsTheStatusAnObserverSet() {
    RetryObserver interrupting = onTestThread(() -> Thread.currentThread().interrupt());

    try (Retry.Observation _ = Retry.observe(interrupting);
        Retry.Observation _ = Retry.observe(onTestThread(Thread::interrupted))) {
      assertStoppedAfterOneAttempt(THREE_TIMES);
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("stops the retry at an interrupt the policy's listener sets and an observer clears")
  void observerClearsTheStatusTheListenerSet() {
    try (Retry.Observation _ = Retry.observe(onTestThread(Thread::interrupted))) {
      assertStoppedAfterOneAttempt(THREE_TIMES.onRetry(_ -> Thread.currentThread().interrupt()));
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("runs an observer with the status clear, and starts no recovery after the interrupt")
  void observerRunsWithTheStatusClear() {
    VTask<String> cancelled =
        VTask.fail(new IllegalStateException("stopped", new InterruptedException()));
    VTask<String> task =
        Retry.retryTaskWithRecovery(
            cancelled, RetryPolicy.fixed(1, Duration.ZERO), _ -> VTask.succeed("recovered"));
    List<Boolean> statusesFound = new ArrayList<>();
    RetryObserver clearing = onTestThread(() -> statusesFound.add(Thread.interrupted()));

    try (Retry.Observation _ = Retry.observe(clearing)) {
      assertThatThrownBy(task::execute).isInstanceOf(RetryExhaustedException.class);
      assertThat(statusesFound).containsExactly(false);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("starts no recovery after an interrupt an observer's exception reports")
  void observerInterruptedAtExhaustion() {
    VTask<String> task =
        Retry.retryTaskWithRecovery(
            VTask.fail(failure),
            RetryPolicy.fixed(1, Duration.ZERO),
            _ -> VTask.succeed("recovered"));

    try (Retry.Observation _ = Retry.observe(reportingAnInterrupt())) {
      assertThatThrownBy(task::execute).isInstanceOf(RetryExhaustedException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("tells an observer that overrides nothing without effect")
  void defaultsDoNothing() {
    try (Retry.Observation _ = Retry.observe(new RetryObserver() {})) {
      assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
          .isInstanceOf(RetryExhaustedException.class);
    }
    assertThat(recorder.retries).hasSize(2);
  }

  @Test
  @DisplayName("closing one observation leaves another of the same observer, and closing twice too")
  void closesItsOwnObservationOnly() {
    Retry.Observation second = Retry.observe(recorder);
    assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(recorder.retries).as("told twice of each of 2 retries").hasSize(4);
    recorder.retries.clear();
    second.close();
    second.close();

    assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(recorder.retries).hasSize(2);

    observation.close();
    assertThatThrownBy(() -> Retry.execute(THREE_TIMES, failing))
        .isInstanceOf(RetryExhaustedException.class);
    assertThat(recorder.retries).hasSize(2);
  }

  @Test
  @DisplayName("refuses a null observer")
  void refusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> Retry.observe(null))
        .withMessage("observer must not be null");
  }
}
