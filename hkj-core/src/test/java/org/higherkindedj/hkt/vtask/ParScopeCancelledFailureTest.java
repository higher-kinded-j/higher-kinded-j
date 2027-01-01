// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A cancelled task's cleanup failure is carried as a suppressed exception on the failure the run
 * throws (issue #1945). A run that succeeds still returns its value; a loser's cleanup failure is
 * dropped when the run has a decided result.
 */
@DisplayName("Par and Scope carry cancelled-task cleanup failures")
class ParScopeCancelledFailureTest {

  private static final Duration SHORT_TIMEOUT = Duration.ofMillis(50);

  /** A real cleanup failure, no cause. */
  static final class RollbackFailed extends RuntimeException {
    RollbackFailed(String name) {
      super("rollback failed: " + name);
    }
  }

  /** A failure that reports cancellation (InterruptedException as cause). */
  static final class CancellationReport extends RuntimeException {
    CancellationReport(String name, InterruptedException echo) {
      super("cancelled: " + name, echo);
    }
  }

  /** A failure that just echoes the interrupt. */
  static final class Declined extends RuntimeException {
    Declined() {
      super("declined");
    }
  }

  /** Counts down started, awaits go (never opens); on interrupt throws RollbackFailed. */
  private static VTask<Integer> rollingBack(
      String name, CountDownLatch started, CountDownLatch go) {
    return () -> {
      started.countDown();
      try {
        go.await();
        return 0;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new RollbackFailed(name);
      }
    };
  }

  /** Counts down started, awaits go; on interrupt throws CancellationReport. */
  private static VTask<Integer> reportingCancellation(
      String name, CountDownLatch started, CountDownLatch go) {
    return () -> {
      started.countDown();
      try {
        go.await();
        return 0;
      } catch (InterruptedException e) {
        throw new CancellationReport(name, e);
      }
    };
  }

  /** Counts down started, awaits go; on interrupt lets the InterruptedException out. */
  private static VTask<Integer> echoing(String name, CountDownLatch started, CountDownLatch go) {
    return () -> {
      started.countDown();
      try {
        go.await();
        return 0;
      } catch (InterruptedException e) {
        throw e;
      }
    };
  }

  /** Counts down started, awaits started (all tasks counted down), then throws Declined. */
  private static VTask<Integer> failingOnce(CountDownLatch started) {
    return () -> {
      started.countDown();
      try {
        started.await();
        throw new Declined();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw e;
      }
    };
  }

  /** Counts down started, awaits started (all tasks counted down), then returns 7. */
  private static VTask<Integer> succeedingOnce(CountDownLatch started) {
    return () -> {
      started.countDown();
      try {
        started.await();
        return 7;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw e;
      }
    };
  }

  private static void assertSuppressed(
      Throwable throwable, Class<? extends Throwable> clazz, String... messages) {
    Throwable[] suppressed = throwable.getSuppressed();
    assertThat(suppressed).hasSize(messages.length);
    for (Throwable s : suppressed) {
      assertThat(s).isInstanceOf(clazz);
      assertThat(s.getMessage()).isIn((Object[]) messages);
    }
  }

  /* ==================== Par ==================== */

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map2: both tasks' cleanup failures are suppressed on TimeoutException")
  void parMap2BothCleanupFailuresSuppressedOnTimeout() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = rollingBack("B", started, go);

    VTask<Par.Tuple2<Integer, Integer>> task =
        Par.map2(a, b, (x, y) -> new Par.Tuple2<>(x, y)).timeout(SHORT_TIMEOUT);

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(VTaskExecutionException.class);
    assertThat(caught.getCause()).isInstanceOf(TimeoutException.class);
    // Cleanup failures are suppressed on the TimeoutException (the cause)
    assertSuppressed(
        caught.getCause(), RollbackFailed.class, "rollback failed: A", "rollback failed: B");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map2: cleanup failure of one cancelled task is suppressed on other's failure")
  void parMap2OneCleanupFailureSuppressedOnOtherFailure() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = failingOnce(started);

    VTask<Par.Tuple2<Integer, Integer>> task = Par.map2(a, b, (x, y) -> new Par.Tuple2<>(x, y));

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map2: caller interrupt carries both tasks' cleanup failures")
  void parMap2CallerInterruptCarriesBothCleanupFailures() throws Exception {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = rollingBack("B", started, go);

    VTask<Par.Tuple2<Integer, Integer>> task = Par.map2(a, b, (x, y) -> new Par.Tuple2<>(x, y));

    final Throwable[] caught = new Throwable[1];
    Thread runner =
        new Thread(
            () -> {
              try {
                task.run();
              } catch (Throwable t) {
                caught[0] = t;
              }
            });
    runner.start();
    // Wait until both tasks have started, then interrupt the runner
    started.await();
    runner.interrupt();
    runner.join(5000);

    assertThat(caught[0]).isNotNull();
    assertThat(caught[0].getCause()).isInstanceOf(InterruptedException.class);
    assertSuppressed(
        caught[0].getCause(), RollbackFailed.class, "rollback failed: A", "rollback failed: B");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map2: reportingCancellation failure is suppressed on Declined")
  void parMap2ReportingCancellationSuppressedOnDeclined() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = reportingCancellation("A", started, go);
    VTask<Integer> b = failingOnce(started);

    VTask<Par.Tuple2<Integer, Integer>> task = Par.map2(a, b, (x, y) -> new Par.Tuple2<>(x, y));

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, CancellationReport.class, "cancelled: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map2: echoing interrupt is dropped, carries nothing")
  void parMap2EchoingInterruptDropped() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = echoing("A", started, go);
    VTask<Integer> b = failingOnce(started);

    VTask<Par.Tuple2<Integer, Integer>> task = Par.map2(a, b, (x, y) -> new Par.Tuple2<>(x, y));

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertThat(caught.getSuppressed()).isEmpty();
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.all: both tasks' cleanup failures are suppressed on Declined")
  void parAllBothCleanupFailuresSuppressed() {
    CountDownLatch started = new CountDownLatch(3);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = rollingBack("B", started, go);
    VTask<Integer> c = failingOnce(started);

    VTask<List<Integer>> task = Par.all(List.of(a, b, c));

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A", "rollback failed: B");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.race: winner returns its value, no suppressed failures")
  void parRaceWinnerReturnsValueNoSuppressed() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = succeedingOnce(started);

    VTask<Integer> task = Par.race(List.of(a, b));

    assertThat(task.run()).isEqualTo(7);
  }

  /* ==================== Scope ==================== */

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Scope.allSucceed: both tasks' cleanup failures are suppressed on TimeoutException")
  void scopeAllSucceedBothCleanupFailuresSuppressedOnTimeout() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = rollingBack("B", started, go);

    VTask<List<Integer>> task =
        Scope.<Integer>allSucceed().timeout(SHORT_TIMEOUT).fork(a).fork(b).join();

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(VTaskExecutionException.class);
    assertThat(caught.getCause()).isInstanceOf(TimeoutException.class);
    assertSuppressed(
        caught.getCause(), RollbackFailed.class, "rollback failed: A", "rollback failed: B");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Scope.allSucceed: cleanup failure is suppressed on Declined")
  void scopeAllSucceedCleanupFailureSuppressedOnDeclined() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = failingOnce(started);

    VTask<List<Integer>> task = Scope.<Integer>allSucceed().fork(a).fork(b).join();

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Scope.anySucceed: winner returns its value, no suppressed failures")
  void scopeAnySucceedWinnerReturnsValueNoSuppressed() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = succeedingOnce(started);

    VTask<Integer> task = Scope.<Integer>anySucceed().fork(a).fork(b).join();

    assertThat(task.run()).isEqualTo(7);
  }

  /* ==================== Additional Par scopes ==================== */

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.zip: cleanup failure is suppressed on Declined")
  void parZipCleanupFailureSuppressed() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b = failingOnce(started);

    VTask<Par.Tuple2<Integer, Integer>> task = Par.zip(a, b);

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.zip3: cleanup failure is suppressed on Declined")
  void parZip3CleanupFailureSuppressed() {
    CountDownLatch started = new CountDownLatch(3);
    CountDownLatch go = new CountDownLatch(1);
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b =
        () -> {
          started.countDown();
          return 1;
        };
    VTask<Integer> c = failingOnce(started);

    VTask<Par.Tuple3<Integer, Integer, Integer>> task = Par.zip3(a, b, c);

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map3: cleanup failure is suppressed on Declined")
  void parMap3CleanupFailureSuppressed() {
    CountDownLatch started = new CountDownLatch(3);
    CountDownLatch go = new CountDownLatch(1);
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b =
        () -> {
          started.countDown();
          return 1;
        };
    VTask<Integer> c = failingOnce(started);

    VTask<Integer> task =
        Par.map3(a, b, c, (x, y, z) -> new Par.Tuple3<>(x, y, z)).map(t -> t.first());

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.map4: cleanup failure is suppressed on Declined")
  void parMap4CleanupFailureSuppressed() {
    CountDownLatch started = new CountDownLatch(4);
    CountDownLatch go = new CountDownLatch(1);
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b =
        () -> {
          started.countDown();
          return 1;
        };
    VTask<Integer> c =
        () -> {
          started.countDown();
          return 2;
        };
    VTask<Integer> d = failingOnce(started);

    VTask<Integer> task = Par.map4(a, b, c, d, (w, x, y, z) -> w + x + y + z);

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.race: all tasks fail, failures are carried as suppressed")
  void parRaceAllFailCarriesFailures() {
    VTask<Integer> a = VTask.fail(new RollbackFailed("A"));
    VTask<Integer> b = VTask.fail(new Declined());

    VTask<Integer> task = Par.race(List.of(a, b));

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOfAny(Declined.class, RollbackFailed.class);
    assertThat(caught.getSuppressed()).hasSize(1);
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.traverse: cleanup failure is suppressed on Declined")
  void parTraverseCleanupFailureSuppressed() {
    CountDownLatch started = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    List<VTask<Integer>> tasks = List.of(rollingBack("A", started, go), failingOnce(started));

    VTask<List<Integer>> task = Par.traverse(tasks, Function.identity());

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Par.traverse: mapper that throws carries started task's cleanup")
  void parTraverseMapperThrows() {
    CountDownLatch slowStarted = new CountDownLatch(1);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> slow =
        () -> {
          slowStarted.countDown();
          try {
            go.await();
            return 0;
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RollbackFailed("slow");
          }
        };

    VTask<List<Integer>> task =
        Par.traverse(
            List.of(0, 1),
            item -> {
              if (item == 0) {
                return slow;
              }
              try {
                slowStarted.await(); // wait for slow to start
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
              }
              throw new RuntimeException("mapper throws");
            });

    Throwable caught = catchThrowable(() -> task.run());
    assertThat(caught).isInstanceOf(RuntimeException.class);
    assertThat(caught.getMessage()).isEqualTo("mapper throws");
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: slow");
  }

  /* ==================== Nested runs ==================== */

  @Test
  @Timeout(value = 10, unit = TimeUnit.SECONDS)
  @DisplayName("Nested Par.map2.zipWith: inner cleanup failures survive outer echo drop")
  void nestedParCleanupFailuresSurvive() {
    CountDownLatch started = new CountDownLatch(3);
    CountDownLatch go = new CountDownLatch(1); // never opens
    VTask<Integer> a = rollingBack("A", started, go);
    VTask<Integer> b =
        () -> {
          started.countDown();
          return 1;
        };
    VTask<Integer> c = failingOnce(started);

    // Inner: map2(a, b) — a will roll back when cancelled, b succeeds
    // Outer: zip(inner, c) — c throws Declined, cancelling the inner run
    VTask<Integer> inner = Par.map2(a, b, (x, y) -> x + y);
    VTask<Par.Tuple2<Integer, Integer>> outer = Par.zip(inner, c);

    Throwable caught = catchThrowable(() -> outer.run());
    assertThat(caught).isInstanceOf(Declined.class);
    assertSuppressed(caught, RollbackFailed.class, "rollback failed: A");
  }
}
