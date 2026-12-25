// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.maybe.Maybe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for MaybePath.
 *
 * <p>Tests cover factory methods, Composable/Combinable/Chainable/Recoverable operations, utility
 * methods, and object methods.
 */
@DisplayName("MaybePath<A> Complete Test Suite")
class MaybePathTest {

  private static final String TEST_VALUE = "test";
  private static final Integer TEST_INT = 42;

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.just() creates MaybePath with value")
    void pathJustCreatesMaybePathWithValue() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThat(path.run().isJust()).isTrue();
      assertThat(path.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.nothing() creates empty MaybePath")
    void pathNothingCreatesEmptyMaybePath() {
      MaybePath<String> path = Path.nothing();

      assertThat(path.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("Path.maybe() creates MaybePath from Maybe")
    void pathMaybeCreatesMaybePathFromMaybe() {
      Maybe<String> just = Maybe.just(TEST_VALUE);
      Maybe<String> nothing = Maybe.nothing();

      MaybePath<String> justPath = Path.maybe(just);
      MaybePath<String> nothingPath = Path.maybe(nothing);

      assertThat(justPath.run().isJust()).isTrue();
      assertThat(justPath.run().get()).isEqualTo(TEST_VALUE);
      assertThat(nothingPath.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("Path.just() validates non-null")
    void pathJustValidatesNonNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.just(null))
          .withMessageContaining("value cannot be null");
    }

    @Test
    @DisplayName("Path.maybe() with nullable value creates Just for non-null")
    void pathMaybeNullableCreatesJustForNonNull() {
      String value = "hello";
      MaybePath<String> path = Path.maybe(value);

      assertThat(path.run().isJust()).isTrue();
      assertThat(path.run().get()).isEqualTo("hello");
    }

    @Test
    @DisplayName("Path.maybe() with nullable value creates Nothing for null")
    void pathMaybeNullableCreatesNothingForNull() {
      String value = null;
      MaybePath<String> path = Path.maybe(value);

      assertThat(path.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("Path.maybe() with an Optional holds the value, not the Optional")
    void pathMaybeOptionalHoldsTheValue() {
      Optional<String> found = Optional.of(TEST_VALUE);
      Optional<String> missing = Optional.empty();

      MaybePath<String> foundPath = Path.maybe(found);
      MaybePath<String> missingPath = Path.maybe(missing);

      assertThat(foundPath.run()).isEqualTo(Maybe.just(TEST_VALUE));
      assertThat(missingPath.run()).isEqualTo(Maybe.nothing());
    }

    @Test
    @DisplayName("Path.maybe() with var and an Optional infers the value's type")
    void pathMaybeOptionalInfersTheValueType() {
      var path = Path.maybe(Optional.of(TEST_VALUE));

      assertThat(path.map(String::length).run()).isEqualTo(Maybe.just(TEST_VALUE.length()));
    }

    @Test
    @DisplayName("Path.maybe() refuses a null Optional")
    void pathMaybeRefusesANullOptional() {
      Optional<String> missing = null;

      assertThatNullPointerException()
          .isThrownBy(() -> Path.maybe(missing))
          .withMessageContaining("optional must not be null");
    }
  }

  @Nested
  @DisplayName("Run and Getter Methods")
  class RunAndGetterMethodsTests {

    @Test
    @DisplayName("run() returns underlying Maybe")
    void runReturnsUnderlyingMaybe() {
      MaybePath<String> justPath = Path.just(TEST_VALUE);
      MaybePath<String> nothingPath = Path.nothing();

      assertThat(justPath.run()).isInstanceOf(Maybe.class);
      assertThat(justPath.run().get()).isEqualTo(TEST_VALUE);
      assertThat(nothingPath.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("getOrElse() returns value for Just")
    void getOrElseReturnsValueForJust() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThat(path.getOrElse("default")).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("getOrElse() returns default for Nothing")
    void getOrElseReturnsDefaultForNothing() {
      MaybePath<String> path = Path.nothing();

      assertThat(path.getOrElse("default")).isEqualTo("default");
    }

    @Test
    @DisplayName("getOrElse() rejects a null default for Just and for Nothing")
    void getOrElseRejectsNullDefault() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.just(TEST_VALUE).getOrElse(null))
          .withMessage("defaultValue must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String>nothing().getOrElse(null))
          .withMessage("defaultValue must not be null");
    }

    @Test
    @DisplayName("getOrElseGet() returns value for Just without calling supplier")
    void getOrElseGetReturnsValueForJustWithoutCallingSupplier() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      String result =
          path.getOrElseGet(
              () -> {
                called.set(true);
                return "default";
              });

      assertThat(result).isEqualTo(TEST_VALUE);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("getOrElseGet() calls supplier for Nothing")
    void getOrElseGetCallsSupplierForNothing() {
      MaybePath<String> path = Path.nothing();
      AtomicBoolean called = new AtomicBoolean(false);

      String result =
          path.getOrElseGet(
              () -> {
                called.set(true);
                return "default";
              });

      assertThat(result).isEqualTo("default");
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("getOrElseGet() refuses a supplier that returns null for Nothing")
    void getOrElseGetRefusesNullFromSupplierForNothing() {
      MaybePath<String> path = Path.nothing();

      assertThatNullPointerException()
          .isThrownBy(() -> path.getOrElseGet(() -> null))
          .withMessage("supplier must not return null");
    }

    @Test
    @DisplayName("fold() applies justMapper for Just without calling supplier")
    void foldAppliesMapperForJust() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      String result =
          path.fold(
              () -> {
                called.set(true);
                return "default";
              },
              s -> "got " + s);

      assertThat(result).isEqualTo("got " + TEST_VALUE);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("fold() returns the supplier's result for Nothing without calling justMapper")
    void foldCallsSupplierForNothing() {
      MaybePath<String> path = Path.nothing();
      AtomicBoolean mapperCalled = new AtomicBoolean(false);

      String result =
          path.fold(
              () -> "default",
              s -> {
                mapperCalled.set(true);
                return "got " + s;
              });

      assertThat(result).isEqualTo("default");
      assertThat(mapperCalled).isFalse();
    }

    @Test
    @DisplayName("fold() validates null arguments")
    @SuppressWarnings("DataFlowIssue") // null passed to @NonNull fold to verify handling
    void foldValidatesNullArguments() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.fold(null, s -> s))
          .withMessage("nothingSupplier must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.fold(() -> "default", null))
          .withMessage("justMapper must not be null");
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value for Just")
    void mapTransformsValueForJust() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      MaybePath<Integer> result = path.map(String::length);

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(TEST_VALUE.length());
    }

    @Test
    @DisplayName("map() preserves Nothing")
    void mapPreservesNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<Integer> result = path.map(String::length);

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      MaybePath<String> path = Path.just("hello");

      MaybePath<String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> s.repeat(2));

      assertThat(result.run().get()).isEqualTo("HELLO!HELLO!");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      MaybePath<String> result = path.peek(v -> called.set(true));

      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("peek() does not call consumer for Nothing")
    void peekDoesNotCallConsumerForNothing() {
      MaybePath<String> path = Path.nothing();
      AtomicBoolean called = new AtomicBoolean(false);

      path.peek(v -> called.set(true));

      assertThat(called).isFalse();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations for Just")
    void viaChainsComputationsForJust() {
      MaybePath<String> path = Path.just("hello");

      MaybePath<Integer> result = path.via(s -> Path.just(s.length()));

      assertThat(result.run().get()).isEqualTo(5);
    }

    @Test
    @DisplayName("via() preserves Nothing")
    void viaPreservesNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<Integer> result = path.via(s -> Path.just(s.length()));

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("via() short-circuits on Nothing result")
    void viaShortCircuitsOnNothing() {
      MaybePath<String> path = Path.just("hello");

      MaybePath<Integer> result = path.via(s -> Path.<Integer>nothing()).via(i -> Path.just(i * 2));

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates non-null result")
    void viaValidatesNonNullResult() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(s -> null))
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() validates result is MaybePath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaValidatesResultType() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.right(s.length()))))
          .withMessageContaining(
              "Type mismatch in via(): expected MaybePath but mapper returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("via() names a VStreamPath result by its interface")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaNamesVStreamPathResult() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.vstreamOf(s.length()))))
          .withMessageContaining("expected MaybePath but mapper returned VStreamPath.");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      MaybePath<String> path = Path.just("hello");

      MaybePath<Integer> viaResult = path.via(s -> Path.just(s.length()));
      // flatMap returns the Chainable interface type, so cast to MaybePath to reach run()
      MaybePath<Integer> flatMapResult =
          (MaybePath<Integer>) path.flatMap(s -> Path.just(s.length()));
      assertThat(flatMapResult.run().get()).isEqualTo(viaResult.run().get());
    }

    @Test
    @DisplayName("then() sequences computations discarding value")
    void thenSequencesComputationsDiscardingValue() {
      MaybePath<String> path = Path.just("hello");
      AtomicBoolean firstExecuted = new AtomicBoolean(false);

      MaybePath<Integer> result = path.peek(v -> firstExecuted.set(true)).then(() -> Path.just(42));

      assertThat(result.run().get()).isEqualTo(42);
      assertThat(firstExecuted).isTrue();
    }

    @Test
    @DisplayName("then() preserves Nothing")
    void thenPreservesNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<Integer> result = path.then(() -> Path.just(42));

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("then() throws when supplier returns wrong type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenThrowsWhenSupplierReturnsWrongType() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.then(Mismatched.supplier(() -> Path.right(42))))
          .withMessageContaining(
              "Type mismatch in then(): expected MaybePath but supplier returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("then() names a VTaskPath result by its interface")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenNamesVTaskPathResult() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.then(Mismatched.supplier(() -> Path.vtaskPure(42))))
          .withMessageContaining("expected MaybePath but supplier returned VTaskPath.");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two Just values")
    void zipWithCombinesTwoJustValues() {
      MaybePath<String> first = Path.just("hello");
      MaybePath<Integer> second = Path.just(3);

      MaybePath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().get()).isEqualTo("hellohellohello");
    }

    @Test
    @DisplayName("zipWith() returns Nothing if first is Nothing")
    void zipWithReturnsNothingIfFirstIsNothing() {
      MaybePath<String> first = Path.nothing();
      MaybePath<Integer> second = Path.just(3);

      MaybePath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("zipWith() returns Nothing if second is Nothing")
    void zipWithReturnsNothingIfSecondIsNothing() {
      MaybePath<String> first = Path.just("hello");
      MaybePath<Integer> second = Path.nothing();

      MaybePath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(Path.just("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith3() combines three Just values")
    void zipWith3CombinesThreeJustValues() {
      MaybePath<String> first = Path.just("hello");
      MaybePath<String> second = Path.just(" ");
      MaybePath<String> third = Path.just("world");

      MaybePath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().get()).isEqualTo("hello world");
    }

    @Test
    @DisplayName(
        "zipWith() and zipWith3() give Nothing when the combiner returns null, as map() does")
    void zipWithGivesNothingForANullResult() {
      MaybePath<String> path = Path.just("a");

      assertThat(path.map(a -> null).run().isNothing()).isTrue();
      assertThat(path.zipWith(path, (a, b) -> null).run().isNothing()).isTrue();
      assertThat(path.zipWith3(path, path, (a, b, c) -> null).run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("zipWith() throws when given non-MaybePath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsWhenGivenNonMaybePath() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      EitherPath<String, Integer> eitherPath = Path.right(TEST_INT);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(eitherPath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected MaybePath but other was EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() returns Nothing if first is Nothing")
    void zipWith3ReturnsNothingIfFirstIsNothing() {
      MaybePath<String> first = Path.nothing();
      MaybePath<String> second = Path.just(" ");
      MaybePath<String> third = Path.just("world");

      MaybePath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("zipWith3() returns Nothing if second is Nothing")
    void zipWith3ReturnsNothingIfSecondIsNothing() {
      MaybePath<String> first = Path.just("hello");
      MaybePath<String> second = Path.nothing();
      MaybePath<String> third = Path.just("world");

      MaybePath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("zipWith3() returns Nothing if third is Nothing")
    void zipWith3ReturnsNothingIfThirdIsNothing() {
      MaybePath<String> first = Path.just("hello");
      MaybePath<String> second = Path.just(" ");
      MaybePath<String> third = Path.nothing();

      MaybePath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isNothing()).isTrue();
    }
  }

  @Nested
  @DisplayName("Recoverable Operations")
  class RecoverableOperationsTests {

    @Test
    @DisplayName("recover() provides fallback for Nothing")
    void recoverProvidesFallbackForNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<String> result = path.recover(unit -> "default");

      assertThat(result.run().get()).isEqualTo("default");
    }

    @Test
    @DisplayName("recover() preserves Just value")
    void recoverPreservesJustValue() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      MaybePath<String> result = path.recover(unit -> "default");

      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("recoverWith() provides fallback path for Nothing")
    void recoverWithProvidesFallbackPathForNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<String> result = path.recoverWith(unit -> Path.just("fallback"));

      assertThat(result.run().get()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("recoverWith() preserves Just value")
    void recoverWithPreservesJustValue() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      MaybePath<String> result = path.recoverWith(unit -> Path.just("fallback"));

      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("orElse() provides alternative path for Nothing")
    void orElseAlternativeForNothing() {
      MaybePath<String> path = Path.nothing();

      MaybePath<String> result = path.orElse(() -> Path.just("alternative"));

      assertThat(result.run().get()).isEqualTo("alternative");
    }

    @Test
    @DisplayName("orElse() preserves Just value")
    void orElsePreservesJustValue() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      MaybePath<String> result =
          path.orElse(
              () -> {
                called.set(true);
                return Path.just("alternative");
              });

      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("mapError() returns an EitherPath and skips the mapper on Just")
    void mapErrorReturnsEitherPath() {
      AtomicBoolean mapperCalled = new AtomicBoolean(false);

      EitherPath<String, String> justResult =
          Path.just(TEST_VALUE)
              .mapError(
                  unit -> {
                    mapperCalled.set(true);
                    return "error";
                  });

      assertThat(mapperCalled).isFalse();
      assertThat(justResult.run().isRight()).isTrue();
      assertThat(justResult.run().getRight()).isEqualTo(TEST_VALUE);
      assertThatNullPointerException()
          .isThrownBy(() -> Path.just(TEST_VALUE).mapError(null))
          .withMessage("mapper must not be null");
      assertThat(Path.just(TEST_VALUE).mapError(unit -> (String) null).run().getRight())
          .isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("mapError() then recover() receives the mapped error")
    @SuppressWarnings("unchecked")
    void mapErrorThenRecoverReceivesTheMappedError() {
      Recoverable<MaybePath<?>, Unit, Integer> absent = Path.nothing();
      AtomicReference<Object> mappedFrom = new AtomicReference<>();
      Recoverable<?, String, Integer> mapped =
          absent.mapError(
              unit -> {
                mappedFrom.set(unit);
                return "missing";
              });

      assertThat(mappedFrom).hasValue(Unit.INSTANCE);

      AtomicReference<String> recoveredFrom = new AtomicReference<>();
      Recoverable<?, String, Integer> recovered =
          mapped.recover(
              error -> {
                recoveredFrom.set(error);
                return error.length();
              });

      assertThat(recoveredFrom).hasValue("missing");
      assertThat(recovered).isInstanceOf(EitherPath.class);
      assertThat(((EitherPath<String, Integer>) recovered).run().isRight()).isTrue();
      assertThat(((EitherPath<String, Integer>) recovered).run().getRight()).isEqualTo(7);
    }

    @Test
    @DisplayName("recoverWith() throws when recovery returns wrong type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void recoverWithThrowsWhenRecoveryReturnsWrongType() {
      MaybePath<String> path = Path.nothing();

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.recoverWith(Mismatched.recovery(unit -> Path.right("fallback"))))
          .withMessageContaining(
              "Type mismatch in recoverWith(): expected MaybePath but recovery returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() throws when alternative returns wrong type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void orElseThrowsWhenAlternativeReturnsWrongType() {
      MaybePath<String> path = Path.nothing();

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.orElse(Mismatched.alternative(() -> Path.right("alternative"))))
          .withMessageContaining(
              "Type mismatch in orElse(): expected MaybePath but alternative returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Filter Operations")
  class FilterOperationsTests {

    @Test
    @DisplayName("filter() keeps value when predicate is true")
    void filterKeepsValueWhenPredicateIsTrue() {
      MaybePath<Integer> path = Path.just(10);

      MaybePath<Integer> result = path.filter(i -> i > 5);

      assertThat(result.run().get()).isEqualTo(10);
    }

    @Test
    @DisplayName("filter() returns Nothing when predicate is false")
    void filterReturnsNothingWhenPredicateIsFalse() {
      MaybePath<Integer> path = Path.just(10);

      MaybePath<Integer> result = path.filter(i -> i > 15);

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("filter() preserves Nothing")
    void filterPreservesNothing() {
      MaybePath<Integer> path = Path.nothing();

      MaybePath<Integer> result = path.filter(i -> i > 5);

      assertThat(result.run().isNothing()).isTrue();
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toEitherPath() converts Just to Right")
    void toEitherPathConvertsJustToRight() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      EitherPath<String, String> result = path.toEitherPath("error");

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toEitherPath() converts Nothing to Left with error")
    void toEitherPathConvertsNothingToLeftWithError() {
      MaybePath<String> path = Path.nothing();

      EitherPath<String, String> result = path.toEitherPath("error");

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo("error");
    }

    @Test
    @DisplayName("toTryPath() converts Just to Success")
    void toTryPathConvertsJustToSuccess() {
      MaybePath<String> path = Path.just(TEST_VALUE);

      TryPath<String> result = path.toTryPath(() -> new RuntimeException("error"));

      assertThat(result.run().isSuccess()).isTrue();
      assertThatTry(result.run()).hasValue(TEST_VALUE);
    }

    @Test
    @DisplayName("toTryPath() converts Nothing to Failure")
    void toTryPathConvertsNothingToFailure() {
      MaybePath<String> path = Path.nothing();
      RuntimeException error = new RuntimeException("error");

      TryPath<String> result = path.toTryPath(() -> error);

      assertThat(result.run().isFailure()).isTrue();
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("equals() works correctly")
    void equalsWorksCorrectly() {
      MaybePath<String> path1 = Path.just(TEST_VALUE);
      MaybePath<String> path2 = Path.just(TEST_VALUE);
      MaybePath<String> path3 = Path.just("different");
      MaybePath<String> nothing1 = Path.nothing();
      MaybePath<String> nothing2 = Path.nothing();

      assertThat(path1).isEqualTo(path2);
      assertThat(path1).isNotEqualTo(path3);
      assertThat(path1).isNotEqualTo(nothing1);
      assertThat(nothing1).isEqualTo(nothing2);
    }

    @Test
    @DisplayName("equals() returns true for same instance")
    void equalsReturnsTrueForSameInstance() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      assertThat(path.equals(path)).isTrue();
    }

    @Test
    @DisplayName("equals() returns false for non-MaybePath")
    void equalsReturnsFalseForNonMaybePath() {
      MaybePath<String> path = Path.just(TEST_VALUE);
      assertThat(path.equals("not a MaybePath")).isFalse();
      assertThat(path.equals(null)).isFalse();
      assertThat(path.equals(Path.right(TEST_VALUE))).isFalse();
    }

    @Test
    @DisplayName("hashCode() is consistent with equals")
    void hashCodeIsConsistentWithEquals() {
      MaybePath<String> path1 = Path.just(TEST_VALUE);
      MaybePath<String> path2 = Path.just(TEST_VALUE);

      assertThat(path1.hashCode()).isEqualTo(path2.hashCode());
    }

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      MaybePath<String> justPath = Path.just(TEST_VALUE);
      MaybePath<String> nothingPath = Path.nothing();

      assertThat(justPath.toString()).contains("MaybePath");
      assertThat(justPath.toString()).contains("Just");
      assertThat(nothingPath.toString()).contains("MaybePath");
      assertThat(nothingPath.toString()).contains("Nothing");
    }
  }

  @Nested
  @DisplayName("Complex Chaining Patterns")
  class ComplexChainingPatternsTests {

    @Test
    @DisplayName("Railway-oriented programming pattern")
    void railwayOrientedProgrammingPattern() {
      Function<String, MaybePath<Integer>> parseInteger =
          s -> {
            try {
              return Path.just(Integer.parseInt(s));
            } catch (NumberFormatException e) {
              return Path.nothing();
            }
          };

      Function<Integer, MaybePath<Double>> squareRoot =
          i -> i < 0 ? Path.nothing() : Path.just(Math.sqrt(i));

      MaybePath<Double> success = Path.just("16").via(parseInteger).via(squareRoot);

      assertThat(success.run().get()).isEqualTo(4.0);

      MaybePath<Double> parseFailure = Path.just("not-a-number").via(parseInteger).via(squareRoot);

      assertThat(parseFailure.run().isNothing()).isTrue();

      MaybePath<Double> negativeFailure = Path.just("-4").via(parseInteger).via(squareRoot);

      assertThat(negativeFailure.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("Combining multiple sources")
    void combiningMultipleSources() {
      MaybePath<String> firstName = Path.just("John");
      MaybePath<String> lastName = Path.just("Doe");
      MaybePath<Integer> age = Path.just(30);

      MaybePath<String> fullRecord =
          firstName.zipWith3(
              lastName, age, (first, last, a) -> String.format("%s %s, age %d", first, last, a));

      assertThat(fullRecord.run().get()).isEqualTo("John Doe, age 30");
    }

    @Test
    @DisplayName("Recovery with fallback chain")
    void recoveryWithFallbackChain() {
      MaybePath<String> primary = Path.nothing();
      MaybePath<String> secondary = Path.nothing();
      MaybePath<String> tertiary = Path.just("fallback");

      MaybePath<String> result = primary.orElse(() -> secondary).orElse(() -> tertiary);

      assertThat(result.run().get()).isEqualTo("fallback");
    }
  }
}
