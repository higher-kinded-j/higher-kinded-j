// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.concurrency;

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
 * Solutions for Tutorial: Structured Concurrency with {@link Scope}.
 *
 * <p>Two facts carry every exercise here:
 *
 * <ul>
 *   <li>A {@code Scope} is an immutable description. {@code fork} and {@code timeout} each return a
 *       new {@code Scope}, and nothing runs until the {@code VTask} that a {@code join} method
 *       returns is run.
 *   <li>The joiner is the policy. It decides what the scope returns and when the other tasks are
 *       cancelled, so the choice of factory, not code at the call site, says "all", "any" or
 *       "first".
 * </ul>
 */
@DisplayName("Tutorial: Structured Concurrency with Scope (Solutions)")
public class TutorialScope_Solution {

  // ===========================================================================
  // Part 1: Creating Scopes
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating Scopes")
  class CreatingScopes {

    /**
     * Why this is idiomatic: {@code Scope.allSucceed()} states the policy, "I need every result",
     * in the factory. Each {@code fork} adds a task to a new {@code Scope}, and {@code join()}
     * turns the description into a {@code VTask} that runs the tasks on virtual threads and returns
     * their results as a {@code List}.
     *
     * <p>Alternative: {@code Scope.<String>allSucceed().forkAll(List.of(task1, task2,
     * task3)).join()}, which reads better when the tasks are already in a list.
     *
     * <p>Common wrong attempt: forking on a scope and dropping the result, as in {@code
     * scope.fork(task1);}. Unlike a {@code StringBuilder}, a {@code Scope} is immutable: each call
     * returns a new one, so that line changes nothing. Chain the calls, or keep each returned
     * {@code Scope}.
     */
    @Test
    @DisplayName("Exercise 1: Create scope with allSucceed()")
    void exercise1_allSucceed() {
      VTask<String> task1 = VTask.succeed("first");
      VTask<String> task2 = VTask.succeed("second");
      VTask<String> task3 = VTask.succeed("third");

      VTask<List<String>> scopeTask =
          Scope.<String>allSucceed().fork(task1).fork(task2).fork(task3).join();

      assertThatVTask(scopeTask)
          .whenRun()
          .succeeds()
          .hasValueSatisfying(
              results -> assertThat(results).containsExactlyInAnyOrder("first", "second", "third"));
    }

    /**
     * Why this is idiomatic: {@code Scope.anySucceed()} returns the first success and cancels the
     * rest, which is the policy for redundant requests such as two mirrors of the same data. The
     * result type is a single {@code String}, not a list, because only one value comes back. The
     * slow mirror would sleep for a second, yet the test takes about ten milliseconds: the scope
     * interrupts it rather than waiting.
     *
     * <p>Alternative: {@code Par.race(List.of(slow, fast))} from the VTask tutorial, the same
     * policy in one call. {@code Scope} lets you change the policy by changing only the factory,
     * from {@code anySucceed()} to {@code firstComplete()} or {@code allSucceed()}.
     *
     * <p>Common wrong attempt: {@code Scope.allSucceed()} and then taking the first element of the
     * list. It waits for the slow mirror too, and the list keeps fork order, so its first element
     * is {@code "slow"} and the test fails.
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

      VTask<String> scopeTask = Scope.<String>anySucceed().fork(slow).fork(fast).join();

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
     * Why this is idiomatic: {@code Scope.firstComplete()} takes whichever task finishes first,
     * success or failure, and cancels the other. Choose it when a fast failure is as useful as a
     * fast answer, for example to report that a dependency is down without waiting for the slow
     * fallback.
     *
     * <p>Alternative: {@code Scope.anySucceed()}. It returns the same value here, but it would skip
     * a fast failure and wait for the slow success.
     *
     * <p>Common wrong attempt: expecting {@code firstComplete()} to ignore failures. If {@code
     * fastButRisky} threw, this scope would fail with that exception, even though {@code
     * slowButSafe} would have succeeded.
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

      VTask<String> scopeTask =
          Scope.<String>firstComplete().fork(fastButRisky).fork(slowButSafe).join();

      assertThatVTask(scopeTask).whenRun().succeeds().hasValue("fast result");
    }

    /**
     * Why this is idiomatic: {@code timeout} puts the deadline on the scope, so every forked task
     * shares it. When it expires the tasks still running are interrupted, and {@code joinSafe()}
     * turns the scope's {@code TimeoutException} into a {@code Failure} rather than a thrown
     * exception.
     *
     * <p>Alternative: {@code .join().timeout(Duration.ofMillis(50))}, a timeout on the joined
     * {@code VTask}, run with {@code runSafe()}. It fails the same way, but the deadline then sits
     * outside the scope that owns the tasks; the scope's own timeout keeps the policy in one place.
     *
     * <p>Common wrong attempt: expecting the timed-out scope to return the results that did finish.
     * {@code allSucceed()} returns all the results or none, so a timeout fails the whole scope, and
     * the {@code Try} holds the {@code TimeoutException}, not a shorter list.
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

      VTask<Try<List<String>>> scopeTask =
          Scope.<String>allSucceed().timeout(Duration.ofMillis(50)).fork(slowTask).joinSafe();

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
     * Why this is idiomatic: {@code Scope.accumulating(errorMapper)} runs every task to the end and
     * keeps every failure, mapped to the error type you choose, here a message. The result is a
     * {@code Validated}: {@code Invalid} with all the errors if any task failed, {@code Valid} with
     * all the values otherwise.
     *
     * <p>Alternative: {@code Scope.allSucceed().joinSafe()}. It fails fast and reports only the
     * first error. That suits a request that is useless once one part fails, but not a form that
     * should show every problem at once.
     *
     * <p>Common wrong attempt: omitting the explicit type arguments, as in {@code
     * Scope.accumulating(Throwable::getMessage)} with no {@code <String, String>}. Nothing tells
     * Java the task type at that call, so it infers {@code Object}, and the joined result no longer
     * fits {@code Validated<List<String>, List<String>>}: the assignment does not compile.
     */
    @Test
    @DisplayName("Exercise 5: Accumulate errors")
    void exercise5_accumulatingErrors() {
      VTask<String> valid1 = VTask.succeed("valid1");
      VTask<String> invalid1 = VTask.fail(new RuntimeException("Error 1"));
      VTask<String> invalid2 = VTask.fail(new RuntimeException("Error 2"));
      VTask<String> valid2 = VTask.succeed("valid2");

      VTask<Validated<List<String>, List<String>>> scopeTask =
          Scope.<String, String>accumulating(Throwable::getMessage)
              .fork(valid1)
              .fork(invalid1)
              .fork(invalid2)
              .fork(valid2)
              .join();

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
     * Why this is idiomatic: {@code fold} makes you handle both sides of the {@code Validated}, so
     * the "some tasks failed" case cannot be forgotten. Here every task succeeded, so the second
     * function sums the values.
     *
     * <p>Alternative: an {@code if (result.isValid())} check followed by {@code result.get()}. It
     * keeps the check and the extraction in step by hand; {@code fold} does both at once.
     *
     * <p>Common wrong attempt: calling {@code result.get()} without checking. It returns the values
     * here, but throws on the {@code Invalid} you get as soon as one task fails.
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

      Integer sum =
          result.fold(errors -> -1, values -> values.stream().mapToInt(Integer::intValue).sum());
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
     * Why this is idiomatic: {@code joinSafe()} returns the scope's failure as a {@code Try}, so
     * the caller handles it with {@code fold}, {@code recover} or {@code orElse} rather than a
     * {@code try}/{@code catch} around {@code run()}.
     *
     * <p>Alternative: {@code join().runSafe()}. It gives the same {@code Try}, but only at the
     * moment you run it; {@code joinSafe()} keeps the safe shape inside the {@code VTask}, where it
     * composes with the next step.
     *
     * <p>Common wrong attempt: ending the chain with {@code join()}. It returns {@code
     * VTask<List<String>>}, which does not fit the {@code Try}-typed variable, and running it would
     * throw the task's exception rather than return it.
     */
    @Test
    @DisplayName("Exercise 7: Use joinSafe()")
    void exercise7_joinSafe() {
      VTask<String> failingTask = VTask.fail(new RuntimeException("Task failed"));

      VTask<Try<List<String>>> scopeTask = Scope.<String>allSucceed().fork(failingTask).joinSafe();

      Try<List<String>> result = scopeTask.run();
      assertThatTry(result).isFailure();
    }

    /**
     * Why this is idiomatic: {@code joinEither()} gives {@code Either<Throwable, R>}, the shape to
     * choose when the next step works with an {@code Either}, with the failure on the left.
     *
     * <p>Alternative: {@code joinSafe().map(t -> t.toEither(e -> e))}. It is the same value in two
     * steps.
     *
     * <p>Common wrong attempt: folding the result to an empty list without checking {@code
     * isRight()} first, as in {@code result.fold(e -> List.of(), v -> v)} on its own. A failed
     * scope then looks like one that returned nothing; the test checks {@code isRight()} before it
     * folds.
     */
    @Test
    @DisplayName("Exercise 8: Use joinEither()")
    void exercise8_joinEither() {
      VTask<String> task1 = VTask.succeed("hello");
      VTask<String> task2 = VTask.succeed("world");

      VTask<Either<Throwable, List<String>>> scopeTask =
          Scope.<String>allSucceed().fork(task1).fork(task2).joinEither();

      Either<Throwable, List<String>> result = scopeTask.run();
      assertThatEither(result).isRight();
      List<String> values = result.fold(e -> List.of(), v -> v);
      assertThat(values).containsExactlyInAnyOrder("hello", "world");
    }

    /**
     * Why this is idiomatic: {@code joinMaybe()} returns {@code Just} with the result, or {@code
     * Nothing} when the scope failed. Use it when the caller has a fallback and does not need to
     * know why the scope failed, such as an optional enrichment on a page.
     *
     * <p>Alternative: {@code joinSafe()}, when you want to log the error before choosing the
     * fallback; a {@code Maybe} has already dropped it.
     *
     * <p>Common wrong attempt: declaring {@code VTask<Maybe<Integer>>} because only one task is
     * forked. {@code allSucceed()} always joins to a {@code List}, even of one value, so the
     * assignment does not compile.
     */
    @Test
    @DisplayName("Exercise 9: Use joinMaybe()")
    void exercise9_joinMaybe() {
      VTask<Integer> task = VTask.succeed(42);

      VTask<Maybe<List<Integer>>> scopeTask = Scope.<Integer>allSucceed().fork(task).joinMaybe();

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
     * Why this is idiomatic: the three fetches are independent, so they are forked into one scope
     * and run at once. The scope's timeout bounds them all, and {@code joinSafe()} hands back one
     * {@code Try} for the whole dashboard.
     *
     * <p>Alternative: {@code Par.map3(fetchUser, fetchProfile, fetchPreferences, ...)}, which
     * combines three results of different types into one value. {@code Scope} suits a list of
     * results of the same type.
     *
     * <p>Common wrong attempt: chaining the fetches with {@code flatMap}. Each would wait for the
     * one before, and the dashboard would take three times as long.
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
   * <p>Why this is idiomatic: {@code Scope.allSucceed()} cancels every other forked task as soon as
   * one fails. The slow task is interrupted during its {@code Thread.sleep}, so its counter stops
   * short of 5; its side effects do not carry on in the background.
   *
   * <p>Alternative: {@code Scope.accumulating(...)}, when you want every task to finish and every
   * failure reported instead.
   *
   * <p>Common wrong attempt: a long loop that never blocks and never checks {@code
   * Thread.interrupted()}. Cancellation interrupts the thread; code that ignores the interrupt
   * keeps running until it ends on its own, and the scope waits for it.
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
}
