// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.nio.channels.spi.AbstractInterruptibleChannel;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The rules that keep a timeout's interrupt on its own task, now that the task runs on the caller's
 * thread: the interrupt never outlives the timeout, and nested timeouts on one thread neither lose
 * an enclosing deadline nor rely on one that cannot fire.
 */
@DisplayName("A timeout on the caller's thread")
@Timeout(value = 20, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CallerTimeoutTest {

  private static final Duration BLOCKED = Duration.ofSeconds(5);

  /**
   * Swallows interrupts until {@code count} have arrived, or {@code atMost} has passed: two that
   * land together set the interrupt status once.
   */
  private static void swallowInterrupts(int count, Duration atMost) {
    long end = System.nanoTime() + atMost.toNanos();
    int seen = 0;
    while (seen < count && System.nanoTime() - end < 0) {
      try {
        Thread.sleep(1);
      } catch (InterruptedException swallowed) {
        seen++;
      }
    }
  }

  @Test
  @DisplayName("leaves no interrupt behind, whichever of the task and the timer finishes first")
  void leavesNoInterruptBehind() throws InterruptedException {
    Duration limit = Duration.ofNanos(100_000);
    int timedOut = 0;
    for (int i = 0; i < 2_000; i++) {
      long spin = ThreadLocalRandom.current().nextLong(200_000);
      VTask<Long> nearTheDeadline =
          () -> {
            long end = System.nanoTime() + spin;
            while (System.nanoTime() - end < 0) {
              Thread.onSpinWait();
            }
            return spin;
          };
      if (catchThrowable(nearTheDeadline.timeout(limit)::execute) instanceof TimeoutException) {
        timedOut++;
      }
      assertThat(Thread.currentThread().isInterrupted()).as("after call %d", i).isFalse();
    }
    // A timer that fired late would interrupt only now
    Thread.sleep(5);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    assertThat(timedOut).as("some calls ran out of time").isPositive();
  }

  @Test
  @DisplayName("sets an enclosing timeout's interrupt again when both ran out during the task")
  void keepsAnEnclosingTimeoutsInterrupt() {
    AtomicReference<Throwable> innerFailure = new AtomicReference<>();
    AtomicBoolean interruptedAfterInner = new AtomicBoolean();
    VTask<String> inner =
        VTask.<String>of(
                () -> {
                  // Outlives both timers: its own interrupt, then the outer one's
                  swallowInterrupts(2, Duration.ofMillis(500));
                  return "inner";
                })
            .timeout(Duration.ofMillis(10));
    VTask<String> outer =
        () -> {
          innerFailure.set(catchThrowable(inner::execute));
          interruptedAfterInner.set(Thread.currentThread().isInterrupted());
          return "outer";
        };

    assertThatThrownBy(outer.timeout(Duration.ofMillis(30))::execute)
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.03S");
    assertThat(innerFailure.get())
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.01S");
    assertThat(interruptedAfterInner).as("the outer timeout's interrupt is kept").isTrue();
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }

  @Test
  @DisplayName("lets a retry of inner timeouts stop when the outer one runs out")
  void stopsARetryOfInnerTimeoutsOnTime() {
    VTask<String> attempt = VTask.<String>of(() -> ignoreBlocked()).timeout(Duration.ofMillis(20));
    VTask<String> retried = Retry.retryTask(attempt, RetryPolicy.fixed(50, Duration.ZERO));

    long start = System.nanoTime();
    assertThatThrownBy(retried.timeout(Duration.ofMillis(30))::execute)
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.03S");
    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .as("well short of 50 attempts of 20 ms")
        .isLessThan(Duration.ofMillis(500));
  }

  private static String ignoreBlocked() throws InterruptedException {
    Thread.sleep(BLOCKED);
    return "finished";
  }

  @Test
  @DisplayName("arms its own timer when an enclosing timeout has run out already")
  void armsItsOwnTimerAfterTheEnclosingOneRanOut() {
    AtomicReference<Throwable> innerFailure = new AtomicReference<>();
    VTask<String> outerTask =
        () -> {
          // The outer timeout runs out, and this task swallows its interrupt
          swallowInterrupts(1, BLOCKED);
          innerFailure.set(
              catchThrowable(
                  VTask.of(CallerTimeoutTest::ignoreBlocked).timeout(Duration.ofMillis(20))
                      ::execute));
          return "outer";
        };

    long start = System.nanoTime();
    assertThatThrownBy(outerTask.timeout(Duration.ofMillis(10))::execute)
        .isInstanceOf(TimeoutException.class);
    assertThat(innerFailure.get())
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.02S");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(BLOCKED);
  }

  @Test
  @DisplayName("arms its own timer inside a timeout that armed none")
  void armsItsOwnTimerInsideAnUnarmedTimeout() {
    AtomicReference<Throwable> innerFailure = new AtomicReference<>();
    VTask<String> outerTask =
        () -> {
          // The caller arrived interrupted, so the outer timeout armed no timer
          Thread.interrupted();
          Throwable failure =
              catchThrowable(
                  VTask.of(CallerTimeoutTest::ignoreBlocked).timeout(Duration.ofMillis(50))
                      ::execute);
          innerFailure.set(failure);
          return "outer";
        };

    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(outerTask.timeout(Duration.ofMillis(10))::execute)
          .isExactlyInstanceOf(InterruptedException.class);
    } finally {
      Thread.interrupted();
    }
    assertThat(innerFailure.get())
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.05S");
  }

  @Test
  @DisplayName("relies on an enclosing timeout that runs out first, and reports its interrupt")
  void reliesOnAnEnclosingTimeoutThatRunsOutFirst() {
    AtomicReference<Throwable> innerFailure = new AtomicReference<>();
    VTask<String> middle =
        () -> {
          // This timeout runs out after the outer one, so it arms no timer of its own
          innerFailure.set(
              catchThrowable(
                  VTask.of(CallerTimeoutTest::ignoreBlocked).timeout(Duration.ofMillis(40))
                      ::execute));
          return "middle";
        };

    assertThatThrownBy(
            middle.timeout(Duration.ofSeconds(1)).timeout(Duration.ofMillis(20))::execute)
        .isInstanceOf(TimeoutException.class)
        .hasMessage("VTask timed out after PT0.02S");
    assertThat(innerFailure.get()).isExactlyInstanceOf(InterruptedException.class);
  }

  @Test
  @DisplayName("keeps an enclosing timeout's interrupt that lands as an inner one ends")
  void keepsAnEnclosingInterruptThatLandsAsAnInnerTimeoutEnds() {
    for (int i = 0; i < 1_000; i++) {
      VTask<String> inner =
          VTask.<String>of(
                  () -> {
                    // Ends the moment the outer interrupt follows its own
                    long giveUp = System.nanoTime() + Duration.ofMillis(50).toNanos();
                    while (!Thread.interrupted() && System.nanoTime() - giveUp < 0) {
                      Thread.onSpinWait();
                    }
                    while (!Thread.currentThread().isInterrupted()
                        && System.nanoTime() - giveUp < 0) {
                      Thread.onSpinWait();
                    }
                    return "inner";
                  })
              .timeout(Duration.ofNanos(200_000));
      AtomicBoolean interruptedAfterInner = new AtomicBoolean();
      VTask<String> outer =
          () -> {
            catchThrowable(inner::execute);
            interruptedAfterInner.set(Thread.currentThread().isInterrupted());
            return "outer";
          };

      Throwable failure = catchThrowable(outer.timeout(Duration.ofNanos(400_000))::execute);

      if (failure instanceof TimeoutException) {
        assertThat(interruptedAfterInner).as("the outer interrupt, run %d", i).isTrue();
      }
      assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }
  }

  @Test
  @DisplayName("reports an enclosing timeout's interrupt that the task swallowed")
  void reportsAnEnclosingInterruptTheTaskSwallowed() {
    AtomicReference<Throwable> innerFailure = new AtomicReference<>();
    VTask<String> inner =
        VTask.<String>of(
                () -> {
                  swallowInterrupts(1, BLOCKED);
                  return "inner";
                })
            .timeout(Duration.ofSeconds(1));
    VTask<String> outer =
        () -> {
          // A nested timeout that ends in time leaves the chain as it found it
          VTask.succeed("first").timeout(Duration.ofSeconds(1)).execute();
          innerFailure.set(catchThrowable(inner::execute));
          return "outer";
        };

    assertThatThrownBy(outer.timeout(Duration.ofMillis(10))::execute)
        .isInstanceOf(TimeoutException.class);
    assertThat(innerFailure.get()).isExactlyInstanceOf(InterruptedException.class);
  }

  @Test
  @DisplayName("runs out at once for a duration of zero or less, even for a task that is done")
  void runsOutAtOnceForNoTime() {
    assertThatThrownBy(VTask.succeed(1).timeout(Duration.ZERO)::execute)
        .isInstanceOf(TimeoutException.class);
    assertThatThrownBy(VTask.succeed(1).timeout(Duration.ofMillis(-5))::execute)
        .isInstanceOf(TimeoutException.class);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }

  @Test
  @DisplayName("takes the timer of a task that ended in time out of the queue")
  void takesAnUnusedTimerOutOfTheQueue() {
    int queued = CallerTimeout.TIMER.getQueue().size();

    for (int i = 0; i < 100; i++) {
      VTask.succeed(i).timeout(Duration.ofHours(1)).run();
    }

    assertThat(CallerTimeout.TIMER.getQueue()).hasSize(queued);
  }

  @Test
  @DisplayName("reports an interrupt the task had not taken when the time ran out")
  void reportsAnInterruptPendingAtExpiry() {
    VTask<String> busy =
        () -> {
          // An interrupt from elsewhere, which this task never checks for
          Thread.currentThread().interrupt();
          long end = System.nanoTime() + Duration.ofMillis(40).toNanos();
          while (System.nanoTime() - end < 0) {
            Thread.onSpinWait();
          }
          return "finished";
        };

    try {
      assertThatThrownBy(busy.timeout(Duration.ofMillis(10))::execute)
          .isExactlyInstanceOf(InterruptedException.class);
      assertThat(Thread.currentThread().isInterrupted())
          .as("the exception carries the interrupt")
          .isFalse();
    } finally {
      Thread.interrupted();
    }
  }

  /**
   * A channel whose close, which an interrupt of a thread blocked in it runs, waits for a latch.
   */
  private static final class HeldClose extends AbstractInterruptibleChannel {
    final CountDownLatch closing = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);

    @Override
    protected void implCloseChannel() throws IOException {
      closing.countDown();
      try {
        release.await();
      } catch (InterruptedException e) {
        throw new IOException(e);
      }
    }

    /** Blocks in the channel until an interrupt starts to close it. */
    String block() throws IOException {
      begin();
      boolean closed = false;
      try {
        while (closing.getCount() > 0) {
          Thread.onSpinWait();
        }
        closed = true;
        return "closed";
      } finally {
        end(!closed);
      }
    }
  }

  @Test
  @DisplayName("lets every other timeout run out while one interrupt is slow to send")
  void aSlowInterruptHoldsUpNoOtherTimeout() throws Exception {
    HeldClose channel = new HeldClose();
    Thread blocked =
        Thread.ofVirtual()
            .start(
                () ->
                    catchThrowable(
                        VTask.of(channel::block).timeout(Duration.ofMillis(10))::execute));
    try {
      assertThat(channel.closing.await(5, TimeUnit.SECONDS)).as("the interrupt began").isTrue();

      long start = System.nanoTime();
      assertThatThrownBy(
              VTask.of(CallerTimeoutTest::ignoreBlocked).timeout(Duration.ofMillis(10))::execute)
          .isInstanceOf(TimeoutException.class);
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    } finally {
      channel.release.countDown();
      blocked.join();
    }
  }

  @Test
  @DisplayName("shares one daemon timer thread between every timeout")
  void sharesOneDaemonTimerThread() {
    for (int i = 0; i < 3; i++) {
      catchThrowable(
          VTask.of(CallerTimeoutTest::ignoreBlocked).timeout(Duration.ofMillis(1))::execute);
    }

    assertThat(Thread.getAllStackTraces().keySet())
        .filteredOn(thread -> thread.getName().equals("hkj-vtask-timeout"))
        .singleElement()
        .satisfies(
            timer -> {
              assertThat(timer.isDaemon()).isTrue();
              assertThat(timer.getPriority()).isEqualTo(Thread.NORM_PRIORITY);
              assertThat(timer.getContextClassLoader())
                  .isSameAs(CallerTimeout.class.getClassLoader());
            });
  }
}
