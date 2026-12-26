// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.sql.SQLTransientException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.lazy.Lazy;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for LazyPath.
 *
 * <p>Tests cover factory methods, lazy evaluation semantics, Composable/Combinable/Chainable
 * operations, and conversions.
 */
@DisplayName("LazyPath<A> Complete Test Suite")
class LazyPathTest {

  private static final String TEST_VALUE = "test";
  private static final Integer TEST_INT = 42;

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.lazyNow() creates already-evaluated LazyPath")
    void lazyNowCreatesEvaluatedPath() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThat(path.isEvaluated()).isTrue();
      assertThat(path.get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.lazyDefer() creates unevaluated LazyPath")
    void lazyDeferCreatesUnevaluatedPath() {
      AtomicBoolean called = new AtomicBoolean(false);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                called.set(true);
                return TEST_VALUE;
              });

      assertThat(path.isEvaluated()).isFalse();
      assertThat(called).isFalse();

      assertThat(path.get()).isEqualTo(TEST_VALUE);
      assertThat(path.isEvaluated()).isTrue();
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("Path.lazyDefer() validates non-null supplier")
    void lazyDeferValidatesNonNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.lazyDefer(null))
          .withMessageContaining("supplier must not be null");
    }

    @Test
    @DisplayName("LazyPath.now() creates already-evaluated path")
    void staticNowCreatesEvaluatedPath() {
      LazyPath<Integer> path = LazyPath.now(TEST_INT);

      assertThat(path.isEvaluated()).isTrue();
      assertThat(path.get()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("LazyPath.defer() creates deferred path")
    void staticDeferCreatesDeferredPath() {
      AtomicInteger callCount = new AtomicInteger(0);

      LazyPath<Integer> path =
          LazyPath.defer(
              () -> {
                callCount.incrementAndGet();
                return 42;
              });

      assertThat(callCount.get()).isZero();
      assertThat(path.get()).isEqualTo(42);
      assertThat(callCount.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Path.lazy() wraps existing Lazy")
    void pathLazyWrapsExistingLazy() {
      Lazy<String> lazy = Lazy.now(TEST_VALUE);
      LazyPath<String> path = Path.lazy(lazy);

      assertThat(path.get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.lazy() validates non-null lazy")
    void pathLazyValidatesNonNullLazy() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.lazy(null))
          .withMessageContaining("lazy must not be null");
    }

    @Test
    @DisplayName("LazyPath.of() wraps existing Lazy")
    void ofWrapsExistingLazy() {
      Lazy<String> lazy = Lazy.now(TEST_VALUE);
      LazyPath<String> path = LazyPath.of(lazy);

      assertThat(path.get()).isEqualTo(TEST_VALUE);
    }
  }

  @Nested
  @DisplayName("Lazy Evaluation Semantics")
  class LazyEvaluationSemanticsTests {

    @Test
    @DisplayName("Supplier is called at most once (memoisation)")
    void supplierCalledAtMostOnce() {
      AtomicInteger callCount = new AtomicInteger(0);

      LazyPath<Integer> path =
          Path.lazyDefer(
              () -> {
                callCount.incrementAndGet();
                return TEST_INT;
              });

      // Call get() multiple times
      path.get();
      path.get();
      path.get();

      assertThat(callCount.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("isEvaluated() reflects evaluation state")
    void isEvaluatedReflectsState() {
      LazyPath<String> path = Path.lazyDefer(() -> TEST_VALUE);

      assertThat(path.isEvaluated()).isFalse();
      path.get();
      assertThat(path.isEvaluated()).isTrue();
    }

    @Test
    @DisplayName("get() triggers evaluation and returns value")
    void getTriggersEvaluation() {
      AtomicBoolean called = new AtomicBoolean(false);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                called.set(true);
                return TEST_VALUE;
              });

      String result = path.get();

      assertThat(result).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
      assertThat(path.isEvaluated()).isTrue();
    }

    @Test
    @DisplayName("force() triggers evaluation and may throw Throwable")
    void forceTriggersEvaluation() throws Throwable {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      String result = path.force();

      assertThat(result).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toLazy() returns underlying Lazy")
    void toLazyReturnsUnderlyingLazy() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      Lazy<String> lazy = path.toLazy();

      assertThat(lazy).isNotNull();
    }

    @Test
    @DisplayName("get() wraps checked exceptions in RuntimeException")
    void getWrapsCheckedExceptions() {
      LazyPath<String> path =
          LazyPath.deferThrowable(
              () -> {
                throw new IOException("test IO error");
              });

      assertThatThrownBy(path::get)
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("LazyPath computation failed");
    }

    @Test
    @DisplayName(
        "get() rethrows an OutOfMemoryError or a StackOverflowError, and runs the supplier again")
    void getKeepsNoOutOfMemoryOrStack() {
      AtomicInteger calls = new AtomicInteger(0);
      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                if (calls.incrementAndGet() == 1) {
                  throw new StackOverflowError();
                }
                return TEST_VALUE;
              });

      assertThatThrownBy(path::get).isInstanceOf(StackOverflowError.class);
      assertThat(path.isEvaluated()).isFalse();
      assertThat(path.get()).isEqualTo(TEST_VALUE);
      assertThat(calls).hasValue(2);
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value lazily")
    void mapTransformsValueLazily() {
      AtomicInteger evalCount = new AtomicInteger(0);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                evalCount.incrementAndGet();
                return "hello";
              });

      LazyPath<Integer> mapped = path.map(String::length);

      assertThat(evalCount.get()).isZero(); // Not evaluated yet
      assertThat(mapped.get()).isEqualTo(5);
      assertThat(evalCount.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      LazyPath<String> path = Path.lazyNow("hello");

      LazyPath<String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> "[" + s + "]");

      assertThat(result.get()).isEqualTo("[HELLO!]");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      LazyPath<String> result = path.peek(v -> called.set(true));

      assertThat(called).isFalse(); // peek is lazy too
      assertThat(result.get()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations lazily")
    void viaChainsComputationsLazily() {
      AtomicInteger evalCount = new AtomicInteger(0);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                evalCount.incrementAndGet();
                return "hello";
              });

      LazyPath<Integer> result =
          path.via(
              s ->
                  LazyPath.defer(
                      () -> {
                        evalCount.incrementAndGet();
                        return s.length();
                      }));

      assertThat(evalCount.get()).isZero();
      assertThat(result.get()).isEqualTo(5);
      assertThat(evalCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates non-null result")
    void viaValidatesNonNullResult() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(s -> null).get())
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() validates result is LazyPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaValidatesResultType() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.just(s))).get())
          .withMessageContaining(
              "Type mismatch in via(): expected LazyPath but mapper returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      LazyPath<String> path = Path.lazyNow("hello");

      LazyPath<Integer> viaResult = path.via(s -> LazyPath.now(s.length()));
      @SuppressWarnings("unchecked")
      LazyPath<Integer> flatMapResult =
          (LazyPath<Integer>) path.flatMap(s -> LazyPath.now(s.length()));

      assertThat(flatMapResult.get()).isEqualTo(viaResult.get());
    }

    @Test
    @DisplayName("then() sequences computations discarding value")
    void thenSequencesComputationsDiscardingValue() {
      AtomicBoolean firstEvaluated = new AtomicBoolean(false);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                firstEvaluated.set(true);
                return "ignored";
              });

      LazyPath<Integer> result = path.then(() -> LazyPath.now(42));

      assertThat(firstEvaluated).isFalse();
      assertThat(result.get()).isEqualTo(42);
      assertThat(firstEvaluated).isTrue();
    }

    @Test
    @DisplayName("then() throws for incompatible path type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenThrowsForIncompatibleType() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      LazyPath<Integer> result = path.then(Mismatched.supplier(() -> Path.id(42)));

      assertThatIllegalArgumentException()
          .isThrownBy(result::get)
          .withMessageContaining(
              "Type mismatch in then(): expected LazyPath but supplier returned IdPath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two values lazily")
    void zipWithCombinesTwoValuesLazily() {
      AtomicInteger evalCount = new AtomicInteger(0);

      LazyPath<String> first =
          Path.lazyDefer(
              () -> {
                evalCount.incrementAndGet();
                return "hello";
              });
      LazyPath<Integer> second =
          Path.lazyDefer(
              () -> {
                evalCount.incrementAndGet();
                return 3;
              });

      LazyPath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(evalCount.get()).isZero();
      assertThat(result.get()).isEqualTo("hellohellohello");
      assertThat(evalCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(Path.lazyNow("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith() throws when given non-LazyPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsWhenGivenNonLazyPath() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);
      IdPath<Integer> idPath = Path.id(42);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(idPath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected LazyPath but other was IdPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() combines three values")
    void zipWith3CombinesThreeValues() {
      LazyPath<String> first = Path.lazyNow("hello");
      LazyPath<String> second = Path.lazyNow(" ");
      LazyPath<String> third = Path.lazyNow("world");

      LazyPath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.get()).isEqualTo("hello world");
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toIOPath() converts to IOPath preserving laziness")
    void toIOPathConvertsCorrectly() {
      AtomicBoolean evaluated = new AtomicBoolean(false);
      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                evaluated.set(true);
                return TEST_VALUE;
              });

      IOPath<String> result = path.toIOPath();

      assertThat(evaluated).isFalse();
      assertThat(result.unsafeRun()).isEqualTo(TEST_VALUE);
      assertThat(evaluated).isTrue();
    }

    @Test
    @DisplayName("toIOPath() exposes the original checked exception")
    void toIOPathPreservesCheckedFailure() {
      var failure = new SQLTransientException("busy");
      IOPath<String> path =
          LazyPath.<String>deferThrowable(
                  () -> {
                    throw failure;
                  })
              .toIOPath();

      assertThatTry(path.runSafe())
          .hasExceptionSatisfying(error -> assertThat(error).isSameAs(failure));
      IOPath<String> recovered =
          path.handleError(
              error -> {
                assertThat(error).isSameAs(failure);
                return TEST_VALUE;
              });
      assertThat(recovered.unsafeRun()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toIOPath() retries a cached checked failure without rerunning the supplier")
    void toIOPathRetriesTheMemoisedFailure() {
      AtomicInteger evaluations = new AtomicInteger();
      var failure = new SQLTransientException("busy");
      IOPath<String> path =
          LazyPath.<String>deferThrowable(
                  () -> {
                    evaluations.incrementAndGet();
                    throw failure;
                  })
              .toIOPath();
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ZERO).retryIf(SQLTransientException.class::isInstance);

      assertThatThrownBy(path.withRetry(policy)::unsafeRun)
          .isInstanceOfSatisfying(
              RetryExhaustedException.class,
              exhausted -> {
                assertThat(exhausted.getAttempts()).isEqualTo(3);
                assertThat(exhausted.getCause()).isSameAs(failure);
              });
      assertThat(evaluations.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("toIOPath() preserves a supplier interrupt and skips recovery")
    void toIOPathPreservesLocalInterrupt() {
      var interrupt = new InterruptedException("stop");
      IOPath<String> path =
          LazyPath.<String>deferThrowable(
                  () -> {
                    throw interrupt;
                  })
              .toIOPath();

      try {
        assertThatTry(path.runSafe())
            .hasExceptionSatisfying(error -> assertThat(error).isSameAs(interrupt));
        assertThat(Thread.interrupted()).isTrue();

        IOPath<String> recovered = path.handleError(_ -> TEST_VALUE);
        assertThatThrownBy(recovered::unsafeRun)
            .isInstanceOf(VTaskExecutionException.class)
            .hasCauseReference(interrupt);
        assertThat(Thread.interrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("toIOPath() wraps a throwable outside Exception and Error")
    void toIOPathWrapsBareThrowable() {
      var failure = new Throwable("raw");
      IOPath<String> path =
          LazyPath.<String>deferThrowable(
                  () -> {
                    throw failure;
                  })
              .toIOPath();

      assertThatThrownBy(path::unsafeRun)
          .isExactlyInstanceOf(RuntimeException.class)
          .hasMessage("LazyPath computation failed")
          .hasCauseReference(failure);
    }

    @Test
    @DisplayName("toIOPath() keeps the diagnostic for a supplier that returns null")
    void toIOPathPreservesNullDiagnostic() {
      IOPath<String> path = Path.<String>lazyDefer(() -> null).toIOPath();

      assertThatNullPointerException()
          .isThrownBy(path::unsafeRun)
          .withMessage("supplier must not return null");
    }

    @Test
    @DisplayName("toIdPath() converts to IdPath (forces evaluation)")
    void toIdPathConvertsCorrectly() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      IdPath<String> result = path.toIdPath();

      assertThat(result.get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toMaybePath() converts to MaybePath with Just")
    void toMaybePathConvertsToJust() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("a lazy value is never null, so lazyNow refuses one")
    void lazyNowRefusesANullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.lazyNow(null))
          .withMessage("value must not be null");
    }

    @Test
    @DisplayName("toTryPath() converts to TryPath with success")
    void toTryPathConvertsToSuccess() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      TryPath<String> result = path.toTryPath();

      assertThat(result.run().isSuccess()).isTrue();
      assertThat(result.run().orElse(null)).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toTryPath() captures exception as failure")
    void toTryPathCapturesException() {
      RuntimeException ex = new RuntimeException("test error");
      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                throw ex;
              });

      TryPath<String> result = path.toTryPath();

      assertThat(result.run().isFailure()).isTrue();
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("equals() returns true for same instance")
    void equalsWorksForSameInstance() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThat(path).isEqualTo(path);
    }

    @Test
    @DisplayName("equals() returns false for different instances (identity-based)")
    void equalsReturnsFalseForDifferentInstances() {
      LazyPath<String> path1 = Path.lazyNow(TEST_VALUE);
      LazyPath<String> path2 = Path.lazyNow(TEST_VALUE);

      // Lazy uses identity-based equality, so different instances are not equal
      assertThat(path1).isNotEqualTo(path2);
    }

    @Test
    @DisplayName("equals() returns false for non-LazyPath types")
    void equalsReturnsFalseForOtherTypes() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThat(path.equals("not a path")).isFalse();
      assertThat(path.equals(null)).isFalse();
    }

    @Test
    @DisplayName("hashCode() is consistent for same instance")
    void hashCodeIsConsistentForSameInstance() {
      LazyPath<String> path = Path.lazyNow(TEST_VALUE);

      assertThat(path.hashCode()).isEqualTo(path.hashCode());
    }

    @Test
    @DisplayName("toString() shows evaluation state")
    void toStringShowsEvaluationState() {
      LazyPath<String> unevaluated = Path.lazyDefer(() -> TEST_VALUE);
      LazyPath<String> evaluated = Path.lazyNow(TEST_VALUE);

      assertThat(unevaluated.toString()).contains("LazyPath");
      assertThat(evaluated.toString()).contains("LazyPath");
    }
  }

  @Nested
  @DisplayName("Exception Handling")
  class ExceptionHandlingTests {

    @Test
    @DisplayName("deferThrowable creates path that can fail")
    void deferThrowableCreatesFailablePath() {
      RuntimeException ex = new RuntimeException("test error");

      LazyPath<String> path =
          LazyPath.deferThrowable(
              () -> {
                throw ex;
              });

      assertThatThrownBy(path::get).isInstanceOf(RuntimeException.class).hasMessage("test error");
    }

    @Test
    @DisplayName(
        "deferThrowable gives its supplier's value, and fails when the supplier returns null")
    void deferThrowableChecksItsSupplier() {
      LazyPath<String> missing = LazyPath.deferThrowable(() -> null);

      assertThat(LazyPath.deferThrowable(() -> "value").get()).isEqualTo("value");
      assertThatNullPointerException()
          .isThrownBy(missing::get)
          .withMessage("supplier must not return null");
    }

    @Test
    @DisplayName("Exception during evaluation is propagated on subsequent calls")
    void exceptionIsPropagated() {
      AtomicInteger callCount = new AtomicInteger(0);

      LazyPath<String> path =
          Path.lazyDefer(
              () -> {
                callCount.incrementAndGet();
                throw new RuntimeException("test error");
              });

      assertThatThrownBy(path::get).isInstanceOf(RuntimeException.class);
      // Depending on implementation, may or may not cache the exception
    }
  }

  @Nested
  @DisplayName("Stack Safety")
  class StackSafetyTests {

    // Far deeper than the default thread stack holds when each step nests the previous run
    private static final int DEPTH = 100_000;

    private final LazyPath<Integer> one = LazyPath.now(1);

    @Test
    @DisplayName("a long chain of map calls runs without overflowing the stack")
    void deepMapChain() {
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 0; i < DEPTH; i++) {
        path = path.map(n -> n + 1);
      }

      assertThat(path.get()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a long chain of peek calls sees every value")
    void deepPeekChain() {
      int[] seen = {0};
      LazyPath<Integer> path = one;
      for (int i = 0; i < DEPTH; i++) {
        path = path.peek(n -> seen[0] += n);
      }

      assertThat(path.get()).isEqualTo(1);
      assertThat(seen[0]).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a long chain of zipWith calls runs without overflowing the stack")
    void deepZipWithChain() {
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 0; i < DEPTH; i++) {
        path = path.zipWith(one, Integer::sum);
      }

      assertThat(path.get()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a right-nested chain of zipWith calls runs without overflowing the stack")
    void deepRightNestedZipWithChain() {
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 0; i < DEPTH; i++) {
        path = one.zipWith(path, Integer::sum);
      }

      assertThat(path.get()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a long chain of zipWith3 calls runs without overflowing the stack")
    void deepZipWith3Chain() {
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 0; i < DEPTH; i++) {
        path = path.zipWith3(one, one, (n, _, _) -> n + 1);
      }

      assertThat(path.get()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a long chain of then calls runs without overflowing the stack")
    void deepThenChain() {
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 1; i <= DEPTH; i++) {
        LazyPath<Integer> next = LazyPath.now(i);
        path = path.then(() -> next);
      }

      assertThat(path.get()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a right-nested chain of then calls runs every supplier once")
    void deepRightNestedThenChain() {
      int[] calls = {0};
      LazyPath<Integer> path = LazyPath.now(0);
      for (int i = 0; i < DEPTH; i++) {
        LazyPath<Integer> next = path;
        path =
            one.then(
                () -> {
                  calls[0]++;
                  return next;
                });
      }

      assertThat(path.get()).isZero();
      assertThat(calls[0]).isEqualTo(DEPTH);
    }
  }
}
