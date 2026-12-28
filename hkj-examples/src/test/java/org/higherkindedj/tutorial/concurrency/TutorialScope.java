// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.VTaskAssert.assertThatVTask;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tutorial: Structured Concurrency with {@link Scope}.
 *
 * <p>Pain → Promise. Coordinating multiple threads in plain Java means juggling {@code
 * ExecutorService}, {@code Future.get()} loops, manual cancellation, and ad-hoc "if any fails,
 * cancel the rest" logic per call site. {@link Scope} gives the shape of Java's {@code
 * StructuredTaskScope} as a fluent value-returning API. Different joining strategies (allSucceed,
 * anySucceed, firstComplete, accumulating) capture the cancellation policy in the type rather than
 * in hand-rolled finally blocks; safe variants ({@code joinSafe}, {@code joinEither}, {@code
 * joinMaybe}) return {@link Try} / {@link Either} / {@link Maybe} instead of throwing.
 *
 * <p>Java idiom anchor:
 *
 * <ul>
 *   <li>{@code Scope.allSucceed()} ↔ {@code StructuredTaskScope.Joiner.allSuccessfulOrThrow()}.
 *   <li>{@code Scope.anySucceed()} ↔ {@code Joiner.anySuccessfulResultOrThrow()}.
 *   <li>{@code Scope.firstComplete()} ↔ "winner takes all" race semantics.
 *   <li>{@code Scope.accumulating()} ↔ {@code allOf} that keeps both successes and failures.
 * </ul>
 *
 * <p>Prerequisites: complete {@code TutorialVTask} first.
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 */
@DisplayName("Tutorial: Structured Concurrency with Scope")
public class TutorialScope {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // ===========================================================================
  // Part 1: Creating Scopes
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating Scopes")
  class CreatingScopes {

    /**
     * Exercise 1: Create a scope with allSucceed()
     *
     * <p>Scope.allSucceed() creates a scope that waits for all forked tasks to complete
     * successfully. If any task fails, the entire scope fails and remaining tasks are cancelled.
     *
     * <p>Task: Create a scope that forks three tasks and collects all results into a List
     *
     * <pre>
     *   // Nudge:    Every task must finish successfully before their results come back together.
     *   // Strategy: allSucceed chooses the policy; fork adds each task and join describes the combined work.
     *   // Spoiler:  Scope.&lt;String&gt;allSucceed()
     *   //               .fork(task1)
     *   //               .fork(task2)
     *   //               .fork(task3)
     *   //               .join()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 1: Create scope with allSucceed()")
    void exercise1_allSucceed() {
      VTask<String> task1 = VTask.succeed("first");
      VTask<String> task2 = VTask.succeed("second");
      VTask<String> task3 = VTask.succeed("third");

      // TODO: Collect the results of all three tasks in one scope.
      VTask<List<String>> scopeTask = answerRequired();

      assertThatVTask(scopeTask)
          .whenRun()
          .succeeds()
          .hasValueSatisfying(
              results -> assertThat(results).containsExactlyInAnyOrder("first", "second", "third"));
    }

    /**
     * Exercise 2: Create a scope with anySucceed()
     *
     * <p>Scope.anySucceed() returns the first successful result and cancels remaining tasks. This
     * is useful for racing redundant requests (e.g., fetching from multiple mirrors).
     *
     * <p>Task: Create a scope that returns the first successful result
     *
     * <pre>
     *   // Nudge:    The first successful task wins, and the remaining work is cancelled.
     *   // Strategy: anySucceed chooses the policy; fork adds each task and join returns the work to run.
     *   // Spoiler:  Scope.&lt;String&gt;anySucceed()
     *   //               .fork(slow)
     *   //               .fork(fast)
     *   //               .join()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 2: Create scope with anySucceed()")
    void exercise2_anySucceed() {
      VTask<String> slow =
          VTask.of(
              () -> {
                Thread.sleep(1000); // cancelled once fast wins
                return "slow";
              });

      VTask<String> fast =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return "fast";
              });

      // TODO: Race the two tasks for the first successful result.
      VTask<String> scopeTask = answerRequired();

      assertThatVTask(scopeTask).whenRun().succeeds().hasValue("fast");
    }
  }

  // ===========================================================================
  // Part 2: Choosing Joiners
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: Choosing Joiners")
  class ChoosingJoiners {

    /**
     * Exercise 3: Use firstComplete for racing strategies
     *
     * <p>Scope.firstComplete() returns the first result regardless of success or failure, and
     * cancels the slower operation. Use it when the fastest answer should win, even a failure.
     *
     * <p>Task: Create a scope that returns the first completed result
     *
     * <pre>
     *   // Nudge:    The first completion wins even if it is a failure.
     *   // Strategy: firstComplete chooses the policy; fork adds the competitors and join describes the race.
     *   // Spoiler:  Scope.&lt;String&gt;firstComplete()
     *   //               .fork(fastButRisky)
     *   //               .fork(slowButSafe)
     *   //               .join()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 3: Use firstComplete()")
    void exercise3_firstComplete() {
      VTask<String> fastButRisky =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return "fast result";
              });

      VTask<String> slowButSafe =
          VTask.of(
              () -> {
                Thread.sleep(1000); // cancelled once fastButRisky completes
                return "slow result";
              });

      // TODO: Race the tasks and keep the first completion.
      VTask<String> scopeTask = answerRequired();

      assertThatVTask(scopeTask).whenRun().succeeds().hasValue("fast result");
    }

    /**
     * Exercise 4: Add a timeout to a scope
     *
     * <p>Scopes support timeouts via the timeout() method. If the timeout expires before the tasks
     * complete, the tasks still running are interrupted and the scope fails with a
     * TimeoutException.
     *
     * <p>Task: Create a scope with a timeout that will trigger before the slow task completes
     *
     * <pre>
     *   // Nudge:    The work should stop if the deadline passes before it finishes.
     *   // Strategy: timeout sets a deadline on the scope. joinSafe returns the outcome as a Try.
     *   // Spoiler:  Scope.&lt;String&gt;allSucceed()
     *   //               .timeout(Duration.ofMillis(50))
     *   //               .fork(slowTask)
     *   //               .joinSafe()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 4: Add timeout to scope")
    void exercise4_timeout() {
      VTask<String> slowTask =
          VTask.of(
              () -> {
                Thread.sleep(1000); // 1 second - too slow
                return "completed";
              });

      // TODO: Set a deadline for the slow task and capture the outcome safely.
      VTask<Try<List<String>>> scopeTask = answerRequired();

      Try<List<String>> result = scopeTask.run();
      assertThatTry(result).isFailure();
    }
  }

  // ===========================================================================
  // Part 3: Error Accumulation
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: Error Accumulation")
  class ErrorAccumulation {

    /**
     * Exercise 5: Accumulate errors with accumulating joiner
     *
     * <p>Scope.accumulating() runs all tasks to completion and collects both successes and
     * failures. Unlike allSucceed which fails fast, accumulating collects all errors - perfect for
     * validation scenarios.
     *
     * <p>Task: Create a scope that accumulates all validation errors
     *
     * <pre>
     *   // Nudge:    Keep every failure instead of stopping at the first one.
     *   // Strategy: accumulating takes an error mapper; fork adds each task and join collects the outcomes.
     *   // Spoiler:  Scope.&lt;String, String&gt;accumulating(Throwable::getMessage)
     *   //               .fork(valid1)
     *   //               .fork(invalid1)
     *   //               .fork(invalid2)
     *   //               .fork(valid2)
     *   //               .join()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 5: Accumulate errors")
    void exercise5_accumulatingErrors() {
      VTask<String> valid1 = VTask.succeed("valid1");
      VTask<String> invalid1 = VTask.fail(new RuntimeException("Error 1"));
      VTask<String> invalid2 = VTask.fail(new RuntimeException("Error 2"));
      VTask<String> valid2 = VTask.succeed("valid2");

      // TODO: Run all four tasks and collect their errors.
      VTask<Validated<List<String>, List<String>>> scopeTask = answerRequired();

      Validated<List<String>, List<String>> result = scopeTask.run();

      // The result should be Invalid with both error messages
      assertThat(result.isInvalid()).isTrue();
      result.fold(
          errors -> {
            assertThat(errors).containsExactlyInAnyOrder("Error 1", "Error 2");
            return null;
          },
          successes -> {
            throw new AssertionError("Expected Invalid but got Valid");
          });
    }

    /**
     * Exercise 6: Handle Validated result with fold
     *
     * <p>When all tasks succeed with an accumulating joiner, the result is a Valid containing all
     * successful values.
     *
     * <p>Task: Handle both success and failure cases of an accumulating scope
     *
     * <pre>
     *   // Nudge:    Both outcomes need a value, but only the successful values should be summed here.
     *   // Strategy: fold on the result takes one function for errors and another for values.
     *   // Spoiler:  result.fold(
     *   //               errors -&gt; -1,
     *   //               values -&gt; values.stream().mapToInt(Integer::intValue).sum()
     *   //            )
     * </pre>
     */
    @Test
    @DisplayName("Exercise 6: Handle Validated result")
    void exercise6_handleValidated() {
      VTask<Integer> task1 = VTask.succeed(10);
      VTask<Integer> task2 = VTask.succeed(20);
      VTask<Integer> task3 = VTask.succeed(12);

      VTask<Validated<List<String>, List<Integer>>> scopeTask =
          Scope.<String, Integer>accumulating(Throwable::getMessage)
              .fork(task1)
              .fork(task2)
              .fork(task3)
              .join();

      Validated<List<String>, List<Integer>> result = scopeTask.run();

      // TODO: Sum the successful values, with a fallback for errors.
      Integer sum = answerRequired();
      assertThat(sum).isEqualTo(42);
    }
  }

  // ===========================================================================
  // Part 4: Safe Result Handling
  // ===========================================================================

  @Nested
  @DisplayName("Part 4: Safe Result Handling")
  class SafeResultHandling {

    /**
     * Exercise 7: Use joinSafe for Try-wrapped results
     *
     * <p>joinSafe() wraps the scope result in a Try, capturing any exceptions. This allows
     * functional error handling without try-catch blocks.
     *
     * <p>Task: Use joinSafe to capture a scope failure in a Try
     *
     * <pre>
     *   // Nudge:    The failure should be returned as a value that the caller can inspect.
     *   // Strategy: joinSafe wraps the outcome of joining in a Try.
     *   // Spoiler:  Scope.&lt;String&gt;allSucceed()
     *   //               .fork(failingTask)
     *   //               .joinSafe()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 7: Use joinSafe()")
    void exercise7_joinSafe() {
      VTask<String> failingTask = VTask.fail(new RuntimeException("Task failed"));

      // TODO: Collect the failing task's outcome without throwing it.
      VTask<Try<List<String>>> scopeTask = answerRequired();

      Try<List<String>> result = scopeTask.run();
      assertThatTry(result).isFailure();
    }

    /**
     * Exercise 8: Use joinEither for Either-wrapped results
     *
     * <p>joinEither() wraps the result in Either<Throwable, R>, providing another functional
     * approach to error handling.
     *
     * <p>Task: Use joinEither to get results as Either
     *
     * <pre>
     *   // Nudge:    The caller needs either the failure or the collected values as a value.
     *   // Strategy: joinEither puts a failure on the left and the results on the right.
     *   // Spoiler:  Scope.&lt;String&gt;allSucceed()
     *   //               .fork(task1)
     *   //               .fork(task2)
     *   //               .joinEither()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 8: Use joinEither()")
    void exercise8_joinEither() {
      VTask<String> task1 = VTask.succeed("hello");
      VTask<String> task2 = VTask.succeed("world");

      // TODO: Collect both task results in an Either.
      VTask<Either<Throwable, List<String>>> scopeTask = answerRequired();

      Either<Throwable, List<String>> result = scopeTask.run();
      assertThatEither(result).isRight();
      List<String> values = result.fold(e -> List.of(), v -> v);
      assertThat(values).containsExactlyInAnyOrder("hello", "world");
    }

    /**
     * Exercise 9: Use joinMaybe for Maybe-wrapped results
     *
     * <p>joinMaybe() returns Just(result) on success or Nothing on failure. This is useful when you
     * don't need error details.
     *
     * <p>Task: Use joinMaybe to get an optional result
     *
     * <pre>
     *   // Nudge:    The caller wants the result if there is one, and does not need the reason if there is not.
     *   // Strategy: joinMaybe returns an optional outcome when joining the scope.
     *   // Spoiler:  Scope.&lt;Integer&gt;allSucceed()
     *   //               .fork(task)
     *   //               .joinMaybe()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 9: Use joinMaybe()")
    void exercise9_joinMaybe() {
      VTask<Integer> task = VTask.succeed(42);

      // TODO: Collect the task result as a Maybe.
      VTask<Maybe<List<Integer>>> scopeTask = answerRequired();

      Maybe<List<Integer>> result = scopeTask.run();
      assertThatMaybe(result).isJust();
      assertThat(result.orElse(List.of())).containsExactly(42);
    }
  }

  // ===========================================================================
  // Bonus: Complete Example
  // ===========================================================================

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * This test demonstrates a complete workflow using Scope:
     *
     * <ol>
     *   <li>Fork multiple service calls in parallel
     *   <li>Use allSucceed to wait for all results
     *   <li>Add a timeout for resilience
     *   <li>Handle results safely with joinSafe
     * </ol>
     *
     * <p>This is provided as a reference - no exercise to complete.
     */
    @Test
    @DisplayName("Complete workflow example")
    void completeWorkflowExample() {
      // Simulated service calls
      VTask<String> fetchUser =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return "Alice";
              });

      VTask<String> fetchProfile =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return "Developer";
              });

      VTask<String> fetchPreferences =
          VTask.of(
              () -> {
                Thread.sleep(10);
                return "dark-mode";
              });

      // Fork all tasks with timeout and safe join
      VTask<Try<List<String>>> dashboard =
          Scope.<String>allSucceed()
              .timeout(Duration.ofSeconds(5))
              .fork(fetchUser)
              .fork(fetchProfile)
              .fork(fetchPreferences)
              .joinSafe();

      // Execute and handle result
      Try<List<String>> result = dashboard.run();

      assertThatTry(result).isSuccess();
      assertThat(result.orElse(List.of()))
          .containsExactlyInAnyOrder("Alice", "Developer", "dark-mode");
    }
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Diagnostic: Things People Get Wrong
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Diagnostic: structured concurrency really does cancel siblings on failure.
   *
   * <p>{@code Scope.allSucceed()} cancels every other forked task as soon as any one fails. The
   * cancelled tasks are interrupted; long-running side effects do not "keep going on the side".
   * This is the difference between structured concurrency and a bag of independent futures.
   *
   * <p>There is nothing to fill in. Run it, then look at the counter: the slow task would have
   * reached 5.
   */
  @Test
  @DisplayName("Diagnostic: allSucceed cancels siblings as soon as one fails")
  void diagnostic_siblingsAreCancelledOnFailure() {
    AtomicInteger counter = new AtomicInteger(0);

    VTask<String> failsFast =
        VTask.of(
            () -> {
              throw new RuntimeException("nope");
            });
    VTask<String> slow =
        VTask.of(
            () -> {
              for (int i = 0; i < 5; i++) {
                Thread.sleep(200);
                counter.incrementAndGet();
              }
              return "slow-done";
            });

    VTask<Try<List<String>>> scoped =
        Scope.<String>allSucceed().fork(failsFast).fork(slow).joinSafe();

    Try<List<String>> result = scoped.run();
    assertThatTry(result).isFailure();
    assertThat(counter.get()).isLessThan(5); // slow was cancelled before reaching 5
  }

  /**
   * Congratulations! You've completed Tutorial: Structured Concurrency with Scope
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>✓ How to create scopes with allSucceed(), anySucceed(), firstComplete()
   *   <li>✓ That fork() adds tasks to execute concurrently on virtual threads
   *   <li>✓ How different joiners determine result collection and cancellation
   *   <li>✓ How to accumulate errors with the accumulating joiner and Validated
   *   <li>✓ How to use safe wrappers: joinSafe(), joinEither(), joinMaybe()
   *   <li>✓ How to add timeouts for resilience
   * </ul>
   *
   * <p>Key Takeaways:
   *
   * <ul>
   *   <li>Scope gives structured concurrency a fluent, functional API
   *   <li>Choose allSucceed when you need all results; anySucceed for racing
   *   <li>Use accumulating for validation scenarios where you want all errors
   *   <li>Safe wrappers (Try, Either, Maybe) enable functional error handling
   * </ul>
   *
   * <p>Next: Continue to TutorialResource for safe resource management with the bracket pattern.
   */
}
