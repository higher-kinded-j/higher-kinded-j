// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.Closeable;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadConfig;
import org.higherkindedj.hkt.resilience.BulkheadFullException;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.test.fixtures.HeldTask;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Comprehensive test suite for IOPath.
 *
 * <p>Tests cover factory methods, Composable/Combinable/Chainable/Effectful operations, utility
 * methods, and object methods.
 */
@DisplayName("IOPath<A> Complete Test Suite")
class IOPathTest {

  private static final String TEST_VALUE = "test";
  private static final Integer TEST_INT = 42;

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {
    @Test
    @DisplayName("ioCallable defers the call and repeats it for each run")
    void callableIsDeferred() {
      AtomicInteger calls = new AtomicInteger();
      IOPath<Integer> path = Path.ioCallable(calls::incrementAndGet);
      assertThat(calls.get()).isZero();
      assertThat(path.unsafeRun()).isEqualTo(1);
      assertThat(path.unsafeRun()).isEqualTo(2);
    }

    @Test
    @DisplayName("Checked failures reach the path and Try handlers unchanged")
    void callablePreservesFailure() {
      IOException failure = new IOException("missing file");
      IOPath<String> path =
          Path.ioCallable(
              () -> {
                throw failure;
              });
      assertThatThrownBy(path::unsafeRun).isSameAs(failure);
      Try<String> result = path.runSafe();
      assertThat(result.isFailure()).isTrue();
      assertThat(result.recover(error -> error == failure ? "recovered" : "wrong").orElse("failed"))
          .isEqualTo("recovered");
      assertThat(path.handleError(error -> error == failure ? "handled" : "wrong").unsafeRun())
          .isEqualTo("handled");
    }

    @Test
    @DisplayName("An interrupted callable leaves the interrupt status set")
    void callableKeepsInterruptStatus() {
      InterruptedException interrupt = new InterruptedException();
      IOPath<String> path =
          Path.ioCallable(
              () -> {
                throw interrupt;
              });
      try {
        assertThatThrownBy(path::unsafeRun).isSameAs(interrupt);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("fromCallable rejects a null callable immediately and a null result at execution")
    void callableRejectsNulls() {
      assertThatNullPointerException().isThrownBy(() -> IO.fromCallable(null));
      IO<Object> empty = IO.fromCallable(() -> null);
      assertThatNullPointerException()
          .isThrownBy(empty::unsafeRunSync)
          .withMessage("callable must not return null");
    }

    @Test
    @DisplayName("Path.io() creates IOPath from supplier")
    void pathIoCreatesIOPathFromSupplier() {
      IOPath<Integer> path = Path.io(() -> 10 + 32);

      assertThat(path.unsafeRun()).isEqualTo(42);
    }

    @Test
    @DisplayName("Path.io() is lazy - does not execute until run")
    void pathIoIsLazy() {
      AtomicBoolean executed = new AtomicBoolean(false);

      IOPath<Integer> path =
          Path.io(
              () -> {
                executed.set(true);
                return 42;
              });

      assertThat(executed).isFalse();
      path.unsafeRun();
      assertThat(executed).isTrue();
    }

    @Test
    @DisplayName("Path.ioPure() creates IOPath with pure value")
    void pathIoPureCreatesIOPathWithPureValue() {
      IOPath<Integer> path = Path.ioPure(TEST_INT);

      assertThat(path.unsafeRun()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("Path.ioRunnable() creates IOPath from Runnable")
    void pathIoRunnableCreatesIOPathFromRunnable() {
      AtomicBoolean executed = new AtomicBoolean(false);

      IOPath<Unit> path = Path.ioRunnable(() -> executed.set(true));

      assertThat(executed).isFalse();
      path.unsafeRun();
      assertThat(executed).isTrue();
    }

    @Test
    @DisplayName("Path.ioPath() creates IOPath from IO")
    void pathIoPathCreatesIOPathFromIO() {
      IO<Integer> io = IO.delay(() -> TEST_INT);

      IOPath<Integer> path = Path.ioPath(io);

      assertThat(path.unsafeRun()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("Path.io() validates non-null supplier")
    void pathIoValidatesNonNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.io(null))
          .withMessageContaining("supplier must not be null");
    }
  }

  @Nested
  @DisplayName("Run Methods")
  class RunMethodsTests {

    @Test
    @DisplayName("run() returns underlying IO")
    void runReturnsUnderlyingIO() {
      IOPath<Integer> path = Path.ioPure(TEST_INT);

      IO<Integer> io = path.run();

      assertThat(io).isInstanceOf(IO.class);
      assertThat(io.unsafeRunSync()).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("unsafeRun() executes and returns result")
    void unsafeRunExecutesAndReturnsResult() {
      IOPath<Integer> path = Path.io(() -> 10 + 32);

      assertThat(path.unsafeRun()).isEqualTo(42);
    }

    @Test
    @DisplayName("unsafeRun() propagates exceptions")
    void unsafeRunPropagatesExceptions() {
      IOPath<Integer> path =
          Path.io(
              () -> {
                throw new RuntimeException("test error");
              });

      assertThatRuntimeException().isThrownBy(path::unsafeRun).withMessage("test error");
    }

    @Test
    @DisplayName("runSafe() returns Try with success")
    void runSafeReturnsTryWithSuccess() {
      IOPath<Integer> path = Path.ioPure(TEST_INT);

      Try<Integer> result = path.runSafe();

      assertThat(result.isSuccess()).isTrue();
      assertThat(result.orElse(null)).isEqualTo(TEST_INT);
    }

    @Test
    @DisplayName("runSafe() returns Try with failure")
    void runSafeReturnsTryWithFailure() {
      IOPath<Integer> path =
          Path.io(
              () -> {
                throw new RuntimeException("test error");
              });

      Try<Integer> result = path.runSafe();

      assertThat(result.isFailure()).isTrue();
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value lazily")
    void mapTransformsValueLazily() {
      AtomicBoolean executed = new AtomicBoolean(false);

      IOPath<Integer> path =
          Path.io(
                  () -> {
                    executed.set(true);
                    return 10;
                  })
              .map(i -> i * 2);

      assertThat(executed).isFalse();
      assertThat(path.unsafeRun()).isEqualTo(20);
      assertThat(executed).isTrue();
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      IOPath<String> path = Path.ioPure("hello");

      IOPath<String> result = path.map(String::toUpperCase).map(s -> s + "!").map(s -> s.repeat(2));

      assertThat(result.unsafeRun()).isEqualTo("HELLO!HELLO!");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      AtomicBoolean called = new AtomicBoolean(false);

      IOPath<String> path = Path.ioPure(TEST_VALUE).peek(v -> called.set(true));

      assertThat(called).isFalse();
      assertThat(path.unsafeRun()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }

    @Test
    @DisplayName("peek() is also lazy")
    void peekIsAlsoLazy() {
      AtomicBoolean peeked = new AtomicBoolean(false);

      IOPath<String> path = Path.ioPure(TEST_VALUE).peek(v -> peeked.set(true));

      assertThat(peeked).isFalse();
      path.unsafeRun();
      assertThat(peeked).isTrue();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains dependent computations lazily")
    void viaChainsComputationsLazily() {
      AtomicInteger counter = new AtomicInteger(0);

      IOPath<Integer> path =
          Path.io(
                  () -> {
                    counter.incrementAndGet();
                    return 10;
                  })
              .via(
                  i ->
                      Path.io(
                          () -> {
                            counter.incrementAndGet();
                            return i * 2;
                          }));

      assertThat(counter.get()).isEqualTo(0);
      assertThat(path.unsafeRun()).isEqualTo(20);
      assertThat(counter.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates result is IOPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaValidatesResultType() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);

      IOPath<Integer> result = path.via(Mismatched.step(s -> Path.just(s.length())));

      assertThatIllegalArgumentException()
          .isThrownBy(result::unsafeRun)
          .withMessageContaining(
              "Type mismatch in via(): expected IOPath but mapper returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      IOPath<String> path = Path.ioPure("hello");

      Integer viaResult = path.via(s -> Path.ioPure(s.length())).unsafeRun();
      Integer flatMapResult = path.flatMap(s -> Path.ioPure(s.length())).unsafeRun();

      assertThat(viaResult).isEqualTo(flatMapResult);
    }

    @Test
    @DisplayName("then() sequences computations discarding value")
    void thenSequencesComputationsDiscardingValue() {
      AtomicBoolean firstExecuted = new AtomicBoolean(false);

      IOPath<Integer> path =
          Path.ioPure("hello").peek(v -> firstExecuted.set(true)).then(() -> Path.ioPure(42));

      assertThat(path.unsafeRun()).isEqualTo(42);
      assertThat(firstExecuted).isTrue();
    }

    @Test
    @DisplayName("then() maintains sequencing order")
    void thenMaintainsSequencingOrder() {
      StringBuilder order = new StringBuilder();

      IOPath<String> path =
          Path.io(
                  () -> {
                    order.append("1");
                    return "first";
                  })
              .then(
                  () ->
                      Path.io(
                          () -> {
                            order.append("2");
                            return "second";
                          }))
              .then(
                  () ->
                      Path.io(
                          () -> {
                            order.append("3");
                            return "third";
                          }));

      assertThat(order).isEmpty();
      assertThat(path.unsafeRun()).isEqualTo("third");
      assertThat(order.toString()).isEqualTo("123");
    }

    @Test
    @DisplayName("then() throws when supplier returns wrong type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenThrowsWhenSupplierReturnsWrongType() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);

      IOPath<Integer> result = path.then(Mismatched.supplier(() -> Path.just(42)));

      // Exception thrown when executed
      assertThatIllegalArgumentException()
          .isThrownBy(result::unsafeRun)
          .withMessageContaining(
              "Type mismatch in then(): expected IOPath but supplier returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Stack Safety (map, via, then, zipWith, handlers)")
  class StackSafetyTests {

    private static final int STEPS = 100_000;

    @Test
    @DisplayName("a long chain of map() runs without overflowing the stack")
    void longMapChainRuns() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.map(n -> n + 1);
      }

      assertThat(path.unsafeRun()).isEqualTo(STEPS);
    }

    @Test
    @DisplayName("a long chain of via() runs without overflowing the stack")
    void longViaChainRuns() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.via(n -> Path.ioPure(n + 1));
      }

      assertThat(path.unsafeRun()).isEqualTo(STEPS);
    }

    @Test
    @DisplayName("a long chain of then() runs without overflowing the stack")
    void longThenChainRuns() {
      AtomicInteger runs = new AtomicInteger();
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.then(() -> Path.io(runs::incrementAndGet));
      }

      assertThat(path.unsafeRun()).isEqualTo(STEPS);
    }

    @Test
    @DisplayName("a long chain of zipWith() runs without overflowing the stack")
    void longZipWithChainRuns() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.zipWith(Path.ioPure(1), Integer::sum);
      }

      assertThat(path.unsafeRun()).isEqualTo(STEPS);
    }

    @Test
    @DisplayName("a long chain of zipWith3() runs without overflowing the stack")
    void longZipWith3ChainRuns() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.zipWith3(Path.ioPure(1), Path.ioPure(1), (a, b, c) -> a + b + c);
      }

      assertThat(path.unsafeRun()).isEqualTo(2 * STEPS);
    }

    @Test
    @DisplayName("a long chain of handleError() keeps a successful value")
    void longHandleErrorChainKeepsTheValue() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.map(n -> n).handleError(e -> -1);
      }

      assertThat(path.unsafeRun()).isZero();
    }

    @Test
    @DisplayName("a long chain of handleErrorWith() keeps a successful value")
    void longHandleErrorWithChainKeepsTheValue() {
      IOPath<Integer> path = Path.ioPure(0);
      for (int i = 0; i < STEPS; i++) {
        path = path.map(n -> n).handleErrorWith(e -> Path.ioPure(-1));
      }

      assertThat(path.unsafeRun()).isZero();
    }

    @Test
    @DisplayName("a handler passes a hand-written IO's null on, to fail where it is received")
    @SuppressWarnings("DataFlowIssue") // the null breaks the IO's contract on purpose
    void aHandlerPassesANullOn() {
      IO<Integer> handWritten = () -> null;
      IOPath<Integer> handled = new IOPath<>(handWritten).handleError(e -> -1);

      assertThatNullPointerException()
          .isThrownBy(handled::unsafeRun)
          .withMessage("the IO returned null, and an IOPath always gives a value");
    }

    @Test
    @DisplayName("a failure at the bottom of a long chain reaches a handler at the top as thrown")
    void aDeepFailureReachesTheTopHandler() {
      IllegalStateException bottom = new IllegalStateException("bottom");
      IOPath<Integer> path =
          Path.io(
              () -> {
                throw bottom;
              });
      for (int i = 0; i < STEPS; i++) {
        path = path.map(n -> n + 1);
      }
      AtomicReference<Throwable> seen = new AtomicReference<>();

      assertThat(
              path.handleError(
                      e -> {
                        seen.set(e);
                        return -1;
                      })
                  .unsafeRun())
          .isEqualTo(-1);
      assertThat(seen.get()).isSameAs(bottom);
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines two IOPaths")
    void zipWithCombinesTwoIOPaths() {
      IOPath<String> first = Path.ioPure("hello");
      IOPath<Integer> second = Path.ioPure(3);

      IOPath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(result.unsafeRun()).isEqualTo("hellohellohello");
    }

    @Test
    @DisplayName("zipWith() executes both IOs")
    void zipWithExecutesBothIOs() {
      AtomicBoolean firstExecuted = new AtomicBoolean(false);
      AtomicBoolean secondExecuted = new AtomicBoolean(false);

      IOPath<String> first =
          Path.io(
              () -> {
                firstExecuted.set(true);
                return "hello";
              });
      IOPath<Integer> second =
          Path.io(
              () -> {
                secondExecuted.set(true);
                return 3;
              });

      IOPath<String> result = first.zipWith(second, (s, n) -> s.repeat(n));

      assertThat(firstExecuted).isFalse();
      assertThat(secondExecuted).isFalse();

      result.unsafeRun();

      assertThat(firstExecuted).isTrue();
      assertThat(secondExecuted).isTrue();
    }

    @Test
    @DisplayName("zipWith() and zipWith3() run the paths in order, this one first")
    void zipWithRunsThePathsInOrder() {
      List<Integer> ran = new ArrayList<>();
      Function<Integer, IOPath<Integer>> step =
          n ->
              Path.io(
                  () -> {
                    ran.add(n);
                    return n;
                  });

      step.apply(1).zipWith(step.apply(2), Integer::sum).unsafeRun();
      assertThat(ran).containsExactly(1, 2);

      ran.clear();
      step.apply(1).zipWith3(step.apply(2), step.apply(3), (a, b, c) -> a + b + c).unsafeRun();
      assertThat(ran).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(Path.ioPure("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith3() combines three IOPaths")
    void zipWith3CombinesThreeIOPaths() {
      IOPath<String> first = Path.ioPure("hello");
      IOPath<String> second = Path.ioPure(" ");
      IOPath<String> third = Path.ioPure("world");

      IOPath<String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.unsafeRun()).isEqualTo("hello world");
    }

    @Test
    @DisplayName("zipWith() throws when given non-IOPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsWhenGivenNonIOPath() {
      IOPath<String> path = Path.ioPure(TEST_VALUE);
      MaybePath<Integer> maybePath = Path.just(TEST_INT);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(maybePath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected IOPath but other was MaybePath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Error Handling Operations")
  class ErrorHandlingOperationsTests {

    @Test
    @DisplayName("handleError() provides fallback for exceptions")
    void handleErrorProvidesFallbackForExceptions() {
      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("error");
                  })
              .handleError(ex -> "recovered: " + ex.getMessage());

      assertThat(path.unsafeRun()).isEqualTo("recovered: error");
    }

    @Test
    @DisplayName("handleError() preserves successful value")
    void handleErrorPreservesSuccessfulValue() {
      IOPath<String> path = Path.ioPure(TEST_VALUE).handleError(ex -> "recovered");

      assertThat(path.unsafeRun()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("handleErrorWith() provides fallback IO for exceptions")
    void handleErrorWithProvidesFallbackIOForExceptions() {
      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("error");
                  })
              .handleErrorWith(ex -> Path.ioPure("fallback"));

      assertThat(path.unsafeRun()).isEqualTo("fallback");
    }

    @Test
    @DisplayName("handleErrorWith() preserves successful value")
    void handleErrorWithPreservesSuccessfulValue() {
      IOPath<String> path = Path.ioPure(TEST_VALUE).handleErrorWith(ex -> Path.ioPure("fallback"));

      assertThat(path.unsafeRun()).isEqualTo(TEST_VALUE);
    }
  }

  @Nested
  @DisplayName("Utility Operations")
  class UtilityOperationsTests {

    @Test
    @DisplayName("asUnit() discards result")
    void asUnitDiscardsResult() {
      AtomicBoolean executed = new AtomicBoolean(false);

      IOPath<Unit> path =
          Path.io(
                  () -> {
                    executed.set(true);
                    return TEST_INT;
                  })
              .asUnit();

      assertThat(executed).isFalse();
      Unit result = path.unsafeRun();
      assertThat(result).isEqualTo(Unit.INSTANCE);
      assertThat(executed).isTrue();
    }

    @Test
    @DisplayName("toTryPath() converts to TryPath")
    void toTryPathConvertsToTryPath() {
      IOPath<Integer> successPath = Path.ioPure(TEST_INT);
      IOPath<Integer> failurePath =
          Path.io(
              () -> {
                throw new RuntimeException("error");
              });

      TryPath<Integer> successResult = successPath.toTryPath();
      TryPath<Integer> failureResult = failurePath.toTryPath();

      assertThat(successResult.run().isSuccess()).isTrue();
      assertThatTry(successResult.run()).hasValue(TEST_INT);
      assertThat(failureResult.run().isFailure()).isTrue();
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("equals() is reference-based for IO")
    void equalsIsReferenceBasedForIO() {
      IOPath<Integer> path1 = Path.ioPure(TEST_INT);
      IOPath<Integer> path2 = Path.ioPure(TEST_INT);

      // IO equality is reference-based since it represents a computation
      assertThat(path1).isEqualTo(path1);
      assertThat(path1).isNotEqualTo(path2);
    }

    @Test
    @DisplayName("hashCode() is identity-based")
    void hashCodeIsIdentityBased() {
      IOPath<Integer> path = Path.ioPure(TEST_INT);

      assertThat(path.hashCode()).isEqualTo(System.identityHashCode(path));
    }

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      IOPath<Integer> path = Path.ioPure(TEST_INT);

      assertThat(path.toString()).contains("IOPath");
      assertThat(path.toString()).contains("deferred");
    }
  }

  @Nested
  @DisplayName("Resource Management Operations (bracket, withResource, guarantee)")
  class ResourceManagementOperationsTests {

    @Test
    @DisplayName("bracket() acquires, uses, and releases resource")
    void bracketAcquiresUsesAndReleasesResource() {
      AtomicBoolean acquired = new AtomicBoolean(false);
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracket(
              () -> {
                acquired.set(true);
                return "resource";
              },
              r -> r.toUpperCase(),
              r -> released.set(true));

      assertThat(acquired).isFalse();
      assertThat(released).isFalse();

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("RESOURCE");
      assertThat(acquired).isTrue();
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracket() releases resource even on exception")
    void bracketReleasesResourceEvenOnException() {
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracket(
              () -> "resource",
              r -> {
                throw new RuntimeException("use failed");
              },
              r -> released.set(true));

      assertThatRuntimeException().isThrownBy(path::unsafeRun).withMessage("use failed");
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracket() validates non-null arguments")
    void bracketValidatesNonNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(null, r -> r, r -> {}))
          .withMessageContaining("acquire must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(() -> "r", null, r -> {}))
          .withMessageContaining("use must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(() -> "r", r -> r, null))
          .withMessageContaining("release must not be null");
    }

    @Test
    @DisplayName("bracketIO() acquires, uses IOPath, and releases resource")
    void bracketIOAcquiresUsesAndReleasesResource() {
      AtomicBoolean acquired = new AtomicBoolean(false);
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracketIO(
              () -> {
                acquired.set(true);
                return "resource";
              },
              r -> Path.ioPure(r.toUpperCase()),
              r -> released.set(true));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("RESOURCE");
      assertThat(acquired).isTrue();
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracketIO() releases resource even on exception in IOPath")
    void bracketIOReleasesResourceEvenOnException() {
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracketIO(
              () -> "resource",
              r ->
                  Path.io(
                      () -> {
                        throw new RuntimeException("IO failed");
                      }),
              r -> released.set(true));

      assertThatRuntimeException().isThrownBy(path::unsafeRun).withMessage("IO failed");
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracketIO() validates non-null arguments")
    void bracketIOValidatesNonNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracketIO(null, r -> Path.ioPure(r), r -> {}))
          .withMessageContaining("acquire must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracketIO(() -> "r", null, r -> {}))
          .withMessageContaining("useIO must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracketIO(() -> "r", r -> Path.ioPure(r), null))
          .withMessageContaining("release must not be null");
    }

    @Test
    @DisplayName("withResource() auto-closes AutoCloseable resource")
    void withResourceAutoClosesResource() {
      AtomicBoolean closed = new AtomicBoolean(false);
      Closeable resource =
          () -> {
            closed.set(true);
          };

      IOPath<String> path = IOPath.withResource(() -> resource, r -> "used");

      path.unsafeRun();

      assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("withResource() closes resource even on exception")
    void withResourceClosesResourceEvenOnException() {
      AtomicBoolean closed = new AtomicBoolean(false);
      Closeable resource =
          () -> {
            closed.set(true);
          };

      IOPath<String> path =
          IOPath.withResource(
              () -> resource,
              r -> {
                throw new RuntimeException("use failed");
              });

      assertThatRuntimeException().isThrownBy(path::unsafeRun);
      assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("withResource() validates non-null arguments")
    void withResourceValidatesNonNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.withResource(null, r -> "r"))
          .withMessageContaining("resourceSupplier must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.withResource(() -> (Closeable) () -> {}, null))
          .withMessageContaining("use must not be null");
    }

    @Test
    @DisplayName("withResourceIO() auto-closes AutoCloseable resource with IOPath use")
    void withResourceIOAutoClosesResource() {
      AtomicBoolean closed = new AtomicBoolean(false);
      Closeable resource =
          () -> {
            closed.set(true);
          };

      IOPath<String> path = IOPath.withResourceIO(() -> resource, r -> Path.ioPure("used"));

      path.unsafeRun();

      assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("withResourceIO() validates non-null arguments")
    void withResourceIOValidatesNonNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.withResourceIO(null, r -> Path.ioPure("r")))
          .withMessageContaining("resourceSupplier must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.withResourceIO(() -> (Closeable) () -> {}, null))
          .withMessageContaining("useIO must not be null");
    }

    @Test
    @DisplayName("guarantee() runs finaliser on success")
    void guaranteeRunsFinalizerOnSuccess() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path = Path.ioPure("result").guarantee(() -> finalized.set(true));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("result");
      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guarantee() runs finaliser on failure")
    void guaranteeRunsFinalizerOnFailure() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("error");
                  })
              .guarantee(() -> finalized.set(true));

      assertThatRuntimeException().isThrownBy(path::unsafeRun);
      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guarantee() validates non-null finaliser")
    void guaranteeValidatesNonNullFinalizer() {
      IOPath<String> path = Path.ioPure("result");

      assertThatNullPointerException()
          .isThrownBy(() -> path.guarantee(null))
          .withMessageContaining("finalizer must not be null");
    }

    @Test
    @DisplayName("guaranteeIO() runs IOPath finaliser on success")
    void guaranteeIORunsFinalizerOnSuccess() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path =
          Path.ioPure("result").guaranteeIO(Path.ioRunnable(() -> finalized.set(true)));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("result");
      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guaranteeIO() runs IOPath finaliser on failure")
    void guaranteeIORunsFinalizerOnFailure() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("error");
                  })
              .guaranteeIO(Path.ioRunnable(() -> finalized.set(true)));

      assertThatRuntimeException().isThrownBy(path::unsafeRun);
      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guaranteeIO() validates non-null finalizerIO")
    void guaranteeIOValidatesNonNullFinalizerIO() {
      IOPath<String> path = Path.ioPure("result");

      assertThatNullPointerException()
          .isThrownBy(() -> path.guaranteeIO(null))
          .withMessageContaining("finalizerIO must not be null");
    }
  }

  @Nested
  @DisplayName("Parallel Execution Operations (parZipWith, race)")
  class ParallelExecutionOperationsTests {

    @Test
    @DisplayName("parZipWith() combines two IOPaths in parallel")
    void parZipWithCombinesTwoIOPathsInParallel() {
      IOPath<Integer> first = Path.ioPure(10);
      IOPath<Integer> second = Path.ioPure(20);

      IOPath<Integer> result = first.parZipWith(second, (a, b) -> a + b);

      assertThat(result.unsafeRun()).isEqualTo(30);
    }

    @Test
    @DisplayName("parZipWith() executes both IOPaths")
    void parZipWithExecutesBothIOPaths() {
      AtomicBoolean firstExecuted = new AtomicBoolean(false);
      AtomicBoolean secondExecuted = new AtomicBoolean(false);

      IOPath<String> first =
          Path.io(
              () -> {
                firstExecuted.set(true);
                return "first";
              });
      IOPath<String> second =
          Path.io(
              () -> {
                secondExecuted.set(true);
                return "second";
              });

      IOPath<String> result = first.parZipWith(second, (a, b) -> a + "-" + b);

      result.unsafeRun();

      assertThat(firstExecuted).isTrue();
      assertThat(secondExecuted).isTrue();
    }

    @Test
    @DisplayName("parZipWith() propagates exception from first IOPath")
    void parZipWithPropagatesExceptionFromFirst() {
      RuntimeException error = new RuntimeException("first failed");
      IOPath<String> first =
          Path.io(
              () -> {
                throw error;
              });
      IOPath<String> second = Path.ioPure("second");

      IOPath<String> result = first.parZipWith(second, (a, b) -> a + b);

      assertThatThrownBy(result::unsafeRun).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("parZipWith() validates non-null arguments")
    void parZipWithValidatesNonNullArguments() {
      IOPath<String> path = Path.ioPure("test");

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(Path.ioPure("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("race() returns result of either IOPath")
    void raceReturnsResultOfEitherIOPath() {
      IOPath<String> first = Path.ioPure("first");
      IOPath<String> second = Path.ioPure("second");

      IOPath<String> result = first.race(second);

      String winner = result.unsafeRun();
      assertThat(winner).isIn("first", "second");
    }

    @Test
    @DisplayName("race() validates non-null other")
    void raceValidatesNonNullOther() {
      IOPath<String> path = Path.ioPure("test");

      assertThatNullPointerException()
          .isThrownBy(() -> path.race(null))
          .withMessageContaining("other must not be null");
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("race() returns the other path's value when the first to finish fails")
    void raceReturnsTheOtherPathsValueWhenTheFirstToFinishFails() {
      AtomicReference<Thread> failingThread = new AtomicReference<>();
      CountDownLatch failingStarted = new CountDownLatch(1);
      IOPath<String> failing =
          Path.io(
              () -> {
                failingThread.set(Thread.currentThread());
                failingStarted.countDown();
                throw new IllegalStateException("failed");
              });
      // succeeds only once the failing path's thread has ended, so the failure comes first
      IOPath<String> slower =
          Path.io(
              () -> {
                try {
                  failingStarted.await();
                  failingThread.get().join();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "slower";
              });

      assertThat(failing.race(slower).unsafeRun()).isEqualTo("slower");
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("race() throws the first failure, as it is, if both fail")
    void raceThrowsTheFirstFailureIfBothFail() {
      RuntimeException error1 = new RuntimeException("error1");
      RuntimeException error2 = new RuntimeException("error2");
      AtomicReference<Thread> firstThread = new AtomicReference<>();
      CountDownLatch firstStarted = new CountDownLatch(1);
      IOPath<String> fail1 =
          Path.io(
              () -> {
                firstThread.set(Thread.currentThread());
                firstStarted.countDown();
                throw error1;
              });
      // fails only once the first path's thread has ended, so its failure is the first
      IOPath<String> fail2 =
          Path.io(
              () -> {
                try {
                  firstStarted.await();
                  firstThread.get().join();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                throw error2;
              });

      assertThatThrownBy(fail2.race(fail1)::unsafeRun).isSameAs(error1);
    }

    @Test
    @DisplayName("race() throws an Error as it is if both fail")
    void raceThrowsAnErrorAsItIsIfBothFail() {
      AssertionError error = new AssertionError("broken");
      IOPath<String> failing =
          Path.io(
              () -> {
                throw error;
              });

      assertThatThrownBy(failing.race(failing)::unsafeRun).isSameAs(error);
    }

    @Test
    @DisplayName("parZipWith() wraps a checked exception in VTaskExecutionException")
    void parZipWithWrapsCheckedException() {
      Exception checkedException = new Exception("parZipWith checked exception");
      IOPath<Integer> first = Path.ioPure(10);
      IOPath<Integer> second =
          Path.io(
              () -> {
                throw sneakyThrow(checkedException);
              });

      IOPath<Integer> result = first.parZipWith(second, (a, b) -> a + b);

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCause(checkedException);
    }

    @Test
    @DisplayName("parZipWith() handles InterruptedException during parallel execution")
    void parZipWithHandlesInterruptedException() throws InterruptedException {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch canProceed = new CountDownLatch(1);
      AtomicReference<Throwable> caught = new AtomicReference<>();
      AtomicBoolean statusSet = new AtomicBoolean();

      IOPath<Integer> first = Path.ioPure(10);
      IOPath<Integer> second =
          Path.io(
              () -> {
                started.countDown();
                try {
                  canProceed.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  throw new RuntimeException(e);
                }
                return 20;
              });

      IOPath<Integer> result = first.parZipWith(second, (a, b) -> a + b);

      Thread testThread =
          new Thread(
              () -> {
                try {
                  result.unsafeRun();
                } catch (Throwable t) {
                  caught.set(t);
                  statusSet.set(Thread.currentThread().isInterrupted());
                }
              });

      testThread.start();
      started.await();
      testThread.interrupt();
      testThread.join(5000);

      assertThat(testThread.isAlive()).isFalse();
      assertThat(caught.get())
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      assertThat(statusSet).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("race() wraps a checked exception in VTaskExecutionException")
    void raceWrapsCheckedException() {
      Exception checkedException = new Exception("race checked exception");
      IOPath<String> failing =
          Path.io(
              () -> {
                throw sneakyThrow(checkedException);
              });

      IOPath<String> result = failing.race(failing);

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCause(checkedException);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(Throwable e) throws E {
      throw (E) e;
    }
  }

  @Nested
  @DisplayName("Retry Operations (withRetry, retry)")
  class RetryOperationsTests {

    @Test
    @DisplayName("withRetry() retries on failure and succeeds")
    void withRetryRetriesOnFailureAndSucceeds() {
      AtomicInteger attempts = new AtomicInteger(0);
      RetryPolicy policy = RetryPolicy.fixed(5, Duration.ofMillis(1));

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    if (attempts.incrementAndGet() < 3) {
                      throw new RuntimeException("Attempt " + attempts.get() + " failed");
                    }
                    return "success";
                  })
              .withRetry(policy);

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("success");
      assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("withRetry() throws RetryExhaustedException when all attempts fail")
    void withRetryThrowsRetryExhaustedExceptionWhenAllFail() {
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(1));

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("always fails");
                  })
              .withRetry(policy);

      assertThatThrownBy(path::unsafeRun).isInstanceOf(RetryExhaustedException.class);
    }

    @Test
    @DisplayName("withRetry() returns immediately on success")
    void withRetryReturnsImmediatelyOnSuccess() {
      AtomicInteger attempts = new AtomicInteger(0);
      RetryPolicy policy = RetryPolicy.fixed(5, Duration.ofMillis(100));

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    attempts.incrementAndGet();
                    return "immediate success";
                  })
              .withRetry(policy);

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("immediate success");
      assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("withRetry() validates non-null policy")
    void withRetryValidatesNonNullPolicy() {
      IOPath<String> path = Path.ioPure("test");

      assertThatNullPointerException()
          .isThrownBy(() -> path.withRetry(null))
          .withMessageContaining("policy must not be null");
    }

    @Test
    @DisplayName("retry() convenience method uses exponential backoff")
    void retryConvenienceMethodUsesExponentialBackoff() {
      AtomicInteger attempts = new AtomicInteger(0);

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    if (attempts.incrementAndGet() < 2) {
                      throw new RuntimeException("retry needed");
                    }
                    return "success";
                  })
              .retry(5, Duration.ofMillis(1));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("success");
      assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("retry() throws RetryExhaustedException when all attempts fail")
    void retryThrowsRetryExhaustedExceptionWhenAllFail() {
      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("always fails");
                  })
              .retry(2, Duration.ofMillis(1));

      assertThatThrownBy(path::unsafeRun).isInstanceOf(RetryExhaustedException.class);
    }
  }

  @Nested
  @DisplayName("Complex Chaining Patterns")
  class ComplexChainingPatternsTests {

    @Test
    @DisplayName("Deferred computation pattern")
    void deferredComputationPattern() {
      AtomicInteger counter = new AtomicInteger(0);

      IOPath<Integer> computation =
          Path.io(counter::incrementAndGet)
              .map(i -> i * 2)
              .via(i -> Path.io(() -> i + counter.incrementAndGet()));

      // Nothing has executed yet
      assertThat(counter.get()).isEqualTo(0);

      // First run
      Integer result1 = computation.unsafeRun();
      assertThat(result1).isEqualTo(4); // (1 * 2) + 2

      // Second run - executes again (IO is not memoised)
      Integer result2 = computation.unsafeRun();
      assertThat(result2).isEqualTo(10); // (3 * 2) + 4
    }

    @Test
    @DisplayName("Effect sequencing pattern")
    void effectSequencingPattern() {
      StringBuilder log = new StringBuilder();

      IOPath<String> pipeline =
          Path.ioRunnable(() -> log.append("start>"))
              .then(
                  () ->
                      Path.io(
                          () -> {
                            log.append("process>");
                            return "data";
                          }))
              .map(
                  s -> {
                    log.append("transform>");
                    return s.toUpperCase();
                  })
              .peek(s -> log.append("result:").append(s));

      assertThat(log).isEmpty();

      String result = pipeline.unsafeRun();

      assertThat(result).isEqualTo("DATA");
      assertThat(log.toString()).isEqualTo("start>process>transform>result:DATA");
    }

    @Test
    @DisplayName("Resource acquisition pattern")
    void resourceAcquisitionPattern() {
      AtomicBoolean resourceAcquired = new AtomicBoolean(false);
      AtomicBoolean resourceReleased = new AtomicBoolean(false);

      IOPath<String> pipeline =
          Path.io(
                  () -> {
                    resourceAcquired.set(true);
                    return "resource";
                  })
              .map(r -> r + "-used")
              .peek(r -> resourceReleased.set(true));

      assertThat(resourceAcquired).isFalse();
      assertThat(resourceReleased).isFalse();

      String result = pipeline.unsafeRun();

      assertThat(result).isEqualTo("resource-used");
      assertThat(resourceAcquired).isTrue();
      assertThat(resourceReleased).isTrue();
    }

    @Test
    @DisplayName("Combining multiple IO sources")
    void combiningMultipleIOSources() {
      IOPath<String> firstName = Path.ioPure("John");
      IOPath<String> lastName = Path.ioPure("Doe");
      IOPath<Integer> age = Path.ioPure(30);

      IOPath<String> fullRecord =
          firstName.zipWith3(
              lastName, age, (first, last, a) -> String.format("%s %s, age %d", first, last, a));

      assertThat(fullRecord.unsafeRun()).isEqualTo("John Doe, age 30");
    }

    @Test
    @DisplayName("Error recovery with retries")
    void errorRecoveryWithRetries() {
      AtomicInteger attempts = new AtomicInteger(0);

      IOPath<String> unreliable =
          Path.io(
              () -> {
                int attempt = attempts.incrementAndGet();
                if (attempt < 3) {
                  throw new RuntimeException("Attempt " + attempt + " failed");
                }
                return "success on attempt " + attempt;
              });

      IOPath<String> withRetry =
          unreliable
              .handleErrorWith(ex -> unreliable)
              .handleErrorWith(ex -> unreliable)
              .handleError(ex -> "all retries failed: " + ex.getMessage());

      String result = withRetry.unsafeRun();

      assertThat(result).isEqualTo("success on attempt 3");
      assertThat(attempts.get()).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("Resilience Operations (withTimeout, withCircuitBreaker, withBulkhead)")
  class ResilienceOperationsTests {

    @Test
    @DisplayName("withTimeout: completes within budget and stays lazy")
    void withTimeoutCompletesWithinBudget() {
      AtomicInteger executions = new AtomicInteger();
      IOPath<Integer> bounded =
          Path.io(executions::incrementAndGet).withTimeout(Duration.ofMinutes(1));
      assertThat(executions).hasValue(0);
      assertThat(bounded.unsafeRun()).isEqualTo(1);
      assertThat(executions).hasValue(1);
    }

    @Test
    @DisplayName("withTimeout: an exceeded budget surfaces CompletionException(TimeoutException)")
    void withTimeoutSurfacesCompletionException() {
      IOPath<Integer> stuck =
          Path.io(
                  () -> {
                    try {
                      Thread.sleep(5000); // until the timeout interrupts it
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                    return 1;
                  })
              .withTimeout(Duration.ofMillis(50));
      assertThatExceptionOfType(CompletionException.class)
          .isThrownBy(stuck::unsafeRun)
          .withCauseInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("detachOnCancel() gives the computation's value")
    void detachOnCancelGivesTheValue() {
      assertThat(Path.io(() -> 1).detachOnCancel().unsafeRun()).isEqualTo(1);
    }

    @Test
    @DisplayName("detachOnCancel().withTimeout() fails when the budget runs out, before it stops")
    void detachedTimeoutFailsWhenTheBudgetRunsOut() throws InterruptedException {
      HeldTask held = new HeldTask();
      VTask<Integer> task = held.task(1);
      try {
        assertThatExceptionOfType(CompletionException.class)
            .isThrownBy(
                Path.io(task::run).detachOnCancel().withTimeout(Duration.ofMillis(20))::unsafeRun)
            .havingCause()
            .isInstanceOf(TimeoutException.class)
            .satisfies(timeout -> assertThat(timeout.getSuppressed()).isEmpty());
        assertThat(held.finished()).as("the computation is still running").isFalse();
        assertThat(held.sawInterrupt()).isTrue();
      } finally {
        held.release();
      }
    }

    @Test
    @DisplayName(
        "detachOnCancel() fails at once when the caller is interrupted, with the status set")
    void detachOnCancelFailsAtOnceOnAnInterrupt() throws InterruptedException {
      HeldTask held = new HeldTask();
      VTask<Integer> task = held.task(1);
      Thread.currentThread().interrupt();
      try {
        assertThatExceptionOfType(VTaskExecutionException.class)
            .isThrownBy(Path.io(task::run).detachOnCancel()::unsafeRun)
            .withCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
        assertThat(held.finished()).as("the computation is still running").isFalse();
        assertThat(held.sawInterrupt()).isTrue();
      } finally {
        Thread.interrupted();
        held.release();
      }
    }

    @Test
    @DisplayName("withTimeout under withRetry: an interrupted caller stops the retry after one run")
    void withTimeoutUnderRetryStopsOnInterrupt() {
      AtomicInteger runs = new AtomicInteger();
      IOPath<Integer> retried =
          Path.io(
                  () -> {
                    runs.incrementAndGet();
                    try {
                      Thread.sleep(3000);
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                    return 1;
                  })
              .withTimeout(Duration.ofSeconds(10))
              .withRetry(RetryPolicy.fixed(3, Duration.ZERO));

      Thread.currentThread().interrupt();
      try {
        // The timeout reports the caller's interrupt as VTask.run() does, and the retry passes it
        // on as it came
        assertThatExceptionOfType(VTaskExecutionException.class)
            .isThrownBy(retried::unsafeRun)
            .withCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
      assertThat(runs).hasValue(1);
    }

    @Test
    @DisplayName("withTimeout: a runtime exception from the computation propagates unchanged")
    void withTimeoutPropagatesRuntimeException() {
      IOPath<Integer> failing =
          Path.<Integer>io(
                  () -> {
                    throw new IllegalStateException("defect");
                  })
              .withTimeout(Duration.ofMinutes(1));
      assertThatExceptionOfType(IllegalStateException.class)
          .isThrownBy(failing::unsafeRun)
          .withMessage("defect");
    }

    @Test
    @DisplayName("withCircuitBreaker: success passes through a closed circuit")
    void withCircuitBreakerPassesThrough() {
      IOPath<Integer> protectedPath =
          Path.io(() -> 7).withCircuitBreaker(CircuitBreaker.withDefaults());
      assertThat(protectedPath.unsafeRun()).isEqualTo(7);
    }

    @Test
    @DisplayName("withCircuitBreaker: one breaker applied twice counts the call once")
    void withCircuitBreakerTwiceCountsOnce() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();

      String result =
          Path.io(() -> "inventory")
              .withCircuitBreaker(breaker)
              .map(String::toUpperCase)
              .withCircuitBreaker(breaker)
              .unsafeRun();

      assertThat(result).isEqualTo("INVENTORY");
      assertThat(breaker.metrics().totalCalls()).isEqualTo(1);
      assertThat(breaker.metrics().successfulCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("withCircuitBreaker: an open circuit rejects with CircuitOpenException")
    void withCircuitBreakerRejectsWhenOpen() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();
      IOPath<Integer> protectedPath = Path.io(() -> 7).withCircuitBreaker(breaker);
      assertThatExceptionOfType(CircuitOpenException.class).isThrownBy(protectedPath::unsafeRun);
    }

    @Test
    @DisplayName("withBulkhead: success passes through when a permit is free")
    void withBulkheadPassesThrough() {
      IOPath<Integer> protectedPath = Path.io(() -> 3).withBulkhead(Bulkhead.withMaxConcurrent(1));
      assertThat(protectedPath.unsafeRun()).isEqualTo(3);
    }

    @Test
    @DisplayName("withBulkhead: a saturated bulkhead rejects with BulkheadFullException")
    void withBulkheadRejectsWhenSaturated() throws InterruptedException {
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
                      Path.io(
                              () -> {
                                holding.countDown();
                                try {
                                  release.await();
                                } catch (InterruptedException e) {
                                  Thread.currentThread().interrupt();
                                }
                                return 0;
                              })
                          .withBulkhead(bulkhead)
                          .unsafeRun());
      try {
        holding.await();
        IOPath<Integer> rejected = Path.io(() -> 1).withBulkhead(bulkhead);
        assertThatExceptionOfType(BulkheadFullException.class).isThrownBy(rejected::unsafeRun);
      } finally {
        release.countDown();
        holder.join();
      }
    }

    @Test
    @DisplayName("withBulkhead: one bulkhead applied twice runs the call on one permit")
    void withBulkheadTwiceTakesOnePermit() {
      // A second permit would never come: the wait gives up after 200 ms
      Bulkhead bulkhead =
          Bulkhead.create(
              BulkheadConfig.builder()
                  .maxConcurrent(1)
                  .waitTimeout(Duration.ofMillis(200))
                  .build());

      String result =
          Path.io(() -> "inventory")
              .withBulkhead(bulkhead)
              .map(String::toUpperCase)
              .withBulkhead(bulkhead)
              .unsafeRun();

      assertThat(result).isEqualTo("INVENTORY");
      assertThat(bulkhead.availablePermits()).isEqualTo(1);
    }

    @Test
    @DisplayName("withBulkhead: a withTimeout between two guards of one bulkhead keeps one permit")
    void withBulkheadTwiceAcrossATimeout() {
      Bulkhead bulkhead =
          Bulkhead.create(
              BulkheadConfig.builder()
                  .maxConcurrent(1)
                  .waitTimeout(Duration.ofMillis(200))
                  .build());

      String result =
          Path.io(() -> "inventory")
              .withBulkhead(bulkhead)
              .withTimeout(Duration.ofSeconds(5))
              .withBulkhead(bulkhead)
              .unsafeRun();

      assertThat(result).isEqualTo("inventory");
      assertThat(bulkhead.availablePermits()).isEqualTo(1);
    }

    @Test
    @DisplayName("null arguments are rejected")
    void nullArgumentsRejected() {
      IOPath<Integer> path = Path.io(() -> 1);
      assertThatNullPointerException()
          .isThrownBy(() -> path.withTimeout(null))
          .withMessage("duration must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withCircuitBreaker(null))
          .withMessage("circuitBreaker must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> path.withBulkhead(null))
          .withMessage("bulkhead must not be null");
    }
  }
}
