// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.maybe;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.util.validation.Operation.FLAT_MAP;
import static org.higherkindedj.hkt.util.validation.Operation.FOLD;
import static org.higherkindedj.hkt.util.validation.Operation.OR_ELSE;
import static org.higherkindedj.hkt.util.validation.Operation.OR_ELSE_GET;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.exception.KindUnwrapException;
import org.higherkindedj.hkt.test.assertions.ValidationTestBuilder;
import org.higherkindedj.hkt.test.fixtures.TestFunctions;
import org.higherkindedj.hkt.util.validation.Operation;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for Maybe using standardised patterns.
 *
 * <p>Coverage includes factory methods, Functor/Monad operations, utility methods, object methods,
 * algebraic laws, and performance characteristics.
 */
@DisplayName("Maybe<T> Complete Test Suite")
class MaybeTest extends MaybeTestBase {

  private final String justValue = "Present Value";
  private final Maybe<String> justInstance = Maybe.just(justValue);
  private final Maybe<String> nothingInstance = Maybe.nothing();

  @Nested
  @DisplayName("Factory Methods - Complete Coverage")
  @SuppressWarnings("DataFlowIssue") // null passed to @NonNull just() to verify rejection
  class FactoryMethods {

    @Test
    @DisplayName("just() creates correct Just instances with all value types")
    void justCreatesCorrectInstances() {
      assertThatMaybe(justInstance).isJust().hasValue(justValue);

      List<Integer> list = List.of(1, 2, 3);
      Maybe<List<Integer>> listJust = Maybe.just(list);
      assertThatMaybe(listJust).isJust().hasValueSatisfying(l -> assertThat(l).isSameAs(list));

      Maybe<Boolean> boolJust = Maybe.just(true);
      assertThatMaybe(boolJust).isJust().hasValue(true);
    }

    @Test
    @DisplayName("just() validates non-null requirement")
    void justValidatesNonNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Maybe.just(null))
          .withMessageContaining("Maybe.just value cannot be null");
    }

    @Test
    @DisplayName("nothing() returns singleton Nothing instance")
    void nothingReturnsSingleton() {
      assertThatMaybe(nothingInstance).isNothing();

      Maybe<Integer> nothingInt = Maybe.nothing();
      assertThat((Object) nothingInstance).isSameAs(nothingInt);
    }

    @Test
    @DisplayName("fromNullable() creates Just for non-null values")
    void fromNullableCreatesJustForNonNull() {
      Maybe<String> fromNullableJust = Maybe.fromNullable(justValue);
      assertThatMaybe(fromNullableJust).isJust().hasValue(justValue);

      Maybe<String> emptyJust = Maybe.fromNullable("");
      assertThatMaybe(emptyJust).isJust().hasValue("");
    }

    @Test
    @DisplayName("fromNullable() creates Nothing for null values")
    void fromNullableCreatesNothingForNull() {
      Maybe<String> fromNullableNothing = Maybe.fromNullable(null);
      assertThatMaybe(fromNullableNothing).isNothing();
    }
  }

  @Nested
  @DisplayName("Getter Methods - Comprehensive Edge Cases")
  class GetterMethodsTests {

    @Test
    @DisplayName("get() works correctly on all Just variations")
    void getWorksCorrectly() {
      assertThat(justInstance.get()).isEqualTo(justValue);

      List<String> list = List.of("a", "b", "c");
      Maybe<List<String>> listJust = Maybe.just(list);
      assertThat(listJust.get()).isSameAs(list);

      Maybe<Integer> nested = Maybe.just(99);
      Maybe<Maybe<Integer>> nestedJust = Maybe.just(nested);
      assertThat(nestedJust.get()).isSameAs(nested);
    }

    @Test
    @DisplayName("get() throws correct exceptions on Nothing instances")
    void getThrowsOnNothing() {
      assertThatThrownBy(nothingInstance::get).hasMessageContaining("Cannot call get() on Nothing");

      assertThatThrownBy(() -> Maybe.nothing().get())
          .hasMessageContaining("Cannot call get() on Nothing");

      assertThatThrownBy(() -> Maybe.fromNullable(null).get())
          .hasMessageContaining("Cannot call get() on Nothing");
    }

    @Test
    @DisplayName("isJust() and isNothing() work correctly")
    void isJustAndIsNothingWorkCorrectly() {
      assertThatMaybe(justInstance).isJust();
      assertThatMaybe(nothingInstance).isNothing();

      assertThatMaybe(Maybe.fromNullable(justValue)).isJust();
      assertThatMaybe(Maybe.fromNullable(null)).isNothing();
    }
  }

  @Nested
  @DisplayName("orElse / orElseGet - Complete Validation")
  @SuppressWarnings("DataFlowIssue") // null passed to @NonNull orElse/orElseGet to verify handling
  class OrElseTests {

    private final String defaultValue = "Default";

    @Test
    @DisplayName("orElse() returns value for Just instances")
    void orElseReturnsValueForJust() {
      assertThat(justInstance.orElse(defaultValue)).isEqualTo(justValue);

      List<String> list = List.of("a", "b");
      List<String> defaultList = List.of("x", "y");
      Maybe<List<String>> listJust = Maybe.just(list);
      assertThat(listJust.orElse(defaultList)).isSameAs(list);
    }

    @Test
    @DisplayName("orElse() returns default for Nothing instances")
    void orElseReturnsDefaultForNothing() {
      assertThat(nothingInstance.orElse(defaultValue)).isEqualTo(defaultValue);
    }

    @Test
    @DisplayName("orElse() rejects a null other on a Just and on a Nothing")
    void orElseRejectsNullOther() {
      ValidationTestBuilder.create()
          .assertFunctionNull(() -> justInstance.orElse(null), "other", OR_ELSE)
          .assertFunctionNull(() -> nothingInstance.orElse(null), "other", OR_ELSE)
          .execute();
    }

    @Test
    @DisplayName("orElseGet() returns value for Just without calling supplier")
    void orElseGetReturnsValueForJustWithoutCallingSupplier() {
      AtomicBoolean supplierCalled = new AtomicBoolean(false);
      Supplier<String> trackingSupplier =
          () -> {
            supplierCalled.set(true);
            return defaultValue;
          };

      assertThat(justInstance.orElseGet(trackingSupplier)).isEqualTo(justValue);
      assertThat(supplierCalled).isFalse();
    }

    @Test
    @DisplayName("orElseGet() calls supplier and returns result for Nothing")
    void orElseGetCallsSupplierForNothing() {
      AtomicBoolean supplierCalled = new AtomicBoolean(false);
      Supplier<String> trackingSupplier =
          () -> {
            supplierCalled.set(true);
            return defaultValue;
          };

      assertThat(nothingInstance.orElseGet(trackingSupplier)).isEqualTo(defaultValue);
      assertThat(supplierCalled).isTrue();
    }

    @Test
    @DisplayName("orElseGet() refuses a supplier that returns null for Nothing")
    void orElseGetRefusesNullFromSupplierForNothing() {
      assertThatNullPointerException()
          .isThrownBy(() -> nothingInstance.orElseGet(() -> null))
          .withMessage("otherSupplier must not return null");
    }

    @Test
    @DisplayName("orElseGet() validates null supplier using ValidationTestBuilder")
    void orElseGetValidatesNullSupplier() {
      ValidationTestBuilder.create()
          .assertFunctionNull(() -> nothingInstance.orElseGet(null), "otherSupplier", OR_ELSE_GET)
          .execute();
    }

    @Test
    @DisplayName("orElseGet() doesn't validate null supplier for Just")
    void orElseGetDoesNotValidateNullSupplierForJust() {
      assertThatCode(() -> justInstance.orElseGet(null)).doesNotThrowAnyException();
      assertThat(justInstance.orElseGet(null)).isEqualTo(justValue);
    }
  }

  @Nested
  @DisplayName("fold - Complete Validation")
  @SuppressWarnings("DataFlowIssue") // null passed to @NonNull fold to verify handling
  class FoldTests {

    @Test
    @DisplayName("fold() applies justMapper for Just without calling the supplier")
    void foldAppliesJustMapperForJust() {
      AtomicBoolean supplierCalled = new AtomicBoolean(false);
      Supplier<String> trackingSupplier =
          () -> {
            supplierCalled.set(true);
            return "none";
          };

      assertThat(justInstance.fold(trackingSupplier, value -> "got " + value))
          .isEqualTo("got " + justValue);
      assertThat(supplierCalled).isFalse();
    }

    @Test
    @DisplayName("fold() returns the supplier's result for Nothing without calling justMapper")
    void foldCallsSupplierForNothing() {
      AtomicBoolean mapperCalled = new AtomicBoolean(false);
      Function<String, String> trackingMapper =
          value -> {
            mapperCalled.set(true);
            return "got " + value;
          };

      assertThat(nothingInstance.fold(() -> "none", trackingMapper)).isEqualTo("none");
      assertThat(mapperCalled).isFalse();
    }

    @Test
    @DisplayName("fold() keeps a null from justMapper rather than calling the supplier")
    void foldKeepsANullFromJustMapper() {
      assertThat(justInstance.<@Nullable String>fold(() -> "none", _ -> null)).isNull();
    }

    @Test
    @DisplayName("fold() validates null arguments using ValidationTestBuilder")
    void foldValidatesNullArguments() {
      ValidationTestBuilder.create()
          .assertFunctionNull(
              () -> justInstance.fold(null, value -> value), "nothingSupplier", FOLD)
          .assertFunctionNull(() -> nothingInstance.fold(() -> "none", null), "justMapper", FOLD)
          .execute();
    }
  }

  @Nested
  @DisplayName("Map Method - Comprehensive Testing")
  @SuppressWarnings("DataFlowIssue") // null mapper / null-returning mapper exercise map's handling
  class MapMethodTests {

    @Test
    @DisplayName("map() applies function to Just values")
    void mapAppliesFunctionToJust() {
      Maybe<Integer> result = justInstance.map(String::length);
      assertThatMaybe(result).isJust().hasValue(justValue.length());

      Maybe<List<Character>> listResult =
          justInstance.map(s -> s.chars().mapToObj(c -> (char) c).toList());
      assertThatMaybe(listResult)
          .isJust()
          .hasValueSatisfying(l -> assertThat(l).hasSize(justValue.length()));

      Maybe<String> nullResult = justInstance.map(_ -> null);
      assertThatMaybe(nullResult).isNothing();
    }

    @Test
    @DisplayName("map() preserves Nothing instances unchanged")
    void mapPreservesNothingInstances() {
      Maybe<Integer> result = nothingInstance.map(String::length);
      assertThat((Object) result).isSameAs(nothingInstance);

      Maybe<List<String>> complexResult = nothingInstance.map(s -> List.of(s, s.toUpperCase()));
      assertThat((Object) complexResult).isSameAs(nothingInstance);
    }

    @Test
    @DisplayName("map() validates null mapper using ValidationTestBuilder")
    void mapValidatesNullMapper() {
      ValidationTestBuilder.create()
          .assertMapperNull(() -> justInstance.map(null), "mapper", Operation.MAP)
          .assertMapperNull(() -> nothingInstance.map(null), "mapper", Operation.MAP)
          .execute();
    }

    @Test
    @DisplayName("map() handles exception propagation and chaining")
    void mapHandlesExceptionPropagation() {
      RuntimeException testException = new RuntimeException("Test exception: map test");
      Function<String, Integer> throwingMapper = TestFunctions.throwingFunction(testException);

      assertThatThrownBy(() -> justInstance.map(throwingMapper)).isSameAs(testException);

      Maybe<Integer> nothingResult = nothingInstance.map(throwingMapper);
      assertThat((Object) nothingResult).isSameAs(nothingInstance);

      Maybe<String> start = Maybe.just("hello");
      Maybe<String> chainResult =
          start.map(String::toUpperCase).map(s -> s + "!").map(s -> s.repeat(2));
      assertThatMaybe(chainResult).isJust().hasValue("HELLO!HELLO!");

      Maybe<String> nothingStart = Maybe.nothing();
      Maybe<String> nothingChainResult =
          nothingStart.map(String::toUpperCase).map(s -> s + "!").map(s -> s.repeat(2));
      assertThatMaybe(nothingChainResult).isNothing();
    }

    @Test
    @DisplayName("map() handles null-returning functions")
    void mapHandlesNullReturningFunctions() {
      Function<String, Integer> nullReturningMapper = TestFunctions.nullReturningFunction();
      Maybe<Integer> result = justInstance.map(nullReturningMapper);
      assertThatMaybe(result).isNothing();
    }
  }

  @Nested
  @DisplayName("FlatMap Method - Comprehensive Monadic Testing")
  @SuppressWarnings(
      "DataFlowIssue") // null mapper / null-returning mapper exercise flatMap handling
  class FlatMapMethodTests {

    @Test
    @DisplayName("flatMap() applies function to Just values")
    void flatMapAppliesFunctionToJust() {
      Function<String, Maybe<Integer>> mapper = s -> Maybe.just(s.length());
      Maybe<Integer> result = justInstance.flatMap(mapper);
      assertThatMaybe(result).isJust().hasValue(justValue.length());

      Function<String, Maybe<Integer>> nothingMapper = _ -> Maybe.nothing();
      Maybe<Integer> nothingResult = justInstance.flatMap(nothingMapper);
      assertThatMaybe(nothingResult).isNothing();
    }

    @Test
    @DisplayName("flatMap() preserves Nothing instances unchanged")
    void flatMapPreservesNothingInstances() {
      Function<String, Maybe<Integer>> mapper = s -> Maybe.just(s.length());
      Maybe<Integer> result = nothingInstance.flatMap(mapper);
      assertThat((Object) result).isSameAs(nothingInstance);
    }

    @Test
    @DisplayName("flatMap() validates parameters using ValidationTestBuilder")
    void flatMapValidatesParameters() {
      ValidationTestBuilder.create()
          .assertFlatMapperNull(() -> justInstance.flatMap(null), "mapper", FLAT_MAP)
          .assertFlatMapperNull(() -> nothingInstance.flatMap(null), "mapper", FLAT_MAP)
          .execute();
    }

    @Test
    @DisplayName("flatMap() validates non-null results")
    void flatMapValidatesNonNullResults() {
      Function<String, Maybe<Integer>> nullReturningMapper = _ -> null;
      assertThatThrownBy(() -> justInstance.flatMap(nullReturningMapper))
          .isInstanceOf(KindUnwrapException.class)
          .hasMessageContaining("flatMap returned null");
    }

    @Test
    @DisplayName("flatMap() supports complex chaining patterns")
    void flatMapSupportsComplexChaining() {
      Maybe<Integer> start = Maybe.just(10);
      Maybe<String> result =
          start
              .flatMap(i -> Maybe.just(i * 2))
              .flatMap(i -> Maybe.just("Value: " + i))
              .flatMap(s -> Maybe.just(s.toUpperCase()));
      assertThatMaybe(result).isJust().hasValue("VALUE: 20");

      Maybe<String> failureResult =
          start
              .flatMap(i -> Maybe.just(i * 2))
              .flatMap(_ -> Maybe.nothing())
              .flatMap(_ -> Maybe.just("Should not reach"));
      assertThatMaybe(failureResult).isNothing();

      Maybe<Integer> mixedResult =
          start.map(i -> i + 5).flatMap(i -> Maybe.just(i * 2)).map(i -> i - 10);
      assertThatMaybe(mixedResult).isJust().hasValue(20);
    }

    @Test
    @DisplayName("flatMap() handles exception propagation")
    void flatMapHandlesExceptionPropagation() {
      RuntimeException testException = new RuntimeException("Test exception: flatMap test");
      Function<String, Maybe<Integer>> throwingMapper =
          TestFunctions.throwingFunction(testException);

      assertThatThrownBy(() -> justInstance.flatMap(throwingMapper)).isSameAs(testException);

      Maybe<Integer> nothingResult = nothingInstance.flatMap(throwingMapper);
      assertThat((Object) nothingResult).isSameAs(nothingInstance);
    }
  }

  @Nested
  @DisplayName("toEither Method - Conversion Testing")
  @SuppressWarnings("DataFlowIssue") // null supplier passed to toEither to verify rejection
  class ToEitherMethodTests {

    private final String errorMessage = "Value was not present";

    @Test
    @DisplayName("toEither(L) returns Right for Just instances")
    void toEitherReturnsRightForJust() {
      Either<String, String> result = justInstance.toEither(errorMessage);
      assertThat(result.isRight()).isTrue();
      assertThat(result.getRight()).isEqualTo(justValue);
    }

    @Test
    @DisplayName("toEither(L) returns Left for Nothing instances")
    void toEitherReturnsLeftForNothing() {
      Either<String, String> result = nothingInstance.toEither(errorMessage);
      assertThat(result.isLeft()).isTrue();
      assertThat(result.getLeft()).isEqualTo(errorMessage);
    }

    @Test
    @DisplayName("toEither refuses a null left value, even on a Just")
    void toEitherRefusesANullLeftValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> nothingInstance.toEither((String) null))
          .withMessage("Maybe.toEither error cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> justInstance.toEither((String) null))
          .withMessage("Maybe.toEither error cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> nothingInstance.toEither(() -> null))
          .withMessage("leftSupplier must not return null");
    }

    @Test
    @DisplayName("toEither(Supplier) returns Right for Just without calling supplier")
    void toEitherSupplierReturnsRightForJustWithoutCallingSupplier() {
      AtomicBoolean supplierCalled = new AtomicBoolean(false);
      Supplier<String> trackingSupplier =
          () -> {
            supplierCalled.set(true);
            return errorMessage;
          };

      Either<String, String> result = justInstance.toEither(trackingSupplier);
      assertThat(result.isRight()).isTrue();
      assertThat(result.getRight()).isEqualTo(justValue);
      assertThat(supplierCalled).isFalse();
    }

    @Test
    @DisplayName("toEither(Supplier) returns Left for Nothing and calls supplier")
    void toEitherSupplierReturnsLeftForNothingAndCallsSupplier() {
      AtomicBoolean supplierCalled = new AtomicBoolean(false);
      Supplier<String> trackingSupplier =
          () -> {
            supplierCalled.set(true);
            return errorMessage;
          };

      Either<String, String> result = nothingInstance.toEither(trackingSupplier);
      assertThat(result.isLeft()).isTrue();
      assertThat(result.getLeft()).isEqualTo(errorMessage);
      assertThat(supplierCalled).isTrue();
    }

    @Test
    @DisplayName("toEither(Supplier) validates null supplier for Nothing")
    void toEitherSupplierValidatesNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> nothingInstance.toEither((Supplier<String>) null))
          .withMessageContaining("leftSupplier");
    }

    @Test
    @DisplayName(
        "toEither(Supplier) refuses a null supplier even for Just, as a bare null picks it")
    void toEitherSupplierRefusesANullSupplierForJust() {
      assertThatNullPointerException()
          .isThrownBy(() -> justInstance.toEither((Supplier<String>) null))
          .withMessageContaining("leftSupplier");
      assertThatNullPointerException()
          .isThrownBy(() -> justInstance.toEither(null))
          .withMessageContaining("leftSupplier");
    }

    @Test
    @DisplayName("toEither works with different types")
    void toEitherWorksWithDifferentTypes() {
      Maybe<Integer> justInt = Maybe.just(42);
      Either<Exception, Integer> result = justInt.toEither(new RuntimeException("missing"));
      assertThat(result.isRight()).isTrue();
      assertThat(result.getRight()).isEqualTo(42);

      Maybe<Integer> nothingInt = Maybe.nothing();
      RuntimeException error = new RuntimeException("missing value");
      Either<Exception, Integer> leftResult = nothingInt.toEither(error);
      assertThat(leftResult.isLeft()).isTrue();
      assertThat(leftResult.getLeft()).isSameAs(error);
    }

    @Test
    @DisplayName("toEither integrates with Either operations")
    void toEitherIntegratesWithEitherOperations() {
      // Test that the returned Either can be used with Either's operations
      Either<String, String> result =
          justInstance
              .toEither(errorMessage)
              .map(String::toUpperCase)
              .mapLeft(err -> "ERROR: " + err);

      assertThat(result.isRight()).isTrue();
      assertThat(result.getRight()).isEqualTo(justValue.toUpperCase());

      Either<String, String> nothingResult =
          nothingInstance
              .toEither(errorMessage)
              .map(String::toUpperCase)
              .mapLeft(err -> "ERROR: " + err);

      assertThat(nothingResult.isLeft()).isTrue();
      assertThat(nothingResult.getLeft()).isEqualTo("ERROR: " + errorMessage);
    }
  }

  @Nested
  @DisplayName("fromEither")
  @SuppressWarnings("DataFlowIssue") // null passed deliberately to verify rejection
  class FromEither {

    @Test
    @DisplayName("fromEither() converts Right to Just")
    void fromEitherRightToJust() {
      assertThatMaybe(Maybe.fromEither(Either.<String, Integer>right(42))).isJust().hasValue(42);
    }

    @Test
    @DisplayName("fromEither() converts Left to Nothing")
    void fromEitherLeftToNothing() {
      assertThatMaybe(Maybe.fromEither(Either.<String, Integer>left("error"))).isNothing();
    }

    @Test
    @DisplayName("fromEither() rejects null")
    void fromEitherRejectsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Maybe.fromEither(null))
          .withMessage("either for fromEither cannot be null");
    }

    @Test
    @DisplayName("fromEither() round-trips through toEither()")
    void fromEitherRoundTripsWithToEither() {
      Maybe<Integer> just = Maybe.just(42);
      Maybe<Integer> nothing = Maybe.nothing();

      assertThat(Maybe.fromEither(just.toEither("absent"))).isEqualTo(just);
      assertThat(Maybe.fromEither(nothing.toEither("absent"))).isEqualTo(nothing);
    }
  }

  @Nested
  @DisplayName("JDK Bridges - toOptional and stream")
  class JdkBridgeTests {

    @Test
    @DisplayName("toOptional() carries the value across and round-trips with fromOptional()")
    void toOptionalRoundTripsWithFromOptional() {
      assertThat(justInstance.toOptional()).contains(justValue);
      assertThat(nothingInstance.toOptional()).isEmpty();

      assertThatMaybe(Maybe.fromOptional(justInstance.toOptional())).isJust().hasValue(justValue);
      assertThatMaybe(Maybe.fromOptional(nothingInstance.toOptional())).isNothing();
      assertThat(Maybe.fromOptional(Optional.of("back")).toOptional())
          .isEqualTo(Optional.of("back"));
      assertThat(Maybe.fromOptional(Optional.<String>empty()).toOptional()).isEmpty();
    }

    @Test
    @DisplayName("stream() renders Just as one element and Nothing as empty")
    void streamRendersPresenceAsLength() {
      assertThat(justInstance.stream()).containsExactly(justValue);
      assertThat(nothingInstance.stream()).isEmpty();
    }

    @Test
    @DisplayName("a stream of Maybes flattens to its present values")
    void streamOfMaybesFlattensToPresentValues() {
      List<String> present =
          Stream.of(Maybe.just("a"), Maybe.<String>nothing(), Maybe.just("b"))
              .flatMap(Maybe::stream)
              .toList();

      assertThat(present).containsExactly("a", "b");
    }
  }

  @Nested
  @DisplayName("ToString and Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("toString() provides meaningful representations")
    void toStringProvidesMeaningfulRepresentations() {
      assertThat(justInstance.toString()).isEqualTo("Just(" + justValue + ")");
      assertThat(nothingInstance.toString()).isEqualTo("Nothing");

      Maybe<List<String>> complexJust = Maybe.just(List.of("a", "b"));
      assertThat(complexJust.toString()).isEqualTo("Just([a, b])");
    }

    @Test
    @DisplayName("equals() and hashCode() work correctly")
    void equalsAndHashCodeWorkCorrectly() {
      Maybe<String> anotherJust = Maybe.just(justValue);
      assertThat(justInstance).isEqualTo(anotherJust);
      assertThat(justInstance.hashCode()).isEqualTo(anotherJust.hashCode());

      assertThat(justInstance).isNotEqualTo(nothingInstance);
      assertThat(justInstance).isNotEqualTo(Maybe.just("different"));

      Maybe<String> anotherNothing = Maybe.nothing();
      assertThat(nothingInstance).isEqualTo(anotherNothing);
      assertThat(nothingInstance).isSameAs(anotherNothing);
      assertThat(nothingInstance.hashCode()).isEqualTo(anotherNothing.hashCode());
    }
  }

  @Nested
  @DisplayName("Advanced Usage Patterns")
  class AdvancedUsagePatterns {

    @Test
    @DisplayName("Maybe as functor maintains structure")
    void maybeAsFunctorMaintainsStructure() {
      Maybe<Integer> start = Maybe.just(5);
      Maybe<Double> result = start.map(i -> i * 2.0).map(d -> d + 0.5).map(Math::sqrt);

      assertThatMaybe(result)
          .isJust()
          .hasValueSatisfying(d -> assertThat(d).isCloseTo(Math.sqrt(10.5), within(0.001)));
    }

    @Test
    @DisplayName("Maybe for railway-oriented programming")
    void maybeForRailwayOrientedProgramming() {
      Function<String, Maybe<Integer>> parseInteger =
          s -> {
            try {
              return Maybe.just(Integer.parseInt(s));
            } catch (NumberFormatException e) {
              return Maybe.nothing();
            }
          };

      Function<Integer, Maybe<Double>> squareRoot =
          i -> i < 0 ? Maybe.nothing() : Maybe.just(Math.sqrt(i));

      Function<Double, Maybe<String>> formatResult =
          d -> d > 100 ? Maybe.nothing() : Maybe.just(String.format(Locale.ROOT, "%.2f", d));

      Maybe<String> success =
          Maybe.just("16").flatMap(parseInteger).flatMap(squareRoot).flatMap(formatResult);
      assertThatMaybe(success).isJust().hasValue("4.00");

      Maybe<String> parseFailure =
          Maybe.just("not-a-number")
              .flatMap(parseInteger)
              .flatMap(squareRoot)
              .flatMap(formatResult);
      assertThatMaybe(parseFailure).isNothing();

      Maybe<String> negativeFailure =
          Maybe.just("-4").flatMap(parseInteger).flatMap(squareRoot).flatMap(formatResult);
      assertThatMaybe(negativeFailure).isNothing();
    }

    @Test
    @DisplayName("Maybe pattern matching with expressions")
    void maybePatternMatchingWithExpressions() {
      Function<Maybe<Integer>, String> processMaybe =
          maybe ->
              switch (maybe) {
                case Just<Integer>(var value) -> "Just: " + value;
                case Nothing<Integer> _ -> "Nothing";
              };

      assertThat(processMaybe.apply(Maybe.just(42))).isEqualTo("Just: 42");
      assertThat(processMaybe.apply(Maybe.nothing())).isEqualTo("Nothing");

      Maybe<Maybe<Integer>> nested = Maybe.just(Maybe.just(42));
      String nestedResult =
          switch (nested) {
            case Just<Maybe<Integer>>(var inner) ->
                switch (inner) {
                  case Just<Integer>(var value) -> "Nested value: " + value;
                  case Nothing<Integer> _ -> "Inner nothing";
                };
            case Nothing<Maybe<Integer>> _ -> "Outer nothing";
          };
      assertThat(nestedResult).isEqualTo("Nested value: 42");
    }
  }

  @Nested
  @DisplayName("Performance and Memory Characteristics")
  class PerformanceAndMemoryTests {

    @Test
    @DisplayName("Maybe operations complete in reasonable time")
    void maybeOperationsCompleteInReasonableTime() {
      Maybe<Integer> test = Maybe.just(42);

      // Verify operations complete without hanging (generous timeout)
      // Use JMH benchmarks in hkj-benchmarks module for precise performance measurement
      assertTimeoutPreemptively(
          Duration.ofSeconds(2),
          () -> {
            for (int i = 0; i < 100_000; i++) {
              test.map(x -> x + 1).flatMap(x -> Maybe.just(x * 2)).isJust();
            }
          },
          "Maybe operations should complete within reasonable time");
    }

    @Test
    @DisplayName("Nothing instances are reused efficiently")
    void nothingInstancesAreReusedEfficiently() {
      Maybe<String> nothing = Maybe.nothing();

      Maybe<Integer> mapped = nothing.map(String::length);
      assertThat((Object) mapped).isSameAs(nothing);

      Maybe<Boolean> multiMapped = nothing.map(String::length).map(len -> len > 0).map(b -> !b);
      assertThat((Object) multiMapped).isSameAs(nothing);

      Maybe<Integer> flatMapped = nothing.flatMap(s -> Maybe.just(s.length()));
      assertThat((Object) flatMapped).isSameAs(nothing);
    }

    @Test
    @DisplayName("Memory usage is reasonable for large chains")
    void memoryUsageIsReasonableForLargeChains() {
      Maybe<Integer> result = Maybe.just(1);
      for (int i = 0; i < 1000; i++) {
        final int increment = i;
        result = result.map(x -> x + increment);
      }

      assertThatMaybe(result).isJust().hasValue(1 + (999 * 1000) / 2);

      Maybe<Integer> nothingStart = Maybe.nothing();
      Maybe<Integer> nothingResult = nothingStart;
      for (int i = 0; i < 1000; i++) {
        int finalI = i;
        nothingResult = nothingResult.map(x -> x + finalI);
      }

      assertThat(nothingResult).isSameAs(nothingStart);
    }
  }

  @Nested
  @DisplayName("Edge Cases and Boundary Conditions")
  class EdgeCasesTests {

    @Test
    @DisplayName("Maybe handles extreme values correctly")
    void maybeHandlesExtremeValuesCorrectly() {
      String largeString = "x".repeat(10000);
      Maybe<String> largeJust = Maybe.just(largeString);
      assertThatMaybe(largeJust.map(String::length)).isJust().hasValue(10000);

      Maybe<Integer> maxInt = Maybe.just(Integer.MAX_VALUE);
      Maybe<Long> promoted = maxInt.map(i -> i.longValue() + 1);
      assertThatMaybe(promoted).isJust().hasValue((long) Integer.MAX_VALUE + 1);

      Maybe<Maybe<Maybe<Integer>>> tripleNested = Maybe.just(Maybe.just(Maybe.just(42)));
      Maybe<Integer> flattened =
          tripleNested.flatMap(inner -> inner.flatMap(innerInner -> innerInner));
      assertThatMaybe(flattened).isJust().hasValue(42);
    }

    @Test
    @DisplayName("Maybe operations are stack-safe for deep recursion")
    void maybeOperationsAreStackSafe() {
      Maybe<Integer> start = Maybe.just(0);

      Maybe<Integer> result = start;
      for (int i = 0; i < 10000; i++) {
        result = result.map(x -> x + 1);
      }
      assertThatMaybe(result).isJust().hasValue(10000);

      Maybe<Integer> flatMapResult = start;
      for (int i = 0; i < 1000; i++) {
        flatMapResult = flatMapResult.flatMap(x -> Maybe.just(x + 1));
      }
      assertThatMaybe(flatMapResult).isJust().hasValue(1000);
    }

    @Test
    @DisplayName("Maybe maintains referential transparency")
    void maybeMaintainsReferentialTransparency() {
      Maybe<Integer> maybe = Maybe.just(42);
      Function<Integer, String> transform = i -> "value:" + i;

      Maybe<String> result1 = maybe.map(transform);
      Maybe<String> result2 = maybe.map(transform);

      assertThat(result1).isEqualTo(result2);
      assertThat(result1.get()).isEqualTo(result2.get());

      Maybe<String> flatMapResult1 = maybe.flatMap(i -> Maybe.just("flat:" + i));
      Maybe<String> flatMapResult2 = maybe.flatMap(i -> Maybe.just("flat:" + i));

      assertThat(flatMapResult1).isEqualTo(flatMapResult2);
    }
  }
}
