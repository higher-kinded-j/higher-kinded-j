// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.higherkindedj.hkt.assertions.VTaskAssert.assertThatVTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("Par Parallel Combinators Test Suite")
class ParTest {

  private static final int TEST_VALUE_A = 1;
  private static final int TEST_VALUE_B = 2;
  private static final int TEST_VALUE_C = 3;

  @Nested
  @DisplayName("zip() Tests")
  class ZipTests {

    @Test
    @DisplayName("zip() combines two successful tasks")
    @SuppressWarnings("DataFlowIssue") // non-null in this fixture
    void zipCombinesTwoSuccessfulTasks() {
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);

      VTask<Par.Tuple2<Integer, Integer>> combined = Par.zip(taskA, taskB);

      Par.Tuple2<Integer, Integer> result = combined.run();
      assertThat(result.first()).isEqualTo(TEST_VALUE_A);
      assertThat(result.second()).isEqualTo(TEST_VALUE_B);
    }

    @Test
    @DisplayName("zip() executes tasks in parallel")
    void zipExecutesTasksInParallel() {
      AtomicLong threadA = new AtomicLong();
      AtomicLong threadB = new AtomicLong();

      VTask<Integer> taskA =
          VTask.of(
              () -> {
                threadA.set(Thread.currentThread().threadId());
                Thread.sleep(50);
                return TEST_VALUE_A;
              });

      VTask<Integer> taskB =
          VTask.of(
              () -> {
                threadB.set(Thread.currentThread().threadId());
                Thread.sleep(50);
                return TEST_VALUE_B;
              });

      long startTime = System.currentTimeMillis();
      Par.zip(taskA, taskB).run();
      long duration = System.currentTimeMillis() - startTime;

      // Should run in parallel, so total time ~50ms, not ~100ms
      assertThat(duration).isLessThan(90);
      // Should be on different threads
      assertThat(threadA.get()).isNotEqualTo(threadB.get());
    }

    @Test
    @DisplayName("zip() propagates error from first task")
    void zipPropagatesErrorFromFirstTask() {
      RuntimeException exception = new RuntimeException("Task A failed");
      VTask<Integer> taskA = VTask.fail(exception);
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);

      VTask<Par.Tuple2<Integer, Integer>> combined = Par.zip(taskA, taskB);

      assertThatVTask(combined).fails().withMessage("Task A failed");
    }

    @Test
    @DisplayName("zip() propagates error from second task")
    void zipPropagatesErrorFromSecondTask() {
      RuntimeException exception = new RuntimeException("Task B failed");
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskB = VTask.fail(exception);

      VTask<Par.Tuple2<Integer, Integer>> combined = Par.zip(taskA, taskB);

      assertThatVTask(combined).fails().withMessage("Task B failed");
    }

    @Test
    @DisplayName("zip() fails with a task's Throwable that is neither an Exception nor an Error")
    void zipKeepsPlainThrowable() {
      Throwable odd = new Throwable("neither an Exception nor an Error");

      VTask<Par.Tuple2<Integer, Integer>> combined =
          Par.zip(VTask.fail(odd), VTask.succeed(TEST_VALUE_B));

      assertThat(combined.runSafe())
          .isInstanceOfSatisfying(
              Try.Failure.class, failure -> assertThat(failure.cause()).isSameAs(odd));
    }

    @Test
    @DisplayName("zip() with null first task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void zipWithNullFirstTaskThrows() {
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);

      assertThatThrownBy(() -> Par.zip(null, taskB)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("zip() with null second task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void zipWithNullSecondTaskThrows() {
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);

      assertThatThrownBy(() -> Par.zip(taskA, null)).isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("zip3() Tests")
  class Zip3Tests {

    @Test
    @DisplayName("zip3() combines three successful tasks")
    @SuppressWarnings("DataFlowIssue") // non-null in this fixture
    void zip3CombinesThreeSuccessfulTasks() {
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);
      VTask<Integer> taskC = VTask.succeed(TEST_VALUE_C);

      VTask<Par.Tuple3<Integer, Integer, Integer>> combined = Par.zip3(taskA, taskB, taskC);

      Par.Tuple3<Integer, Integer, Integer> result = combined.run();
      assertThat(result.first()).isEqualTo(TEST_VALUE_A);
      assertThat(result.second()).isEqualTo(TEST_VALUE_B);
      assertThat(result.third()).isEqualTo(TEST_VALUE_C);
    }

    @Test
    @DisplayName("zip3() propagates error from any task")
    void zip3PropagatesErrorFromAnyTask() {
      RuntimeException exception = new RuntimeException("Task B failed");
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskB = VTask.fail(exception);
      VTask<Integer> taskC = VTask.succeed(TEST_VALUE_C);

      VTask<Par.Tuple3<Integer, Integer, Integer>> combined = Par.zip3(taskA, taskB, taskC);

      assertThatVTask(combined).fails().withMessage("Task B failed");
    }

    @Test
    @DisplayName("zip3() with null first task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void zip3WithNullFirstTaskThrows() {
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);
      VTask<Integer> taskC = VTask.succeed(TEST_VALUE_C);

      assertThatThrownBy(() -> Par.zip3(null, taskB, taskC))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("zip3() with null second task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void zip3WithNullSecondTaskThrows() {
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskC = VTask.succeed(TEST_VALUE_C);

      assertThatThrownBy(() -> Par.zip3(taskA, null, taskC))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("zip3() with null third task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void zip3WithNullThirdTaskThrows() {
      VTask<Integer> taskA = VTask.succeed(TEST_VALUE_A);
      VTask<Integer> taskB = VTask.succeed(TEST_VALUE_B);

      assertThatThrownBy(() -> Par.zip3(taskA, taskB, null))
          .isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("map2() Tests")
  class Map2Tests {

    @Test
    @DisplayName("map2() applies function to parallel results")
    void map2AppliesFunctionToParallelResults() {
      VTask<Integer> taskA = VTask.succeed(10);
      VTask<Integer> taskB = VTask.succeed(20);

      VTask<Integer> combined = Par.map2(taskA, taskB, Integer::sum);

      assertThat(combined.run()).isEqualTo(30);
    }

    @Test
    @DisplayName("map2() executes tasks in parallel")
    void map2ExecutesTasksInParallel() {
      VTask<Integer> taskA =
          VTask.of(
              () -> {
                Thread.sleep(50);
                return 10;
              });

      VTask<Integer> taskB =
          VTask.of(
              () -> {
                Thread.sleep(50);
                return 20;
              });

      long startTime = System.currentTimeMillis();
      Integer result = Par.map2(taskA, taskB, Integer::sum).run();
      long duration = System.currentTimeMillis() - startTime;

      assertThat(result).isEqualTo(30);
      // Should run in parallel
      assertThat(duration).isLessThan(90);
    }

    @Test
    @DisplayName("map2() propagates error from tasks")
    void map2PropagatesErrorFromTasks() {
      RuntimeException exception = new RuntimeException("Task failed");
      VTask<Integer> taskA = VTask.fail(exception);
      VTask<Integer> taskB = VTask.succeed(20);

      VTask<Integer> combined = Par.map2(taskA, taskB, Integer::sum);

      assertThatVTask(combined).fails().withMessage("Task failed");
    }

    @Test
    @DisplayName("map2() fails when its combiner returns null")
    void map2FailsOnANullResult() {
      VTask<Integer> combined = Par.map2(VTask.succeed(10), VTask.succeed(20), (a, b) -> null);

      assertThatVTask(combined)
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage("combiner must not return null");
    }

    @Test
    @DisplayName("map2() with null first task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map2WithNullFirstTaskThrows() {
      VTask<Integer> taskB = VTask.succeed(20);

      assertThatThrownBy(() -> Par.map2(null, taskB, Integer::sum))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("map2() with null second task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map2WithNullSecondTaskThrows() {
      VTask<Integer> taskA = VTask.succeed(10);

      assertThatThrownBy(() -> Par.map2(taskA, null, Integer::sum))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("map2() with null combiner throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map2WithNullCombinerThrows() {
      VTask<Integer> taskA = VTask.succeed(10);
      VTask<Integer> taskB = VTask.succeed(20);

      assertThatThrownBy(() -> Par.map2(taskA, taskB, null))
          .isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("map3() Tests")
  class Map3Tests {

    @Test
    @DisplayName("map3() applies function to three parallel results")
    void map3AppliesFunctionToThreeParallelResults() {
      VTask<Integer> taskA = VTask.succeed(10);
      VTask<Integer> taskB = VTask.succeed(20);
      VTask<Integer> taskC = VTask.succeed(30);

      VTask<Integer> combined = Par.map3(taskA, taskB, taskC, (a, b, c) -> a + b + c);

      assertThat(combined.run()).isEqualTo(60);
    }

    @Test
    @DisplayName("map3() propagates error from any task")
    void map3PropagatesErrorFromAnyTask() {
      RuntimeException exception = new RuntimeException("Task C failed");
      VTask<Integer> taskA = VTask.succeed(10);
      VTask<Integer> taskB = VTask.succeed(20);
      VTask<Integer> taskC = VTask.fail(exception);

      VTask<Integer> combined = Par.map3(taskA, taskB, taskC, (a, b, c) -> a + b + c);

      assertThatVTask(combined).fails().withMessage("Task C failed");
    }

    @Test
    @DisplayName("map3() fails when its combiner returns null")
    void map3FailsOnANullResult() {
      VTask<Integer> combined =
          Par.map3(VTask.succeed(10), VTask.succeed(20), VTask.succeed(30), (a, b, c) -> null);

      assertThatVTask(combined)
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage("combiner must not return null");
    }

    @Test
    @DisplayName("map3() with null first task throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map3WithNullFirstTaskThrows() {
      VTask<Integer> taskB = VTask.succeed(20);
      VTask<Integer> taskC = VTask.succeed(30);

      assertThatThrownBy(
              () -> Par.map3(null, taskB, taskC, (Integer a, Integer b, Integer c) -> a + b + c))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("map3() with null combiner throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map3WithNullCombinerThrows() {
      VTask<Integer> taskA = VTask.succeed(10);
      VTask<Integer> taskB = VTask.succeed(20);
      VTask<Integer> taskC = VTask.succeed(30);

      assertThatThrownBy(() -> Par.map3(taskA, taskB, taskC, null))
          .isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("map4() Tests")
  class Map4Tests {

    @Test
    @DisplayName("map4() applies function to four parallel results")
    void map4AppliesFunctionToFourParallelResults() {
      VTask<Integer> combined =
          Par.map4(
              VTask.succeed(10),
              VTask.succeed(20),
              VTask.succeed(30),
              VTask.succeed(40),
              (a, b, c, d) -> a + b + c + d);

      assertThat(combined.run()).isEqualTo(100);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("map4() cancels the other three at once, even past a task that ignores interrupts")
    void map4CancelsTheOthersAtOnce() {
      CountDownLatch started = new CountDownLatch(3);
      CountDownLatch cancelled = new CountDownLatch(1);
      RuntimeException failure = new RuntimeException("Task A failed");
      VTask<Integer> failing =
          () -> {
            started.await();
            throw failure;
          };

      VTask<Integer> combined =
          Par.map4(
              failing,
              ignoringInterruptsUntil(started, cancelled),
              waitingToBeCancelled(started, cancelled),
              waitingToBeCancelled(started, cancelled),
              (a, b, c, d) -> a + b + c + d);

      assertThatVTask(combined).fails().withMessage("Task A failed");
      assertThat(cancelled.getCount()).isZero();
    }

    @Test
    @DisplayName("map4() fails when its combiner returns null")
    void map4FailsOnANullResult() {
      VTask<Integer> combined =
          Par.map4(
              VTask.succeed(10),
              VTask.succeed(20),
              VTask.succeed(30),
              VTask.succeed(40),
              (a, b, c, d) -> null);

      assertThatVTask(combined)
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage("combiner must not return null");
    }

    @Test
    @DisplayName("map4() refuses a null task or combiner")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void map4RefusesNulls() {
      VTask<Integer> task = VTask.succeed(1);

      assertThatThrownBy(() -> Par.map4(null, task, task, task, (a, b, c, d) -> a))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("taskA cannot be null");
      assertThatThrownBy(() -> Par.map4(task, null, task, task, (a, b, c, d) -> a))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("taskB cannot be null");
      assertThatThrownBy(() -> Par.map4(task, task, null, task, (a, b, c, d) -> a))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("taskC cannot be null");
      assertThatThrownBy(() -> Par.map4(task, task, task, null, (a, b, c, d) -> a))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("taskD cannot be null");
      assertThatThrownBy(() -> Par.map4(task, task, task, task, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("combiner cannot be null");
    }

    /** A task that says it has started, then waits until it is cancelled, which it reports. */
    static VTask<Integer> waitingToBeCancelled(CountDownLatch started, CountDownLatch cancelled) {
      return () -> {
        started.countDown();
        try {
          new CountDownLatch(1).await();
          return 0;
        } catch (InterruptedException e) {
          cancelled.countDown();
          throw e;
        }
      };
    }

    /**
     * A task that says it has started, then ignores every interrupt until another task reports that
     * it was cancelled. Were the others cancelled only once this task ended, none would end.
     */
    static VTask<Integer> ignoringInterruptsUntil(
        CountDownLatch started, CountDownLatch cancelled) {
      return () -> {
        started.countDown();
        while (true) {
          try {
            cancelled.await();
            return 0;
          } catch (InterruptedException ignored) {
            // this task ignores cancelling, as a CPU loop or some blocking calls do
          }
        }
      };
    }
  }

  @Nested
  @DisplayName("race() Tests")
  class RaceTests {

    @Test
    @DisplayName("race() returns first completing task")
    void raceReturnsFirstCompletingTask() {
      VTask<Integer> slow =
          VTask.of(
              () -> {
                Thread.sleep(200);
                return 1;
              });

      VTask<Integer> fast =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return 2;
              });

      VTask<Integer> fastest = VTask.succeed(3);

      VTask<Integer> result = Par.race(List.of(slow, fast, fastest));

      // The succeed task should win
      assertThat(result.run()).isEqualTo(3);
    }

    @Test
    @DisplayName("race() with empty list throws IllegalArgumentException")
    void raceWithEmptyListThrows() {
      assertThatThrownBy(() -> Par.race(List.of()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("empty");
    }

    @Test
    @DisplayName("race() with null throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void raceWithNullThrows() {
      assertThatThrownBy(() -> Par.race(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("race() rejects a null task when called")
    void raceRejectsANullTaskWhenCalled() {
      assertThatNullPointerException()
          .isThrownBy(() -> Par.race(withNull()))
          .withMessage("tasks cannot contain null");
    }

    @Test
    @DisplayName("race() races the list as it was when called")
    void raceRacesTheListAsItWasWhenCalled() {
      List<VTask<String>> tasks = new ArrayList<>(List.of(VTask.succeed("only")));
      VTask<String> race = Par.race(tasks);

      tasks.clear();

      assertThat(race.run()).isEqualTo("only");
    }

    @Test
    @DisplayName("race() returns result even if others fail")
    void raceReturnsResultEvenIfOthersFail() {
      VTask<Integer> failing1 =
          VTask.of(
              () -> {
                Thread.sleep(100);
                throw new RuntimeException("Failed 1");
              });

      VTask<Integer> failing2 =
          VTask.of(
              () -> {
                Thread.sleep(100);
                throw new RuntimeException("Failed 2");
              });

      VTask<Integer> succeeding = VTask.succeed(42);

      VTask<Integer> result = Par.race(List.of(failing1, failing2, succeeding));

      assertThat(result.run()).isEqualTo(42);
    }

    @Test
    @DisplayName("race() fails when all tasks fail")
    void raceFailsWhenAllTasksFail() {
      RuntimeException exception1 = new RuntimeException("Failed 1");
      RuntimeException exception2 = new RuntimeException("Failed 2");

      VTask<Integer> failing1 = VTask.fail(exception1);
      VTask<Integer> failing2 = VTask.fail(exception2);

      VTask<Integer> result = Par.race(List.of(failing1, failing2));

      assertThatVTask(result).fails().withExceptionType(RuntimeException.class);
    }
  }

  @Nested
  @DisplayName("all() Tests")
  class AllTests {

    @Test
    @DisplayName("all() collects all results in order")
    void allCollectsAllResultsInOrder() {
      List<VTask<Integer>> tasks = List.of(VTask.succeed(1), VTask.succeed(2), VTask.succeed(3));

      VTask<List<Integer>> combined = Par.all(tasks);

      assertThat(combined.run()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("all() executes tasks in parallel")
    void allExecutesTasksInParallel() {
      AtomicInteger maxConcurrency = new AtomicInteger(0);
      AtomicInteger currentConcurrency = new AtomicInteger(0);

      List<VTask<Integer>> tasks =
          List.of(
              VTask.of(
                  () -> {
                    int current = currentConcurrency.incrementAndGet();
                    maxConcurrency.updateAndGet(max -> Math.max(max, current));
                    Thread.sleep(50);
                    currentConcurrency.decrementAndGet();
                    return 1;
                  }),
              VTask.of(
                  () -> {
                    int current = currentConcurrency.incrementAndGet();
                    maxConcurrency.updateAndGet(max -> Math.max(max, current));
                    Thread.sleep(50);
                    currentConcurrency.decrementAndGet();
                    return 2;
                  }),
              VTask.of(
                  () -> {
                    int current = currentConcurrency.incrementAndGet();
                    maxConcurrency.updateAndGet(max -> Math.max(max, current));
                    Thread.sleep(50);
                    currentConcurrency.decrementAndGet();
                    return 3;
                  }));

      Par.all(tasks).run();

      // All tasks should have run concurrently
      assertThat(maxConcurrency.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("all() with empty list returns empty list")
    void allWithEmptyListReturnsEmptyList() {
      VTask<List<Integer>> combined = Par.all(List.of());

      assertThat(combined.run()).isEmpty();
    }

    @Test
    @DisplayName("all() propagates first error")
    void allPropagatesFirstError() {
      RuntimeException exception = new RuntimeException("Task 2 failed");
      List<VTask<Integer>> tasks =
          List.of(VTask.succeed(1), VTask.fail(exception), VTask.succeed(3));

      VTask<List<Integer>> combined = Par.all(tasks);

      assertThatVTask(combined).fails().withMessage("Task 2 failed");
    }

    @Test
    @DisplayName("all() with null list throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void allWithNullListThrows() {
      assertThatThrownBy(() -> Par.all(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("all() rejects a null task when called")
    void allRejectsANullTaskWhenCalled() {
      assertThatNullPointerException()
          .isThrownBy(() -> Par.all(withNull()))
          .withMessage("tasks cannot contain null");
    }

    @Test
    @DisplayName("all() forks the list as it was when called")
    void allForksTheListAsItWasWhenCalled() {
      List<VTask<Integer>> tasks = new ArrayList<>(List.of(VTask.succeed(1), VTask.succeed(2)));
      VTask<List<Integer>> all = Par.all(tasks);

      tasks.add(VTask.succeed(3));

      assertThat(all.run()).containsExactly(1, 2);
    }
  }

  @Nested
  @DisplayName("traverse() Tests")
  class TraverseTests {

    @Test
    @DisplayName("traverse() applies function and collects results")
    void traverseAppliesFunctionAndCollectsResults() {
      List<Integer> items = List.of(1, 2, 3);

      VTask<List<Integer>> result = Par.traverse(items, i -> VTask.succeed(i * 2));

      assertThat(result.run()).containsExactly(2, 4, 6);
    }

    @Test
    @DisplayName("traverse() processes the list as it was when called")
    void traverseProcessesTheListAsItWasWhenCalled() {
      List<Integer> items = new ArrayList<>(List.of(1, 2));
      VTask<List<Integer>> doubled = Par.traverse(items, i -> VTask.succeed(i * 2));

      items.add(3);

      assertThat(doubled.run()).containsExactly(2, 4);
    }

    @Test
    @DisplayName("traverse() executes in parallel")
    void traverseExecutesInParallel() {
      List<Integer> items = List.of(1, 2, 3, 4, 5);

      long startTime = System.currentTimeMillis();
      VTask<List<Integer>> result =
          Par.traverse(
              items,
              i ->
                  VTask.of(
                      () -> {
                        Thread.sleep(50);
                        return i * 2;
                      }));
      result.run();
      long duration = System.currentTimeMillis() - startTime;

      // Should run in parallel, so ~50ms, not ~250ms
      assertThat(duration).isLessThan(150);
    }

    @Test
    @DisplayName("traverse() with empty list returns empty list")
    void traverseWithEmptyListReturnsEmptyList() {
      List<Integer> items = List.of();

      VTask<List<Integer>> result = Par.traverse(items, i -> VTask.succeed(i * 2));

      assertThat(result.run()).isEmpty();
    }

    @Test
    @DisplayName("traverse() propagates error from function")
    void traversePropagatesErrorFromFunction() {
      RuntimeException exception = new RuntimeException("Transform failed");
      List<Integer> items = List.of(1, 2, 3);

      VTask<List<Integer>> result =
          Par.traverse(
              items,
              i -> {
                if (i == 2) {
                  return VTask.fail(exception);
                }
                return VTask.succeed(i * 2);
              });

      assertThatVTask(result).fails().withMessage("Transform failed");
    }

    @Test
    @DisplayName("traverse() with null items throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void traverseWithNullItemsThrows() {
      assertThatThrownBy(() -> Par.traverse(null, VTask::succeed))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("traverse() with null function throws NullPointerException")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void traverseWithNullFunctionThrows() {
      List<Integer> items = List.of(1, 2, 3);

      assertThatThrownBy(() -> Par.traverse(items, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("traverse() throws when function returns null task")
    @SuppressWarnings("DataFlowIssue") // the mapper deliberately returns null
    void traverseThrowsWhenFunctionReturnsNullTask() {
      List<Integer> items = List.of(1, 2, 3);

      VTask<List<Integer>> result =
          Par.traverse(
              items,
              i -> {
                if (i == 2) {
                  return null;
                }
                return VTask.succeed(i * 2);
              });

      assertThatVTask(result)
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage("function returned null task for item: 2");
    }

    @Test
    @DisplayName("traverse() does not call an item's toString() when its task is not null")
    void traverseDoesNotRenderItemsWithATask() {
      record Unprintable(int value) {
        @Override
        public String toString() {
          throw new AssertionError("toString() was called");
        }
      }
      List<Unprintable> items = List.of(new Unprintable(1), new Unprintable(2));

      VTask<List<Integer>> result = Par.traverse(items, item -> VTask.succeed(item.value() * 2));

      assertThatVTask(result).succeeds().hasValue(List.of(2, 4));
    }
  }

  @Nested
  @DisplayName("Cancellation Tests")
  class CancellationTests {

    @Test
    @DisplayName("zip() cancels remaining task on failure")
    void zipCancelsRemainingTaskOnFailure() {
      AtomicBoolean taskBCompleted = new AtomicBoolean(false);

      VTask<Integer> taskA =
          VTask.of(
              () -> {
                Thread.sleep(10);
                throw new RuntimeException("Task A failed");
              });

      VTask<Integer> taskB =
          VTask.of(
              () -> {
                Thread.sleep(100);
                taskBCompleted.set(true);
                return 2;
              });

      VTask<Par.Tuple2<Integer, Integer>> combined = Par.zip(taskA, taskB);

      try {
        combined.run();
      } catch (RuntimeException e) {
        // Expected
      }

      // Task B should have been cancelled and not completed — verify it stays false over time
      await()
          .pollInterval(Duration.ofMillis(10))
          .atMost(Duration.ofMillis(200))
          .during(Duration.ofMillis(150))
          .untilAsserted(() -> assertThat(taskBCompleted.get()).isFalse());
    }
  }

  private static List<VTask<String>> withNull() {
    List<VTask<String>> tasks = new ArrayList<>();
    tasks.add(VTask.succeed("fine"));
    tasks.add(null);
    return tasks;
  }

  @Nested
  @DisplayName("Results")
  class Results {

    @Test
    @DisplayName("all and traverse hand back a list that cannot be changed")
    @SuppressWarnings("DataFlowIssue") // non-null in this fixture
    void resultsAreUnmodifiable() {
      List<String> all = Par.all(List.of(VTask.succeed("a"), VTask.succeed("b"))).run();
      List<String> traversed = Par.traverse(List.of("a", "b"), VTask::succeed).run();

      assertThat(all).containsExactly("a", "b");
      assertThat(traversed).containsExactly("a", "b");
      assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> all.add("c"));
      assertThatExceptionOfType(UnsupportedOperationException.class)
          .isThrownBy(() -> traversed.add("c"));
    }

    @Test
    @DisplayName("a hand-written task that returns null fails each combinator, and loses a race")
    @SuppressWarnings("DataFlowIssue") // a hand-written task returning null is what is refused
    void aNullResultFailsEachCombinator() {
      VTask<String> nullResult = () -> null;
      String refused = "the task returned null, and a VTask always gives a value";

      assertThatVTask(Par.zip(nullResult, VTask.succeed("b")))
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage(refused);
      assertThatVTask(Par.all(List.of(VTask.succeed("a"), nullResult)))
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage(refused);
      assertThatVTask(Par.traverse(List.of("a"), _ -> nullResult))
          .fails()
          .withExceptionType(NullPointerException.class)
          .withMessage(refused);
      assertThat(Par.race(List.of(nullResult, VTask.succeed("b"))).run()).isEqualTo("b");
    }
  }
}
