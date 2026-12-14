// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.vtask.PromiseTest.awaitParked;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("VTask.memoize() Test Suite")
// A wait that never ends fails the test rather than hanging the build
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class VTaskMemoizeTest {

  /** A run of a memoised task on a virtual thread of its own, which the test can interrupt. */
  record Run<A>(Thread thread, AtomicReference<Try<A>> outcome) {

    static <A> Run<A> start(VTask<A> task) {
      AtomicReference<Try<A>> outcome = new AtomicReference<>();
      return new Run<>(Thread.ofVirtual().start(() -> outcome.set(task.runSafe())), outcome);
    }

    Try<A> await() throws InterruptedException {
      assertThat(thread.join(Duration.ofSeconds(5))).as("the run finishes").isTrue();
      return outcome.get();
    }
  }

  /** A task that counts its runs and holds each until the test releases it. */
  static final class Gated {
    final AtomicInteger runs = new AtomicInteger();
    final CountDownLatch started = new CountDownLatch(1);
    final CountDownLatch released = new CountDownLatch(1);

    VTask<String> task(VTask<String> afterRelease) {
      return () -> {
        runs.incrementAndGet();
        started.countDown();
        assertThat(released.await(5, TimeUnit.SECONDS)).as("the test releases the run").isTrue();
        return afterRelease.execute();
      };
    }
  }

  @Nested
  @DisplayName("Caching")
  class Caching {

    @Test
    @DisplayName("making the memoised task runs nothing")
    void makingRunsNothing() {
      AtomicInteger runs = new AtomicInteger();

      VTask<Integer> memoised = VTask.delay(runs::incrementAndGet).memoize().run();

      assertThat(memoised).isNotNull();
      assertThat(runs).hasValue(0);
    }

    @Test
    @DisplayName("the task runs once, and every run of the memoised task gives its value")
    void runsOnce() {
      AtomicInteger runs = new AtomicInteger();
      VTask<Integer> memoised = VTask.delay(runs::incrementAndGet).memoize().run();

      assertThat(memoised.run()).isEqualTo(1);
      assertThat(memoised.run()).isEqualTo(1);
      assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("each run of the outer task makes a new cache")
    void eachOuterRunHasItsOwnCache() {
      AtomicInteger runs = new AtomicInteger();
      VTask<VTask<Integer>> memoize = VTask.delay(runs::incrementAndGet).memoize();

      assertThat(memoize.run().run()).isEqualTo(1);
      assertThat(memoize.run().run()).isEqualTo(2);
    }

    @Test
    @DisplayName("a program run twice computes the value once for each run, shared by its branches")
    void programRunTwice() {
      AtomicInteger runs = new AtomicInteger();
      VTask<Integer> program =
          VTask.delay(runs::incrementAndGet)
              .memoize()
              .flatMap(token -> Par.map2(token, token, Integer::sum));

      assertThat(program.run()).isEqualTo(2);
      assertThat(program.run()).isEqualTo(4);
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("runs that start while the task runs wait for it, and it runs once")
    void concurrentRunsShareOneRun() throws InterruptedException {
      Gated gated = new Gated();
      VTask<String> memoised = gated.task(VTask.succeed("value")).memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(gated.started.await(5, TimeUnit.SECONDS)).isTrue();
      List<Run<String>> waiting = new ArrayList<>();
      for (int i = 0; i < 20; i++) {
        Run<String> run = Run.start(memoised);
        awaitParked(run.thread());
        waiting.add(run);
      }

      gated.released.countDown();

      assertThatTry(first.await()).hasValue("value");
      for (Run<String> run : waiting) {
        assertThatTry(run.await()).hasValue("value");
      }
      assertThat(gated.runs).hasValue(1);
    }
  }

  @Nested
  @DisplayName("Failure")
  class Failure {

    @Test
    @DisplayName("a failure is not cached, so the next run tries again")
    void failureIsNotCached() {
      AtomicInteger runs = new AtomicInteger();
      VTask<String> flaky =
          () -> {
            if (runs.incrementAndGet() == 1) {
              throw new IOException("connection reset");
            }
            return "value";
          };
      VTask<String> memoised = flaky.memoize().run();

      assertThatThrownBy(memoised::run).hasRootCauseInstanceOf(IOException.class);
      assertThat(memoised.run()).isEqualTo("value");
      assertThat(memoised.run()).isEqualTo("value");
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("the runs waiting on a failed run fail with the same exception")
    void waitersShareTheFailure() throws InterruptedException {
      IllegalStateException failure = new IllegalStateException("failed");
      Gated gated = new Gated();
      VTask<String> memoised = gated.task(VTask.fail(failure)).memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(gated.started.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      gated.released.countDown();

      assertThatTry(first.await()).hasExceptionSatisfying(e -> assertThat(e).isSameAs(failure));
      assertThatTry(waiting.await()).hasExceptionSatisfying(e -> assertThat(e).isSameAs(failure));
      assertThat(gated.runs).hasValue(1);
    }

    @Test
    @DisplayName("a task that returns null fails the run with a NullPointerException, not cached")
    @SuppressWarnings("DataFlowIssue") // the task deliberately returns null
    void nullResultIsAFailure() {
      AtomicInteger runs = new AtomicInteger();
      VTask<String> sometimesNull = () -> runs.incrementAndGet() == 1 ? null : "value";
      VTask<String> memoised = sometimesNull.memoize().run();

      assertThatNullPointerException()
          .isThrownBy(memoised::run)
          .withMessage("the task returned null, and a VTask always gives a value");
      assertThat(memoised.run()).isEqualTo("value");
    }

    @Test
    @DisplayName("memoising a task of Try keeps a failure, as the javadoc says")
    void memoisingATryKeepsTheFailure() {
      AtomicInteger runs = new AtomicInteger();
      VTask<String> failing =
          () -> {
            runs.incrementAndGet();
            throw new IOException("unavailable");
          };
      VTask<Try<String>> memoised = keepingFailure(failing).memoize().run();

      assertThatTry(memoised.run()).isFailure().hasExceptionOfType(IOException.class);
      assertThatTry(memoised.run()).isFailure().hasExceptionOfType(IOException.class);
      assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("a failure whose causes loop back on themselves is shared, not taken for a cancel")
    void cyclicCausesAreAFailure() throws InterruptedException {
      IllegalStateException outer = new IllegalStateException("outer");
      IllegalArgumentException inner = new IllegalArgumentException("inner", outer);
      outer.initCause(inner);
      Gated gated = new Gated();
      VTask<String> memoised = gated.task(VTask.fail(outer)).memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(gated.started.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      gated.released.countDown();

      assertThatTry(first.await()).hasExceptionSatisfying(e -> assertThat(e).isSameAs(outer));
      assertThatTry(waiting.await()).hasExceptionSatisfying(e -> assertThat(e).isSameAs(outer));
      assertThat(gated.runs).hasValue(1);
    }
  }

  /**
   * The javadoc's way to keep a failure: hold it as a value, and let a cancellation through.
   * recoverWith lets an interrupt itself through, so this tests for one the task wrapped.
   */
  static <A> VTask<Try<A>> keepingFailure(VTask<A> task) {
    return task.map(Try::success)
        .recoverWith(
            e ->
                e.getCause() instanceof InterruptedException
                        || Thread.currentThread().isInterrupted()
                    ? VTask.fail(e)
                    : VTask.succeed(Try.failure(e)));
  }

  @Nested
  @DisplayName("Cancellation")
  class Cancellation {

    @Test
    @DisplayName("an interrupted waiting run stops and fails, and the run it waited on carries on")
    void interruptedWaiterStops() throws InterruptedException {
      Gated gated = new Gated();
      VTask<String> memoised = gated.task(VTask.succeed("value")).memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(gated.started.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      waiting.thread().interrupt();

      assertThatTry(waiting.await()).isFailure().hasExceptionOfType(InterruptedException.class);
      gated.released.countDown();
      assertThatTry(first.await()).hasValue("value");
      assertThat(memoised.run()).isEqualTo("value");
      assertThat(gated.runs).hasValue(1);
    }

    @Test
    @DisplayName("when the computing run is interrupted, a waiting run takes the work over")
    void interruptedComputingRunHandsOver() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      VTask<String> task =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              Thread.sleep(10_000); // interrupted by the test
            }
            return "value";
          };
      VTask<String> memoised = task.memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      first.thread().interrupt();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(InterruptedException.class);
      assertThatTry(waiting.await()).hasValue("value");
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("a computing run that fails with its thread interrupted counts as cancelled too")
    void failureWhileInterruptedHandsOver() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      CountDownLatch proceed = new CountDownLatch(1);
      VTask<String> task =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              assertThat(proceed.await(5, TimeUnit.SECONDS)).isTrue();
              // As a blocking read does when interrupted: the status set, and a failure of its own
              Thread.currentThread().interrupt();
              throw new IOException("closed by interrupt");
            }
            return "value";
          };
      VTask<String> memoised = task.memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      proceed.countDown();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(IOException.class);
      assertThatTry(waiting.await()).hasValue("value");
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName(
        "a computing run whose interrupt the task wrapped in its own exception is handed over")
    void wrappedInterruptHandsOver() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      VTask<String> sleepy =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              try {
                Thread.sleep(10_000); // interrupted by the test
              } catch (InterruptedException e) {
                throw new IllegalStateException("the token service failed", e);
              }
            }
            return "value";
          };
      VTask<String> memoised = sleepy.memoize().run();
      Run<String> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      first.thread().interrupt();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(IllegalStateException.class);
      assertThatTry(waiting.await()).hasValue("value");
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName(
        "a cancelled computing run is still handed over when the task keeps failures as Try")
    void keepingFailureStillHandsOver() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      VTask<String> sleepy =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              Thread.sleep(10_000); // interrupted by the test
            }
            return "value";
          };
      VTask<Try<String>> memoised = keepingFailure(sleepy).memoize().run();
      Run<Try<String>> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<Try<String>> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      first.thread().interrupt();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(InterruptedException.class);
      assertThatTry(waiting.await()).hasValue(Try.success("value"));
      assertThatTry(memoised.runSafe()).hasValue(Try.success("value"));
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName(
        "under the Try recipe, a run that fails while interrupted is handed over, not kept")
    void keepingFailureHandsOverAFailureWhileInterrupted() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      CountDownLatch proceed = new CountDownLatch(1);
      VTask<String> read =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              assertThat(proceed.await(5, TimeUnit.SECONDS)).isTrue();
              // As an interruptible channel does: the status set, and a failure of its own
              Thread.currentThread().interrupt();
              throw new IOException("closed by interrupt");
            }
            return "value";
          };
      VTask<Try<String>> memoised = keepingFailure(read).memoize().run();
      Run<Try<String>> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<Try<String>> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      proceed.countDown();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(IOException.class);
      assertThatTry(waiting.await()).hasValue(Try.success("value"));
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("under the Try recipe, a run whose interrupt the task wrapped is handed over")
    void keepingFailureHandsOverAWrappedInterrupt() throws InterruptedException {
      AtomicInteger runs = new AtomicInteger();
      CountDownLatch firstStarted = new CountDownLatch(1);
      VTask<String> sleepy =
          () -> {
            if (runs.incrementAndGet() == 1) {
              firstStarted.countDown();
              try {
                Thread.sleep(10_000); // interrupted by the test, which clears the status
              } catch (InterruptedException e) {
                throw new IllegalStateException("the lookup failed", e);
              }
            }
            return "value";
          };
      VTask<Try<String>> memoised = keepingFailure(sleepy).memoize().run();
      Run<Try<String>> first = Run.start(memoised);
      assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Run<Try<String>> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      first.thread().interrupt();

      assertThatTry(first.await()).isFailure().hasExceptionOfType(IllegalStateException.class);
      assertThatTry(waiting.await()).hasValue(Try.success("value"));
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("an interrupt wrapped many times over still counts as a cancellation")
    void deeplyWrappedInterruptHandsOver() throws InterruptedException {
      Throwable wrapped = new InterruptedException("cancelled");
      for (int depth = 0; depth < 100; depth++) {
        wrapped = new IllegalStateException("wrapper " + depth, wrapped);
      }
      Throwable failure = wrapped;
      AtomicInteger attempts = new AtomicInteger();
      Gated gated = new Gated();
      VTask<String> memoised =
          gated
              .task(
                  () -> {
                    if (attempts.incrementAndGet() == 1) {
                      throw failure;
                    }
                    return "value";
                  })
              .memoize()
              .run();
      Run<String> first = Run.start(memoised);
      assertThat(gated.started.await(5, TimeUnit.SECONDS)).isTrue();
      Run<String> waiting = Run.start(memoised);
      awaitParked(waiting.thread());

      gated.released.countDown();

      assertThatTry(first.await()).hasExceptionSatisfying(e -> assertThat(e).isSameAs(failure));
      assertThatTry(waiting.await()).hasValue("value");
      assertThat(gated.runs).hasValue(2);
    }

    @Test
    @DisplayName("a task that runs its own memoised form waits for itself until interrupted")
    void runningItselfWaitsUntilInterrupted() throws InterruptedException {
      AtomicReference<VTask<String>> self = new AtomicReference<>();
      VTask<String> recursive = () -> self.get().execute();
      VTask<String> memoised = recursive.memoize().run();
      self.set(memoised);
      Run<String> run = Run.start(memoised);

      awaitParked(run.thread());
      run.thread().interrupt();

      assertThatTry(run.await()).isFailure().hasExceptionOfType(InterruptedException.class);
    }
  }
}
