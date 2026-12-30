// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.coretypes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.instances.Witnesses.*;

import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 05: Error Handling Patterns — MonadError, fold, recover.
 *
 * <p>Pain → Promise. Imperative Java mixes thrown exceptions, custom Result types, and the classic
 * null-on-failure return per call site. {@link MonadError} unifies these as a typeclass capability:
 * the same {@code raiseError}, {@code handleError}, {@code recover} surface works for {@link
 * Either}, {@link Try}, {@link org.higherkindedj.hkt.maybe.Maybe}, and {@link
 * org.higherkindedj.hkt.validated.Validated}.
 *
 * <pre>
 *   // Either: typed error
 *   Either&lt;Error, A&gt; e = parse(input);
 *   var safe = e.fold(err -&gt; defaultValue, value -&gt; value);
 *
 *   // Try: error is Throwable
 *   Try&lt;A&gt; t = Try.of(() -&gt; parse(input));
 *   var safe = t.recover(err -&gt; defaultValue);
 * </pre>
 *
 * <p>Java idiom anchor: {@code fold} ↔ exhaustive pattern match; {@code recover} ↔ try/catch with a
 * fallback value; {@code raiseError} ↔ explicit error construction.
 *
 * <p>Key Concepts: - fold: pattern match on Either to handle both error and success cases -
 * Try.recover: recover from exceptions with a default value - MonadError typeclass: raiseError for
 * creating error values
 *
 * <p>Types covered: - Either<E, A>: explicit error type E - Try<A>: error is Throwable
 */
public class Tutorial05_MonadErrorHandling {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /**
   * Exercise 1: Raising errors with {@code raiseError}.
   *
   * <pre>
   *   // Nudge:    Lift an error value into the failure channel.
   *   // Strategy: Call monad.raiseError(...) with the error message.
   *   // Spoiler:  monad.raiseError("Invalid input")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: raiseError lifts an error into the failure channel")
  void exercise1_raisingErrors() {
    MonadError<EitherKind.Witness<String>, String> monad = Instances.monadError(either());

    // TODO: Raise an error with message "Invalid input"
    Kind<EitherKind.Witness<String>, Integer> error = answerRequired();

    Either<String, Integer> result = EITHER.narrow(error);
    assertThatEither(result).isLeft().hasLeft("Invalid input");
  }

  /**
   * Exercise 2: Handle errors with {@code fold}.
   *
   * <pre>
   *   // Nudge:    Pattern-match both the failure and success branches, returning a fallback on failure.
   *   // Strategy: Call failed.fold(...) with an error handler returning 0 and a success handler.
   *   // Spoiler:  failed.fold(error -&gt; 0, value -&gt; value)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: fold pattern-matches both branches of Either")
  void exercise2_handleErrorWith() {
    Function<String, Either<String, Integer>> parse =
        s -> {
          try {
            return Either.right(Integer.parseInt(s));
          } catch (NumberFormatException e) {
            return Either.left("Parse error");
          }
        };

    Either<String, Integer> failed = parse.apply("not-a-number");

    // TODO: Handle the error using fold: return 0 for Left, or the value for Right
    Integer recovered = answerRequired();

    assertThat(recovered).isEqualTo(0);
  }

  /**
   * Exercise 3: Recover with a plain value using fold.
   *
   * <pre>
   *   // Nudge:    Pattern-match both branches and supply a default value for the error branch.
   *   // Strategy: Call error.fold(...) returning -1 on error and the value on success.
   *   // Spoiler:  error.fold(err -&gt; -1, value -&gt; value)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: fold provides a default for the error branch")
  void exercise3_recoverWithValue() {
    Either<String, Integer> error = Either.left("Database connection failed");

    // TODO: Recover with -1 for any error
    Integer recovered = answerRequired();

    assertThat(recovered).isEqualTo(-1);
  }

  /**
   * Exercise 4: Conditional error recovery.
   *
   * <pre>
   *   // Nudge:    Inside the err branch we can branch further on the error value.
   *   // Strategy: NOT_FOUND -&gt; 0; everything else -&gt; -999.
   *   // Spoiler:  return 0 for the if branch, -999 for the else.
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: branch inside the error handler")
  void exercise4_conditionalRecovery() {
    Either<String, Integer> error = Either.left("NOT_FOUND");

    // TODO: Replace null with code that:
    // - Returns 0 if error is "NOT_FOUND"
    // - Returns -999 for other errors (to distinguish from success)
    Integer recovered =
        error.fold(
            err -> {
              if (err.equals("NOT_FOUND")) {
                return answerRequired();
              } else {
                return answerRequired();
              }
            },
            value -> value);

    assertThat(recovered).isEqualTo(0);
  }

  /**
   * Exercise 5: Error handling at the end of a chain.
   *
   * <pre>
   *   // Nudge:    Chain the steps and pattern-match the final result so any error recovers.
   *   // Strategy: Chain input.flatMap(...) with parse and validatePositive, then call .fold(...)
   *   //           recovering with 1.
   *   // Spoiler:  input.flatMap(parse).flatMap(validatePositive).fold(err -&gt; 1, value -&gt; value)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: fold at the end of a multi-step chain")
  void exercise5_errorHandlingInChain() {
    Function<String, Either<String, Integer>> parse =
        s -> {
          try {
            return Either.right(Integer.parseInt(s));
          } catch (NumberFormatException e) {
            return Either.left("Parse error");
          }
        };

    Function<Integer, Either<String, Integer>> validatePositive =
        n -> n > 0 ? Either.right(n) : Either.left("Not positive");

    Either<String, String> input = Either.right("0");

    // TODO: Parse input, validate it is positive, and recover from any error with 1
    Integer result = answerRequired();

    assertThat(result).isEqualTo(1);
  }

  /**
   * Exercise 6: Fallback Either via fold.
   *
   * <pre>
   *   // Nudge:    Pattern-match the primary result to substitute fallback on failure or re-wrap on success.
   *   // Strategy: Call primary.fold(...) returning fallback on error and Either.right(...) on success.
   *   // Spoiler:  primary.fold(err -&gt; fallback, value -&gt; Either.right(value))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: fold returns a fallback Either when primary fails")
  void exercise6_orElseFallback() {
    Either<String, String> primary = Either.left("Primary failed");
    Either<String, String> fallback = Either.right("Fallback value");

    // TODO: Return fallback if primary is Left, or re-wrap primary's value in Right
    Either<String, String> result = answerRequired();

    assertThatEither(result).isRight().hasRight("Fallback value");
  }

  /**
   * Exercise 7: Try captures throws as values.
   *
   * <pre>
   *   // Nudge:    Wrap the throwing call so any exception becomes a failure value, then recover from it.
   *   // Strategy: Wrap the call with Try.of(...) and recover with result.recover(...).
   *   // Spoiler:  Try.of(() -&gt; riskyDivision.apply(0))
   *   //           result.recover(ex -&gt; -1)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: Try.of captures exceptions as Failure values")
  void exercise7_tryForExceptions() throws Throwable {
    Function<Integer, Integer> riskyDivision =
        n -> {
          if (n == 0) {
            throw new ArithmeticException("Division by zero");
          }
          return 100 / n;
        };

    // TODO: Wrap the risky division by 0 in a Try
    Try<Integer> result = answerRequired();

    assertThatTry(result).isFailure();

    // TODO: Recover from the exception with -1
    Try<Integer> recovered = answerRequired();

    assertThatTry(recovered).isSuccess().hasValue(-1);
  }

  /**
   * Congratulations! You've completed Tutorial 05: Error Handling Patterns
   *
   * <p>You now understand: ✓ How to raise errors with MonadError.raiseError ✓ How to handle errors
   * using Either.fold() ✓ How to recover with plain values using fold ✓ How to conditionally handle
   * specific errors ✓ How to provide fallbacks with fold ✓ How Try provides exception-safe
   * computations with recover()
   *
   * <p>Next: Tutorial 06 - Concrete Types
   */
}
