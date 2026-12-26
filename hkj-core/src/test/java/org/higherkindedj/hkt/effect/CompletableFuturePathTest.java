// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.sql.SQLTransientException;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Comprehensive test suite for CompletableFuturePath.
 *
 * <p>Tests cover factory methods, async operations, error recovery, and conversions.
 */
@DisplayName("CompletableFuturePath<A> Complete Test Suite")
class CompletableFuturePathTest {

  private static final String TEST_VALUE = "test";
  private static final Integer TEST_INT = 42;

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.futureCompleted() creates completed future")
    void futureCompletedCreatesCompletedFuture() {
      CompletableFuturePath<String> path = Path.futureCompleted(TEST_VALUE);

      assertThat(path.join()).isEqualTo(TEST_VALUE);
      assertThat(path.toCompletableFuture().isDone()).isTrue();
    }

    @Test
    @DisplayName("Path.futureFailed() creates failed future")
    void futureFailedCreatesFailedFuture() {
      Exception ex = new RuntimeException("test error");
      CompletableFuturePath<String> path = Path.futureFailed(ex);

      assertThat(path.toCompletableFuture().isCompletedExceptionally()).isTrue();
      assertThatThrownBy(path::join).isInstanceOf(CompletionException.class).hasCause(ex);
    }

    @Test
    @DisplayName("Path.future() wraps existing CompletableFuture")
    void futureWrapsExistingFuture() {
      CompletableFuture<String> cf = CompletableFuture.completedFuture(TEST_VALUE);
      CompletableFuturePath<String> path = Path.future(cf);

      assertThat(path.join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.futureAsync() creates path from async supplier")
    void pathFutureAsyncCreatesPath() {
      AtomicInteger counter = new AtomicInteger(0);
      CompletableFuturePath<Integer> path = Path.futureAsync(() -> counter.incrementAndGet());

      assertThat(path.join()).isEqualTo(1);
      assertThat(counter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Path.futureAsync() validates non-null supplier")
    void pathFutureAsyncValidatesNonNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.futureAsync(null))
          .withMessageContaining("supplier must not be null");
    }

    @Test
    @DisplayName("CompletableFuturePath.completed() creates completed path")
    void staticCompletedCreatesPath() {
      CompletableFuturePath<Integer> path = CompletableFuturePath.completed(TEST_INT);

      assertThat(path.join()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("CompletableFuturePath.failed() creates failed path")
    void staticFailedCreatesPath() {
      Exception ex = new IllegalStateException("failed");
      CompletableFuturePath<Integer> path = CompletableFuturePath.failed(ex);

      assertThatThrownBy(path::join).isInstanceOf(CompletionException.class).hasCause(ex);
    }

    @Test
    @DisplayName("supplyAsync() creates path from async supplier")
    void supplyAsyncCreatesPath() {
      AtomicInteger counter = new AtomicInteger(0);
      CompletableFuturePath<Integer> path =
          CompletableFuturePath.supplyAsync(() -> counter.incrementAndGet());

      assertThat(path.join()).isEqualTo(1);
    }

    @Test
    @DisplayName("supplyAsync() with executor runs on specified executor")
    void supplyAsyncWithExecutorRunsOnExecutor() {
      var executor = Executors.newSingleThreadExecutor();
      try {
        AtomicBoolean ranOnExecutor = new AtomicBoolean(false);
        CompletableFuturePath<String> path =
            CompletableFuturePath.supplyAsync(
                () -> {
                  ranOnExecutor.set(true);
                  return "done";
                },
                executor);

        assertThat(path.join()).isEqualTo("done");
        assertThat(ranOnExecutor).isTrue();
      } finally {
        executor.shutdown();
      }
    }
  }

  @Nested
  @DisplayName("Run and Terminal Methods")
  class RunAndTerminalMethodsTests {

    @Test
    @DisplayName("run() returns underlying CompletableFuture")
    void runReturnsUnderlyingFuture() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.run()).isInstanceOf(CompletableFuture.class);
      assertThat(path.run().join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toCompletableFuture() is alias for run()")
    void toCompletableFutureIsAliasForRun() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.toCompletableFuture()).isSameAs(path.run());
    }

    @Test
    @DisplayName("join() blocks and returns result")
    void joinBlocksAndReturnsResult() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("join() throws CompletionException for failed future")
    void joinThrowsForFailedFuture() {
      Exception ex = new RuntimeException("test");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      assertThatThrownBy(path::join).isInstanceOf(CompletionException.class).hasCause(ex);
    }

    @Test
    @DisplayName("join(Duration) returns result within timeout")
    void joinWithDurationReturnsResultWithinTimeout() throws TimeoutException {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      String result = path.join(Duration.ofSeconds(1));

      assertThat(result).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("join(Duration) accepts a timeout too long to count in nanoseconds")
    void joinWithAHugeDuration() throws TimeoutException {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.join(ChronoUnit.FOREVER.getDuration())).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("join(Duration) throws TimeoutException when exceeded")
    void joinWithDurationThrowsTimeoutException() {
      CompletableFuture<String> neverCompletes = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(neverCompletes);

      assertThatThrownBy(() -> path.join(Duration.ofMillis(50)))
          .isInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("join(Duration) throws CompletionException for failed future")
    void joinWithDurationThrowsCompletionException() {
      Exception ex = new RuntimeException("error");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      assertThatThrownBy(() -> path.join(Duration.ofSeconds(1)))
          .isInstanceOf(CompletionException.class)
          .hasCause(ex);
    }

    @Test
    @DisplayName("isDone() returns true for completed future")
    void isDoneReturnsTrueForCompleted() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.isDone()).isTrue();
    }

    @Test
    @DisplayName("isDone() returns false for pending future")
    void isDoneReturnsFalseForPending() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      assertThat(path.isDone()).isFalse();
    }

    @Test
    @DisplayName("cancelling the path's future cancels the future it was given")
    void cancellingThePathCancelsTheGivenFuture() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      path.toCompletableFuture().cancel(true);

      assertThat(pending.isCancelled()).isTrue();
    }

    @Test
    @DisplayName("cancelling the given future cancels the path's future")
    void cancellingTheGivenFutureCancelsThePath() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      pending.cancel(true);

      assertThat(path.toCompletableFuture().isCancelled()).isTrue();
    }

    @Test
    @DisplayName("a given future that fails fails the path with the same exception")
    void aFailedGivenFutureKeepsItsException() {
      IllegalStateException failure = new IllegalStateException("boom");
      CompletableFuture<String> failed = CompletableFuture.failedFuture(failure);

      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(failed);

      assertThat(path.toCompletableFuture().exceptionNow()).isSameAs(failure);
    }

    @Test
    @DisplayName("isCompletedExceptionally() returns true for failed future")
    void isCompletedExceptionallyReturnsTrue() {
      CompletableFuturePath<String> path =
          CompletableFuturePath.failed(new RuntimeException("error"));

      assertThat(path.isCompletedExceptionally()).isTrue();
    }

    @Test
    @DisplayName("isCompletedExceptionally() returns false for successful future")
    void isCompletedExceptionallyReturnsFalse() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.isCompletedExceptionally()).isFalse();
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value asynchronously")
    void mapTransformsValue() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<Integer> result = path.map(String::length);

      assertThat(result.join()).isEqualTo(5);
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() propagates failure")
    void mapPropagatesFailure() {
      Exception ex = new RuntimeException("original");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      CompletableFuturePath<Integer> result = path.map(String::length);

      assertThatThrownBy(result::join).isInstanceOf(CompletionException.class).hasCause(ex);
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> "[" + s + "]");

      assertThat(result.join()).isEqualTo("[HELLO!]");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);
      AtomicBoolean called = new AtomicBoolean(false);

      CompletableFuturePath<String> result = path.peek(v -> called.set(true));

      assertThat(result.join()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations")
    void viaChainsComputations() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<Integer> result =
          path.via(s -> CompletableFuturePath.completed(s.length()));

      assertThat(result.join()).isEqualTo(5);
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() propagates failure from first path")
    void viaPropagatesFailureFromFirst() {
      Exception ex = new RuntimeException("first failed");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      CompletableFuturePath<Integer> result =
          path.via(s -> CompletableFuturePath.completed(s.length()));

      assertThatThrownBy(result::join).isInstanceOf(CompletionException.class).hasCause(ex);
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<Integer> viaResult =
          path.via(s -> CompletableFuturePath.completed(s.length()));
      @SuppressWarnings("unchecked")
      CompletableFuturePath<Integer> flatMapResult =
          (CompletableFuturePath<Integer>)
              path.flatMap(s -> CompletableFuturePath.completed(s.length()));

      assertThat(flatMapResult.join()).isEqualTo(viaResult.join());
    }

    @Test
    @DisplayName("then() sequences computations discarding value")
    void thenSequencesComputationsDiscardingValue() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("ignored");

      CompletableFuturePath<Integer> result = path.then(() -> CompletableFuturePath.completed(42));

      assertThat(result.join()).isEqualTo(42);
    }

    @Test
    @DisplayName("via() throws for incompatible path type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaThrowsForIncompatibleType() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<Integer> result = path.via(Mismatched.step(s -> Path.id(s.length())));

      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining(
              "Type mismatch in via(): expected CompletableFuturePath but mapper returned IdPath")
          .hasMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("then() throws for incompatible path type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenThrowsForIncompatibleType() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");

      CompletableFuturePath<Integer> result = path.then(Mismatched.supplier(() -> Path.id(42)));

      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining(
              "Type mismatch in then(): expected CompletableFuturePath"
                  + " but supplier returned IdPath")
          .hasMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two values")
    void zipWithCombinesTwoValues() {
      CompletableFuturePath<String> first = CompletableFuturePath.completed("hello");
      CompletableFuturePath<Integer> second = CompletableFuturePath.completed(3);

      CompletableFuturePath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.join()).isEqualTo("hellohellohello");
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(CompletableFuturePath.completed("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith3() combines three values")
    void zipWith3CombinesThreeValues() {
      CompletableFuturePath<String> first = CompletableFuturePath.completed("hello");
      CompletableFuturePath<String> second = CompletableFuturePath.completed(" ");
      CompletableFuturePath<String> third = CompletableFuturePath.completed("world");

      CompletableFuturePath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.join()).isEqualTo("hello world");
    }

    @Test
    @DisplayName("zipWith() throws for incompatible path type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsForIncompatibleType() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("hello");
      IdPath<Integer> idPath = Path.id(42);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(idPath), (s, n) -> s + n))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected CompletableFuturePath but other was IdPath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Recoverable Operations")
  class RecoverableOperationsTests {

    @Test
    @DisplayName("recover() provides fallback value on failure")
    void recoverProvidesFallback() {
      CompletableFuturePath<String> path =
          CompletableFuturePath.failed(new RuntimeException("error"));

      CompletableFuturePath<String> result = path.recover(ex -> "fallback");

      assertThat(result.join()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("recover() returns original value on success")
    void recoverReturnsOriginalOnSuccess() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      CompletableFuturePath<String> result = path.recover(ex -> "fallback");

      assertThat(result.join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("recover() keeps a CompletionException that has no cause")
    void recoverKeepsACauselessCompletionException() {
      CompletionException causeless = new CompletionException("upstream timed out", null);
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(causeless);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      AtomicReference<Exception> recoveredFrom = new AtomicReference<>();
      assertThat(
              path.recover(
                      ex -> {
                        recoveredFrom.set(ex);
                        return TEST_VALUE;
                      })
                  .join())
          .isEqualTo(TEST_VALUE);
      assertThat(recoveredFrom.get()).isSameAs(causeless);
    }

    @Test
    @DisplayName("recoverWith() provides fallback path on failure")
    void recoverWithProvidesFallbackPath() {
      CompletableFuturePath<String> path =
          CompletableFuturePath.failed(new RuntimeException("error"));

      CompletableFuturePath<String> result =
          path.recoverWith(ex -> CompletableFuturePath.completed("recovered"));

      assertThat(result.join()).isEqualTo("recovered");
    }

    @Test
    @DisplayName("orElse() provides alternative on failure")
    void orElserovidesAlternative() {
      CompletableFuturePath<String> path =
          CompletableFuturePath.failed(new RuntimeException("error"));

      CompletableFuturePath<String> result =
          path.orElse(() -> CompletableFuturePath.completed("alternative"));

      assertThat(result.join()).isEqualTo("alternative");
    }

    @Test
    @DisplayName(
        "mapError() returns a VResultPath without waiting, and runs the mapper when a failure runs")
    void mapErrorReturnsVResultPathWithoutWaiting() {
      AtomicBoolean mapperCalled = new AtomicBoolean(false);
      IllegalStateException failure = new IllegalStateException("missing");
      CompletableFuture<Integer> pending = new CompletableFuture<>();

      VResultPath<String, String> success =
          CompletableFuturePath.completed(TEST_VALUE)
              .mapError(
                  ex -> {
                    mapperCalled.set(true);
                    return "mapped";
                  });
      AtomicInteger failedMapperCalls = new AtomicInteger();
      VResultPath<String, Integer> failed =
          CompletableFuturePath.<Integer>failed(failure)
              .mapError(
                  ex -> {
                    failedMapperCalls.incrementAndGet();
                    assertThat(ex).isSameAs(failure);
                    return "mapped: " + ex.getMessage();
                  });
      AtomicBoolean pendingMapperCalled = new AtomicBoolean(false);
      VResultPath<String, Integer> waiting =
          assertTimeoutPreemptively(
              Duration.ofMillis(500),
              () ->
                  CompletableFuturePath.fromFuture(pending)
                      .mapError(
                          ex -> {
                            pendingMapperCalled.set(true);
                            return "late";
                          }));
      CompletableFuture<Integer> pendingFailure = new CompletableFuture<>();
      AtomicBoolean pendingFailureMapperCalled = new AtomicBoolean(false);
      VResultPath<String, Integer> lateFailure =
          CompletableFuturePath.fromFuture(pendingFailure)
              .mapError(
                  ex -> {
                    pendingFailureMapperCalled.set(true);
                    assertThat(ex).isSameAs(failure);
                    return "late failure";
                  });

      assertThat(mapperCalled).isFalse();
      assertThat(failedMapperCalls.get()).isZero();
      assertThat(pending.isDone()).isFalse();
      assertThat(pendingMapperCalled).isFalse();
      assertThat(success.run().run().getRight()).isEqualTo(TEST_VALUE);
      assertThat(failed.run().run().getLeft()).isEqualTo("mapped: missing");
      assertThat(failedMapperCalls.get()).isEqualTo(1);
      assertThat(failed.run().run().getLeft()).isEqualTo("mapped: missing");
      assertThat(failedMapperCalls.get()).isEqualTo(2);
      assertThatNullPointerException()
          .isThrownBy(
              () -> CompletableFuturePath.fromFuture(new CompletableFuture<>()).mapError(null))
          .withMessage("mapper must not be null");
      assertThat(
              CompletableFuturePath.completed(TEST_VALUE)
                  .mapError(ex -> (String) null)
                  .run()
                  .run()
                  .getRight())
          .isEqualTo(TEST_VALUE);
      pending.complete(TEST_INT);
      assertThat(waiting.run().run().getRight()).isEqualTo(TEST_INT);
      assertThat(pendingMapperCalled).isFalse();
      pendingFailure.completeExceptionally(failure);
      assertThat(pendingFailureMapperCalled).isFalse();
      assertThat(lateFailure.run().run().getLeft()).isEqualTo("late failure");
      assertThat(pendingFailureMapperCalled).isTrue();
    }

    @Test
    @DisplayName("mapError() fails a run with the exception the mapper throws")
    void mapErrorFailsARunWithTheMappersException() {
      IllegalStateException failure = new IllegalStateException("missing");
      AtomicBoolean mapperCalled = new AtomicBoolean(false);
      VResultPath<String, Integer> mapped =
          CompletableFuturePath.<Integer>failed(failure)
              .mapError(
                  ex -> {
                    mapperCalled.set(true);
                    throw new IllegalArgumentException("boom");
                  });

      assertThat(mapperCalled).isFalse();
      assertThatThrownBy(() -> mapped.run().run())
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("boom");
      assertThat(mapperCalled).isTrue();
    }

    @Test
    @DisplayName("mapError() then recover() receives the mapped error")
    @SuppressWarnings("unchecked")
    void mapErrorThenRecoverReceivesTheMappedError() {
      Recoverable<CompletableFuturePath<?>, Exception, Integer> failed =
          CompletableFuturePath.failed(new IllegalStateException("missing"));
      Recoverable<?, String, Integer> mapped = failed.mapError(ex -> "missing");

      AtomicReference<String> recoveredFrom = new AtomicReference<>();
      Recoverable<?, String, Integer> recovered =
          mapped.recover(
              error -> {
                recoveredFrom.set(error);
                return error.length();
              });

      assertThat(recovered).isInstanceOf(VResultPath.class);
      assertThat(((VResultPath<String, Integer>) recovered).run().run().getRight()).isEqualTo(7);
      assertThat(recoveredFrom).hasValue("missing");
    }

    @Test
    @DisplayName("mapError() treats a cancelled future as recover does")
    void mapErrorTreatsCancellationAsRecoverDoes() {
      CompletableFuture<Integer> pending = new CompletableFuture<>();
      CompletableFuturePath<Integer> path = CompletableFuturePath.fromFuture(pending);
      pending.cancel(true);

      AtomicReference<Exception> recoveredFrom = new AtomicReference<>();
      assertThat(
              path.recover(
                      ex -> {
                        recoveredFrom.set(ex);
                        return 0;
                      })
                  .join())
          .isZero();

      AtomicReference<Exception> mappedFrom = new AtomicReference<>();
      VResultPath<String, Integer> mapped =
          path.mapError(
              ex -> {
                mappedFrom.set(ex);
                return "cancelled";
              });

      assertThat(mapped.run().run().getLeft()).isEqualTo("cancelled");
      assertThat(mappedFrom.get()).isInstanceOf(CancellationException.class);
      assertThat(mappedFrom.get()).isSameAs(recoveredFrom.get());
    }

    @Test
    @DisplayName("mapError() keeps a CompletionException that has no cause")
    void mapErrorKeepsACauselessCompletionException() {
      CompletionException causeless = new CompletionException("upstream timed out", null);
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(causeless);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      assertThat(path.mapError(ex -> ex).run().run().getLeft()).isSameAs(causeless);
    }
  }

  @Nested
  @DisplayName("Async-Specific Operations")
  class AsyncSpecificOperationsTests {

    @Test
    @DisplayName("withTimeout() adds timeout to computation")
    void withTimeoutAddsTimeout() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      CompletableFuturePath<String> result = path.withTimeout(Duration.ofSeconds(1));

      assertThat(result.join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("completeOnTimeout() provides default value on timeout")
    void completeOnTimeoutProvidesDefault() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      CompletableFuturePath<String> result =
          path.completeOnTimeout("default", Duration.ofSeconds(1));

      assertThat(result.join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("withTimeout() and completeOnTimeout() accept a timeout too long for nanoseconds")
    void timeoutsAcceptAHugeDuration() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);
      Duration forever = ChronoUnit.FOREVER.getDuration();

      assertThat(path.withTimeout(forever).join()).isEqualTo(TEST_VALUE);
      assertThat(path.completeOnTimeout("default", forever).join()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName(
        "withTimeout() and completeOnTimeout() leave this path alone when the time runs out")
    void timeoutsLeaveThisPathAlone() {
      CompletableFuturePath<String> source =
          CompletableFuturePath.fromFuture(new CompletableFuture<>());
      CompletableFuturePath<String> timed = source.withTimeout(Duration.ofMillis(20));

      assertThatThrownBy(timed::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(TimeoutException.class);
      assertThat(source.toCompletableFuture()).isNotDone();

      CompletableFuturePath<String> other =
          CompletableFuturePath.fromFuture(new CompletableFuture<>());

      assertThat(other.completeOnTimeout("default", Duration.ofMillis(20)).join())
          .isEqualTo("default");
      assertThat(other.toCompletableFuture()).isNotDone();
    }

    @Test
    @DisplayName("a timed path and this path still cancel each other")
    void aTimedPathAndThisPathCancelEachOther() {
      CompletableFuturePath<String> source =
          CompletableFuturePath.fromFuture(new CompletableFuture<>());
      source.withTimeout(Duration.ofMinutes(1)).toCompletableFuture().cancel(true);

      assertThat(source.toCompletableFuture()).isCancelled();

      CompletableFuturePath<String> other =
          CompletableFuturePath.fromFuture(new CompletableFuture<>());
      CompletableFuturePath<String> otherTimed = other.withTimeout(Duration.ofMinutes(1));
      other.toCompletableFuture().cancel(true);

      assertThat(otherTimed.toCompletableFuture()).isCancelled();
    }

    @Test
    @DisplayName("onExecutor() switches executor for subsequent operations")
    void onExecutorSwitchesExecutor() {
      var executor = Executors.newSingleThreadExecutor();
      try {
        CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

        CompletableFuturePath<String> result = path.onExecutor(executor);

        assertThat(result.join()).isEqualTo(TEST_VALUE);
      } finally {
        executor.shutdown();
      }
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toIOPath() converts to IOPath (blocking)")
    void toIOPathConvertsCorrectly() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      IOPath<String> result = path.toIOPath();

      assertThat(result.unsafeRun()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toIOPath() exposes the original checked exception")
    void toIOPathPreservesCheckedFailure() {
      var failure = new SQLTransientException("busy");
      IOPath<String> path = CompletableFuturePath.<String>failed(failure).toIOPath();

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
    @DisplayName("toIOPath() exposes the original runtime exception")
    void toIOPathPreservesRuntimeFailure() {
      var failure = new IllegalStateException("failed");
      IOPath<String> path = CompletableFuturePath.<String>failed(failure).toIOPath();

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
    @DisplayName("toIOPath() retries the failed future until the matching policy is exhausted")
    void toIOPathRetriesTheSettledFuture() {
      var failure = new SQLTransientException("busy");
      IOPath<String> path = CompletableFuturePath.<String>failed(failure).toIOPath();
      RetryPolicy policy =
          RetryPolicy.fixed(3, Duration.ZERO).retryIf(SQLTransientException.class::isInstance);

      assertThatThrownBy(path.withRetry(policy)::unsafeRun)
          .isInstanceOfSatisfying(
              RetryExhaustedException.class,
              exhausted -> {
                assertThat(exhausted.getAttempts()).isEqualTo(3);
                assertThat(exhausted.getCause()).isSameAs(failure);
              });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("futureInterrupts")
    @DisplayName("toIOPath() keeps an interrupt from the future recoverable")
    void toIOPathKeepsFutureInterruptWrapped(Exception interrupt) {
      IOPath<String> path = CompletableFuturePath.<String>failed(interrupt).toIOPath();

      try {
        assertThatTry(path.runSafe())
            .hasExceptionSatisfying(
                error ->
                    assertThat(error)
                        .isInstanceOf(CompletionException.class)
                        .hasCauseReference(interrupt));
        assertThat(Thread.currentThread().isInterrupted()).isFalse();

        IOPath<String> recovered =
            path.handleError(
                error -> {
                  assertThat(error)
                      .isInstanceOf(CompletionException.class)
                      .hasCauseReference(interrupt);
                  return TEST_VALUE;
                });
        assertThat(recovered.unsafeRun()).isEqualTo(TEST_VALUE);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
      } finally {
        Thread.interrupted();
      }
    }

    private static List<Exception> futureInterrupts() {
      return List.of(
          new InterruptedException("future interrupted"),
          new VTaskExecutionException(new InterruptedException("future task interrupted")));
    }

    @Test
    @DisplayName("toIOPath() reports the future's own cancellation exception")
    void toIOPathPreservesCancellation() {
      var failure = new CancellationException("cancelled");
      IOPath<String> path = CompletableFuturePath.<String>failed(failure).toIOPath();

      assertThatTry(path.runSafe())
          .hasExceptionSatisfying(error -> assertThat(error).isSameAs(failure));
    }

    @Test
    @DisplayName("toIOPath() preserves a CompletionException with no cause")
    void toIOPathPreservesCauselessCompletionException() {
      var failure = new CompletionException(null);
      IOPath<String> path = CompletableFuturePath.<String>failed(failure).toIOPath();

      assertThatThrownBy(path::unsafeRun).isSameAs(failure);
    }

    @Test
    @DisplayName("toIOPath() propagates the original Error")
    void toIOPathPropagatesError() {
      var failure = new AssertionError("future failed");
      var future = CompletableFuture.<String>failedFuture(failure);
      IOPath<String> path = CompletableFuturePath.fromFuture(future).toIOPath();

      assertThatThrownBy(path::runSafe).isSameAs(failure);
    }

    @Test
    @DisplayName("toIOPath() lets runSafe() capture a wrapped bare Throwable")
    void toIOPathKeepsBareThrowableWrapped() {
      var failure = new Throwable("raw");
      var future = CompletableFuture.<String>failedFuture(failure);
      IOPath<String> path = CompletableFuturePath.fromFuture(future).toIOPath();

      assertThatTry(path.runSafe())
          .hasExceptionSatisfying(
              error ->
                  assertThat(error)
                      .isInstanceOf(CompletionException.class)
                      .hasCauseReference(failure));
    }

    @Test
    @DisplayName("toIOPath() keeps the diagnostic for a future that completes with null")
    void toIOPathPreservesNullDiagnostic() {
      var future = new CompletableFuture<String>();
      IOPath<String> path = CompletableFuturePath.fromFuture(future).toIOPath();
      future.complete(null);

      assertThatNullPointerException()
          .isThrownBy(path::unsafeRun)
          .withMessage(
              "the future completed with null: map a future with nothing to return to Unit,"
                  + " with thenApply(_ -> Unit.INSTANCE), before wrapping it");
    }

    @Test
    @DisplayName(
        "toIOPath() keeps the IOPath diagnostic if the exposed future is completed with null")
    void toIOPathPreservesNullDiagnosticForExposedFuture() {
      var future = CompletableFuturePath.fromFuture(new CompletableFuture<String>());
      IOPath<String> path = future.toIOPath();
      future.run().complete(null);

      assertThatNullPointerException()
          .isThrownBy(path::unsafeRun)
          .withMessage("the IO returned null, and an IOPath always gives a value");
    }

    @Test
    @DisplayName("toTryPath() converts success to Success")
    void toTryPathConvertsSuccessCorrectly() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      TryPath<String> result = path.toTryPath();

      assertThat(result.run().isSuccess()).isTrue();
      assertThat(result.run().orElse(null)).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toTryPath() converts failure to Failure")
    void toTryPathConvertsFailureCorrectly() {
      RuntimeException ex = new RuntimeException("error");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      TryPath<String> result = path.toTryPath();

      assertThat(result.run().isFailure()).isTrue();
      Throwable failure = result.fold(error -> error, value -> null);
      assertThat(failure).isSameAs(ex).isNotInstanceOf(CompletionException.class);
    }

    @Test
    @DisplayName("toTryPath() converts a cancelled future to Failure")
    void toTryPathConvertsCancellationToFailure() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      pending.cancel(true);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      AtomicReference<Exception> recoveredFrom = new AtomicReference<>();
      path.recover(
              ex -> {
                recoveredFrom.set(ex);
                return TEST_VALUE;
              })
          .join();

      TryPath<String> result = path.toTryPath();

      Throwable failure = result.fold(error -> error, value -> null);
      assertThat(failure).isInstanceOf(CancellationException.class).isSameAs(recoveredFrom.get());
    }

    @Test
    @DisplayName("toEitherPath() converts success to Right")
    void toEitherPathConvertsSuccessToRight() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      EitherPath<Exception, String> result = path.toEitherPath();

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toEitherPath() converts failure to Left")
    void toEitherPathConvertsFailureToLeft() {
      RuntimeException ex = new RuntimeException("error");
      CompletableFuturePath<String> path = CompletableFuturePath.failed(ex);

      EitherPath<Exception, String> result = path.toEitherPath();

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isSameAs(ex);
    }

    @Test
    @DisplayName("toEitherPath() converts a cancelled future to Left")
    void toEitherPathConvertsCancellationToLeft() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      pending.cancel(true);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      AtomicReference<Exception> recoveredFrom = new AtomicReference<>();
      path.recover(
              ex -> {
                recoveredFrom.set(ex);
                return TEST_VALUE;
              })
          .join();

      EitherPath<Exception, String> result = path.toEitherPath();

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft())
          .isInstanceOf(CancellationException.class)
          .isSameAs(recoveredFrom.get());
    }

    @Test
    @DisplayName("toEitherPath() keeps a CompletionException that has no cause")
    void toEitherPathKeepsACauselessCompletionException() {
      CompletionException causeless = new CompletionException("upstream timed out", null);
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(causeless);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      EitherPath<Exception, String> result = path.toEitherPath();

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isSameAs(causeless);
    }

    @Test
    @DisplayName("toMaybePath() converts success to Just")
    void toMaybePathConvertsSuccessToJust() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("toMaybePath() converts failure to Nothing")
    void toMaybePathConvertsFailureToNothing() {
      CompletableFuturePath<String> path =
          CompletableFuturePath.failed(new RuntimeException("error"));

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("toMaybePath() converts a cancelled future to Nothing")
    void toMaybePathConvertsCancellationToNothing() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      pending.cancel(true);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("a future's value is never null, so completed refuses one")
    void completedRefusesANullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> CompletableFuturePath.completed(null))
          .withMessage("value must not be null");
    }

    @Test
    @DisplayName("toEitherPath() wraps Error in RuntimeException for Left")
    void toEitherPathWrapsErrorInRuntimeException() {
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(new AssertionError("test error"));
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      EitherPath<Exception, String> result = path.toEitherPath();

      assertThat(result.run().isLeft()).isTrue();
      assertThat(result.run().getLeft()).isInstanceOf(RuntimeException.class);
      assertThat(result.run().getLeft().getCause()).isInstanceOf(AssertionError.class);
    }

    @Test
    @DisplayName("toTryPath() keeps an Error cause")
    void toTryPathKeepsAnErrorCause() {
      AssertionError error = new AssertionError("test error");
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(error);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      TryPath<String> result = path.toTryPath();

      Throwable failure = result.fold(cause -> cause, value -> null);
      assertThat(failure).isSameAs(error);
    }

    @Test
    @DisplayName("toTryPath() keeps a CompletionException that has no cause")
    void toTryPathKeepsACauselessCompletionException() {
      CompletionException causeless = new CompletionException("no cause", null);
      CompletableFuture<String> future = new CompletableFuture<>();
      future.completeExceptionally(causeless);

      TryPath<String> result = CompletableFuturePath.fromFuture(future).toTryPath();

      Throwable failure = result.fold(error -> error, value -> null);
      assertThat(failure).isSameAs(causeless);
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("toString() shows completion state")
    void toStringShowsCompletionState() {
      CompletableFuturePath<String> completed = CompletableFuturePath.completed(TEST_VALUE);
      CompletableFuturePath<String> failed =
          CompletableFuturePath.failed(new RuntimeException("error"));

      assertThat(completed.toString()).contains("CompletableFuturePath").contains(TEST_VALUE);
      assertThat(failed.toString()).contains("CompletableFuturePath").contains("failed");
    }

    @Test
    @DisplayName("toString() shows pending for incomplete future")
    void toStringShowsPending() {
      CompletableFuture<String> pending = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(pending);

      assertThat(path.toString()).contains("pending");
    }

    @Test
    @DisplayName("equals() returns true for same instance")
    void equalsReturnsTrueForSameInstance() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.equals(path)).isTrue();
    }

    @Test
    @DisplayName("equals() returns false for different instances")
    void equalsReturnsFalseForDifferentInstances() {
      CompletableFuturePath<String> path1 = CompletableFuturePath.completed(TEST_VALUE);
      CompletableFuturePath<String> path2 = CompletableFuturePath.completed(TEST_VALUE);

      // Different CompletableFutures so not equal
      assertThat(path1.equals(path2)).isFalse();
    }

    @Test
    @DisplayName("equals() returns false for non-CompletableFuturePath")
    void equalsReturnsFalseForOtherTypes() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.equals("not a path")).isFalse();
      assertThat(path.equals(null)).isFalse();
    }

    @Test
    @DisplayName("hashCode() is consistent")
    void hashCodeIsConsistent() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThat(path.hashCode()).isEqualTo(path.hashCode());
    }
  }

  @Nested
  @DisplayName("Parallel and Race Operations")
  class ParallelAndRaceOperationsTests {

    @Test
    @DisplayName("parZipWith() combines two futures in parallel")
    void parZipWithCombinesTwoFutures() {
      CompletableFuturePath<String> first = CompletableFuturePath.completed("hello");
      CompletableFuturePath<Integer> second = CompletableFuturePath.completed(3);

      CompletableFuturePath<String> result = first.parZipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.join()).isEqualTo("hellohellohello");
    }

    @Test
    @DisplayName("parZipWith() validates null parameters")
    void parZipWithValidatesNullParameters() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(CompletableFuturePath.completed(1), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("parZipWith() runs truly in parallel")
    void parZipWithRunsInParallel() {
      CyclicBarrier bothRunning = new CyclicBarrier(2);

      // Not the default pool: on two processors it has one thread, so they could never meet
      try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
        CompletableFuturePath<Integer> first =
            CompletableFuturePath.supplyAsync(() -> meet(bothRunning, 1), executor);
        CompletableFuturePath<Integer> second =
            CompletableFuturePath.supplyAsync(() -> meet(bothRunning, 2), executor);

        assertThat(first.parZipWith(second, Integer::sum).join()).isEqualTo(3);
      }
    }

    private static int meet(CyclicBarrier barrier, int value) {
      try {
        barrier.await(5, TimeUnit.SECONDS);
        return value;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Interrupted while waiting for parallel task", e);
      } catch (BrokenBarrierException | TimeoutException e) {
        throw new IllegalStateException("Tasks did not run in parallel before timeout", e);
      }
    }

    @Test
    @DisplayName("race() returns first to complete")
    void raceReturnsFirstToComplete() {
      CompletableFuturePath<String> slow =
          CompletableFuturePath.supplyAsync(
              () -> {
                try {
                  Thread.sleep(500);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "slow";
              });

      CompletableFuturePath<String> fast = CompletableFuturePath.completed("fast");

      CompletableFuturePath<String> result = slow.race(fast);

      assertThat(result.join()).isEqualTo("fast");
    }

    @Test
    @DisplayName("race() validates null parameter")
    void raceValidatesNullParameter() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.race(null))
          .withMessageContaining("other must not be null");
    }

    @Test
    @DisplayName("race() handles both failing")
    void raceHandlesBothFailing() {
      CompletableFuturePath<String> first =
          CompletableFuturePath.failed(new RuntimeException("first error"));
      CompletableFuturePath<String> second =
          CompletableFuturePath.failed(new RuntimeException("second error"));

      CompletableFuturePath<String> result = first.race(second);

      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("race() first succeeds while second fails")
    void raceFirstSucceedsSecondFails() {
      CompletableFuturePath<String> success = CompletableFuturePath.completed("success");
      CompletableFuturePath<String> failure =
          CompletableFuturePath.failed(new RuntimeException("error"));

      CompletableFuturePath<String> result = success.race(failure);

      assertThat(result.join()).isEqualTo("success");
    }

    @Test
    @DisplayName("race() second succeeds while first fails")
    void raceSecondSucceedsFirstFails() {
      CompletableFuturePath<String> failure =
          CompletableFuturePath.failed(new RuntimeException("error"));
      CompletableFuturePath<String> success = CompletableFuturePath.completed("success");

      CompletableFuturePath<String> result = failure.race(success);

      assertThat(result.join()).isEqualTo("success");
    }

    @Test
    @DisplayName("race() quick success beats delayed failure")
    void raceQuickSuccessBeatsDelayedFailure() {
      CompletableFuturePath<String> delayedFailure =
          CompletableFuturePath.supplyAsync(
              () -> {
                try {
                  Thread.sleep(100);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                throw new RuntimeException("delayed failure");
              });

      CompletableFuturePath<String> quickSuccess = CompletableFuturePath.completed("quick success");

      CompletableFuturePath<String> result = quickSuccess.race(delayedFailure);

      assertThat(result.join()).isEqualTo("quick success");
    }
  }

  @Nested
  @DisplayName("Retry Operations")
  class RetryOperationsTests {

    @Test
    @DisplayName("supplyAsyncWithRetry() retries on failure")
    void supplyAsyncWithRetryRetriesOnFailure() {
      AtomicInteger attempts = new AtomicInteger(0);

      RetryPolicy policy = RetryPolicy.fixed(5, Duration.ofMillis(10));
      CompletableFuturePath<String> result =
          CompletableFuturePath.supplyAsyncWithRetry(
              () -> {
                if (attempts.incrementAndGet() < 3) {
                  throw new RuntimeException("Flaky failure");
                }
                return "success";
              },
              policy);

      assertThat(result.join()).isEqualTo("success");
      assertThat(attempts.get()).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("supplyAsyncWithRetry() retries a supplier that returns null, as any failure")
    void supplyAsyncWithRetryRetriesASupplierThatReturnsNull() {
      AtomicInteger attempts = new AtomicInteger(0);
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(1));

      CompletableFuturePath<String> result =
          CompletableFuturePath.supplyAsyncWithRetry(
              () -> {
                attempts.incrementAndGet();
                return null;
              },
              policy);

      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(RetryExhaustedException.class)
          .hasRootCauseMessage("supplier must not return null");
      assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("supplyAsyncWithRetry() validates null supplier")
    void supplyAsyncWithRetryValidatesNullSupplier() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(10));

      assertThatNullPointerException()
          .isThrownBy(() -> CompletableFuturePath.supplyAsyncWithRetry(null, policy))
          .withMessageContaining("supplier must not be null");
    }

    @Test
    @DisplayName("supplyAsyncWithRetry() validates null policy")
    void supplyAsyncWithRetryValidatesNullPolicy() {
      assertThatNullPointerException()
          .isThrownBy(() -> CompletableFuturePath.supplyAsyncWithRetry(() -> "test", null))
          .withMessageContaining("policy must not be null");
    }

    @Test
    @DisplayName("supplyAsyncWithRetry() convenience method works")
    void supplyAsyncWithRetryConvenienceMethodWorks() {
      AtomicInteger attempts = new AtomicInteger(0);

      CompletableFuturePath<String> result =
          CompletableFuturePath.supplyAsyncWithRetry(
              () -> {
                if (attempts.incrementAndGet() < 2) {
                  throw new RuntimeException("Flaky");
                }
                return "done";
              },
              3,
              Duration.ofMillis(10));

      assertThat(result.join()).isEqualTo("done");
    }

    @Test
    @DisplayName("supplyAsyncWithRetry() succeeds on first attempt")
    void supplyAsyncWithRetrySucceedsOnFirstAttempt() {
      AtomicInteger attempts = new AtomicInteger(0);

      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(10));
      CompletableFuturePath<String> result =
          CompletableFuturePath.supplyAsyncWithRetry(
              () -> {
                attempts.incrementAndGet();
                return "immediate";
              },
              policy);

      assertThat(result.join()).isEqualTo("immediate");
      assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("deprecated withRetry() validates null policy")
    @SuppressWarnings("deprecation")
    void deprecatedWithRetryValidatesNullPolicy() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(null))
          .withMessageContaining("policy must not be null");
    }

    @Test
    @DisplayName("deprecated withRetry() works for already-completed future")
    @SuppressWarnings("deprecation")
    void deprecatedWithRetryWorksForCompletedFuture() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("immediate");

      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(10));
      CompletableFuturePath<String> result = path.withRetry(policy);

      assertThat(result.join()).isEqualTo("immediate");
    }

    @Test
    @DisplayName("deprecated retry() convenience method works for already-completed future")
    @SuppressWarnings("deprecation")
    void deprecatedRetryConvenienceMethodWorks() {
      CompletableFuturePath<String> path = CompletableFuturePath.completed("immediate");

      CompletableFuturePath<String> result = path.retry(3, Duration.ofMillis(10));

      assertThat(result.join()).isEqualTo("immediate");
    }
  }

  @Nested
  @DisplayName("Edge Cases Coverage")
  class EdgeCasesCoverageTests {

    @Test
    @DisplayName("recoverWith() throws when recovery returns non-CompletableFuturePath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void recoverWithThrowsForNonCompletableFuturePath() {
      CompletableFuturePath<String> failedPath =
          CompletableFuturePath.failed(new RuntimeException("test error"));

      // Return an EitherPath (which is a Recoverable) instead of CompletableFuturePath
      // EitherPath<Exception, String> implements Recoverable<Exception, String>
      assertThatThrownBy(
              () ->
                  failedPath.recoverWith(Mismatched.recovery(ex -> Path.right("recovered"))).join())
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining(
              "Type mismatch in recoverWith(): expected CompletableFuturePath"
                  + " but recovery returned EitherPath")
          .hasMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() throws when alternative returns non-CompletableFuturePath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void orElseThrowsForNonCompletableFuturePath() {
      CompletableFuturePath<String> failedPath =
          CompletableFuturePath.failed(new RuntimeException("test error"));

      assertThatThrownBy(
              () -> failedPath.orElse(Mismatched.alternative(() -> Path.right("other"))).join())
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining(
              "Type mismatch in orElse(): expected CompletableFuturePath"
                  + " but alternative returned EitherPath")
          .hasMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("orElse() names the alternative when it returns null")
    void orElseRejectsNullAlternativeResult() {
      CompletableFuturePath<String> failedPath =
          CompletableFuturePath.failed(new RuntimeException("test error"));

      assertThatThrownBy(() -> failedPath.orElse(() -> null).join())
          .isInstanceOf(CompletionException.class)
          .cause()
          .isInstanceOf(NullPointerException.class)
          .hasMessage("alternative must not return null");
    }

    @Test
    @DisplayName("unwrapException handles non-CompletionException directly")
    void unwrapExceptionHandlesNonCompletionException() {
      // Create a failed future directly with a RuntimeException (not wrapped in
      // CompletionException)
      CompletableFuture<String> future = new CompletableFuture<>();
      RuntimeException directException = new RuntimeException("direct error");
      future.completeExceptionally(directException);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      // Recover should receive the original exception
      String result = path.recover(ex -> "recovered: " + ex.getMessage()).join();

      assertThat(result).isEqualTo("recovered: direct error");
    }

    @Test
    @DisplayName("unwrapException unwraps CompletionException to get cause")
    void unwrapExceptionUnwrapsCompletionException() {
      // When an exception occurs in map/flatMap, it gets wrapped in CompletionException
      CompletableFuturePath<String> path =
          CompletableFuturePath.completed("hello")
              .map(
                  s -> {
                    throw new IllegalStateException("map error");
                  });

      // Recover should receive the unwrapped IllegalStateException, not CompletionException
      String result =
          path.recover(
                  ex -> {
                    assertThat(ex).isInstanceOf(IllegalStateException.class);
                    assertThat(ex.getMessage()).isEqualTo("map error");
                    return "recovered";
                  })
              .join();

      assertThat(result).isEqualTo("recovered");
    }

    @Test
    @DisplayName("unwrapException wraps Error in RuntimeException when Error is direct")
    void unwrapExceptionWrapsDirectError() {
      // Create a failed future with an Error directly (not wrapped in CompletionException)
      CompletableFuture<String> future = new CompletableFuture<>();
      AssertionError error = new AssertionError("direct error");
      future.completeExceptionally(error);
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(future);

      // Recover should receive the Error wrapped in RuntimeException
      String result =
          path.recover(
                  ex -> {
                    assertThat(ex).isInstanceOf(RuntimeException.class);
                    assertThat(ex.getCause()).isSameAs(error);
                    return "recovered: " + ex.getCause().getMessage();
                  })
              .join();

      assertThat(result).isEqualTo("recovered: direct error");
    }

    @Test
    @DisplayName(
        "unwrapException wraps Error in RuntimeException when Error is in CompletionException")
    void unwrapExceptionWrapsErrorFromCompletionException() {
      // When an Error is thrown inside map(), it gets wrapped in CompletionException
      CompletableFuturePath<String> path =
          CompletableFuturePath.completed("hello")
              .map(
                  s -> {
                    throw new AssertionError("error in map");
                  });

      // Recover should receive the Error wrapped in RuntimeException
      String result =
          path.recover(
                  ex -> {
                    assertThat(ex).isInstanceOf(RuntimeException.class);
                    assertThat(ex.getCause()).isInstanceOf(AssertionError.class);
                    assertThat(ex.getCause().getMessage()).isEqualTo("error in map");
                    return "recovered";
                  })
              .join();

      assertThat(result).isEqualTo("recovered");
    }

    @Test
    @DisplayName("join with timeout handles ExecutionException")
    void joinWithTimeoutHandlesExecutionException() {
      CompletableFuturePath<String> failedPath =
          CompletableFuturePath.failed(new RuntimeException("test error"));

      assertThatThrownBy(() -> failedPath.join(Duration.ofSeconds(1)))
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("join with timeout handles InterruptedException")
    void joinWithTimeoutHandlesInterruptedException() throws Exception {
      // Create a future that will take a long time to complete
      CompletableFuture<String> slowFuture = new CompletableFuture<>();
      CompletableFuturePath<String> path = CompletableFuturePath.fromFuture(slowFuture);

      // Interrupt the current thread while waiting
      Thread testThread = Thread.currentThread();
      Thread interrupter =
          new Thread(
              () -> {
                try {
                  Thread.sleep(50); // Give the join time to start waiting
                  testThread.interrupt();
                } catch (InterruptedException e) {
                  // Ignore
                }
              });

      interrupter.start();

      assertThatThrownBy(() -> path.join(Duration.ofSeconds(5)))
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      // join(Duration) restores the interrupt status: clear it, or interrupter.join can throw
      assertThat(Thread.interrupted()).isTrue();

      interrupter.join();
    }
  }
}
