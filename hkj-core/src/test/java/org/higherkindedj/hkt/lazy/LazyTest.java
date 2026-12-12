// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.lazy;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.LazyAssert.assertThatLazy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.channels.ClosedByInterruptException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.higherkindedj.hkt.exception.KindUnwrapException;
import org.higherkindedj.hkt.test.api.KindHelperTests;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("Lazy<A> Complete Test Suite")
class LazyTest extends LazyTestBase {

  @Nested
  @DisplayName("Complete Lazy Test Suite")
  class CompleteLazyTestSuite {

    @Test
    @DisplayName("Run complete Lazy KindHelper tests")
    void runCompleteLazyKindHelperTests() {
      Lazy<String> instance = Lazy.now("TestValue");

      KindHelperTests.lazyKindHelper(instance).test();
    }
  }

  @Nested
  @DisplayName("Factory Methods (defer, now)")
  class FactoryTests {

    @Test
    @DisplayName("defer should not evaluate supplier immediately")
    void deferShouldNotEvaluateSupplierImmediately() {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(successSupplier());

      assertThat(COUNTER.get()).isZero();
      assertThatLazy(lazy).isNotEvaluated();
    }

    @Test
    @DisplayName("defer should throw NPE for null supplier")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void deferShouldThrowNPEForNullSupplier() {
      assertThatNullPointerException()
          .isThrownBy(() -> Lazy.defer(null))
          .withMessageContaining("computation");
    }

    @Test
    @DisplayName("now should create evaluated Lazy with value")
    void nowShouldCreateEvaluatedLazyWithValue() throws Throwable {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.now("DirectValue");

      assertThat(COUNTER.get()).isZero();
      assertThatLazy(lazy).isEvaluated().hasValue("DirectValue");
      assertThat(COUNTER.get()).isZero();
    }

    @Test
    @DisplayName("now refuses a null value")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void nowRefusesNullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> Lazy.now(null))
          .withMessage("Lazy.now value cannot be null");
    }
  }

  @Nested
  @DisplayName("force() Method")
  class ForceTests {

    @Test
    @DisplayName("force should evaluate deferred supplier only once")
    void forceShouldEvaluateDeferredSupplierOnlyOnce() throws Throwable {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(successSupplier());

      assertThat(COUNTER.get()).isZero();

      // First force
      assertThatLazy(lazy).whenForcedHasValue("SuccessValue");
      assertThat(COUNTER.get()).isEqualTo(1);

      // Second force - should use cached value
      assertThatLazy(lazy).whenForcedHasValue("SuccessValue");
      assertThat(COUNTER.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("force should return cached value for now")
    void forceShouldReturnCachedValueForNow() throws Throwable {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.now("Preset");

      assertThatLazy(lazy).whenForcedHasValue("Preset");
      assertThat(COUNTER.get()).isZero();
    }

    @Test
    @DisplayName("force fails, and caches the failure, when the computation returns null")
    void forceFailsWhenComputationReturnsNull() {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(nullSupplier());

      assertThatNullPointerException()
          .isThrownBy(lazy::force)
          .withMessage("computation must not return null");
      assertThat(COUNTER.get()).isEqualTo(1);

      // Second force - memoised failure
      assertThatNullPointerException().isThrownBy(lazy::force);
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThatLazy(lazy).hasFailed();
    }

    @Test
    @DisplayName("force should cache and rethrow runtime exception")
    void forceShouldCacheAndRethrowRuntimeException() {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(runtimeFailSupplier());

      // First force
      assertThatLazy(lazy).whenForcedThrows(IllegalStateException.class);
      assertThat(COUNTER.get()).isEqualTo(1);

      // Second force - cached exception
      Throwable thrown2 = catchThrowable(lazy::force);
      assertThat(thrown2).isInstanceOf(IllegalStateException.class).hasMessage("Runtime Failure");
      assertThat(COUNTER.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("force should cache and rethrow checked exception")
    void forceShouldCacheAndRethrowCheckedException() {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(checkedFailSupplier());

      // First force
      assertThatLazy(lazy).whenForcedThrows(IOException.class);
      assertThat(COUNTER.get()).isEqualTo(1);

      // Second force - cached exception
      Throwable thrown2 = catchThrowable(lazy::force);
      assertThat(thrown2).isInstanceOf(IOException.class).hasMessage("Checked Failure");
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThatLazy(lazy).hasFailed();
    }

    @Test
    @DisplayName("hasFailed should be false before evaluation")
    void hasFailedShouldBeFalseBeforeEvaluation() {
      Lazy<String> lazy = Lazy.defer(successSupplier());
      assertThat(lazy.hasFailed()).isFalse();
    }

    @Test
    @DisplayName("hasFailed should be false after successful evaluation")
    void hasFailedShouldBeFalseAfterSuccess() throws Throwable {
      Lazy<String> lazy = Lazy.defer(successSupplier());
      lazy.force();
      assertThat(lazy.hasFailed()).isFalse();
    }

    @Test
    @DisplayName("hasFailed should be true after evaluation throws")
    void hasFailedShouldBeTrueAfterFailure() {
      Lazy<String> lazy = Lazy.defer(runtimeFailSupplier());
      assertThatThrownBy(lazy::force).isInstanceOf(IllegalStateException.class);
      assertThat(lazy.hasFailed()).isTrue();
    }
  }

  // ============================================================================
  // Map Operations
  // ============================================================================

  @Nested
  @DisplayName("map() Method")
  class MapTests {

    @Test
    @DisplayName("map should transform value lazily")
    void mapShouldTransformValueLazily() throws Throwable {
      COUNTER.set(0);
      AtomicInteger mapCounter = new AtomicInteger(0);

      Lazy<String> lazy = Lazy.defer(successSupplier());
      Lazy<Integer> mapped =
          lazy.map(
              s -> {
                mapCounter.incrementAndGet();
                return s.length();
              });

      assertThat(COUNTER.get()).isZero();
      assertThat(mapCounter.get()).isZero();

      // Force the mapped lazy
      assertThatLazy(mapped).whenForcedHasValue("SuccessValue".length());
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(mapCounter.get()).isEqualTo(1);

      // Force again - both should be memoised
      assertThatLazy(mapped).whenForcedHasValue("SuccessValue".length());
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(mapCounter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("map should propagate failure from original Lazy")
    void mapShouldPropagateFailureFromOriginalLazy() {
      COUNTER.set(0);
      AtomicInteger mapCounter = new AtomicInteger(0);

      Lazy<String> lazy = Lazy.defer(runtimeFailSupplier());
      Lazy<Integer> mapped =
          lazy.map(
              s -> {
                mapCounter.incrementAndGet();
                return s.length();
              });

      assertThat(COUNTER.get()).isZero();
      assertThat(mapCounter.get()).isZero();

      assertThatLazy(mapped).whenForcedThrows(IllegalStateException.class);

      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(mapCounter.get()).isZero(); // Mapper never ran
    }

    @Test
    @DisplayName("map should fail if mapper throws")
    void mapShouldFailIfMapperThrows() {
      COUNTER.set(0);
      RuntimeException mapperEx = new IllegalArgumentException("Mapper failed");

      Lazy<String> lazy = Lazy.defer(successSupplier());
      Lazy<Integer> mapped =
          lazy.map(
              _ -> {
                throw mapperEx;
              });

      assertThatLazy(mapped).whenForcedThrows(IllegalArgumentException.class);
      assertThat(COUNTER.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("flatMap should throw exception if mapper returns null")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void flatMapShouldThrowExceptionIfMapperReturnsNull() {
      Lazy<String> lazy = Lazy.defer(successSupplier());
      Lazy<Integer> flatMapped = lazy.flatMap(_ -> null);

      assertThatThrownBy(flatMapped::force)
          .isInstanceOf(KindUnwrapException.class)
          .hasMessageContaining("Function f in flatMap returned null, which is not allowed");
    }
  }

  // ============================================================================
  // FlatMap Operations
  // ============================================================================

  @Nested
  @DisplayName("flatMap() Method")
  class FlatMapTests {

    @Test
    @DisplayName("flatMap should sequence lazily")
    void flatMapShouldSequenceLazily() throws Throwable {
      COUNTER.set(0);
      AtomicInteger innerCounter = new AtomicInteger(0);

      Lazy<String> lazyA = Lazy.defer(successSupplier());
      Lazy<Integer> flatMapped =
          lazyA.flatMap(
              s ->
                  Lazy.defer(
                      () -> {
                        innerCounter.incrementAndGet();
                        return s.length();
                      }));

      assertThat(COUNTER.get()).isZero();
      assertThat(innerCounter.get()).isZero();

      assertThatLazy(flatMapped).whenForcedHasValue("SuccessValue".length());
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(innerCounter.get()).isEqualTo(1);

      // Second force - both memoised
      assertThatLazy(flatMapped).whenForcedHasValue("SuccessValue".length());
      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(innerCounter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("flatMap should propagate failure from initial Lazy")
    void flatMapShouldPropagateFailureFromInitialLazy() {
      COUNTER.set(0);
      AtomicInteger innerCounter = new AtomicInteger(0);

      Lazy<String> lazyA = Lazy.defer(runtimeFailSupplier());
      Lazy<Integer> flatMapped =
          lazyA.flatMap(
              s ->
                  Lazy.defer(
                      () -> {
                        innerCounter.incrementAndGet();
                        return s.length();
                      }));

      assertThatLazy(flatMapped).whenForcedThrows(IllegalStateException.class);

      assertThat(COUNTER.get()).isEqualTo(1);
      assertThat(innerCounter.get()).isZero();
    }

    @Test
    @DisplayName("flatMap should propagate failure from mapper function")
    void flatMapShouldPropagateFailureFromMapperFunction() {
      COUNTER.set(0);
      RuntimeException mapperEx = new IllegalArgumentException("Mapper failed");

      Lazy<String> lazyA = Lazy.defer(successSupplier());
      Lazy<Integer> flatMapped =
          lazyA.flatMap(
              _ -> {
                throw mapperEx;
              });

      assertThatLazy(flatMapped).whenForcedThrows(IllegalArgumentException.class);
      assertThat(COUNTER.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("flatMap should propagate failure from resulting Lazy")
    void flatMapShouldPropagateFailureFromResultingLazy() {
      COUNTER.set(0);
      RuntimeException resultEx = new UnsupportedOperationException("Result Lazy failed");

      Lazy<String> lazyA = Lazy.defer(successSupplier());
      Lazy<Integer> flatMapped =
          lazyA.flatMap(
              _ ->
                  Lazy.defer(
                      () -> {
                        throw resultEx;
                      }));

      assertThatLazy(flatMapped).whenForcedThrows(UnsupportedOperationException.class);
      assertThat(COUNTER.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("flatMap should throw NPE for null mapper")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void flatMapShouldThrowNPEForNullMapper() {
      Lazy<String> lazy = Lazy.defer(successSupplier());

      assertThatNullPointerException()
          .isThrownBy(() -> lazy.flatMap(null))
          .withMessageContaining("f for flatMap cannot be null");
    }

    @Test
    @DisplayName("flatMap should throw exception if mapper returns null")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void flatMapShouldThrowExceptionIfMapperReturnsNull() {
      Lazy<String> lazy = Lazy.defer(successSupplier());
      Lazy<Integer> flatMapped = lazy.flatMap(_ -> null);

      assertThatThrownBy(flatMapped::force)
          .isInstanceOf(KindUnwrapException.class)
          .hasMessageContaining("Function f in flatMap returned null, which is not allowed");
    }
  }

  @Nested
  @DisplayName("Memoisation Semantics")
  class MemoizationTests {

    @Test
    @DisplayName("Should memoise successful computation")
    void shouldMemoiseSuccessfulComputation() throws Throwable {
      AtomicInteger counter = new AtomicInteger(0);
      Lazy<String> lazy =
          Lazy.defer(
              () -> {
                counter.incrementAndGet();
                return "value";
              });

      lazy.force();
      lazy.force();
      lazy.force();

      assertThat(counter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Should memoise exception")
    void shouldMemoiseException() {
      AtomicInteger counter = new AtomicInteger(0);
      Lazy<String> lazy =
          Lazy.defer(
              () -> {
                counter.incrementAndGet();
                throw new RuntimeException("Failed");
              });

      assertThatThrownBy(lazy::force).isInstanceOf(RuntimeException.class);
      assertThatThrownBy(lazy::force).isInstanceOf(RuntimeException.class);

      assertThat(counter.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("A flatMap step already forced is not run again by a Lazy built on it")
    void forcedFlatMapStepIsNotRunAgain() throws Throwable {
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step = Lazy.now(1).flatMap(n -> Lazy.now(n + runs.incrementAndGet()));
      Lazy<Integer> next = step.flatMap(n -> Lazy.now(n * 10));

      assertThat(step.force()).isEqualTo(2);
      assertThat(next.force()).isEqualTo(20);
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Forcing a flatMap chain caches the value of each step in it")
    void forcingChainCachesEachStep() throws Throwable {
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step = Lazy.now(1).flatMap(n -> Lazy.now(n + runs.incrementAndGet()));
      Lazy<Integer> next = step.flatMap(n -> Lazy.now(n * 10));

      assertThat(next.force()).isEqualTo(20);
      assertThat(step.isEvaluated()).isTrue();
      assertThat(step.force()).isEqualTo(2);
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Forcing a flatMap chain caches a failure in each step it reaches")
    void forcingChainCachesFailureInEachStep() {
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.now(1)
              .flatMap(
                  n -> {
                    runs.incrementAndGet();
                    throw new IllegalStateException("step failed");
                  });
      Lazy<Integer> middle = step.flatMap(n -> Lazy.now(n + 1));
      Lazy<Integer> next = middle.flatMap(n -> Lazy.now(n * 10));

      assertThatThrownBy(next::force).hasMessage("step failed");
      assertThat(step.hasFailed()).isTrue();
      assertThat(middle.hasFailed()).isTrue();
      assertThatThrownBy(step::force).hasMessage("step failed");
      assertThat(runs.get()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("Edge Cases")
  class EdgeCaseTests {

    @Test
    @DisplayName("toString should not force evaluation")
    void toStringShouldNotForceEvaluation() {
      COUNTER.set(0);
      Lazy<String> lazy = Lazy.defer(successSupplier());

      assertThat(lazy.toString()).isEqualTo("Lazy[unevaluated...]");
      assertThat(COUNTER.get()).isZero();
    }

    @Test
    @DisplayName("toString should show value after force")
    void toStringShouldShowValueAfterForce() throws Throwable {
      Lazy<String> lazy = Lazy.defer(() -> "Ready");
      lazy.force();

      assertThat(lazy.toString()).isEqualTo("Lazy[Ready]");
    }

    @Test
    @DisplayName("toString should show failure state")
    void toStringShouldShowFailureState() {
      Lazy<String> lazy =
          Lazy.defer(
              () -> {
                throw new IllegalStateException("Test");
              });

      assertThatThrownBy(lazy::force).isInstanceOf(IllegalStateException.class);

      assertThat(lazy.toString()).isEqualTo("Lazy[failed: IllegalStateException]");
    }

    @Test
    @DisplayName("A Lazy that needs its own value fails with an IllegalStateException")
    void lazyNeedingItsOwnValueFails() {
      AtomicReference<@Nullable Lazy<Integer>> self = new AtomicReference<>();
      Lazy<Integer> lazy =
          Lazy.now(1)
              .flatMap(n -> Lazy.defer(() -> Objects.requireNonNull(self.get()).force() + n));
      self.set(lazy);

      assertThatThrownBy(lazy::force)
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("A Lazy needs its own value to work it out");
      assertThat(lazy.hasFailed()).isTrue();
    }

    @Test
    @DisplayName(
        "A Lazy keeps no OutOfMemoryError or StackOverflowError, and tries again when forced again")
    void lazyKeepsNoOutOfMemoryOrStack() throws Throwable {
      AtomicInteger computedRuns = new AtomicInteger(0);
      AtomicInteger chainedRuns = new AtomicInteger(0);
      Lazy<Integer> computed =
          Lazy.defer(
              () -> {
                if (computedRuns.incrementAndGet() == 1) {
                  throw new StackOverflowError();
                }
                return 1;
              });
      Lazy<Integer> chained =
          Lazy.now(1)
              .flatMap(
                  n -> {
                    if (chainedRuns.incrementAndGet() == 1) {
                      throw new OutOfMemoryError();
                    }
                    return Lazy.now(n + 1);
                  });

      assertThatThrownBy(computed::force).isInstanceOf(StackOverflowError.class);
      assertThat(computed.isEvaluated()).isFalse();
      assertThat(computed.hasFailed()).isFalse();
      assertThat(computed.force()).isEqualTo(1);
      assertThatThrownBy(chained::force).isInstanceOf(OutOfMemoryError.class);
      assertThat(chained.isEvaluated()).isFalse();
      assertThat(chained.force()).isEqualTo(2);
      assertThat(computedRuns.get()).isEqualTo(2);
      assertThat(chainedRuns.get()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "A Lazy keeps no failure that wraps an interrupt or comes while its thread is interrupted")
    void lazyKeepsNoCancellation() throws Throwable {
      AtomicInteger wrappedRuns = new AtomicInteger(0);
      AtomicInteger flaggedRuns = new AtomicInteger(0);
      Lazy<Integer> wrapped =
          Lazy.defer(
              () -> {
                if (wrappedRuns.incrementAndGet() == 1) {
                  throw new IllegalStateException(new InterruptedException("cancelled"));
                }
                return 1;
              });
      Lazy<Integer> flagged =
          Lazy.now(1)
              .flatMap(
                  n -> {
                    if (flaggedRuns.incrementAndGet() == 1) {
                      Thread.currentThread().interrupt(); // as an interruptible channel leaves it
                      throw new UncheckedIOException(new ClosedByInterruptException());
                    }
                    return Lazy.now(n + 1);
                  });

      assertThatThrownBy(wrapped::force).hasCauseInstanceOf(InterruptedException.class);
      assertThat(wrapped.isEvaluated()).isFalse();
      assertThat(wrapped.force()).isEqualTo(1);
      try {
        assertThatThrownBy(flagged::force).hasCauseInstanceOf(ClosedByInterruptException.class);
      } finally {
        assertThat(Thread.interrupted()).isTrue();
      }
      assertThat(flagged.isEvaluated()).isFalse();
      assertThat(flagged.force()).isEqualTo(2);
      assertThat(wrappedRuns.get()).isEqualTo(2);
      assertThat(flaggedRuns.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("A Lazy keeps any other error, such as an InternalError, and does not run again")
    void lazyKeepsOtherErrors() {
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> lazy =
          Lazy.defer(
              () -> {
                runs.incrementAndGet();
                throw new InternalError("no such method");
              });

      assertThatThrownBy(lazy::force).isInstanceOf(InternalError.class);
      assertThatThrownBy(lazy::force).isInstanceOf(InternalError.class);
      assertThat(lazy.hasFailed()).isTrue();
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Lazy should use reference equality")
    void lazyShouldUseReferenceEquality() {
      Lazy<String> lazy1 = Lazy.defer(() -> "a");
      Lazy<String> lazy2 = Lazy.defer(() -> "a");

      // Distinct instances are never equal, even with identical computations.
      assertThat(lazy1).isNotEqualTo(lazy2).isNotEqualTo(null);
    }

    @Test
    @DisplayName("hashCode should use reference hashCode")
    void hashCodeShouldUseReferenceHashCode() {
      Lazy<String> lazy1 = Lazy.defer(() -> "a");

      assertThat(lazy1.hashCode()).isEqualTo(System.identityHashCode(lazy1));
    }
  }

  @Nested
  @DisplayName("Thread Safety and Concurrent Evaluation")
  @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  class ThreadSafetyTests {

    @Test
    @DisplayName("A step that three threads reach at once runs its function once")
    void stepReachedByThreeThreadsAtOnceRunsOnce() throws Exception {
      int rounds = 200;
      int roundsRunTwice = 0;
      try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
        for (int round = 0; round < rounds; round++) {
          AtomicInteger runs = new AtomicInteger(0);
          Lazy<Integer> step =
              Lazy.defer(() -> 1)
                  .flatMap(
                      n -> {
                        int run = runs.incrementAndGet();
                        LockSupport.parkNanos(100_000); // keeps the step unevaluated a while
                        return Lazy.now(n + run);
                      });
          Lazy<Integer> next = step.flatMap(n -> Lazy.now(n * 10));
          Lazy<Integer> other = step.flatMap(n -> Lazy.now(n * 100));

          List<Integer> values = forceAtOnce(executor, List.of(next, step, other));

          if (runs.get() != 1) {
            roundsRunTwice++;
          }
          assertThat(values.get(0)).isEqualTo(values.get(1) * 10);
          assertThat(values.get(2)).isEqualTo(values.get(1) * 100);
        }
      }

      assertThat(roundsRunTwice).as("rounds in which the step's function ran again").isZero();
    }

    @Test
    @DisplayName("Threads that claim a step at the very same moment run its function once")
    void threadsClaimingStepAtOnceRunItOnce() throws Exception {
      try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
        for (int round = 0; round < 200; round++) {
          AtomicInteger forcedRuns = new AtomicInteger(0);
          AtomicInteger reachedRuns = new AtomicInteger(0);
          Lazy<Integer> forced =
              Lazy.defer(() -> 1).flatMap(n -> Lazy.now(n + forcedRuns.incrementAndGet()));
          Lazy<Integer> reached =
              Lazy.defer(() -> 1).flatMap(n -> Lazy.now(n + reachedRuns.incrementAndGet()));

          // Two threads force one step, and three chains reach the other
          List<Integer> direct = forceAtOnce(executor, List.of(forced, forced));
          List<Integer> chained =
              forceAtOnce(
                  executor,
                  List.of(
                      reached.flatMap(n -> Lazy.now(n * 10)),
                      reached.flatMap(n -> Lazy.now(n * 10)),
                      reached.flatMap(n -> Lazy.now(n * 10))));

          assertThat(direct).containsOnly(2);
          assertThat(chained).containsOnly(20);
          assertThat(forcedRuns.get()).isEqualTo(1);
          assertThat(reachedRuns.get()).isEqualTo(1);
        }
      }
    }

    @Test
    @DisplayName("A thread forcing a step that a chain is working out waits for the chain's value")
    void directForceWaitsForChain() throws Throwable {
      CountDownLatch chainInStep = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.now(0)
              .flatMap(
                  n -> {
                    int run = runs.incrementAndGet();
                    chainInStep.countDown();
                    await(release);
                    return Lazy.now(run);
                  });
      Lazy<Integer> next = step.flatMap(n -> Lazy.now(n * 10));
      CompletableFuture<Integer> chain = forceAsync(next);

      chainInStep.await();
      AtomicReference<@Nullable Integer> direct = new AtomicReference<>();
      Thread forcer = Thread.ofPlatform().start(() -> direct.set(forceUnchecked(step)));
      try {
        awaitWaiting(forcer);
      } finally {
        release.countDown();
      }
      forcer.join();

      assertThat(chain.get()).isEqualTo(10);
      assertThat(direct.get()).isEqualTo(1);
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("A chain that reaches a step another thread is working out waits for its value")
    void chainWaitsForStepWorkedOutElsewhere() throws Throwable {
      CountDownLatch stepRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.now(0)
              .flatMap(
                  n -> {
                    int run = runs.incrementAndGet();
                    stepRunning.countDown();
                    await(release);
                    return Lazy.now(run);
                  });
      Lazy<Integer> next = step.flatMap(n -> Lazy.now(n * 10));
      CompletableFuture<Integer> direct = forceAsync(step);

      stepRunning.await();
      assertThat(step.isEvaluated()).isFalse();
      assertThat(step).hasToString("Lazy[unevaluated...]");
      AtomicReference<@Nullable Integer> chained = new AtomicReference<>();
      Thread chain = Thread.ofPlatform().start(() -> chained.set(forceUnchecked(next)));
      try {
        awaitWaiting(chain);
      } finally {
        release.countDown();
      }
      chain.join();

      assertThat(direct.get()).isEqualTo(1);
      assertThat(chained.get()).isEqualTo(10);
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName(
        "A thread waiting for a step keeps waiting when interrupted, and stays interrupted")
    void interruptedWaiterStillGetsValue() throws Throwable {
      CountDownLatch stepRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      Lazy<Integer> step =
          Lazy.now(1)
              .flatMap(
                  n -> {
                    stepRunning.countDown();
                    await(release);
                    return Lazy.now(n + 1);
                  });
      CompletableFuture<Integer> runner = forceAsync(step);

      stepRunning.await();
      AtomicReference<@Nullable Integer> value = new AtomicReference<>();
      AtomicBoolean interrupted = new AtomicBoolean(false);
      Thread waiter =
          Thread.ofPlatform()
              .start(
                  () -> {
                    value.set(forceUnchecked(step));
                    interrupted.set(Thread.currentThread().isInterrupted());
                  });
      try {
        awaitWaiting(waiter);
        waiter.interrupt();
        spinUntil(() -> !waiter.isInterrupted(), () -> "the wait never took the interrupt");
      } finally {
        release.countDown();
      }
      waiter.join();

      assertThat(runner.get()).isEqualTo(2);
      assertThat(value.get()).isEqualTo(2);
      assertThat(interrupted.get()).isTrue();
    }

    @Test
    @DisplayName("A thread waiting for a step works it out itself when the step is let go")
    void waiterWorksStepOutWhenLetGo() throws Throwable {
      CountDownLatch stepRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.now(0)
              .flatMap(
                  n -> {
                    int run = runs.incrementAndGet();
                    stepRunning.countDown();
                    await(release);
                    if (run == 1) {
                      throw new StackOverflowError();
                    }
                    return Lazy.now(run);
                  });
      CompletableFuture<Integer> first = forceAsync(step);

      stepRunning.await();
      AtomicReference<@Nullable Integer> waited = new AtomicReference<>();
      Thread waiter = Thread.ofPlatform().start(() -> waited.set(forceUnchecked(step)));
      try {
        awaitWaiting(waiter);
      } finally {
        release.countDown();
      }
      waiter.join();

      assertThatThrownBy(first::join).hasCauseInstanceOf(StackOverflowError.class);
      assertThat(waited.get()).isEqualTo(2);
      assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "An interrupted waiter that takes the work over runs it uninterrupted, and stays interrupted")
    void interruptedWaiterTakingWorkOverRunsItUninterrupted() throws Throwable {
      CountDownLatch stepRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.defer(
              () -> {
                if (runs.incrementAndGet() == 1) {
                  stepRunning.countDown();
                  await(release);
                  throw new StackOverflowError();
                }
                Thread.sleep(1); // fails at once if the thread is interrupted
                return 2;
              });
      CompletableFuture<Integer> first = forceAsync(step);

      stepRunning.await();
      AtomicReference<@Nullable Integer> value = new AtomicReference<>();
      AtomicBoolean interrupted = new AtomicBoolean(false);
      Thread waiter =
          Thread.ofPlatform()
              .start(
                  () -> {
                    value.set(forceUnchecked(step));
                    interrupted.set(Thread.currentThread().isInterrupted());
                  });
      try {
        awaitWaiting(waiter);
        waiter.interrupt();
        spinUntil(() -> !waiter.isInterrupted(), () -> "the wait never took the interrupt");
      } finally {
        release.countDown();
      }
      waiter.join();

      assertThatThrownBy(first::join).hasCauseInstanceOf(StackOverflowError.class);
      assertThat(value.get()).isEqualTo(2);
      assertThat(interrupted.get()).isTrue();
      assertThat(step.hasFailed()).isFalse();
    }

    @Test
    @DisplayName("A thread waiting for a run that was cancelled works the Lazy out itself")
    void cancelledRunIsNotKept() throws Throwable {
      CountDownLatch running = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> lazy =
          Lazy.defer(
              () -> {
                if (runs.incrementAndGet() == 1) {
                  running.countDown();
                  Thread.sleep(10_000); // blocking work, cut short by the interrupt
                }
                return 1;
              });
      AtomicReference<@Nullable Throwable> cancelled = new AtomicReference<>();
      Thread first = Thread.ofPlatform().start(() -> cancelled.set(catchThrowable(lazy::force)));
      running.await();
      AtomicReference<@Nullable Integer> waited = new AtomicReference<>();
      Thread waiter = Thread.ofPlatform().start(() -> waited.set(forceUnchecked(lazy)));
      try {
        awaitWaiting(waiter);
      } finally {
        first.interrupt();
      }
      first.join();
      waiter.join();

      assertThat(cancelled.get()).isInstanceOf(InterruptedException.class);
      assertThat(waited.get()).isEqualTo(1);
      assertThat(lazy.force()).isEqualTo(1);
      assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("A thread waiting for a step whose run was cancelled works the step out itself")
    void cancelledStepIsNotKept() throws Throwable {
      CountDownLatch running = new CountDownLatch(1);
      CountDownLatch never = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> step =
          Lazy.now(0)
              .flatMap(
                  n -> {
                    if (runs.incrementAndGet() == 1) {
                      running.countDown();
                      await(never); // blocking work, cut short by the interrupt
                    }
                    return Lazy.now(n + 1);
                  });
      AtomicReference<@Nullable Throwable> cancelled = new AtomicReference<>();
      Thread first = Thread.ofPlatform().start(() -> cancelled.set(catchThrowable(step::force)));
      running.await();
      AtomicReference<@Nullable Integer> waited = new AtomicReference<>();
      Thread waiter = Thread.ofPlatform().start(() -> waited.set(forceUnchecked(step)));
      try {
        awaitWaiting(waiter);
      } finally {
        first.interrupt();
      }
      first.join();
      waiter.join();

      assertThat(cancelled.get()).hasCauseInstanceOf(InterruptedException.class);
      assertThat(waited.get()).isEqualTo(1);
      assertThat(step.force()).isEqualTo(1);
      assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "An interrupt a waiter is given back fails its next step, which a later thread works out")
    void interruptGivenBackIsNotKeptInNextStep() throws Throwable {
      CountDownLatch sourceRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> source =
          Lazy.defer(
              () -> {
                sourceRunning.countDown();
                await(release);
                return 1;
              });
      Lazy<Integer> chain =
          source.flatMap(
              n ->
                  Lazy.defer(
                      () -> {
                        runs.incrementAndGet();
                        Thread.sleep(1); // fails at once if the thread is interrupted
                        return n + 1;
                      }));
      CompletableFuture<Integer> runner = forceAsync(source);

      sourceRunning.await();
      AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
      Thread waiter = Thread.ofPlatform().start(() -> failure.set(catchThrowable(chain::force)));
      try {
        awaitWaiting(waiter);
        waiter.interrupt();
        spinUntil(() -> !waiter.isInterrupted(), () -> "the wait never took the interrupt");
      } finally {
        release.countDown();
      }
      waiter.join();

      assertThat(runner.get()).isEqualTo(1);
      assertThat(failure.get()).isInstanceOf(InterruptedException.class);
      assertThat(chain.force()).isEqualTo(2);
      assertThat(runs.get()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "A pool thread that waits for a Lazy after its pool has stopped still gets its value")
    void poolThreadWaitingAfterPoolStopsGetsValue() throws Throwable {
      CountDownLatch lazyRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicBoolean poolStopped = new AtomicBoolean(false);
      AtomicReference<@Nullable Thread> worker = new AtomicReference<>();
      Lazy<Integer> lazy =
          Lazy.defer(
              () -> {
                lazyRunning.countDown();
                await(release);
                return 42;
              });
      CompletableFuture<Integer> runner = forceAsync(lazy);
      lazyRunning.await();
      CompletableFuture<Integer> waited = new CompletableFuture<>();
      ForkJoinPool pool = new ForkJoinPool(1);
      pool.execute(
          () -> {
            worker.set(Thread.currentThread());
            while (!poolStopped.get()) {
              Thread.onSpinWait();
            }
            try {
              waited.complete(lazy.force());
            } catch (Throwable t) {
              waited.completeExceptionally(t);
            }
          });
      try {
        spinUntil(() -> worker.get() != null, () -> "the pool never ran the task");
        pool.shutdownNow();
        poolStopped.set(true);
        // Parked, where a pool that has stopped could make it spin
        awaitWaiting(Objects.requireNonNull(worker.get()));
      } finally {
        poolStopped.set(true);
        release.countDown();
      }

      assertThat(waited.get()).isEqualTo(42);
      assertThat(runner.get()).isEqualTo(42);
    }

    @Test
    @DisplayName("A pool thread waiting for a Lazy lets its pool run the work the Lazy needs")
    void waitingPoolThreadLetsPoolRunOthers() throws Throwable {
      CountDownLatch lazyRunning = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicReference<@Nullable Thread> worker = new AtomicReference<>();
      try (ForkJoinPool pool = new ForkJoinPool(1)) {
        Lazy<Integer> lazy =
            Lazy.defer(
                () -> {
                  lazyRunning.countDown();
                  await(release);
                  return pool.submit(() -> 42).get();
                });
        CompletableFuture<Integer> runner = forceAsync(lazy);

        lazyRunning.await();
        Future<Integer> waited =
            pool.submit(
                () -> {
                  worker.set(Thread.currentThread());
                  return forceUnchecked(lazy);
                });
        try {
          spinUntil(() -> worker.get() != null, () -> "the pool never ran the task");
          awaitWaiting(Objects.requireNonNull(worker.get()));
        } finally {
          release.countDown();
        }

        assertThat(waited.get()).isEqualTo(42);
        assertThat(runner.get()).isEqualTo(42);
      }
    }

    @Test
    @DisplayName("Concurrent force() calls should evaluate only once")
    @SuppressWarnings({"DataFlowIssue", "ConstantValue"}) // cross-thread arrays defeat dataflow
    void concurrentForceCallsShouldEvaluateOnlyOnce() throws Exception {
      AtomicInteger counter = new AtomicInteger(0);
      Lazy<String> lazy =
          Lazy.defer(
              () -> {
                counter.incrementAndGet();
                Thread.sleep(50); // Delay to increase chance of concurrent access
                return "ConcurrentValue";
              });

      // Create multiple threads that will all try to force the Lazy simultaneously
      int threadCount = 10;
      Thread[] threads = new Thread[threadCount];
      String[] results = new String[threadCount];
      Throwable[] exceptions = new Throwable[threadCount];

      for (int i = 0; i < threadCount; i++) {
        final int index = i;
        threads[i] =
            new Thread(
                () -> {
                  try {
                    results[index] = lazy.force();
                  } catch (Throwable t) {
                    exceptions[index] = t;
                  }
                });
      }

      // Start all threads
      for (Thread thread : threads) {
        thread.start();
      }

      // Wait for all threads to complete
      for (Thread thread : threads) {
        thread.join();
      }

      // Verify that the computation was only executed once
      assertThat(counter.get()).isEqualTo(1);

      // Verify that all threads got the same result
      for (int i = 0; i < threadCount; i++) {
        assertThat(exceptions[i]).isNull();
        assertThat(results[i]).isEqualTo("ConcurrentValue");
      }
    }

    @Test
    @DisplayName("Concurrent force() calls should cache exception")
    void concurrentForceCallsShouldCacheException() throws Exception {
      AtomicInteger counter = new AtomicInteger(0);
      RuntimeException testException = new IllegalStateException("Concurrent Failure");
      Lazy<String> lazy =
          Lazy.defer(
              () -> {
                counter.incrementAndGet();
                Thread.sleep(50); // Delay to increase chance of concurrent access
                throw testException;
              });

      // Create multiple threads
      int threadCount = 10;
      Thread[] threads = new Thread[threadCount];
      Throwable[] exceptions = new Throwable[threadCount];

      for (int i = 0; i < threadCount; i++) {
        final int index = i;
        threads[i] =
            new Thread(
                () -> {
                  try {
                    lazy.force();
                  } catch (Throwable t) {
                    exceptions[index] = t;
                  }
                });
      }

      // Start all threads
      for (Thread thread : threads) {
        thread.start();
      }

      // Wait for all threads to complete
      for (Thread thread : threads) {
        thread.join();
      }

      // Verify that the computation was only executed once
      assertThat(counter.get()).isEqualTo(1);

      // Verify that all threads got the same exception
      for (int i = 0; i < threadCount; i++) {
        assertThat(exceptions[i]).isInstanceOf(IllegalStateException.class).isSameAs(testException);
      }
    }

    @Test
    @DisplayName("ExecutorService concurrent force() calls should evaluate only once")
    @SuppressWarnings("NullableProblems") // Lazy.force() is nullable, so submit() infers nullable
    void executorServiceConcurrentForceCallsShouldEvaluateOnlyOnce() {
      AtomicInteger count = new AtomicInteger(0);
      Lazy<Integer> lazy =
          Lazy.defer(
              () -> {
                Thread.sleep(10); // Small delay to increase contention
                return count.incrementAndGet();
              });

      // 10 threads all force() simultaneously
      try (ExecutorService executor = Executors.newFixedThreadPool(10)) {
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
          futures.add(
              executor.submit(
                  () -> {
                    try {
                      return lazy.force();
                    } catch (Throwable t) {
                      throw new RuntimeException(t);
                    }
                  }));
        }

        // All threads should get the same value
        Set<Integer> results =
            futures.stream()
                .map(
                    f -> {
                      try {
                        return f.get();
                      } catch (Exception e) {
                        throw new RuntimeException(e);
                      }
                    })
                .collect(Collectors.toSet());

        assertThat(results).hasSize(1); // All got same value
        assertThat(count.get()).isEqualTo(1); // Supplier called once!
      }
    }

    private static <T> T forceUnchecked(Lazy<T> lazy) {
      try {
        return lazy.force();
      } catch (Throwable t) {
        throw new CompletionException(t);
      }
    }

    private static <T> CompletableFuture<T> forceAsync(Lazy<T> lazy) {
      return CompletableFuture.supplyAsync(() -> forceUnchecked(lazy));
    }

    /** Forces each Lazy on its own thread, the threads letting themselves go once all are ready. */
    private static <T> List<T> forceAtOnce(ExecutorService executor, List<Lazy<T>> lazies)
        throws Exception {
      AtomicInteger ready = new AtomicInteger(0);
      List<Future<T>> futures = new ArrayList<>();
      for (Lazy<T> lazy : lazies) {
        futures.add(
            executor.submit(
                () -> {
                  ready.incrementAndGet();
                  while (ready.get() < lazies.size()) {
                    Thread.onSpinWait();
                  }
                  return forceUnchecked(lazy);
                }));
      }
      List<T> values = new ArrayList<>();
      for (Future<T> future : futures) {
        values.add(future.get());
      }
      return values;
    }

    private static void await(CountDownLatch latch) {
      try {
        latch.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }

    /** Waits until {@code thread} is waiting for another thread's value. */
    private static void awaitWaiting(Thread thread) {
      spinUntil(
          () -> thread.getState() == Thread.State.TIMED_WAITING,
          () -> thread.getName() + " never waited: it is " + thread.getState());
    }

    /** Spins until {@code condition} holds, failing with {@code failure} after five seconds. */
    private static void spinUntil(BooleanSupplier condition, Supplier<String> failure) {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (!condition.getAsBoolean()) {
        if (System.nanoTime() - deadline > 0) {
          throw new AssertionError(failure.get());
        }
        Thread.onSpinWait();
      }
    }
  }

  // ==========================================================================
  // Internal computation coverage: now() supplier and the get() of each chain computation
  // ==========================================================================

  @Nested
  @DisplayName("Internal Computation Coverage")
  class InternalComputationTests {

    private ThrowableSupplier<?> getComputation(Lazy<?> lazy) throws Exception {
      Field field = Lazy.class.getDeclaredField("computation");
      field.setAccessible(true);
      return (ThrowableSupplier<?>) field.get(lazy);
    }

    @Test
    @DisplayName("now() supplier returns the pre-computed value when called directly")
    void nowSupplierReturnsValue() throws Throwable {
      Lazy<String> lazy = Lazy.now("hello");
      ThrowableSupplier<?> computation = getComputation(lazy);
      assertThat(computation.get()).isEqualTo("hello");
    }

    @Test
    @DisplayName("FlatMapComputation.get() evaluates correctly when called directly")
    void flatMapComputationGetEvaluates() throws Throwable {
      Lazy<Integer> base = Lazy.now(5);
      Lazy<String> mapped = base.flatMap(n -> Lazy.now(n + "!"));
      ThrowableSupplier<?> computation = getComputation(mapped);
      assertThat(computation.get()).isEqualTo("5!");
    }

    @Test
    @DisplayName("MapComputation.get() evaluates correctly when called directly")
    void mapComputationGetEvaluates() throws Throwable {
      Lazy<Integer> base = Lazy.now(5);
      Lazy<String> mapped = base.map(n -> n + "!");
      ThrowableSupplier<?> computation = getComputation(mapped);
      assertThat(computation.get()).isEqualTo("5!");
    }

    @Test
    @DisplayName("An error in the chain's own work lets go of every step the chain claimed")
    void chainErrorLetsGoOfEveryClaimedStep() throws Throwable {
      // One of these is the source of a chain, the other is reached through a function
      Lazy<Integer> source = Lazy.defer(() -> 1);
      Lazy<Integer> reached = Lazy.defer(() -> 2);
      Lazy<Integer> top = source.flatMap(n -> Lazy.now(n + 1));
      Lazy<Integer> step = Lazy.now(0).flatMap(n -> reached);
      Lazy<Integer> middle = step.flatMap(n -> Lazy.now(n + 1));
      Lazy<Integer> next = middle.flatMap(n -> Lazy.now(n * 10));
      List<Lazy<Integer>> claimed = List.of(top, step, middle, next);

      // With no state, the chain's own work throws when it reaches either
      @Nullable Object sourceState = state(source).getAndSet(null);
      @Nullable Object reachedState = state(reached).getAndSet(null);
      assertThatThrownBy(top::force).isInstanceOf(NullPointerException.class);
      assertThatThrownBy(next::force).isInstanceOf(NullPointerException.class);
      assertThat(claimed).noneMatch(Lazy::isEvaluated);
      state(source).set(sourceState);
      state(reached).set(reachedState);

      // Let go, each is worked out again, where one still claimed would need its own value
      assertThat(top.force()).isEqualTo(2);
      assertThat(step.force()).isEqualTo(2);
      assertThat(middle.force()).isEqualTo(3);
      assertThat(next.force()).isEqualTo(30);
    }

    @SuppressWarnings("unchecked") // written back only with null or the state read from it
    private static AtomicReference<@Nullable Object> state(Lazy<?> lazy) throws Exception {
      Field field = Lazy.class.getDeclaredField("state");
      field.setAccessible(true);
      return (AtomicReference<@Nullable Object>) field.get(lazy);
    }
  }

  @Nested
  @DisplayName("Stack Safety")
  class StackSafetyTests {

    // Far deeper than the default thread stack holds when each step nests the previous run
    private static final int DEPTH = 100_000;

    @Test
    @DisplayName("deeply chained flatMap should not StackOverflow")
    void deepFlatMapChainShouldNotOverflow() throws Throwable {
      Lazy<Integer> lazy = Lazy.defer(() -> 0);
      for (int i = 0; i < 20_000; i++) {
        lazy = lazy.flatMap(n -> Lazy.defer(() -> n + 1));
      }
      final Lazy<Integer> finalLazy = lazy;
      assertThat(finalLazy.force()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("a long chain of map calls runs without overflowing the stack")
    void deepMapChainShouldNotOverflow() throws Throwable {
      Lazy<Integer> lazy = Lazy.defer(() -> 0);
      for (int i = 0; i < DEPTH; i++) {
        lazy = lazy.map(n -> n + 1);
      }

      assertThatLazy(lazy).whenForcedHasValue(DEPTH);
    }

    @Test
    @DisplayName("map and flatMap calls interleaved run without overflowing the stack")
    void interleavedMapAndFlatMapShouldNotOverflow() throws Throwable {
      Lazy<Integer> lazy = Lazy.defer(() -> 0);
      for (int i = 0; i < DEPTH; i++) {
        lazy = i % 2 == 0 ? lazy.map(n -> n + 1) : lazy.flatMap(n -> Lazy.defer(() -> n + 1));
      }

      assertThatLazy(lazy).whenForcedHasValue(DEPTH);
    }

    @Test
    @DisplayName("a map step in a long chain runs its function once, however often it is forced")
    void mapStepInLongChainRunsOnce() throws Throwable {
      AtomicInteger runs = new AtomicInteger(0);
      Lazy<Integer> lazy = Lazy.defer(() -> 0);
      for (int i = 0; i < DEPTH / 2; i++) {
        lazy = lazy.map(n -> n + 1);
      }
      Lazy<Integer> middle =
          lazy.map(
              n -> {
                runs.incrementAndGet();
                return n + 1;
              });
      lazy = middle;
      for (int i = 0; i < DEPTH / 2; i++) {
        lazy = lazy.map(n -> n + 1);
      }

      assertThatLazy(lazy).whenForcedHasValue(DEPTH + 1);
      assertThat(middle.isEvaluated()).isTrue();
      assertThatLazy(middle).whenForcedHasValue(DEPTH / 2 + 1);
      assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("a failure partway through a long map chain fails the end with that exception")
    void failureInLongMapChainFailsTheEnd() {
      IllegalStateException failure = new IllegalStateException("step failed");
      AtomicInteger later = new AtomicInteger(0);
      Lazy<Integer> lazy = Lazy.defer(() -> 0);
      for (int i = 0; i < DEPTH / 2; i++) {
        lazy = lazy.map(n -> n + 1);
      }
      Lazy<Integer> failing =
          lazy.map(
              _ -> {
                throw failure;
              });
      lazy = failing;
      for (int i = 0; i < DEPTH / 2; i++) {
        lazy = lazy.map(n -> n + later.incrementAndGet());
      }

      assertThatThrownBy(lazy::force).isSameAs(failure);
      assertThat(failing.hasFailed()).isTrue();
      assertThat(lazy.hasFailed()).isTrue();
      assertThat(later.get()).isZero();
    }

    @Test
    @DisplayName("Running out of stack leaves no Lazy claimed, however little stack was left")
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void stackOverflowLeavesNoLazyClaimed() throws Throwable {
      for (int i = 0; i < 20_000; i++) {
        nestedChain(3).getLast().force(); // so the overflow strikes compiled frames too
      }
      int overflows = 0;
      for (int i = 0; i < 50; i++) {
        List<Lazy<Integer>> chain = nestedChain(20_000);
        AtomicReference<@Nullable Throwable> thrown = new AtomicReference<>();
        Thread overflowing =
            Thread.ofPlatform()
                .name("overflowing")
                .stackSize(200_000 + i * 4_096L) // a different size each time ends elsewhere
                .start(() -> thrown.set(catchThrowable(chain.getLast()::force)));
        overflowing.join();

        // A JVM may give the thread more stack than it asked for, and then nothing overflows
        if (thrown.get() != null) {
          assertThat(thrown.get()).isInstanceOf(StackOverflowError.class);
          overflows++;
        }
        // From the bottom up, so that forcing each takes one step
        for (int value = 0; value < chain.size(); value++) {
          assertThat(chain.get(value).force()).isEqualTo(value);
        }
      }
      assumeTrue(overflows > 0, "no stack was small enough to overflow");
    }

    /**
     * A Lazy holding 0, and {@code length} more, each adding 1 to the one before it, which it
     * forces in its own computation, so that forcing the last nests them all.
     */
    private static List<Lazy<Integer>> nestedChain(int length) {
      List<Lazy<Integer>> chain = new ArrayList<>();
      chain.add(Lazy.defer(() -> 0));
      for (int i = 0; i < length; i++) {
        Lazy<Integer> previous = chain.getLast();
        chain.add(Lazy.defer(() -> previous.force() + 1));
      }
      return chain;
    }
  }
}
