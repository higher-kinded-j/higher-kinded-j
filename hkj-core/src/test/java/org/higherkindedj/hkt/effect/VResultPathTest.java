// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadConfig;
import org.higherkindedj.hkt.resilience.BulkheadFullException;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.test.fixtures.HeldTask;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Comprehensive test suite for VResultPath.
 *
 * <p>Tests cover factory methods, both-channel combinators, laziness semantics, error recovery,
 * conversions and the Functor/Monad laws that pin the direct composition over the carrier.
 */
@DisplayName("VResultPath<E, A> Complete Test Suite")
class VResultPathTest {

  private static final String TEST_VALUE = "test";
  private static final String TEST_ERROR = "boom";
  private static final Integer TEST_INT = 42;

  /** Executes the path's carrier on the calling thread and returns the produced Either. */
  private static <E, A> Either<E, A> execute(VResultPath<E, A> path) {
    return path.run().run();
  }

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.vresultRight() creates successful path")
    void vresultRightCreatesSuccessfulPath() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatEither(execute(path)).isRight().hasRight(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.vresultLeft() creates failed path")
    void vresultLeftCreatesFailedPath() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThatEither(execute(path)).isLeft().hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("Path.vresultLeft() validates non-null error")
    void vresultLeftValidatesNonNullError() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.vresultLeft(null))
          .withMessageContaining("error must not be null");
    }

    @Test
    @DisplayName("Path.vresultEither() lifts an existing Either")
    void vresultEitherLiftsExistingEither() {
      VResultPath<String, Integer> right = Path.vresultEither(Either.right(TEST_INT));
      VResultPath<String, Integer> left = Path.vresultEither(Either.left(TEST_ERROR));

      assertThatEither(execute(right)).hasRight(TEST_INT);
      assertThatEither(execute(left)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("Path.vresultEither() validates non-null either")
    void vresultEitherValidatesNonNullEither() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.vresultEither(null))
          .withMessageContaining("either must not be null");
    }

    @Test
    @DisplayName("Path.vresult() wraps an existing carrier")
    void vresultWrapsExistingCarrier() {
      VTask<Either<String, Integer>> carrier = VTask.succeed(Either.right(TEST_INT));
      VResultPath<String, Integer> path = Path.vresult(carrier);

      assertThatEither(execute(path)).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("Path.vresult() validates non-null carrier")
    void vresultValidatesNonNullCarrier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.vresult(null))
          .withMessageContaining("task must not be null");
    }

    @Test
    @DisplayName("Path.vresultDefer() defers the supplier until run")
    void vresultDeferDefersSupplier() {
      AtomicInteger counter = new AtomicInteger(0);
      VResultPath<String, Integer> path =
          Path.vresultDefer(() -> Either.right(counter.incrementAndGet()));

      assertThat(counter.get()).isZero();
      assertThatEither(execute(path)).hasRight(1);
      assertThat(counter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Path.vresultDefer() validates non-null supplier")
    void vresultDeferValidatesNonNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.vresultDefer(null))
          .withMessageContaining("supplier must not be null");
    }

    @Test
    @DisplayName("Path.vresultDefer() rejects a null result when run")
    void vresultDeferRejectsNullResultWhenRun() {
      VResultPath<String, Integer> path = Path.vresultDefer(() -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> execute(path))
          .withMessageContaining("supplier must not return null");
    }

    @Test
    @DisplayName("VResultPath.pure() creates successful path")
    void staticPureCreatesSuccessfulPath() {
      VResultPath<String, Integer> path = VResultPath.pure(TEST_INT);

      assertThatEither(execute(path)).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("VResultPath.raiseError() creates failed path")
    void staticRaiseErrorCreatesFailedPath() {
      VResultPath<String, Integer> path = VResultPath.raiseError(TEST_ERROR);

      assertThatEither(execute(path)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("VResultPath.fromEither() defers no side effects")
    void staticFromEitherProducesEither() {
      VResultPath<String, Integer> path = VResultPath.fromEither(Either.right(TEST_INT));

      assertThatEither(execute(path)).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("VResultPath.fromVTask() keeps the carrier lazy")
    void staticFromVTaskKeepsCarrierLazy() {
      AtomicInteger counter = new AtomicInteger(0);
      VTask<Either<String, Integer>> carrier =
          VTask.delay(() -> Either.right(counter.incrementAndGet()));
      VResultPath<String, Integer> path = VResultPath.fromVTask(carrier);

      assertThat(counter.get()).isZero();
      assertThatEither(execute(path)).hasRight(1);
    }
  }

  @Nested
  @DisplayName("Run and Terminal Methods")
  class RunAndTerminalMethodsTests {

    @Test
    @DisplayName("run() returns the underlying carrier")
    void runReturnsUnderlyingCarrier() {
      VTask<Either<String, String>> carrier = VTask.succeed(Either.right(TEST_VALUE));
      VResultPath<String, String> path = VResultPath.fromVTask(carrier);

      assertThat(path.run()).isSameAs(carrier);
      assertThatEither(path.run().run()).hasRight(TEST_VALUE);
    }

    @Test
    @DisplayName("unsafeRun() returns Right on success")
    void unsafeRunReturnsRightOnSuccess() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThatEither(path.unsafeRun()).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("unsafeRun() returns Left on failure")
    void unsafeRunReturnsLeftOnFailure() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThatEither(path.unsafeRun()).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("unsafeRun() lets an exception the task throws escape")
    void unsafeRunLetsTaskExceptionEscape() {
      RuntimeException boom = new RuntimeException("the task failed");
      VResultPath<String, Integer> path = Path.vresult(VTask.fail(boom));

      assertThatThrownBy(path::unsafeRun).isSameAs(boom);
    }

    @Test
    @DisplayName("runAsync() completes with Right on success")
    void runAsyncCompletesWithRightOnSuccess() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      CompletableFuture<Either<String, Integer>> future = path.runAsync();

      assertThatEither(future.join()).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("runAsync() completes with Left on failure")
    void runAsyncCompletesWithLeftOnFailure() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      CompletableFuture<Either<String, Integer>> future = path.runAsync();

      assertThatEither(future.join()).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("runAsync() completes exceptionally with an exception the task throws")
    void runAsyncCompletesExceptionallyWithTaskException() {
      RuntimeException boom = new RuntimeException("the task failed");
      VResultPath<String, Integer> path = Path.vresult(VTask.fail(boom));

      assertThatThrownBy(() -> path.runAsync().join())
          .isInstanceOf(CompletionException.class)
          .cause()
          .isSameAs(boom);
    }

    @Test
    @DisplayName("fold() applies the right mapper on success")
    void foldAppliesRightMapperOnSuccess() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThat(path.fold(e -> "error:" + e, a -> "value:" + a).run()).isEqualTo("value:42");
    }

    @Test
    @DisplayName("fold() applies the left mapper on failure")
    void foldAppliesLeftMapperOnFailure() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThat(path.fold(e -> "error:" + e, a -> "value:" + a).run()).isEqualTo("error:boom");
    }

    @Test
    @DisplayName("fold() is lazy until the returned VTask is run")
    void foldIsLazyUntilRun() {
      AtomicBoolean folded = new AtomicBoolean(false);
      VTask<String> foldTask =
          Path.<String, Integer>vresultRight(TEST_INT)
              .fold(
                  e -> "error",
                  a -> {
                    folded.set(true);
                    return "value";
                  });

      assertThat(folded).isFalse();
      assertThat(foldTask.run()).isEqualTo("value");
      assertThat(folded).isTrue();
    }

    @Test
    @DisplayName("fold() validates null mappers")
    void foldValidatesNullMappers() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThatNullPointerException()
          .isThrownBy(() -> path.fold(null, a -> a))
          .withMessageContaining("leftMapper must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.fold(e -> 0, null))
          .withMessageContaining("rightMapper must not be null");
    }

    @Test
    @DisplayName("getOrElse() produces the success value")
    void getOrElseProducesSuccessValue() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThat(path.getOrElse(0).run()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("getOrElse() produces the default on failure")
    void getOrElseProducesDefaultOnFailure() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThat(path.getOrElse(0).run()).isZero();
    }

    @Test
    @DisplayName("getOrElse() rejects a null default when called, before the task runs")
    void getOrElseRejectsNullDefault() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, Integer>vresultRight(TEST_INT).getOrElse(null))
          .withMessage("defaultValue must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Path.<String, Integer>vresultLeft(TEST_ERROR).getOrElse(null))
          .withMessage("defaultValue must not be null");
    }

    @Test
    @DisplayName("getOrElseGet() does not invoke the supplier on success")
    void getOrElseGetDoesNotInvokeSupplierOnSuccess() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      Integer result =
          path.getOrElseGet(
                  () -> {
                    invoked.set(true);
                    return 0;
                  })
              .run();

      assertThat(result).isEqualTo(TEST_INT);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("getOrElseGet() invokes the supplier on failure")
    void getOrElseGetInvokesSupplierOnFailure() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThat(path.getOrElseGet(() -> 99).run()).isEqualTo(99);
    }

    @Test
    @DisplayName("getOrElseGet() validates null supplier")
    void getOrElseGetValidatesNullSupplier() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThatNullPointerException()
          .isThrownBy(() -> path.getOrElseGet(null))
          .withMessageContaining("supplier must not be null");
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek, peekLeft)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms the success value")
    void mapTransformsSuccessValue() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> result = path.map(String::length);

      assertThatEither(execute(result)).hasRight(5);
    }

    @Test
    @DisplayName("map() short-circuits on failure without invoking the mapper")
    void mapShortCircuitsOnFailure() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, Integer> result =
          path.map(
              s -> {
                invoked.set(true);
                return s.length();
              });

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> "[" + s + "]");

      assertThatEither(execute(result)).hasRight("[HELLO!]");
    }

    @Test
    @DisplayName("peek() observes the success value without modifying it")
    void peekObservesSuccessValue() {
      AtomicBoolean called = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, String> result = path.peek(_ -> called.set(true));

      assertThat(called).isFalse();
      assertThatEither(execute(result)).hasRight(TEST_VALUE);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("peek() does not observe a failure")
    void peekDoesNotObserveFailure() {
      AtomicBoolean called = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.peek(_ -> called.set(true));

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("peek() validates null consumer")
    void peekValidatesNullConsumer() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.peek(null))
          .withMessageContaining("consumer must not be null");
    }

    @Test
    @DisplayName("peekLeft() observes the error without modifying it")
    void peekLeftObservesError() {
      AtomicBoolean called = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.peekLeft(_ -> called.set(true));

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("peekLeft() does not observe a success")
    void peekLeftDoesNotObserveSuccess() {
      AtomicBoolean called = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, String> result = path.peekLeft(_ -> called.set(true));

      assertThatEither(execute(result)).hasRight(TEST_VALUE);
      assertThat(called).isFalse();
    }

    @Test
    @DisplayName("peekLeft() validates null consumer")
    void peekLeftValidatesNullConsumer() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.peekLeft(null))
          .withMessageContaining("consumer must not be null");
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations")
    void viaChainsComputations() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> result = path.via(s -> Path.vresultRight(s.length()));

      assertThatEither(execute(result)).hasRight(5);
    }

    @Test
    @DisplayName("via() short-circuits on failure without invoking the mapper")
    void viaShortCircuitsOnFailure() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, Integer> result =
          path.via(
              s -> {
                invoked.set(true);
                return Path.vresultRight(s.length());
              });

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("via() propagates a failure produced by the mapper")
    void viaPropagatesMapperFailure() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> result = path.via(_ -> Path.vresultLeft(TEST_ERROR));

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() rejects a null result when run")
    void viaRejectsNullResultWhenRun() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, Integer> result = path.via(_ -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() throws for incompatible path type when run")
    void viaThrowsForIncompatibleType() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> result = path.via(Mismatched.step(s -> Path.id(s.length())));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining(
              "Type mismatch in via(): expected VResultPath but mapper returned IdPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> viaResult = path.via(s -> Path.vresultRight(s.length()));
      @SuppressWarnings("unchecked")
      VResultPath<String, Integer> flatMapResult =
          (VResultPath<String, Integer>) path.flatMap(s -> Path.vresultRight(s.length()));

      assertThat(execute(flatMapResult)).isEqualTo(execute(viaResult));
    }

    @Test
    @DisplayName("then() sequences computations discarding the value")
    void thenSequencesComputationsDiscardingValue() {
      VResultPath<String, String> path = Path.vresultRight("ignored");

      VResultPath<String, Integer> result = path.then(() -> Path.vresultRight(TEST_INT));

      assertThatEither(execute(result)).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("then() short-circuits on failure without invoking the supplier")
    void thenShortCircuitsOnFailure() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, Integer> result =
          path.then(
              () -> {
                invoked.set(true);
                return Path.vresultRight(TEST_INT);
              });

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("then() validates null supplier")
    void thenValidatesNullSupplier() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.then(null))
          .withMessageContaining("supplier must not be null");
    }

    @Test
    @DisplayName("then() rejects a null result when run")
    void thenRejectsNullResultWhenRun() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, Integer> result = path.then(() -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining("supplier must not return null");
    }

    @Test
    @DisplayName("then() throws for incompatible path type when run")
    void thenThrowsForIncompatibleType() {
      VResultPath<String, String> path = Path.vresultRight("hello");

      VResultPath<String, Integer> result = path.then(Mismatched.supplier(() -> Path.id(TEST_INT)));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining(
              "Type mismatch in then(): expected VResultPath but supplier returned IdPath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith, zipWith3)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two success values")
    void zipWithCombinesTwoSuccessValues() {
      VResultPath<String, String> first = Path.vresultRight("hello");
      VResultPath<String, Integer> second = Path.vresultRight(3);

      VResultPath<String, String> result = first.zipWith(second, String::repeat);

      assertThatEither(execute(result)).hasRight("hellohellohello");
    }

    @Test
    @DisplayName("zipWith() short-circuits on the first failure without running the second task")
    void zipWithShortCircuitsOnFirstFailure() {
      AtomicBoolean secondRan = new AtomicBoolean(false);
      VResultPath<String, String> first = Path.vresultLeft(TEST_ERROR);
      VResultPath<String, Integer> second =
          Path.vresultDefer(
              () -> {
                secondRan.set(true);
                return Either.right(3);
              });

      VResultPath<String, String> result = first.zipWith(second, String::repeat);

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(secondRan).isFalse();
    }

    @Test
    @DisplayName("zipWith() propagates the second failure")
    void zipWithPropagatesSecondFailure() {
      VResultPath<String, String> first = Path.vresultRight("hello");
      VResultPath<String, Integer> second = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = first.zipWith(second, String::repeat);

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(Path.vresultRight("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith() throws for incompatible path type")
    void zipWithThrowsForIncompatibleType() {
      VResultPath<String, String> path = Path.vresultRight("hello");
      IdPath<Integer> idPath = Path.id(TEST_INT);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(idPath), (s, n) -> s + n))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected VResultPath but other was IdPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() combines three success values")
    void zipWith3CombinesThreeSuccessValues() {
      VResultPath<String, String> first = Path.vresultRight("hello");
      VResultPath<String, String> second = Path.vresultRight(" ");
      VResultPath<String, String> third = Path.vresultRight("world");

      VResultPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThatEither(execute(result)).hasRight("hello world");
    }

    @Test
    @DisplayName("zipWith3() short-circuits on the first failure")
    void zipWith3ShortCircuitsOnFirstFailure() {
      VResultPath<String, String> first = Path.vresultLeft(TEST_ERROR);
      VResultPath<String, String> second = Path.vresultRight(" ");
      VResultPath<String, String> third = Path.vresultRight("world");

      VResultPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("zipWith3() short-circuits on the second failure without running the third task")
    void zipWith3ShortCircuitsOnSecondFailure() {
      AtomicBoolean thirdRan = new AtomicBoolean(false);
      VResultPath<String, String> first = Path.vresultRight("hello");
      VResultPath<String, String> second = Path.vresultLeft(TEST_ERROR);
      VResultPath<String, String> third =
          Path.vresultDefer(
              () -> {
                thirdRan.set(true);
                return Either.right("world");
              });

      VResultPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
      assertThat(thirdRan).isFalse();
    }

    @Test
    @DisplayName("zipWith3() propagates the third failure")
    void zipWith3PropagatesThirdFailure() {
      VResultPath<String, String> first = Path.vresultRight("hello");
      VResultPath<String, String> second = Path.vresultRight(" ");
      VResultPath<String, String> third = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThatEither(execute(result)).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("zipWith3() validates null parameters")
    void zipWith3ValidatesNullParameters() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);
      VResultPath<String, String> other = Path.vresultRight("x");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(null, other, (a, b, c) -> a))
          .withMessageContaining("second must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(other, null, (a, b, c) -> a))
          .withMessageContaining("third must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(other, other, null))
          .withMessageContaining("combiner must not be null");
    }
  }

  @Nested
  @DisplayName("Recoverable Operations")
  class RecoverableOperationsTests {

    @Test
    @DisplayName("recover() provides a fallback value on failure")
    void recoverProvidesFallback() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.recover(e -> "recovered:" + e);

      assertThatEither(execute(result)).hasRight("recovered:boom");
    }

    @Test
    @DisplayName("recover() keeps the original value on success")
    void recoverKeepsOriginalOnSuccess() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, String> result =
          path.recover(
              _ -> {
                invoked.set(true);
                return "fallback";
              });

      assertThatEither(execute(result)).hasRight(TEST_VALUE);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("recover() validates null recovery")
    void recoverValidatesNullRecovery() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.recover(null))
          .withMessageContaining("recovery must not be null");
    }

    @Test
    @DisplayName("recoverWith() provides a fallback path on failure")
    void recoverWithProvidesFallbackPath() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.recoverWith(_ -> Path.vresultRight("recovered"));

      assertThatEither(execute(result)).hasRight("recovered");
    }

    @Test
    @DisplayName("recoverWith() may recover to another failure")
    void recoverWithMayRecoverToAnotherFailure() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.recoverWith(e -> Path.vresultLeft(e + "!"));

      assertThatEither(execute(result)).hasLeft("boom!");
    }

    @Test
    @DisplayName("recoverWith() keeps the original value on success")
    void recoverWithKeepsOriginalOnSuccess() {
      AtomicBoolean invoked = new AtomicBoolean(false);
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, String> result =
          path.recoverWith(
              _ -> {
                invoked.set(true);
                return Path.vresultRight("fallback");
              });

      assertThatEither(execute(result)).hasRight(TEST_VALUE);
      assertThat(invoked).isFalse();
    }

    @Test
    @DisplayName("recoverWith() validates null recovery")
    void recoverWithValidatesNullRecovery() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.recoverWith(null))
          .withMessageContaining("recovery must not be null");
    }

    @Test
    @DisplayName("recoverWith() rejects a null result when run")
    void recoverWithRejectsNullResultWhenRun() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.recoverWith(_ -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining("recovery must not return null");
    }

    @Test
    @DisplayName("recoverWith() throws when recovery returns non-VResultPath")
    void recoverWithThrowsForNonVResultPath() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result =
          path.recoverWith(Mismatched.recovery(_ -> Path.right("recovered")));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining(
              "Type mismatch in recoverWith(): expected VResultPath"
                  + " but recovery returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() throws when alternative returns non-VResultPath")
    void orElseThrowsForNonVResultPath() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result =
          path.orElse(Mismatched.alternative(() -> Path.right("other")));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> execute(result))
          .withMessageContaining(
              "Type mismatch in orElse(): expected VResultPath but alternative returned EitherPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() names the alternative when it returns null")
    void orElseRejectsNullAlternativeResult() {
      VResultPath<String, String> result =
          Path.<String, String>vresultLeft(TEST_ERROR).orElse(() -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> execute(result))
          .withMessage("alternative must not return null");
    }

    @Test
    @DisplayName("orElse() provides an alternative on failure")
    void orElseProvidesAlternative() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<String, String> result = path.orElse(() -> Path.vresultRight("alternative"));

      assertThatEither(execute(result)).hasRight("alternative");
    }

    @Test
    @DisplayName("orElse() keeps the original value on success")
    void orElseKeepsOriginalOnSuccess() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VResultPath<String, String> result = path.orElse(() -> Path.vresultRight("alternative"));

      assertThatEither(execute(result)).hasRight(TEST_VALUE);
    }

    @Test
    @DisplayName("orElse() validates null alternative")
    void orElseValidatesNullAlternative() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.orElse(null))
          .withMessageContaining("alternative must not be null");
    }

    @Test
    @DisplayName("mapError() transforms the error channel")
    void mapErrorTransformsErrorChannel() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<Integer, Integer> result = path.mapError(String::length);

      assertThatEither(execute(result)).hasLeft(4);
    }

    @Test
    @DisplayName("mapError() leaves the success channel untouched")
    void mapErrorLeavesSuccessChannelUntouched() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      VResultPath<Integer, Integer> result = path.mapError(String::length);

      assertThatEither(execute(result)).hasRight(TEST_INT);
    }

    @Test
    @DisplayName("mapError() validates null mapper")
    void mapErrorValidatesNullMapper() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      assertThatNullPointerException()
          .isThrownBy(() -> path.mapError(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("bimap() transforms the error channel on failure")
    void bimapTransformsErrorChannel() {
      VResultPath<String, Integer> path = Path.vresultLeft(TEST_ERROR);

      VResultPath<Integer, String> result = path.bimap(String::length, n -> "Value: " + n);

      assertThatEither(execute(result)).hasLeft(4);
    }

    @Test
    @DisplayName("bimap() transforms the success channel on success")
    void bimapTransformsSuccessChannel() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      VResultPath<Integer, String> result = path.bimap(String::length, n -> "Value: " + n);

      assertThatEither(execute(result)).hasRight("Value: 42");
    }

    @Test
    @DisplayName("bimap() validates null mappers")
    void bimapValidatesNullMappers() {
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThatNullPointerException()
          .isThrownBy(() -> path.bimap(null, n -> n))
          .withMessageContaining("errorMapper must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.bimap(e -> e, null))
          .withMessageContaining("successMapper must not be null");
    }
  }

  @Nested
  @DisplayName("Laziness Semantics")
  class LazinessSemanticsTests {

    @Test
    @DisplayName("a composed pipeline executes nothing until run")
    void composedPipelineExecutesNothingUntilRun() {
      AtomicInteger sourceRuns = new AtomicInteger(0);
      AtomicInteger stepRuns = new AtomicInteger(0);

      VResultPath<String, Integer> pipeline =
          Path.<String, Integer>vresultDefer(() -> Either.right(sourceRuns.incrementAndGet()))
              .map(n -> n * 10)
              .via(
                  n ->
                      Path.vresultDefer(
                          () -> {
                            stepRuns.incrementAndGet();
                            return Either.right(n + 1);
                          }));

      assertThat(sourceRuns.get()).isZero();
      assertThat(stepRuns.get()).isZero();

      assertThatEither(execute(pipeline)).hasRight(11);
      assertThat(sourceRuns.get()).isEqualTo(1);
      assertThat(stepRuns.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("running the carrier twice re-executes the pipeline")
    void runningCarrierTwiceReExecutesPipeline() {
      AtomicInteger runs = new AtomicInteger(0);
      VResultPath<String, Integer> path =
          Path.vresultDefer(() -> Either.right(runs.incrementAndGet()));

      assertThatEither(execute(path)).hasRight(1);
      assertThatEither(execute(path)).hasRight(2);
      assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("a failure short-circuits downstream effects")
    void failureShortCircuitsDownstreamEffects() {
      AtomicBoolean downstreamRan = new AtomicBoolean(false);

      VResultPath<String, Integer> pipeline =
          Path.<String, Integer>vresultLeft(TEST_ERROR)
              .via(
                  n ->
                      Path.vresultDefer(
                          () -> {
                            downstreamRan.set(true);
                            return Either.right(n + 1);
                          }));

      assertThatEither(execute(pipeline)).hasLeft(TEST_ERROR);
      assertThat(downstreamRan).isFalse();
    }

    @Test
    @DisplayName("a defect in the carrier propagates as from VTask.run()")
    void defectInCarrierPropagates() {
      IllegalStateException defect = new IllegalStateException("defect");
      VResultPath<String, Integer> path =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw defect;
                  }));

      assertThatThrownBy(() -> execute(path.map(n -> n + 1))).isSameAs(defect);
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toEitherPath() converts success to Right (blocking)")
    void toEitherPathConvertsSuccessToRight() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      EitherPath<String, String> result = path.toEitherPath();

      assertThatEither(result.run()).hasRight(TEST_VALUE);
    }

    @Test
    @DisplayName("toEitherPath() converts failure to Left (blocking)")
    void toEitherPathConvertsFailureToLeft() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      EitherPath<String, String> result = path.toEitherPath();

      assertThatEither(result.run()).hasLeft(TEST_ERROR);
    }

    @Test
    @DisplayName("toEitherPath() executes the carrier")
    void toEitherPathExecutesCarrier() {
      AtomicInteger runs = new AtomicInteger(0);
      VResultPath<String, Integer> path =
          Path.vresultDefer(() -> Either.right(runs.incrementAndGet()));

      EitherPath<String, Integer> result = path.toEitherPath();

      assertThat(runs.get()).isEqualTo(1);
      assertThatEither(result.run()).hasRight(1);
    }

    @Test
    @DisplayName("toEitherPath() propagates a defect from the carrier")
    void toEitherPathPropagatesDefect() {
      IllegalStateException defect = new IllegalStateException("defect");
      VResultPath<String, Integer> path =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw defect;
                  }));

      assertThatThrownBy(path::toEitherPath).isSameAs(defect);
    }

    @Test
    @DisplayName("toEitherPath() rejects a hand-written carrier that returns null")
    void toEitherPathRejectsNullEither() {
      VResultPath<String, Integer> path = VResultPath.fromVTask(() -> null);

      assertThatNullPointerException()
          .isThrownBy(path::toEitherPath)
          .withMessage("the task returned null, and a VTask always gives a value");
    }

    @Test
    @DisplayName("toVTaskPath() converts success to a successful task")
    void toVTaskPathConvertsSuccess() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      VTaskPath<String> result = path.toVTaskPath(IllegalStateException::new);

      assertThat(result.unsafeRun()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toVTaskPath() collapses failure into the VTask failure channel")
    void toVTaskPathCollapsesFailure() {
      VResultPath<String, String> path = Path.vresultLeft(TEST_ERROR);

      VTaskPath<String> result = path.toVTaskPath(IllegalStateException::new);

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(TEST_ERROR);
    }

    @Test
    @DisplayName("toVTaskPath() is lazy")
    void toVTaskPathIsLazy() {
      AtomicInteger runs = new AtomicInteger(0);
      VResultPath<String, Integer> path =
          Path.vresultDefer(() -> Either.right(runs.incrementAndGet()));

      VTaskPath<Integer> result = path.toVTaskPath(IllegalStateException::new);

      assertThat(runs.get()).isZero();
      assertThat(result.unsafeRun()).isEqualTo(1);
    }

    @Test
    @DisplayName("toVTaskPath() validates null errorToException")
    void toVTaskPathValidatesNullMapper() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.toVTaskPath(null))
          .withMessageContaining("errorToException must not be null");
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("toString() shows the deferred sentinel without forcing execution")
    void toStringShowsDeferredSentinel() {
      AtomicBoolean ran = new AtomicBoolean(false);
      VResultPath<String, Integer> path =
          Path.vresultDefer(
              () -> {
                ran.set(true);
                return Either.right(TEST_INT);
              });

      assertThat(path.toString()).isEqualTo("VResultPath(<deferred>)");
      assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("equals() returns true for the same instance")
    void equalsReturnsTrueForSameInstance() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThat(path.equals(path)).isTrue();
    }

    @Test
    @DisplayName("equals() returns true for paths sharing the same carrier")
    void equalsReturnsTrueForSharedCarrier() {
      VTask<Either<String, String>> carrier = VTask.succeed(Either.right(TEST_VALUE));

      VResultPath<String, String> path1 = VResultPath.fromVTask(carrier);
      VResultPath<String, String> path2 = VResultPath.fromVTask(carrier);

      assertThat(path1).isEqualTo(path2).hasSameHashCodeAs(path2);
    }

    @Test
    @DisplayName("equals() returns false for different carriers")
    void equalsReturnsFalseForDifferentCarriers() {
      VResultPath<String, String> path1 = Path.vresultRight(TEST_VALUE);
      VResultPath<String, String> path2 = Path.vresultRight(TEST_VALUE);

      assertThat(path1).isNotEqualTo(path2);
    }

    @Test
    @DisplayName("equals() returns false for non-VResultPath")
    void equalsReturnsFalseForOtherTypes() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThat(path.equals("not a path")).isFalse();
      assertThat(path.equals(null)).isFalse();
    }

    @Test
    @DisplayName("hashCode() is consistent")
    void hashCodeIsConsistent() {
      VResultPath<String, String> path = Path.vresultRight(TEST_VALUE);

      assertThat(path.hashCode()).isEqualTo(path.hashCode());
    }
  }

  @Nested
  @DisplayName("Law Verification")
  class LawVerificationTests {

    private final Function<Integer, VResultPath<String, String>> intToPath =
        x -> Path.vresultRight("result:" + x);

    private final Function<String, VResultPath<String, Integer>> stringToPath =
        s -> Path.vresultRight(s.length());

    @Test
    @DisplayName("Functor Identity Law: path.map(id) == path")
    void functorIdentityLaw() {
      VResultPath<String, Integer> right = Path.vresultRight(TEST_INT);
      VResultPath<String, Integer> left = Path.vresultLeft(TEST_ERROR);

      assertThat(execute(right.map(Function.identity()))).isEqualTo(execute(right));
      assertThat(execute(left.map(Function.identity()))).isEqualTo(execute(left));
    }

    @Test
    @DisplayName("Functor Composition Law: path.map(f).map(g) == path.map(g.compose(f))")
    void functorCompositionLaw() {
      Function<Integer, Integer> addOne = x -> x + 1;
      Function<Integer, Integer> twice = x -> x * 2;
      VResultPath<String, Integer> path = Path.vresultRight(TEST_INT);

      assertThat(execute(path.map(addOne).map(twice)))
          .isEqualTo(execute(path.map(addOne.andThen(twice))));
    }

    @Test
    @DisplayName("Monad Left Identity Law: pure(a).via(f) == f(a)")
    void monadLeftIdentityLaw() {
      int value = 10;

      assertThat(execute(VResultPath.<String, Integer>pure(value).via(intToPath)))
          .isEqualTo(execute(intToPath.apply(value)));
    }

    @Test
    @DisplayName("Monad Right Identity Law: path.via(pure) == path")
    void monadRightIdentityLaw() {
      VResultPath<String, Integer> right = Path.vresultRight(TEST_INT);
      VResultPath<String, Integer> left = Path.vresultLeft(TEST_ERROR);

      assertThat(execute(right.via(VResultPath::pure))).isEqualTo(execute(right));
      assertThat(execute(left.via(VResultPath::pure))).isEqualTo(execute(left));
    }

    @Test
    @DisplayName("Monad Associativity Law: path.via(f).via(g) == path.via(x -> f(x).via(g))")
    void monadAssociativityLaw() {
      VResultPath<String, Integer> path = Path.vresultRight(10);

      assertThat(execute(path.via(intToPath).via(stringToPath)))
          .isEqualTo(execute(path.via(x -> intToPath.apply(x).via(stringToPath))));
    }

    @Test
    @DisplayName("raiseError() short-circuit invariant: raiseError(e).via(f) == raiseError(e)")
    void raiseErrorShortCircuitInvariant() {
      VResultPath<String, Integer> failed = VResultPath.raiseError(TEST_ERROR);

      assertThat(execute(failed.via(intToPath.compose(Function.identity()))))
          .isEqualTo(execute(VResultPath.<String, String>raiseError(TEST_ERROR)));
    }
  }

  @Nested
  @DisplayName("Outcome-aware structured concurrency")
  class OutcomeAwareConcurrency {

    @Test
    @DisplayName("firstSuccess: the first Right wins")
    void firstSuccessWinnerWins() {
      CountDownLatch blocked = new CountDownLatch(1);
      VResultPath<String, String> slow =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    blocked.await();
                    return Either.right("slow");
                  }));
      VResultPath<String, String> fast = VResultPath.pure("fast");

      Either<NonEmptyList<String>, String> result =
          VResultPath.firstSuccess(List.of(slow, fast)).run().run();
      assertThatEither(result).isRight().hasRight("fast");
    }

    @Test
    @DisplayName("firstSuccess: typed failures do not abort; all are collected in order")
    void firstSuccessCollectsAllTypedFailures() {
      VResultPath<String, String> a = VResultPath.raiseError("a failed");
      VResultPath<String, String> b = VResultPath.raiseError("b failed");
      VResultPath<String, String> c = VResultPath.raiseError("c failed");

      Either<NonEmptyList<String>, String> result =
          VResultPath.firstSuccess(List.of(a, b, c)).run().run();
      assertThat(result.isLeft()).isTrue();
      assertThat(result.getLeft().toJavaList()).containsExactly("a failed", "b failed", "c failed");
    }

    @Test
    @DisplayName("firstSuccess: a Left does not stop a later Right from winning")
    void firstSuccessLeftThenRight() {
      VResultPath<String, String> failing = VResultPath.raiseError("nope");
      VResultPath<String, String> winning = VResultPath.pure("won");

      Either<NonEmptyList<String>, String> result =
          VResultPath.firstSuccess(List.of(failing, winning)).run().run();
      assertThatEither(result).isRight().hasRight("won");
    }

    @Test
    @DisplayName("firstSuccess: a winning Right outranks a defect from another candidate")
    void firstSuccessWinnerOutranksDefect() {
      VResultPath<String, String> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      VResultPath<String, String> healthy = VResultPath.pure("won anyway");

      Either<NonEmptyList<String>, String> result =
          VResultPath.firstSuccess(List.of(defective, healthy)).run().run();
      assertThatEither(result).isRight().hasRight("won anyway");
    }

    @Test
    @DisplayName("firstSuccess: the NonEmptyList overload makes emptiness unrepresentable")
    void firstSuccessNonEmptyListOverload() {
      Either<NonEmptyList<String>, String> result =
          VResultPath.firstSuccess(
                  NonEmptyList.of(
                      VResultPath.<String, String>raiseError("nope"),
                      List.of(VResultPath.<String, String>pure("via NEL"))))
              .run()
              .run();
      assertThatEither(result).isRight().hasRight("via NEL");
      assertThatNullPointerException()
          .isThrownBy(
              () -> VResultPath.firstSuccess((NonEmptyList<VResultPath<String, String>>) null))
          .withMessage("candidates must not be null");
    }

    @Test
    @DisplayName("firstSuccess: a defect fails the race when no candidate ever succeeds")
    void firstSuccessDefectPropagates() {
      VResultPath<String, String> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      VResultPath<String, String> typed = VResultPath.raiseError("typed");

      assertThatThrownBy(() -> VResultPath.firstSuccess(List.of(defective, typed)).run().run())
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("firstSuccess: guards")
    void firstSuccessGuards() {
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.firstSuccess((List<VResultPath<String, String>>) null))
          .withMessage("candidates must not be null");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> VResultPath.firstSuccess(List.of()))
          .withMessage("candidates must not be empty");
      List<VResultPath<String, String>> withNull = new ArrayList<>();
      withNull.add(VResultPath.pure("ok"));
      withNull.add(null);
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.firstSuccess(withNull))
          .withMessage("candidates must not contain null");
    }

    @Test
    @DisplayName("allSucceed: all values in task order")
    void allSucceedCollectsInOrder() {
      Either<String, List<String>> result =
          VResultPath.allSucceed(
                  List.of(VResultPath.<String, String>pure("one"), VResultPath.pure("two")))
              .run()
              .run();
      assertThat(result.getRight()).containsExactly("one", "two");
    }

    @Test
    @DisplayName("allSucceed: the first typed failure is the result (fail-fast)")
    void allSucceedFailsFast() {
      Either<String, List<String>> result =
          VResultPath.allSucceed(
                  List.of(
                      VResultPath.<String, String>pure("fine"),
                      VResultPath.<String, String>raiseError("broke")))
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("broke");
    }

    @Test
    @DisplayName("allSucceed: empty input is vacuously successful; nulls are guarded")
    void allSucceedEmptyAndGuards() {
      Either<String, List<String>> result =
          VResultPath.<String, String>allSucceed(List.of()).run().run();
      assertThat(result.getRight()).isEmpty();
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.allSucceed(null))
          .withMessage("tasks must not be null");
      List<VResultPath<String, String>> withNull = new ArrayList<>();
      withNull.add(null);
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.allSucceed(withNull))
          .withMessage("tasks must not contain null");
    }

    @Test
    @DisplayName("allSucceed: a defect propagates, not typed")
    void allSucceedDefectPropagates() {
      VResultPath<String, String> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      assertThatThrownBy(() -> VResultPath.allSucceed(List.of(defective)).run().run())
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("allSucceedAccumulating: every typed failure is collected in task order")
    void allSucceedAccumulatingCollectsAll() {
      Either<NonEmptyList<String>, List<String>> mixed =
          VResultPath.allSucceedAccumulating(
                  List.of(
                      VResultPath.<String, String>raiseError("first"),
                      VResultPath.<String, String>pure("ok"),
                      VResultPath.<String, String>raiseError("second")))
              .run()
              .run();
      assertThat(mixed.getLeft().toJavaList()).containsExactly("first", "second");

      Either<NonEmptyList<String>, List<String>> allRight =
          VResultPath.allSucceedAccumulating(
                  List.of(
                      VResultPath.<String, String>pure("one"),
                      VResultPath.<String, String>pure("two")))
              .run()
              .run();
      assertThat(allRight.getRight()).containsExactly("one", "two");

      Either<NonEmptyList<String>, List<String>> empty =
          VResultPath.<String, String>allSucceedAccumulating(List.of()).run().run();
      assertThat(empty.getRight()).isEmpty();

      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.allSucceedAccumulating(null))
          .withMessage("tasks must not be null");
      List<VResultPath<String, String>> withNull = new ArrayList<>();
      withNull.add(null);
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.allSucceedAccumulating(withNull))
          .withMessage("tasks must not contain null");
    }

    @Test
    @DisplayName("withTimeout: a timeout becomes the designated typed error, on the railway")
    void withTimeoutBecomesTypedError() {
      VResultPath<String, String> stuck =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    Thread.sleep(5000); // until the timeout interrupts it
                    return Either.right("unreachable");
                  }));
      Either<String, String> result =
          stuck.withTimeout(Duration.ofMillis(50), () -> "took too long").run().run();
      assertThatEither(result).isLeft().hasLeft("took too long");
    }

    @Test
    @DisplayName("detachOnCancel().withTimeout() gives its Left when the budget runs out")
    void detachedTimeoutGivesItsLeftWhenTheBudgetRunsOut() throws InterruptedException {
      HeldTask held = new HeldTask();
      try {
        Either<String, Integer> result =
            VResultPath.fromVTask(held.task(Either.<String, Integer>right(1)))
                .detachOnCancel()
                .withTimeout(Duration.ofMillis(20), () -> "took too long")
                .run()
                .run();
        assertThatEither(result).isLeft().hasLeft("took too long");
        assertThat(held.finished()).as("the computation is still running").isFalse();
        assertThat(held.sawInterrupt()).isTrue();
      } finally {
        held.release();
      }
    }

    @Test
    @DisplayName("withTimeout: completion within budget and non-timeout defects are untouched")
    void withTimeoutPassesThroughOtherOutcomes() {
      Either<String, String> ok =
          VResultPath.<String, String>pure("quick")
              .withTimeout(Duration.ofSeconds(5), () -> "unused")
              .run()
              .run();
      assertThatEither(ok).isRight().hasRight("quick");

      VResultPath<String, String> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      assertThatThrownBy(
              () -> defective.withTimeout(Duration.ofSeconds(5), () -> "unused").run().run())
          .isInstanceOf(IllegalStateException.class);

      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.<String, String>pure("x").withTimeout(null, () -> "e"))
          .withMessage("duration must not be null");
      assertThatNullPointerException()
          .isThrownBy(
              () -> VResultPath.<String, String>pure("x").withTimeout(Duration.ofSeconds(1), null))
          .withMessage("onTimeout must not be null");
    }

    @Test
    @DisplayName("allSucceed, allSucceedAccumulating, firstSuccess: each run answers on its own")
    void scopeCombinatorsAnswerEachRunOnItsOwn() {
      VResultPath<String, List<String>> all =
          VResultPath.allSucceed(
              List.of(VResultPath.<String, String>pure("one"), VResultPath.pure("two")));
      VResultPath<NonEmptyList<String>, List<String>> accumulated =
          VResultPath.allSucceedAccumulating(
              List.of(VResultPath.<String, String>raiseError("broke"), VResultPath.pure("fine")));
      AtomicInteger calls = new AtomicInteger();
      VResultPath<NonEmptyList<String>, Integer> race =
          VResultPath.firstSuccess(
              List.of(
                  VResultPath.<String, Integer>fromVTask(
                      VTask.of(() -> Either.right(calls.incrementAndGet())))));

      for (int run = 1; run <= 2; run++) {
        assertThatEither(all.run().run()).isRight().hasRight(List.of("one", "two"));
        assertThatEither(accumulated.run().run()).isLeft().hasLeft(NonEmptyList.of("broke"));
        assertThatEither(race.run().run()).isRight().hasRight(run);
      }
    }

    @Test
    @DisplayName("allSucceed: a value a fork cannot put back fails a Left, as it fails a Right")
    void allSucceedFailsALeftWhoseForkCannotPutBack() {
      Thread holder = Thread.currentThread();
      try (ContextPropagation.Registration _ =
          ContextPropagation.registerThreadLocal(
              () -> Thread.currentThread() == holder ? "held" : null,
              _ -> {},
              () -> {
                throw new IllegalStateException("cannot clear");
              })) {
        VResultPath<String, List<String>> lefts =
            VResultPath.allSucceed(
                List.of(VResultPath.<String, String>raiseError("a"), VResultPath.raiseError("b")));
        VResultPath<String, List<String>> rights =
            VResultPath.allSucceed(
                List.of(VResultPath.<String, String>pure("a"), VResultPath.pure("b")));

        assertThatThrownBy(lefts::unsafeRun)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear");
        assertThatThrownBy(rights::unsafeRun)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear");
      }
    }
  }

  @Nested
  @DisplayName("bracketOutcome")
  class BracketOutcome {

    private final List<String> releaseLog = new ArrayList<>();

    private VTask<String> logRelease(String resource, Either<Maybe<String>, String> outcome) {
      return VTask.delay(
          () -> {
            releaseLog.add(
                resource
                    + ":"
                    + outcome.fold(
                        error -> error.map(e -> "compensate " + e).orElse("compensate untyped"),
                        _ -> "confirm"));
            return "released";
          });
    }

    @Test
    @DisplayName("a Right outcome reaches release as confirm")
    void rightOutcomeConfirms() {
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>pure("res"),
                  resource -> VResultPath.pure("used " + resource),
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();
      assertThatEither(result).isRight().hasRight("used res");
      assertThat(releaseLog).containsExactly("res:confirm");
    }

    @Test
    @DisplayName("a typed failure from use reaches release as compensate, then surfaces")
    void leftOutcomeCompensates() {
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>pure("res"),
                  resource -> VResultPath.<String, String>raiseError("card declined"),
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("card declined");
      assertThat(releaseLog).containsExactly("res:compensate card declined");
    }

    @Test
    @DisplayName("use throwing during path CONSTRUCTION still releases - no leak")
    void useThrowingDuringConstructionStillReleases() {
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>pure("res"),
                  resource -> {
                    throw new IllegalStateException("failed before any task ran");
                  },
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("failed before any task ran");
      assertThat(releaseLog).containsExactly("res:compensate failed before any task ran");
    }

    @Test
    @DisplayName("a defect in use is typed through onDefect, and release still compensates")
    void defectInUseIsTypedAndReleased() {
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>pure("res"),
                  resource ->
                      VResultPath.<String, String>fromVTask(
                          VTask.of(
                              () -> {
                                throw new IllegalStateException("wire snapped");
                              })),
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("wire snapped");
      assertThat(releaseLog).containsExactly("res:compensate wire snapped");
    }

    @Test
    @DisplayName("a typed failure from acquire skips use and release")
    void acquireFailureSkipsUseAndRelease() {
      AtomicInteger useCalls = new AtomicInteger();
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>raiseError("no capacity"),
                  resource -> {
                    useCalls.incrementAndGet();
                    return VResultPath.pure("never");
                  },
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("no capacity");
      assertThat(useCalls).hasValue(0);
      assertThat(releaseLog).isEmpty();
    }

    @Test
    @DisplayName("a defect from release propagates - broken cleanup must be visible")
    void releaseDefectPropagates() {
      assertThatThrownBy(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.pure("used"),
                          (resource, outcome) ->
                              VTask.of(
                                  () -> {
                                    throw new IllegalStateException("cleanup broke");
                                  }),
                          Throwable::getMessage)
                      .run()
                      .run())
          .isInstanceOf(IllegalStateException.class);
    }

    private VResultPath<String, String> failingUse(
        Throwable defect, Function<Throwable, String> onDefect) {
      return VResultPath.bracketOutcome(
          VResultPath.<String, String>pure("res"),
          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
          this::logRelease,
          onDefect);
    }

    @Test
    @DisplayName("onDefect returning null still releases once, then fails naming onDefect")
    void onDefectReturningNullStillReleases() {
      IllegalStateException defect = new IllegalStateException("wire snapped");

      assertThatNullPointerException()
          .isThrownBy(() -> failingUse(defect, d -> null).run().run())
          .withMessage("onDefect must not return null")
          .withCause(defect);
      assertThat(releaseLog).containsExactly("res:compensate untyped");
    }

    @Test
    @DisplayName("onDefect throwing still releases once, then fails with its exception")
    void onDefectThrowingStillReleases() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      IllegalArgumentException broken = new IllegalArgumentException("onDefect broke");

      assertThatThrownBy(
              () ->
                  failingUse(
                          defect,
                          d -> {
                            throw broken;
                          })
                      .run()
                      .run())
          .isSameAs(broken)
          .hasSuppressedException(defect);
      assertThat(releaseLog).containsExactly("res:compensate untyped");
    }

    @Test
    @DisplayName(
        "onDefect rethrowing or wrapping the defect adds no duplicate; unwrapping keeps it")
    void onDefectRelatedToTheDefectAddsNoDuplicate() {
      IllegalStateException inner = new IllegalStateException("inner");
      IllegalStateException defect = new IllegalStateException("wire snapped", inner);

      assertThatThrownBy(
              () ->
                  failingUse(
                          defect,
                          d -> {
                            throw (RuntimeException) d;
                          })
                      .run()
                      .run())
          .isSameAs(defect)
          .hasNoSuppressedExceptions();
      assertThatThrownBy(
              () ->
                  failingUse(
                          defect,
                          d -> {
                            throw new IllegalArgumentException(d);
                          })
                      .run()
                      .run())
          .hasCause(defect)
          .hasNoSuppressedExceptions();
      assertThatThrownBy(
              () ->
                  failingUse(
                          defect,
                          d -> {
                            throw (RuntimeException) d.getCause();
                          })
                      .run()
                      .run())
          .isSameAs(inner)
          .hasSuppressedException(defect);
      assertThat(releaseLog)
          .containsExactly(
              "res:compensate untyped", "res:compensate untyped", "res:compensate untyped");
    }

    @Test
    @DisplayName("an onDefect failure whose cause chain loops still carries the defect")
    void cyclicCauseChainIsWalkedOnce() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      IllegalArgumentException broken = new IllegalArgumentException("onDefect broke");
      IllegalArgumentException loop = new IllegalArgumentException("loop");
      broken.initCause(loop);
      loop.initCause(broken);

      assertThatThrownBy(
              () ->
                  failingUse(
                          defect,
                          d -> {
                            throw broken;
                          })
                      .run()
                      .run())
          .isSameAs(broken)
          .hasSuppressedException(defect);
    }

    @Test
    @DisplayName("a release that is interrupted on an untyped defect carries the pending failure")
    void interruptedReleaseCarriesThePendingFailure() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      InterruptedException releaseStopped = new InterruptedException("release stopped");

      Throwable thrown =
          catchThrowable(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
                          (resource, outcome) -> VTask.<String>fail(releaseStopped),
                          d -> null)
                      .run()
                      .execute());

      try {
        assertThat(thrown).isSameAs(releaseStopped);
        assertThat(thrown.getSuppressed())
            .singleElement()
            .satisfies(pending -> assertThat(pending).hasCause(defect));
      } finally {
        Thread.interrupted(); // leave the test thread's interrupt status clear
      }
    }

    @Test
    @DisplayName("a release that fails on an untyped defect carries the pending failure")
    void releaseFailingCarriesThePendingFailure() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      IllegalStateException cleanup = new IllegalStateException("cleanup broke");

      Throwable thrown =
          catchThrowable(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
                          (resource, outcome) -> VTask.succeed(outcome.getLeft().get().length()),
                          d -> null)
                      .run()
                      .run());
      Throwable failedTask =
          catchThrowable(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
                          (resource, outcome) -> VTask.<String>fail(cleanup),
                          d -> null)
                      .run()
                      .run());

      assertThat(thrown).isInstanceOf(NoSuchElementException.class);
      assertThat(thrown.getSuppressed())
          .singleElement()
          .satisfies(
              pending ->
                  assertThat(pending).hasMessage("onDefect must not return null").hasCause(defect));
      assertThat(failedTask).isSameAs(cleanup);
      assertThat(cleanup.getSuppressed())
          .singleElement()
          .satisfies(pending -> assertThat(pending).hasMessage("onDefect must not return null"));
    }

    @Test
    @DisplayName("a release that throws with nothing pending propagates unchanged")
    void releaseThrowingWithNothingPendingPropagates() {
      IllegalStateException cleanup = new IllegalStateException("cleanup broke");

      assertThatThrownBy(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.pure("used"),
                          (resource, outcome) -> {
                            throw cleanup;
                          },
                          Throwable::getMessage)
                      .run()
                      .run())
          .isSameAs(cleanup)
          .hasNoSuppressedExceptions();
    }

    @Test
    @DisplayName("an Error from onDefect still releases once on Left(Nothing), then is raised")
    void onDefectThrowingAnErrorStillReleases() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      AssertionError broken = new AssertionError("onDefect broke");
      List<Either<Maybe<String>, String>> released = new ArrayList<>();

      assertThatThrownBy(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
                          (resource, outcome) -> {
                            released.add(outcome);
                            return VTask.succeed("released");
                          },
                          d -> {
                            throw broken;
                          })
                      .run()
                      .run())
          .isSameAs(broken)
          .hasSuppressedException(defect);
      assertThat(released).containsExactly(Either.left(Maybe.nothing()));
    }

    @Test
    @DisplayName("an Error thrown while use builds its path is typed, and release still runs")
    void useThrowingAnErrorDuringConstructionStillReleases() {
      Either<String, String> result =
          VResultPath.bracketOutcome(
                  VResultPath.<String, String>pure("res"),
                  resource -> {
                    throw new AssertionError("built badly");
                  },
                  this::logRelease,
                  Throwable::getMessage)
              .run()
              .run();

      assertThatEither(result).isLeft().hasLeft("built badly");
      assertThat(releaseLog).containsExactly("res:compensate built badly");
    }

    @Test
    @DisplayName("an Error thrown by release carries the pending failure")
    void releaseThrowingAnErrorCarriesThePendingFailure() {
      IllegalStateException defect = new IllegalStateException("wire snapped");
      AssertionError cleanup = new AssertionError("cleanup broke");

      assertThatThrownBy(
              () ->
                  VResultPath.bracketOutcome(
                          VResultPath.<String, String>pure("res"),
                          resource -> VResultPath.<String, String>fromVTask(VTask.fail(defect)),
                          (resource, outcome) -> {
                            throw cleanup;
                          },
                          d -> null)
                      .run()
                      .run())
          .isSameAs(cleanup);
      assertThat(cleanup.getSuppressed())
          .singleElement()
          .satisfies(
              pending ->
                  assertThat(pending).hasMessage("onDefect must not return null").hasCause(defect));
    }

    /**
     * A booking whose use is cancelled while it blocks: it restores the interrupt status, as Java's
     * guidance asks of code that catches an {@link InterruptedException}, and fails.
     */
    private VResultPath<String, String> cancelledBooking(
        BiFunction<String, Either<Maybe<String>, String>, VTask<?>> release) {
      return VResultPath.bracketOutcome(
          VResultPath.<String, String>pure("seat"),
          seat ->
              VResultPath.<String, String>fromVTask(
                  VTask.of(
                      () -> {
                        Thread.currentThread().interrupt(); // the cancellation
                        try {
                          Thread.sleep(Duration.ofSeconds(10));
                        } catch (InterruptedException e) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException("cancelled", e);
                        }
                        return Either.right("booked");
                      })),
          release,
          defect -> "defect: " + defect.getMessage());
    }

    @Test
    @DisplayName("after a cancelled use, release runs with the interrupt status cleared")
    void releaseAfterCancelledUseRunsWithInterruptCleared() {
      AtomicBoolean interruptedDuringRelease = new AtomicBoolean(true);

      try {
        Either<String, String> result =
            cancelledBooking(
                    (seat, outcome) ->
                        VTask.delay(
                            () -> {
                              interruptedDuringRelease.set(Thread.currentThread().isInterrupted());
                              return "released";
                            }))
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("defect: cancelled");
        assertThat(interruptedDuringRelease).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("after a cancelled use, a release that blocks finishes")
    void blockingReleaseFinishesAfterCancelledUse() {
      AtomicBoolean released = new AtomicBoolean();

      try {
        Either<String, String> result =
            cancelledBooking(
                    (seat, outcome) ->
                        VTask.of(
                            () -> {
                              Thread.sleep(1);
                              released.set(true);
                              return "released";
                            }))
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("defect: cancelled");
        assertThat(released).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("a release interrupted in its turn reports its defect, and the status is restored")
    void interruptedReleaseReportsItsDefect() {
      try {
        Throwable thrown =
            catchThrowable(
                () ->
                    cancelledBooking(
                            (seat, outcome) ->
                                VTask.of(
                                    () -> {
                                      Thread.currentThread().interrupt();
                                      Thread.sleep(1);
                                      return "released";
                                    }))
                        .run()
                        .run());

        assertThat(thrown)
            .isInstanceOf(VTaskExecutionException.class)
            .cause()
            .isInstanceOf(InterruptedException.class)
            .hasNoSuppressedExceptions();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("a use cancelled while it builds its path is released with the status cleared")
    void useCancelledDuringConstructionIsReleasedWithInterruptCleared() {
      AtomicBoolean interruptedDuringRelease = new AtomicBoolean(true);

      try {
        Either<String, String> result =
            VResultPath.<String, String, String>bracketOutcome(
                    VResultPath.<String, String>pure("seat"),
                    seat -> {
                      Thread.currentThread().interrupt();
                      throw new IllegalStateException("cancelled");
                    },
                    (seat, outcome) ->
                        VTask.delay(
                            () -> {
                              interruptedDuringRelease.set(Thread.currentThread().isInterrupted());
                              return "released";
                            }),
                    Throwable::getMessage)
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("cancelled");
        assertThat(interruptedDuringRelease).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    /**
     * Runs a booking whose use returns {@code returned} with an interrupt left pending, as {@code
     * withBulkhead} and {@code withTimeout} can leave one, and whose release blocks.
     */
    private void assertBlockingReleaseFinishesAfterReturning(Either<String, String> returned) {
      AtomicBoolean released = new AtomicBoolean();

      try {
        Either<String, String> result =
            VResultPath.bracketOutcome(
                    VResultPath.<String, String>pure("seat"),
                    seat ->
                        VResultPath.<String, String>fromVTask(
                            VTask.delay(
                                () -> {
                                  Thread.currentThread().interrupt();
                                  return returned;
                                })),
                    (seat, outcome) ->
                        VTask.of(
                            () -> {
                              Thread.sleep(1);
                              released.set(true);
                              return "released";
                            }),
                    Throwable::getMessage)
                .run()
                .run();

        assertThat(result).isEqualTo(returned);
        assertThat(released).isTrue();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("after a use returns Left with the status set, a release that blocks finishes")
    void blockingReleaseFinishesAfterReturnedLeft() {
      assertBlockingReleaseFinishesAfterReturning(Either.left("timed out"));
    }

    @Test
    @DisplayName("after a use returns Right with the status set, a release that blocks finishes")
    void blockingReleaseFinishesAfterReturnedRight() {
      assertBlockingReleaseFinishesAfterReturning(Either.right("booked"));
    }

    /** A booking whose use throws an {@link InterruptedException}, as a blocking call does. */
    private VResultPath<String, String> interruptedBooking(
        BiFunction<String, Either<Maybe<String>, String>, VTask<?>> release,
        Function<Throwable, String> onDefect) {
      return VResultPath.bracketOutcome(
          VResultPath.<String, String>pure("seat"),
          seat ->
              VResultPath.<String, String>fromVTask(
                  VTask.of(
                      () -> {
                        throw new InterruptedException("sleep interrupted");
                      })),
          release,
          onDefect);
    }

    @Test
    @DisplayName("an InterruptedException from use is typed, and the status is set after release")
    void interruptedExceptionFromUseSetsTheStatusAfterRelease() {
      AtomicBoolean interruptedDuringOnDefect = new AtomicBoolean(true);
      AtomicBoolean interruptedDuringRelease = new AtomicBoolean(true);

      try {
        Either<String, String> result =
            interruptedBooking(
                    (seat, outcome) ->
                        VTask.delay(
                            () -> {
                              interruptedDuringRelease.set(Thread.currentThread().isInterrupted());
                              return "released";
                            }),
                    defect -> {
                      interruptedDuringOnDefect.set(Thread.currentThread().isInterrupted());
                      return "defect: " + defect.getMessage();
                    })
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("defect: sleep interrupted");
        assertThat(interruptedDuringOnDefect).isFalse();
        assertThat(interruptedDuringRelease).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("after an InterruptedException from use, a failing release still sets the status")
    void failingReleaseAfterInterruptedExceptionSetsTheStatus() {
      IllegalStateException cleanup = new IllegalStateException("cleanup broke");

      try {
        assertThatThrownBy(
                () ->
                    interruptedBooking(
                            (seat, outcome) -> VTask.fail(cleanup), Throwable::getMessage)
                        .run()
                        .run())
            .isSameAs(cleanup);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("an InterruptedException wrapped in another defect does not set the status")
    void wrappedInterruptedExceptionLeavesTheStatusClear() {
      try {
        Either<String, String> result =
            failingUse(
                    new IllegalStateException("wire snapped", new InterruptedException()),
                    Throwable::getMessage)
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("wire snapped");
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("an InterruptedException from a use run through withBulkhead sets the status")
    void interruptedExceptionThroughBulkheadSetsTheStatus() {
      try {
        Either<String, String> result =
            VResultPath.bracketOutcome(
                    VResultPath.<String, String>pure("seat"),
                    seat ->
                        VResultPath.<String, String>fromVTask(
                                VTask.of(
                                    () -> {
                                      throw new InterruptedException("sleep interrupted");
                                    }))
                            .withBulkhead(Bulkhead.withMaxConcurrent(1)),
                    (seat, outcome) -> VTask.succeed("released"),
                    Throwable::getMessage)
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("sleep interrupted");
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName(
        "a use run through withRetry that throws InterruptedException runs once, and sets the status")
    void interruptedExceptionThroughRetryRunsOnce() {
      AtomicInteger attempts = new AtomicInteger();
      try {
        Either<String, String> result =
            VResultPath.bracketOutcome(
                    VResultPath.<String, String>pure("seat"),
                    seat ->
                        VResultPath.<String, String>fromVTask(
                                VTask.of(
                                    () -> {
                                      attempts.incrementAndGet();
                                      throw new InterruptedException("sleep interrupted");
                                    }))
                            .withRetry(RetryPolicy.fixed(3, Duration.ZERO)),
                    (seat, outcome) -> VTask.succeed("released"),
                    Throwable::getMessage)
                .run()
                .run();

        assertThatEither(result).isLeft().hasLeft("sleep interrupted");
        assertThat(attempts).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("in a Scope whose timeout cancels the use, a release that blocks finishes")
    void blockingReleaseFinishesWhenScopeTimeoutCancelsTheUse() {
      CountDownLatch useStarted = new CountDownLatch(1);
      AtomicBoolean released = new AtomicBoolean();
      VResultPath<String, String> booking =
          VResultPath.bracketOutcome(
              VResultPath.<String, String>pure("seat"),
              seat ->
                  VResultPath.<String, String>fromVTask(
                      VTask.of(
                          () -> {
                            useStarted.countDown();
                            try {
                              Thread.sleep(Duration.ofSeconds(10));
                            } catch (InterruptedException e) {
                              Thread.currentThread().interrupt();
                              throw new IllegalStateException("cancelled", e);
                            }
                            return Either.right("booked");
                          })),
              (seat, outcome) ->
                  VTask.of(
                      () -> {
                        Thread.sleep(1);
                        released.set(true);
                        return "released";
                      }),
              defect -> "defect: " + defect.getMessage());

      Throwable thrown =
          catchThrowable(
              () ->
                  Scope.<Either<String, String>>allSucceed()
                      .timeout(Duration.ofMillis(100))
                      .fork(booking.run())
                      .join()
                      .run());

      assertThat(useStarted.getCount()).as("the use started before the timeout").isZero();
      assertThat(thrown).cause().isInstanceOf(TimeoutException.class);
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("all arguments are eagerly guarded")
    void argumentsAreGuarded() {
      VResultPath<String, String> ok = VResultPath.pure("x");
      assertThatNullPointerException()
          .isThrownBy(
              () ->
                  VResultPath.bracketOutcome(
                      null, r -> ok, this::logRelease, Throwable::getMessage))
          .withMessage("acquire must not be null");
      assertThatNullPointerException()
          .isThrownBy(
              () -> VResultPath.bracketOutcome(ok, null, this::logRelease, Throwable::getMessage))
          .withMessage("use must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.bracketOutcome(ok, r -> ok, null, Throwable::getMessage))
          .withMessage("release must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> VResultPath.bracketOutcome(ok, r -> ok, this::logRelease, null))
          .withMessage("onDefect must not be null");
    }
  }

  @Nested
  @DisplayName("Resilience (withRetry, withCircuitBreaker, withBulkhead)")
  class Resilience {

    private final RetryPolicy immediate = RetryPolicy.fixed(3, Duration.ZERO);

    @Test
    @DisplayName("withRetry(policy): a business Left is never retried - it is a value")
    void businessLeftNeverRetried() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () -> {
                        attempts.incrementAndGet();
                        return Either.left("card declined");
                      }))
              .withRetry(immediate)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("card declined");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("withRetry(policy): a defect is retried per the policy")
    void defectRetriedPerPolicy() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () -> {
                        if (attempts.incrementAndGet() < 3) {
                          throw new IllegalStateException("flaky");
                        }
                        return Either.right(5);
                      }))
              .withRetry(immediate)
              .run()
              .run();
      assertThatEither(result).isRight().hasRight(5);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("withRetry(policy): stays lazy until run")
    void withRetryStaysLazy() {
      AtomicInteger attempts = new AtomicInteger();
      VResultPath<String, Integer> retried =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () -> {
                        attempts.incrementAndGet();
                        return Either.right(1);
                      }))
              .withRetry(immediate);
      assertThat(attempts).hasValue(0);
      retried.run().run();
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("withRetry(retryOn, policy): a selected Left is retried until Right")
    void selectedLeftRetried() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () ->
                          attempts.incrementAndGet() < 3
                              ? Either.left("transient")
                              : Either.right(9)))
              .withRetry("transient"::equals, immediate)
              .run()
              .run();
      assertThatEither(result).isRight().hasRight(9);
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("withRetry(retryOn, policy): an unselected Left completes immediately")
    void unselectedLeftImmediate() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () -> {
                        attempts.incrementAndGet();
                        return Either.left("card declined");
                      }))
              .withRetry("transient"::equals, immediate)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("card declined");
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("withRetry(retryOn, policy): typed exhaustion completes with the last Left")
    void typedExhaustionReturnsLastLeft() {
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(() -> Either.left("attempt-" + attempts.incrementAndGet())))
              .withRetry(e -> true, immediate)
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("attempt-3");
      assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("withRetry(retryOn, policy): defect exhaustion fails with RetryExhaustedException")
    void defectExhaustionThrows() {
      VResultPath<String, Integer> alwaysDown =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("always down");
                  }));
      assertThatExceptionOfType(RetryExhaustedException.class)
          .isThrownBy(() -> alwaysDown.withRetry(e -> true, immediate).run().run());
    }

    @Test
    @DisplayName("withRetry(retryOn, delayHint, policy): a selected Left's hint sets the wait")
    // A hint the retry ignores would wait out the minute-long schedule
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void selectedLeftHintSetsTheWait() {
      List<RetryEvent> events = new ArrayList<>();
      AtomicInteger attempts = new AtomicInteger();
      Either<String, Integer> result =
          VResultPath.<String, Integer>fromVTask(
                  VTask.of(
                      () -> attempts.incrementAndGet() < 2 ? Either.left("busy") : Either.right(4)))
              .withRetry(
                  "busy"::equals,
                  e -> Optional.of(Duration.ofMillis(2)),
                  RetryPolicy.fixed(2, Duration.ofMinutes(1)).onRetry(events::add))
              .run()
              .run();
      assertThatEither(result).isRight().hasRight(4);
      assertThat(events)
          .extracting(RetryEvent::nextDelay, RetryEvent::delaySource)
          .containsExactly(tuple(Duration.ofMillis(2), RetryEvent.DelaySource.HINT));
    }

    @Test
    @DisplayName("withCircuitBreaker: a Left is a value - it does not trip the circuit")
    void leftDoesNotTripBreaker() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      for (int i = 0; i < 10; i++) {
        VResultPath.<String, Integer>raiseError("declined").withCircuitBreaker(breaker).run().run();
      }
      Either<String, Integer> after =
          VResultPath.<String, Integer>pure(1).withCircuitBreaker(breaker).run().run();
      assertThatEither(after).isRight().hasRight(1);
    }

    @Test
    @DisplayName("withCircuitBreaker: an open circuit surfaces CircuitOpenException as a defect")
    void openCircuitSurfacesDefect() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();
      VResultPath<String, Integer> protectedPath =
          VResultPath.<String, Integer>pure(1).withCircuitBreaker(breaker);
      assertThatExceptionOfType(CircuitOpenException.class)
          .isThrownBy(() -> protectedPath.run().run());
    }

    @Test
    @DisplayName("withCircuitBreaker: the typed overload lands the rejection as a Left")
    void openCircuitTypedOverload() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();
      Either<String, Integer> result =
          VResultPath.<String, Integer>pure(1)
              .withCircuitBreaker(breaker, open -> "shed")
              .run()
              .run();
      assertThatEither(result).isLeft().hasLeft("shed");
    }

    @Test
    @DisplayName("withCircuitBreaker: the typed overload passes other defects through")
    void typedOverloadPassesOtherDefectsThrough() {
      VResultPath<String, Integer> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      VResultPath<String, Integer> protectedPath =
          defective.withCircuitBreaker(CircuitBreaker.withDefaults(), open -> "shed");
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(() -> protectedPath.run().run());
    }

    @Test
    @DisplayName("withBulkhead: success passes through when a permit is free")
    void bulkheadPassesThrough() {
      Either<String, Integer> result =
          VResultPath.<String, Integer>pure(3)
              .withBulkhead(Bulkhead.withMaxConcurrent(1))
              .run()
              .run();
      assertThatEither(result).isRight().hasRight(3);
    }

    @Test
    @DisplayName("withBulkhead: saturation rejects; the typed overload lands a Left")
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
                      VResultPath.<String, Integer>fromVTask(
                              VTask.of(
                                  () -> {
                                    holding.countDown();
                                    release.await();
                                    return Either.right(0);
                                  }))
                          .withBulkhead(bulkhead)
                          .run()
                          .run());
      try {
        holding.await();
        assertThatExceptionOfType(BulkheadFullException.class)
            .isThrownBy(
                () -> VResultPath.<String, Integer>pure(1).withBulkhead(bulkhead).run().run());
        Either<String, Integer> typed =
            VResultPath.<String, Integer>pure(1)
                .withBulkhead(bulkhead, full -> "no permit")
                .run()
                .run();
        assertThatEither(typed).isLeft().hasLeft("no permit");
      } finally {
        release.countDown();
        holder.join();
      }
    }

    @Test
    @DisplayName("withBulkhead: the typed overload passes other defects through")
    void bulkheadTypedOverloadPassesOtherDefectsThrough() {
      VResultPath<String, Integer> defective =
          VResultPath.fromVTask(
              VTask.of(
                  () -> {
                    throw new IllegalStateException("boom");
                  }));
      VResultPath<String, Integer> protectedPath =
          defective.withBulkhead(Bulkhead.withMaxConcurrent(1), full -> "no permit");
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(() -> protectedPath.run().run());
    }

    @Test
    @DisplayName("null arguments are rejected across the family")
    void nullArgumentsRejected() {
      VResultPath<String, Integer> path = VResultPath.pure(1);
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(null, immediate))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(e -> true, null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(null, e -> Optional.empty(), immediate))
          .withMessage("retryOn must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(e -> true, null, immediate))
          .withMessage("delayHint must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(e -> true, e -> Optional.empty(), null))
          .withMessage("policy must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withCircuitBreaker(null))
          .withMessage("circuitBreaker must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withCircuitBreaker(null, open -> "e"))
          .withMessage("circuitBreaker must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withCircuitBreaker(CircuitBreaker.withDefaults(), null))
          .withMessage("onOpen must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withBulkhead(null))
          .withMessage("bulkhead must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withBulkhead(null, full -> "e"))
          .withMessage("bulkhead must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withBulkhead(Bulkhead.withMaxConcurrent(1), null))
          .withMessage("onFull must not be null");
    }
  }

  @Nested
  @DisplayName("Memoisation")
  // Bound the wait so a memoisation regression cannot hang the build.
  @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  class MemoisationTests {

    @Test
    @DisplayName(
        "memoize() shares one run among the memoised path's runs, with a new cache per run")
    void memoizeSharesOneRun() {
      AtomicInteger runs = new AtomicInteger();
      VResultPath<String, Integer> program =
          VResultPath.<String, Integer>defer(() -> Either.right(runs.incrementAndGet()))
              .memoize()
              .via(token -> token.zipWith(token, Integer::sum));

      assertThatEither(execute(program)).hasRight(2);
      assertThat(runs).hasValue(1);
      assertThatEither(execute(program)).hasRight(4);
      assertThat(runs).hasValue(2);
    }

    @Test
    @DisplayName("memoize() keeps a Left, as a Left is a computed value")
    void memoizeKeepsALeft() {
      AtomicInteger runs = new AtomicInteger();
      VResultPath<String, Integer> lookup =
          VResultPath.defer(
              () -> {
                runs.incrementAndGet();
                return Either.left("no such SKU: LAMP-9");
              });

      VResultPath<String, Integer> memoised = execute(lookup.memoize()).getRight();

      assertThatEither(execute(memoised)).hasLeft("no such SKU: LAMP-9");
      assertThatEither(execute(memoised)).hasLeft("no such SKU: LAMP-9");
      assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("withRetry() around a memoised path retries a thrown failure")
    void withRetryRetriesAMemoisedPath() {
      AtomicInteger runs = new AtomicInteger();
      VTask<Either<String, String>> flaky =
          () -> {
            if (runs.incrementAndGet() < 3) {
              throw new IOException("connection reset");
            }
            return Either.right("value");
          };

      VResultPath<String, String> retried =
          VResultPath.fromVTask(flaky)
              .memoize()
              .via(token -> token.withRetry(RetryPolicy.fixed(3, Duration.ofMillis(1))));

      assertThatEither(execute(retried)).hasRight("value");
      assertThat(runs).hasValue(3);
    }

    @Test
    @DisplayName("a retry of a transient Left inside the memoised path is cached as its outcome")
    void retryInsideIsCachedAsItsOutcome() {
      AtomicInteger runs = new AtomicInteger();
      VResultPath<String, String> rates =
          VResultPath.defer(
              () ->
                  runs.incrementAndGet() < 3
                      ? Either.left("rates service busy")
                      : Either.right("1.17"));
      VResultPath<String, String> memoised =
          execute(
                  rates
                      .withRetry(
                          error -> error.endsWith("busy"),
                          RetryPolicy.fixed(3, Duration.ofMillis(1)))
                      .memoize())
              .getRight();

      assertThatEither(execute(memoised)).hasRight("1.17");
      assertThatEither(execute(memoised)).hasRight("1.17");
      assertThat(runs).hasValue(3);
    }
  }
}
