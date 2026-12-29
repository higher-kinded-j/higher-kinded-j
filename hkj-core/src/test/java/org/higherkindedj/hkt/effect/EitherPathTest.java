// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadConfig;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Comprehensive test suite for EitherPath.
 *
 * <p>Tests cover factory methods, Composable/Combinable/Chainable/Recoverable operations, utility
 * methods, and object methods.
 */
@DisplayName("EitherPath<E, A> Complete Test Suite")
@SuppressWarnings({
  "error-type-mismatch",
  "path-type-mismatch"
}) // the erased error type is the behaviour under test / the mismatch is the behaviour under test
class EitherPathTest {

  private static final String TEST_VALUE = "test";
  private static final String TEST_ERROR = "error";
  private static final Integer TEST_INT = 42;

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.right() creates EitherPath with right value")
    void pathRightCreatesEitherPathWithRightValue() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);

      assertThat(path.run().isRight()).isTrue();
      assertThat(path.run().getRight()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("Path.left() creates EitherPath with left value")
    void pathLeftCreatesEitherPathWithLeftValue() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);

      assertThat(path.run().isLeft()).isTrue();
      assertThat(path.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("Path.either() creates EitherPath from Either")
    void pathEitherCreatesEitherPathFromEither() {
      Either<String, Integer> right = Either.right(TEST_INT);
      Either<String, Integer> left = Either.left(TEST_ERROR);

      EitherPath<String, Integer> rightPath = Path.either(right);
      EitherPath<String, Integer> leftPath = Path.either(left);

      assertThat(rightPath.run().isRight()).isTrue();
      assertThat(rightPath.run().getRight()).isEqualTo(TEST_INT);
      assertThat(leftPath.run().isLeft()).isTrue();
      assertThat(leftPath.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("Path.right() rejects a null value")
    void pathRightRejectsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, String>right(null))
          .withMessage("value must not be null");
    }

    @Test
    @DisplayName("Path.left() rejects a null error")
    void pathLeftRejectsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, String>left(null))
          .withMessage("error must not be null");
    }
  }

  @Nested
  @DisplayName("Run and Getter Methods")
  class RunAndGetterMethodsTests {

    @Test
    @DisplayName("run() returns underlying Either")
    void runReturnsUnderlyingEither() {
      EitherPath<String, Integer> rightPath = Path.right(TEST_INT);
      EitherPath<String, Integer> leftPath = Path.left(TEST_ERROR);

      assertThat(rightPath.run()).isInstanceOf(Either.class);
      assertThat(rightPath.run().getRight()).isEqualTo(TEST_INT);
      assertThat(leftPath.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("getOrElse() returns value for Right")
    void getOrElseReturnsValueForRight() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);

      assertThat(path.getOrElse(0)).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("getOrElse() returns default for Left")
    void getOrElseReturnsDefaultForLeft() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);

      assertThat(path.getOrElse(0)).isEqualTo(0);
    }

    @Test
    @DisplayName("getOrElse() rejects a null default for Right and for Left")
    void getOrElseRejectsNullDefault() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, Integer>right(TEST_INT).getOrElse(null))
          .withMessage("defaultValue must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, Integer>left(TEST_ERROR).getOrElse(null))
          .withMessage("defaultValue must not be null");
    }

    @Test
    @DisplayName("getOrElseGet() returns value for Right without calling supplier")
    void getOrElseGetReturnsValueForRightWithoutCallingSupplier() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);
      AtomicBoolean called = new AtomicBoolean(false);

      Integer result =
          path.getOrElseGet(
              () -> {
                called.set(true);
                return 0;
              });

      assertThat(result).isEqualTo(TEST_INT);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("getOrElseGet() calls supplier for Left")
    void getOrElseGetCallsSupplierForLeft() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);
      AtomicBoolean called = new AtomicBoolean(false);

      Integer result =
          path.getOrElseGet(
              () -> {
                called.set(true);
                return 0;
              });

      assertThat(result).isEqualTo(0);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("getOrElseGet() refuses a supplier that returns null for Left")
    void getOrElseGetRefusesNullFromSupplierForLeft() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.getOrElseGet(() -> null))
          .withMessage("supplier must not return null");
    }

    @Test
    @DisplayName("fold() applies appropriate function")
    void foldAppliesAppropriateFunction() {
      EitherPath<String, Integer> rightPath = Path.right(TEST_INT);
      EitherPath<String, Integer> leftPath = Path.left(TEST_ERROR);

      String rightResult = rightPath.fold(error -> "error: " + error, value -> "value: " + value);

      String leftResult = leftPath.fold(error -> "error: " + error, value -> "value: " + value);

      assertThat(rightResult).isEqualTo("value: 42");
      assertThat(leftResult).isEqualTo("error: error");
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value for Right")
    void mapTransformsValueForRight() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      EitherPath<String, Integer> result = path.map(String::length);

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE.length());
    }

    @Test
    @DisplayName("map() preserves Left")
    void mapPreservesLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, Integer> result = path.map(String::length);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      EitherPath<String, String> path = Path.right("hello");

      EitherPath<String, String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> s.repeat(2));

      assertThat(result.run().getRight()).isEqualTo("HELLO!HELLO!");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      EitherPath<String, String> result = path.peek(v -> called.set(true));

      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("peek() does not call consumer for Left")
    void peekDoesNotCallConsumerForLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);
      AtomicBoolean called = new AtomicBoolean(false);

      path.peek(v -> called.set(true));

      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("peekLeft() observes error without modifying")
    void peekLeftObservesErrorWithoutModifying() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);
      AtomicBoolean called = new AtomicBoolean(false);

      EitherPath<String, String> result = path.peekLeft(e -> called.set(true));

      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
      assertThat(called).isTrue();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations for Right")
    void viaChainsComputationsForRight() {
      EitherPath<String, String> path = Path.right("hello");

      EitherPath<String, Integer> result = path.via(s -> Path.right(s.length()));

      assertThat(result.run().getRight()).isEqualTo(5);
    }

    @Test
    @DisplayName("via() preserves Left")
    void viaPreservesLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, Integer> result = path.via(s -> Path.right(s.length()));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("via() short-circuits on Left result")
    void viaShortCircuitsOnLeft() {
      EitherPath<String, String> path = Path.right("hello");

      EitherPath<String, Integer> result =
          path.via(s -> Path.<String, Integer>left("failed")).via(i -> Path.right(i * 2));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo("failed");
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates non-null result")
    void viaValidatesNonNullResult() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(s -> null))
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() validates result is EitherPath")
    void viaValidatesResultType() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.just(s.length()))))
          .withMessageContaining(
              "Type mismatch in via(): expected EitherPath but mapper returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("then() sequences computations discarding value")
    void thenSequencesComputationsDiscardingValue() {
      EitherPath<String, String> path = Path.right("hello");
      AtomicBoolean firstExecuted = new AtomicBoolean(false);

      EitherPath<String, Integer> result =
          path.peek(v -> firstExecuted.set(true)).then(() -> Path.right(42));

      assertThat(result.run().getRight()).isEqualTo(42);
      assertThat(firstExecuted).isTrue();
    }

    @Test
    @DisplayName("then() preserves Left")
    void thenPreservesLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, Integer> result = path.then(() -> Path.right(42));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("then() throws when supplier returns wrong type")
    void thenThrowsWhenSupplierReturnsWrongType() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.then(Mismatched.supplier(() -> Path.just(42))))
          .withMessageContaining(
              "Type mismatch in then(): expected EitherPath but supplier returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two Right values")
    void zipWithCombinesTwoRightValues() {
      EitherPath<String, String> first = Path.right("hello");
      EitherPath<String, Integer> second = Path.right(3);

      EitherPath<String, String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().getRight()).isEqualTo("hellohellohello");
    }

    @Test
    @DisplayName("zipWith() returns Left if first is Left")
    void zipWithReturnsLeftIfFirstIsLeft() {
      EitherPath<String, String> first = Path.left("first error");
      EitherPath<String, Integer> second = Path.right(3);

      EitherPath<String, String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo("first error");
    }

    @Test
    @DisplayName("zipWith() returns Left if second is Left")
    void zipWithReturnsLeftIfSecondIsLeft() {
      EitherPath<String, String> first = Path.right("hello");
      EitherPath<String, Integer> second = Path.left("second error");

      EitherPath<String, String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo("second error");
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(Path.right("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith3() combines three Right values")
    void zipWith3CombinesThreeRightValues() {
      EitherPath<String, String> first = Path.right("hello");
      EitherPath<String, String> second = Path.right(" ");
      EitherPath<String, String> third = Path.right("world");

      EitherPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().getRight()).isEqualTo("hello world");
    }

    @Test
    @DisplayName("zipWith() throws when given non-EitherPath")
    void zipWithThrowsWhenGivenNonEitherPath() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);
      MaybePath<Integer> maybePath = Path.just(TEST_INT);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(maybePath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected EitherPath but other was MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() returns Left if first is Left")
    void zipWith3ReturnsLeftIfFirstIsLeft() {
      EitherPath<String, String> first = Path.left(TEST_ERROR);
      EitherPath<String, String> second = Path.right(" ");
      EitherPath<String, String> third = Path.right("world");

      EitherPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("zipWith3() returns Left if second is Left")
    void zipWith3ReturnsLeftIfSecondIsLeft() {
      EitherPath<String, String> first = Path.right("hello");
      EitherPath<String, String> second = Path.left(TEST_ERROR);
      EitherPath<String, String> third = Path.right("world");

      EitherPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }

    @Test
    @DisplayName("zipWith3() returns Left if third is Left")
    void zipWith3ReturnsLeftIfThirdIsLeft() {
      EitherPath<String, String> first = Path.right("hello");
      EitherPath<String, String> second = Path.right(" ");
      EitherPath<String, String> third = Path.left(TEST_ERROR);

      EitherPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_ERROR);
    }
  }

  @Nested
  @DisplayName("Recoverable Operations")
  class RecoverableOperationsTests {

    @Test
    @DisplayName("recover() provides fallback for Left")
    void recoverProvidesFallbackForLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, String> result = path.recover(error -> "recovered from: " + error);

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo("recovered from: error");
    }

    @Test
    @DisplayName("recover() preserves Right value")
    void recoverPreservesRightValue() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      EitherPath<String, String> result = path.recover(error -> "recovered");

      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("recoverWith() provides fallback path for Left")
    void recoverWithProvidesFallbackPathForLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, String> result = path.recoverWith(error -> Path.right("fallback"));

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("recoverWith() preserves Right value")
    void recoverWithPreservesRightValue() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      EitherPath<String, String> result = path.recoverWith(error -> Path.right("fallback"));

      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("orElse() provides alternative path for Left")
    void orElseAlternativeForLeft() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      EitherPath<String, String> result = path.orElse(() -> Path.right("alternative"));

      assertThat(result.run().getRight()).isEqualTo("alternative");
    }

    @Test
    @DisplayName("orElse() preserves Right value")
    void orElsePreservesRightValue() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      EitherPath<String, String> result =
          path.orElse(
              () -> {
                called.set(true);
                return Path.right("alternative");
              });

      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("mapError() transforms error type")
    void mapErrorTransformsErrorType() {
      EitherPath<String, String> path = Path.left("error message");

      EitherPath<Integer, String> result = path.mapError(String::length);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(13);
    }

    @Test
    @DisplayName("mapError() preserves Right value")
    void mapErrorPreservesRightValue() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      EitherPath<Integer, String> result = path.mapError(String::length);

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("bimap() transforms Left value via errorMapper")
    void bimapTransformsLeftViaErrorMapper() {
      EitherPath<String, Integer> path = Path.left("error message");

      EitherPath<Integer, String> result = path.bimap(String::length, n -> "v=" + n);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(13);
    }

    @Test
    @DisplayName("bimap() transforms Right value via successMapper")
    void bimapTransformsRightViaSuccessMapper() {
      EitherPath<String, Integer> path = Path.right(42);

      EitherPath<Integer, String> result = path.bimap(String::length, n -> "v=" + n);

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo("v=42");
    }

    @Test
    @DisplayName("bimap() leaves errorMapper unapplied when Right")
    void bimapDoesNotApplyErrorMapperOnRight() {
      AtomicBoolean errorMapperCalled = new AtomicBoolean(false);
      EitherPath<String, Integer> path = Path.right(42);

      path.bimap(
          e -> {
            errorMapperCalled.set(true);
            return e.length();
          },
          n -> n + 1);

      assertThat(errorMapperCalled).isFalse();
    }

    @Test
    @DisplayName("bimap() leaves successMapper unapplied when Left")
    void bimapDoesNotApplySuccessMapperOnLeft() {
      AtomicBoolean successMapperCalled = new AtomicBoolean(false);
      EitherPath<String, Integer> path = Path.left("boom");

      path.bimap(
          String::length,
          n -> {
            successMapperCalled.set(true);
            return n + 1;
          });

      assertThat(successMapperCalled).isFalse();
    }

    @Test
    @DisplayName("bimap() is equivalent to mapError().map()")
    void bimapIsEquivalentToMapErrorThenMap() {
      Function<String, Integer> lfn = String::length;
      Function<Integer, String> rfn = n -> "n=" + n;

      EitherPath<String, Integer> rightPath = Path.right(7);
      assertThat(rightPath.bimap(lfn, rfn).run()).isEqualTo(rightPath.mapError(lfn).map(rfn).run());

      EitherPath<String, Integer> leftPath = Path.left("failure");
      assertThat(leftPath.bimap(lfn, rfn).run()).isEqualTo(leftPath.mapError(lfn).map(rfn).run());
    }

    @Test
    @DisplayName("bimap() rejects null errorMapper")
    void bimapRejectsNullErrorMapper() {
      EitherPath<String, Integer> path = Path.right(1);
      assertThatNullPointerException()
          .isThrownBy(() -> path.bimap(null, Function.identity()))
          .withMessageContaining("errorMapper");
    }

    @Test
    @DisplayName("bimap() rejects null successMapper")
    void bimapRejectsNullSuccessMapper() {
      EitherPath<String, Integer> path = Path.right(1);
      assertThatNullPointerException()
          .isThrownBy(() -> path.bimap(Function.identity(), null))
          .withMessageContaining("successMapper");
    }

    @Test
    @DisplayName("recoverWith() throws when recovery returns wrong type")
    @SuppressWarnings("unchecked")
    void recoverWithThrowsWhenRecoveryReturnsWrongType() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      // Use raw types to bypass compile-time type checking and test runtime validation
      assertThatIllegalArgumentException()
          .isThrownBy(
              () -> {
                var rawPath = (EitherPath) path;
                rawPath.recoverWith(error -> Path.just("fallback"));
              })
          .withMessageContaining(
              "Type mismatch in recoverWith(): expected EitherPath but recovery returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() throws when alternative returns wrong type")
    @SuppressWarnings("unchecked")
    void orElseThrowsWhenAlternativeReturnsWrongType() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      // Use raw types to bypass compile-time type checking and test runtime validation
      assertThatIllegalArgumentException()
          .isThrownBy(
              () -> {
                var rawPath = (EitherPath) path;
                rawPath.orElse(() -> Path.just("alternative"));
              })
          .withMessageContaining(
              "Type mismatch in orElse(): expected EitherPath but alternative returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Ensure Operation")
  class EnsureOperationTests {

    @Test
    @DisplayName("ensure() returns a passing Right unchanged")
    void ensureReturnsPassingRightUnchanged() {
      EitherPath<String, Integer> path = Path.right(3);

      assertThat(path.ensure(n -> n > 0, n -> "not positive: " + n)).isSameAs(path);
    }

    @Test
    @DisplayName("ensure() turns a failing Right into a Left built from the value")
    void ensureTurnsFailingRightIntoLeft() {
      EitherPath<String, Integer> path = Path.right(-3);

      EitherPath<String, Integer> result = path.ensure(n -> n > 0, n -> "not positive: " + n);

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo("not positive: -3");
    }

    @Test
    @DisplayName("ensure() returns a Left unchanged and calls neither function")
    void ensureReturnsLeftUnchanged() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);
      AtomicBoolean called = new AtomicBoolean(false);

      EitherPath<String, Integer> result =
          path.ensure(
              n -> {
                called.set(true);
                return true;
              },
              n -> {
                called.set(true);
                return "unused";
              });

      assertThat(result).isSameAs(path);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("ensure() validates null test")
    void ensureValidatesNullTest() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);

      assertThatNullPointerException()
          .isThrownBy(() -> path.ensure(null, n -> "error"))
          .withMessage("test must not be null");
    }

    @Test
    @DisplayName("ensure() validates null onFail")
    void ensureValidatesNullOnFail() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);

      assertThatNullPointerException()
          .isThrownBy(() -> path.ensure(n -> true, null))
          .withMessage("onFail must not be null");
    }

    @Test
    @DisplayName("ensure() rejects an onFail that returns null")
    void ensureRejectsOnFailReturningNull() {
      EitherPath<String, Integer> path = Path.right(-3);

      assertThatNullPointerException()
          .isThrownBy(() -> path.ensure(n -> n > 0, n -> null))
          .withMessage("onFail must not return null");
    }
  }

  @Nested
  @DisplayName("Swap Operation")
  class SwapOperationTests {

    @Test
    @DisplayName("swap() converts Right to Left")
    void swapConvertsRightToLeft() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);

      EitherPath<Integer, String> result = path.swap();

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("swap() converts Left to Right")
    void swapConvertsLeftToRight() {
      EitherPath<String, Integer> path = Path.left(TEST_ERROR);

      EitherPath<Integer, String> result = path.swap();

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(TEST_ERROR);
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toMaybePath() converts Right to Just")
    void toMaybePathConvertsRightToJust() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toMaybePath() converts Left to Nothing")
    void toMaybePathConvertsLeftToNothing() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("toTryPath() converts Right to Success")
    void toTryPathConvertsRightToSuccess() {
      EitherPath<String, String> path = Path.right(TEST_VALUE);

      TryPath<String> result = path.toTryPath(RuntimeException::new);

      assertThat(result.run().isSuccess()).isTrue();
      assertThat(result.getOrElse("default")).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toTryPath() converts Left to Failure")
    void toTryPathConvertsLeftToFailure() {
      EitherPath<String, String> path = Path.left(TEST_ERROR);

      TryPath<String> result = path.toTryPath(RuntimeException::new);

      assertThat(result.run().isFailure()).isTrue();
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("equals() works correctly")
    void equalsWorksCorrectly() {
      EitherPath<String, Integer> path1 = Path.right(TEST_INT);
      EitherPath<String, Integer> path2 = Path.right(TEST_INT);
      EitherPath<String, Integer> path3 = Path.right(99);
      EitherPath<String, Integer> left1 = Path.left(TEST_ERROR);
      EitherPath<String, Integer> left2 = Path.left(TEST_ERROR);

      assertThat(path1).isEqualTo(path2);
      assertThat(path1).isNotEqualTo(path3);
      assertThat(path1).isNotEqualTo(left1);
      assertThat(left1).isEqualTo(left2);
    }

    @Test
    @DisplayName("equals() returns true for same instance")
    void equalsReturnsTrueForSameInstance() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);
      assertThat(path.equals(path)).isTrue();
    }

    @Test
    @DisplayName("equals() returns false for non-EitherPath")
    void equalsReturnsFalseForNonEitherPath() {
      EitherPath<String, Integer> path = Path.right(TEST_INT);
      assertThat(path.equals("not an EitherPath")).isFalse();
      assertThat(path.equals(null)).isFalse();
      assertThat(path.equals(Path.just(TEST_INT))).isFalse();
    }

    @Test
    @DisplayName("hashCode() is consistent with equals")
    void hashCodeIsConsistentWithEquals() {
      EitherPath<String, Integer> path1 = Path.right(TEST_INT);
      EitherPath<String, Integer> path2 = Path.right(TEST_INT);

      assertThat(path1.hashCode()).isEqualTo(path2.hashCode());
    }

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      EitherPath<String, Integer> rightPath = Path.right(TEST_INT);
      EitherPath<String, Integer> leftPath = Path.left(TEST_ERROR);

      assertThat(rightPath.toString()).contains("EitherPath");
      assertThat(rightPath.toString()).contains("Right");
      assertThat(leftPath.toString()).contains("EitherPath");
      assertThat(leftPath.toString()).contains("Left");
    }
  }

  @Nested
  @DisplayName("Complex Chaining Patterns")
  class ComplexChainingPatternsTests {

    @Test
    @DisplayName("Railway-oriented programming pattern")
    void railwayOrientedProgrammingPattern() {
      Function<String, EitherPath<String, Integer>> parseInteger =
          s -> {
            try {
              return Path.right(Integer.parseInt(s));
            } catch (NumberFormatException e) {
              return Path.left("Invalid number: " + s);
            }
          };

      Function<Integer, EitherPath<String, Double>> squareRoot =
          i ->
              i < 0
                  ? Path.left("Cannot take square root of negative: " + i)
                  : Path.right(Math.sqrt(i));

      EitherPath<String, Double> success =
          Path.<String, String>right("16").via(parseInteger).via(squareRoot);

      assertThat(success.run().getRight()).isEqualTo(4.0);

      EitherPath<String, Double> parseFailure =
          Path.<String, String>right("not-a-number").via(parseInteger).via(squareRoot);

      assertThat(parseFailure.run().isLeft()).isTrue();
      assertThat(parseFailure.run().getLeft()).contains("Invalid number");

      EitherPath<String, Double> negativeFailure =
          Path.<String, String>right("-4").via(parseInteger).via(squareRoot);

      assertThat(negativeFailure.run().isLeft()).isTrue();
      assertThat(negativeFailure.run().getLeft()).contains("Cannot take square root");
    }

    @Test
    @DisplayName("Combining multiple sources")
    void combiningMultipleSources() {
      EitherPath<String, String> firstName = Path.right("John");
      EitherPath<String, String> lastName = Path.right("Doe");
      EitherPath<String, Integer> age = Path.right(30);

      EitherPath<String, String> fullRecord =
          firstName.zipWith3(
              lastName, age, (first, last, a) -> String.format("%s %s, age %d", first, last, a));

      assertThat(fullRecord.run().getRight()).isEqualTo("John Doe, age 30");
    }

    @Test
    @DisplayName("Recovery with fallback chain")
    void recoveryWithFallbackChain() {
      EitherPath<String, String> primary = Path.left("primary failed");
      EitherPath<String, String> secondary = Path.left("secondary failed");
      EitherPath<String, String> tertiary = Path.right("fallback");

      EitherPath<String, String> result = primary.orElse(() -> secondary).orElse(() -> tertiary);

      assertThat(result.run().getRight()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("Error transformation pattern")
    void errorTransformationPattern() {
      EitherPath<String, Integer> path = Path.left("low level error");

      record AppError(String code, String message) {}

      EitherPath<AppError, Integer> result = path.mapError(msg -> new AppError("ERR001", msg));

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft().code()).isEqualTo("ERR001");
      assertThat(result.run().getLeft().message()).isEqualTo("low level error");
    }
  }

  @Nested
  @DisplayName("Resilience step combinators (static - the carrier is eager)")
  class ResilienceStepCombinators {

    private final RetryPolicy immediate = RetryPolicy.fixed(3, Duration.ZERO);

    @Test
    @DisplayName("withRetry(step, policy): a business Left is never retried")
    void businessLeftNeverRetriedByDefault() {
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () -> {
                attempts.incrementAndGet();
                return Path.left("card declined");
              },
              immediate);
      assertThat(result.run().getLeft()).isEqualTo("card declined");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("withRetry(step, policy): a thrown exception is retried per the policy")
    void thrownExceptionRetried() {
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () -> {
                if (attempts.incrementAndGet() < 3) {
                  throw new IllegalStateException("flaky");
                }
                return Path.right(5);
              },
              immediate);
      assertThat(result.run().getRight()).isEqualTo(5);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("withRetry(step, policy): exhaustion on exceptions throws RetryExhaustedException")
    void exceptionExhaustionThrows() {
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(
              () ->
                  EitherPath.withRetry(
                      () -> {
                        throw new IllegalStateException("always down");
                      },
                      immediate));
    }

    @Test
    @DisplayName("withRetry(step, retryOn, policy): a selected Left is retried until Right")
    void selectedLeftRetried() {
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () ->
                  attempts.incrementAndGet() < 3
                      ? Path.left("transient")
                      : Path.<String, Integer>right(9),
              "transient"::equals,
              immediate);
      assertThat(result.run().getRight()).isEqualTo(9);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("withRetry(step, retryOn, policy): an unselected Left returns immediately")
    void unselectedLeftImmediate() {
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () -> {
                attempts.incrementAndGet();
                return Path.left("card declined");
              },
              "transient"::equals,
              immediate);
      assertThat(result.run().getLeft()).isEqualTo("card declined");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("withRetry(step, retryOn, policy): typed exhaustion returns the last Left")
    void typedExhaustionReturnsLastLeft() {
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () -> Path.left("attempt-" + attempts.incrementAndGet()), e -> true, immediate);
      assertThat(result.run().getLeft()).isEqualTo("attempt-3");
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName(
        "withRetry(step, retryOn, delayHint, policy): a selected Left's hint sets the wait")
    // A hint the retry ignores would wait out the minute-long schedule
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void selectedLeftHintSetsTheWait() {
      List<RetryEvent> events = new ArrayList<>();
      AtomicInteger attempts = new AtomicInteger();
      EitherPath<String, Integer> result =
          EitherPath.withRetry(
              () -> attempts.incrementAndGet() < 2 ? Path.left("busy") : Path.right(4),
              "busy"::equals,
              e -> Optional.of(Duration.ofMillis(2)),
              RetryPolicy.fixed(2, Duration.ofMinutes(1)).onRetry(events::add));
      assertThat(result.run().getRight()).isEqualTo(4);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(2), RetryEvent.DelaySource.HINT));
    }

    @Test
    @DisplayName("withTimeout: completes within budget")
    void timeoutCompletesWithinBudget() {
      EitherPath<String, Integer> result =
          EitherPath.withTimeout(() -> Path.right(1), Duration.ofMinutes(1), () -> "took too long");
      assertThat(result.run().getRight()).isEqualTo(1);
    }

    @Test
    @DisplayName("withTimeout: an exceeded budget produces the typed Left")
    void timeoutProducesTypedLeft() {
      EitherPath<String, Integer> result =
          EitherPath.withTimeout(
              () -> {
                try {
                  Thread.sleep(5000); // until the timeout interrupts it
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return Path.right(1);
              },
              Duration.ofMillis(50),
              () -> "took too long");
      assertThat(result.run().getLeft()).isEqualTo("took too long");
    }

    @Test
    @DisplayName("withTimeout under withRetry: an interrupted caller stops the retry after one run")
    void timeoutUnderRetryStopsOnInterrupt() {
      AtomicInteger runs = new AtomicInteger();
      Supplier<EitherPath<String, Integer>> slowStep =
          () -> {
            runs.incrementAndGet();
            try {
              Thread.sleep(3000);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return Path.right(1);
          };

      Thread.currentThread().interrupt();
      try {
        // The timeout reports the caller's interrupt as VTask.run() does, and the retry passes it
        // on as it came
        assertThatExceptionOfType(VTaskExecutionException.class)
            .isThrownBy(
                () ->
                    EitherPath.withRetry(
                        () ->
                            EitherPath.withTimeout(
                                slowStep, Duration.ofSeconds(10), () -> "took too long"),
                        immediate))
            .withCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
      assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("withTimeout: a runtime exception from the step propagates unchanged")
    void timeoutPropagatesRuntimeException() {
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(
              () ->
                  EitherPath.withTimeout(
                      () -> {
                        throw new IllegalStateException("defect");
                      },
                      Duration.ofMinutes(1),
                      () -> "took too long"))
          .withMessage("defect");
    }

    @Test
    @DisplayName("withCircuitBreaker: success passes through a closed circuit")
    void breakerSuccessPassesThrough() {
      EitherPath<String, Integer> result =
          EitherPath.withCircuitBreaker(() -> Path.right(7), CircuitBreaker.withDefaults());
      assertThat(result.run().getRight()).isEqualTo(7);
    }

    @Test
    @DisplayName("withCircuitBreaker: a Left is a value - it does not trip the circuit")
    void leftDoesNotTripBreaker() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      for (int i = 0; i < 10; i++) {
        EitherPath.withCircuitBreaker(() -> Path.left("declined"), breaker);
      }
      EitherPath<String, Integer> after =
          EitherPath.withCircuitBreaker(() -> Path.right(1), breaker);
      assertThat(after.run().getRight()).isEqualTo(1);
    }

    @Test
    @DisplayName("withCircuitBreaker: an open circuit propagates CircuitOpenException")
    void openCircuitPropagates() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();
      assertThatExceptionOfType(CircuitOpenException.class)
          .isThrownBy(() -> EitherPath.withCircuitBreaker(() -> Path.right(1), breaker));
    }

    @Test
    @DisplayName("withCircuitBreaker: the typed overload lands the rejection as a Left")
    void openCircuitTypedOverload() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();
      EitherPath<String, Integer> result =
          EitherPath.withCircuitBreaker(
              () -> Path.right(1), breaker, open -> "shed: " + open.getMessage());
      assertThat(result.run().getLeft()).startsWith("shed: ");
    }

    @Test
    @DisplayName("withCircuitBreaker: the typed overload passes a success through")
    void breakerTypedOverloadSuccess() {
      EitherPath<String, Integer> result =
          EitherPath.withCircuitBreaker(
              () -> Path.<String, Integer>right(5), CircuitBreaker.withDefaults(), open -> "shed");
      assertThat(result.run().getRight()).isEqualTo(5);
    }

    @Test
    @DisplayName("withCircuitBreaker: the typed overload passes an unrelated defect through")
    void breakerTypedOverloadPassesOtherDefectsThrough() {
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(
              () ->
                  EitherPath.withCircuitBreaker(
                          () -> {
                            throw new IllegalStateException("step defect");
                          },
                          CircuitBreaker.withDefaults(),
                          open -> "shed")
                      .run())
          .withMessage("step defect");
    }

    @Test
    @DisplayName("withBulkhead: success passes through when a permit is free")
    void bulkheadSuccessPassesThrough() {
      EitherPath<String, Integer> result =
          EitherPath.withBulkhead(() -> Path.right(3), Bulkhead.withMaxConcurrent(1));
      assertThat(result.run().getRight()).isEqualTo(3);
    }

    @Test
    @DisplayName("withBulkhead: a saturated bulkhead rejects, and the typed overload lands a Left")
    void bulkheadSaturationTypedOverload() throws InterruptedException {
      // Short waitTimeout: the default 5s permit wait would stall the suite on every rejection.
      Bulkhead bulkhead =
          Bulkhead.create(
              BulkheadConfig.builder().maxConcurrent(1).waitTimeout(Duration.ofMillis(50)).build());
      CountDownLatch holding = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      Thread holder =
          Thread.ofVirtual()
              .start(
                  () ->
                      EitherPath.withBulkhead(
                          () -> {
                            holding.countDown();
                            try {
                              release.await();
                            } catch (InterruptedException e) {
                              Thread.currentThread().interrupt();
                            }
                            return Path.<String, Integer>right(0);
                          },
                          bulkhead));
      try {
        holding.await();
        EitherPath<String, Integer> rejected =
            EitherPath.withBulkhead(() -> Path.right(1), bulkhead, full -> "no permit");
        assertThat(rejected.run().getLeft()).isEqualTo("no permit");
      } finally {
        release.countDown();
        holder.join();
      }
    }

    @Test
    @DisplayName("withBulkhead: the typed overload passes a success through")
    void bulkheadTypedOverloadSuccess() {
      EitherPath<String, Integer> result =
          EitherPath.withBulkhead(
              () -> Path.<String, Integer>right(5),
              Bulkhead.withMaxConcurrent(1),
              full -> "no permit");
      assertThat(result.run().getRight()).isEqualTo(5);
    }

    @Test
    @DisplayName("withBulkhead: the typed overload passes an unrelated defect through")
    void bulkheadTypedOverloadPassesOtherDefectsThrough() {
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(
              () ->
                  EitherPath.withBulkhead(
                          () -> {
                            throw new IllegalStateException("step defect");
                          },
                          Bulkhead.withMaxConcurrent(1),
                          full -> "no permit")
                      .run())
          .withMessage("step defect");
    }

    @Test
    @DisplayName("null arguments are rejected across the family")
    void nullArgumentsRejected() {
      Supplier<EitherPath<String, Integer>> step = () -> Path.right(1);
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(null, immediate))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, (RetryPolicy) null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(null, e -> true, immediate))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, null, immediate))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, e -> true, null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(null, e -> true, e -> Optional.empty(), immediate))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, null, e -> Optional.empty(), immediate))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, e -> true, null, immediate))
          .withMessage("delayHint must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withRetry(step, e -> true, e -> Optional.empty(), null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withTimeout(null, Duration.ZERO, () -> "e"))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withTimeout(step, null, () -> "e"))
          .withMessage("duration must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withTimeout(step, Duration.ZERO, null))
          .withMessage("onTimeout must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withCircuitBreaker(null, CircuitBreaker.withDefaults()))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withCircuitBreaker(step, null))
          .withMessage("circuitBreaker must not be null");
      assertThatNullPointerException()
          .isThrownBy(
              () -> EitherPath.withCircuitBreaker(step, CircuitBreaker.withDefaults(), null))
          .withMessage("onOpen must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withBulkhead(null, Bulkhead.withMaxConcurrent(1)))
          .withMessage("step must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withBulkhead(step, null))
          .withMessage("bulkhead must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> EitherPath.withBulkhead(step, Bulkhead.withMaxConcurrent(1), null))
          .withMessage("onFull must not be null");
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(() -> EitherPath.withRetry(() -> null, immediate))
          .satisfies(
              e ->
                  assertThat(e.getCause())
                      .isInstanceOf(NullPointerException.class)
                      .hasMessage("step returned null"));
    }
  }
}
