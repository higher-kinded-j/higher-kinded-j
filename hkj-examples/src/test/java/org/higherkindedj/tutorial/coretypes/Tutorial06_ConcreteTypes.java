// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.coretypes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;
import static org.higherkindedj.hkt.instances.Witnesses.*;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.*;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 06: Concrete Types — choosing the right type for the job.
 *
 * <p>Pain → Promise. Java has at least four ad-hoc ways to model "might fail or might be absent":
 * {@code null}, {@code Optional}, checked exceptions, custom {@code Result} types. Each application
 * picks one (or three) inconsistently. The library's concrete types map the problem shape to the
 * right tool:
 *
 * <ul>
 *   <li>{@link Maybe} — value may be absent; no information about why.
 *   <li>{@link Either} — value or a typed error; fail-fast.
 *   <li>{@link Validated} — value or accumulated typed errors; for forms / batch validations.
 *   <li>{@link List} — zero-or-many values, often used as a Monad for Cartesian-product
 *       combinations.
 * </ul>
 *
 * <p>This tutorial walks through the decision: when to reach for which type.
 *
 * <p>Common Types: - Either<L, R>: Represents a value that can be Left (error) or Right (success) -
 * Maybe<A>: Represents a value that might be absent - List<A>: Represents multiple values -
 * Validated<E, A>: Like Either, but accumulates all errors
 *
 * <p>The answers use {@link Collectors}, {@link Semigroups}, and {@link Instances}.
 */
public class Tutorial06_ConcreteTypes {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /**
   * Exercise 1: Either for typed errors.
   *
   * <pre>
   *   // Nudge:    Check the out-of-range condition before the minimum-age condition, then accept valid ages.
   *   // Strategy: Return Either.left(...) for invalid or underage cases and Either.right(...) otherwise.
   *   // Spoiler:  if (age &lt; 0 || age &gt; 150) { return Either.left("Invalid age"); } else if (age &lt; 18) { return Either.left("Too young"); } else { return Either.right(age); }
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: Either with typed errors for age validation")
  void exercise1_eitherForErrorHandling() {
    Function<Integer, Either<String, Integer>> validateAge =
        age -> {
          // TODO: Validate age: "Invalid age" (< 0 or > 150), "Too young" (< 18), or valid
          return answerRequired();
        };

    assertThatEither(validateAge.apply(25)).isRight().hasRight(25);

    assertThatEither(validateAge.apply(15)).isLeft().hasLeft("Too young");

    assertThatEither(validateAge.apply(-5)).isLeft().hasLeft("Invalid age");
  }

  /**
   * Exercise 2: Maybe for optional values.
   *
   * <pre>
   *   // Nudge:    Return a present value for the matching key and an absent value otherwise.
   *   // Strategy: Use Maybe.just(...) when key equals "key1" and Maybe.nothing() otherwise.
   *   // Spoiler:  if (key.equals("key1")) { return Maybe.just("value"); } else { return Maybe.nothing(); }
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: Maybe.just / Maybe.nothing for optional lookup")
  void exercise2_maybeForOptionalValues() {
    Function<String, Maybe<String>> lookup =
        key -> {
          // TODO: Return a present "value" when key equals "key1", or absent otherwise
          return answerRequired();
        };

    Maybe<String> found = lookup.apply("key1");
    assertThatMaybe(found).isJust().hasValue("value");

    Maybe<String> notFound = lookup.apply("key2");
    assertThatMaybe(notFound).isNothing();
  }

  /**
   * Exercise 3: Maybe.orElse for defaults.
   *
   * <pre>
   *   // Nudge:    Unwrap the optional value with a fallback when it is absent.
   *   // Strategy: Call .orElse(...) on present and absent with the default string.
   *   // Spoiler:  present.orElse("Default")
   *   //           absent.orElse("Default")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: Maybe.orElse provides defaults for the absent case")
  void exercise3_maybeWithDefault() {
    Maybe<String> present = Maybe.just("Hello");
    Maybe<String> absent = Maybe.nothing();

    // TODO: Extract the value from present and absent, falling back to "Default"
    String result1 = answerRequired();
    String result2 = answerRequired();

    assertThat(result1).isEqualTo("Hello");
    assertThat(result2).isEqualTo("Default");
  }

  /**
   * Exercise 4: List operations via Stream.
   *
   * <pre>
   *   // Nudge:    Filter the even numbers, scale each by 10, and collect into a list.
   *   // Strategy: Stream numbers, call filter(...), map(...), and collect(Collectors.toList()).
   *   // Spoiler:  numbers.stream().filter(n -&gt; n % 2 == 0).map(n -&gt; n * 10).collect(Collectors.toList())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: filter / map / collect for List operations")
  void exercise4_listOperations() {
    List<Integer> numbers = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);

    // TODO: Stream numbers, keep only even values, multiply each by 10, and collect to a list
    List<Integer> result = answerRequired();

    assertThat(result).containsExactly(20, 40, 60, 80, 100);
  }

  /**
   * Exercise 5: Validated accumulates every error.
   *
   * <pre>
   *   // Nudge:    Combine the three independent validations using an accumulating applicative.
   *   // Strategy: Obtain Instances.validated(...) with Semigroups.string(", "), widen with
   *   //           VALIDATED.widen(...), combine via map3(..., User::new), and narrow with
   *   //           VALIDATED.narrow(...).
   *   // Spoiler:  var app = Instances.validated(Semigroups.string(", "));
   *   //           VALIDATED.narrow(app.map3(VALIDATED.widen(validName), VALIDATED.widen(validAge), VALIDATED.widen(validEmail), User::new))
   *   //           VALIDATED.narrow(app.map3(VALIDATED.widen(invalidName), VALIDATED.widen(invalidAge), VALIDATED.widen(invalidEmail), User::new))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: Validated map3 accumulates errors via Semigroup")
  void exercise5_validatedAccumulatesErrors() {
    record User(String name, int age, String email) {}

    Function<String, Validated<String, String>> validateName =
        name -> name.length() >= 2 ? Validated.valid(name) : Validated.invalid("Name too short");

    Function<Integer, Validated<String, Integer>> validateAge =
        age -> age >= 18 ? Validated.valid(age) : Validated.invalid("Must be 18+");

    Function<String, Validated<String, String>> validateEmail =
        email -> email.contains("@") ? Validated.valid(email) : Validated.invalid("Invalid email");

    // Valid case
    Validated<String, String> validName = validateName.apply("Alice");
    Validated<String, Integer> validAge = validateAge.apply(25);
    Validated<String, String> validEmail = validateEmail.apply("alice@example.com");

    // TODO: Replace null with code that combines the three validations using map3
    Validated<String, User> validUser = answerRequired();

    assertThatValidated(validUser).isValid();

    // Invalid case - multiple errors
    Validated<String, String> invalidName = validateName.apply("A");
    Validated<String, Integer> invalidAge = validateAge.apply(15);
    Validated<String, String> invalidEmail = validateEmail.apply("not-an-email");

    // TODO: Replace null with code that combines the invalid validations
    Validated<String, User> invalidUser = answerRequired();

    assertThatValidated(invalidUser).isInvalid();
    // Validated accumulates errors (implementation-dependent on how Semigroup works)
  }

  /**
   * Exercise 6: Converting Maybe to Either.
   *
   * <pre>
   *   // Nudge:    Map a present value to the right branch and an absent value to the left branch.
   *   // Strategy: Check isJust() and return Either.right(...) or Either.left("Not found").
   *   // Spoiler:  present.isJust() ? Either.right(present.get()) : Either.left("Not found")
   *   //           absent.isJust() ? Either.right(absent.get()) : Either.left("Not found")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: convert Maybe to Either")
  void exercise6_convertingTypes() {
    Maybe<String> present = Maybe.just("value");
    Maybe<String> absent = Maybe.nothing();

    // TODO: Convert present and absent from Maybe to Either
    Either<String, String> either1 = answerRequired();
    Either<String, String> either2 = answerRequired();

    assertThatEither(either1).isRight().hasRight("value");

    assertThatEither(either2).isLeft().hasLeft("Not found");
  }

  /**
   * Exercise 7: Choosing the right type for safe division.
   *
   * <pre>
   *   // Nudge:    Guard against a zero divisor: return a descriptive failure for Either, or absence for Maybe.
   *   // Strategy: Branch on b == 0 using Either.left(...)/Either.right(...) for the first, and
   *   //           Maybe.nothing()/Maybe.just(...) for the second.
   *   // Spoiler:  if (b == 0) { return Either.left("Division by zero"); } else { return Either.right(a / b); }
   *   //           if (b == 0) { return Maybe.nothing(); } else { return Maybe.just(a / b); }
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: pick Either or Maybe by whether the error carries information")
  void exercise7_choosingTheRightType() {
    // Option 1: Use Either to provide an error message
    Function<Integer, Function<Integer, Either<String, Integer>>> safeDivideEither =
        a ->
            b -> {
              // TODO: Divide a by b, failing with "Division by zero" when b == 0
              return answerRequired();
            };

    assertThatEither(safeDivideEither.apply(10).apply(2)).hasRight(5);
    assertThatEither(safeDivideEither.apply(10).apply(0)).hasLeft("Division by zero");

    // Option 2: Use Maybe if you don't need an error message
    Function<Integer, Function<Integer, Maybe<Integer>>> safeDivideMaybe =
        a ->
            b -> {
              // TODO: Divide a by b, returning absent when b == 0
              return answerRequired();
            };

    assertThatMaybe(safeDivideMaybe.apply(10).apply(2)).hasValue(5);
    assertThatMaybe(safeDivideMaybe.apply(10).apply(0)).isNothing();
  }

  /**
   * Congratulations! You've completed Tutorial 06: Concrete Types
   *
   * <p>You now understand: ✓ When to use Either (explicit error handling) ✓ When to use Maybe
   * (optional values without error details) ✓ When to use List (working with multiple values) ✓
   * When to use Validated (accumulating all errors) ✓ How to convert between different types ✓ How
   * to choose the right type for your use case
   *
   * <p>Next: Tutorial 07 - Real World Examples
   */
}
