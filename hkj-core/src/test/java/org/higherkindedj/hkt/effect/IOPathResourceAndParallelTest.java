// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test suite for IOPath resource management and parallel execution features.
 *
 * <p>Tests cover:
 *
 * <ul>
 *   <li>Resource management: bracket, withResource, guarantee
 *   <li>Parallel execution: parZipWith, race
 *   <li>PathOps parallel utilities: parSequenceIO, parZip3, parZip4, raceIO
 * </ul>
 */
@DisplayName("IOPath Resource Management and Parallel Execution Tests")
class IOPathResourceAndParallelTest {

  /** One of the four methods that run a cleanup after a use, building a path from the two. */
  record CleanedUse(String name, BiFunction<Supplier<String>, Runnable, IOPath<String>> build) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<CleanedUse> cleanedUses() {
    return Stream.of(
        new CleanedUse(
            "bracket",
            (use, cleanup) -> IOPath.bracket(() -> "r", _ -> use.get(), _ -> cleanup.run())),
        new CleanedUse(
            "bracketIO",
            (use, cleanup) -> IOPath.bracketIO(() -> "r", _ -> Path.io(use), _ -> cleanup.run())),
        new CleanedUse("guarantee", (use, cleanup) -> Path.io(use).guarantee(cleanup)),
        new CleanedUse(
            "guaranteeIO", (use, cleanup) -> Path.io(use).guaranteeIO(Path.ioRunnable(cleanup))));
  }

  /** One of the two methods that close an AutoCloseable after a use. */
  record ClosingUse(
      String name, BiFunction<AutoCloseable, Supplier<String>, IOPath<String>> build) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<ClosingUse> closingUses() {
    return Stream.of(
        new ClosingUse(
            "withResource", (resource, use) -> IOPath.withResource(() -> resource, _ -> use.get())),
        new ClosingUse(
            "withResourceIO",
            (resource, use) -> IOPath.withResourceIO(() -> resource, _ -> Path.io(use))));
  }

  /** One of the four methods that open a resource before use. */
  record AcquiringUse(String name, Function<Callable<AutoCloseable>, IOPath<String>> build) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<AcquiringUse> acquiringUses() {
    Function<AutoCloseable, String> use = _ -> fail("use ran after acquire failed");
    Function<AutoCloseable, IOPath<String>> useIO = _ -> fail("use ran after acquire failed");
    Consumer<AutoCloseable> release = _ -> fail("release ran after acquire failed");
    return Stream.of(
        new AcquiringUse("bracket", acquire -> IOPath.bracket(acquire, use, release)),
        new AcquiringUse("bracketIO", acquire -> IOPath.bracketIO(acquire, useIO, release)),
        new AcquiringUse("withResource", acquire -> IOPath.withResource(acquire, use)),
        new AcquiringUse("withResourceIO", acquire -> IOPath.withResourceIO(acquire, useIO)));
  }

  // ===== Resource Management Tests =====

  @Nested
  @DisplayName("An acquire that throws")
  class AcquireFailureTests {

    private static final String ACQUIRING_USES =
        "org.higherkindedj.hkt.effect.IOPathResourceAndParallelTest#acquiringUses";

    @ParameterizedTest(name = "{0}")
    @MethodSource(ACQUIRING_USES)
    @DisplayName("a checked acquire failure reaches the path unchanged")
    void checkedAcquireFailureIsPreserved(AcquiringUse method) {
      IOException failure = new IOException("open failed");
      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw failure;
                  });

      assertThatThrownBy(path::unsafeRun).isSameAs(failure);
      Throwable captured = path.runSafe().fold(error -> error, _ -> fail("acquire succeeded"));
      assertThat(captured).isSameAs(failure);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(ACQUIRING_USES)
    @DisplayName("an interrupted acquire rethrows the interrupt and sets the interrupt status")
    void interruptedAcquireSetsInterruptStatus(AcquiringUse method) {
      InterruptedException interrupt = new InterruptedException("open interrupted");
      IOPath<String> path =
          method
              .build()
              .apply(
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
  }

  @Nested
  @DisplayName("bracket() Pattern")
  class BracketTests {

    @Test
    @DisplayName("bracket() acquires, uses, and releases resource")
    void bracketAcquiresUsesAndReleasesResource() {
      AtomicBoolean acquired = new AtomicBoolean(false);
      AtomicBoolean used = new AtomicBoolean(false);
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracket(
              () -> {
                acquired.set(true);
                return "resource";
              },
              resource -> {
                used.set(true);
                return "used: " + resource;
              },
              _ -> released.set(true));

      // Nothing executed yet
      assertThat(acquired).isFalse();

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("used: resource");
      assertThat(acquired).isTrue();
      assertThat(used).isTrue();
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracket() releases resource even when use throws")
    void bracketReleasesResourceEvenWhenUseThrows() {
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracket(
              () -> "resource",
              _ -> {
                throw new RuntimeException("Use failed");
              },
              _ -> released.set(true));

      assertThatThrownBy(path::unsafeRun)
          .isInstanceOf(RuntimeException.class)
          .hasMessage("Use failed");

      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracket() validates null arguments")
    void bracketValidatesNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(null, r -> r, _ -> {}))
          .withMessageContaining("acquire must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(() -> "r", null, _ -> {}))
          .withMessageContaining("use must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> IOPath.bracket(() -> "r", r -> r, null))
          .withMessageContaining("release must not be null");
    }

    @ParameterizedTest(name = "effectful use = {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("bracket passes a null resource to use and release")
    void bracketPassesNullResourceToCallbacks(boolean effectfulUse) {
      AtomicBoolean released = new AtomicBoolean(false);
      Function<Object, String> use =
          resource -> {
            assertThat(resource).isNull();
            return "used";
          };
      Consumer<Object> release =
          resource -> {
            assertThat(resource).isNull();
            released.set(true);
          };
      IOPath<String> path =
          effectfulUse
              ? IOPath.bracketIO(
                  () -> null, resource -> Path.io(() -> use.apply(resource)), release)
              : IOPath.bracket(() -> null, use, release);

      assertThat(path.unsafeRun()).isEqualTo("used");
      assertThat(released).isTrue();
    }
  }

  @Nested
  @DisplayName("bracketIO() Pattern")
  class BracketIOTests {

    @Test
    @DisplayName("bracketIO() works when use returns IOPath")
    void bracketIOWorksWhenUseReturnsIOPath() {
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracketIO(
              () -> "resource",
              resource -> Path.ioPure("used: " + resource),
              _ -> released.set(true));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("used: resource");
      assertThat(released).isTrue();
    }

    @Test
    @DisplayName("bracketIO() releases resource when inner IOPath fails")
    void bracketIOReleasesResourceWhenInnerIOPathFails() {
      AtomicBoolean released = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.bracketIO(
              () -> "resource",
              _ ->
                  Path.io(
                      () -> {
                        throw new RuntimeException("Inner failed");
                      }),
              _ -> released.set(true));

      assertThatThrownBy(path::unsafeRun)
          .isInstanceOf(RuntimeException.class)
          .hasMessage("Inner failed");

      assertThat(released).isTrue();
    }
  }

  @Nested
  @DisplayName("withResource() for AutoCloseable")
  class WithResourceTests {

    @Test
    @DisplayName("withResource() closes AutoCloseable resource")
    void withResourceClosesAutoCloseableResource() {
      AtomicBoolean closed = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.withResource(
              () ->
                  new AutoCloseable() {
                    @Override
                    public void close() {
                      closed.set(true);
                    }

                    @Override
                    public String toString() {
                      return "TestResource";
                    }
                  },
              resource -> "used: " + resource);

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("used: TestResource");
      assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("withResource() works with real AutoCloseable")
    void withResourceWorksWithRealAutoCloseable() {
      byte[] data = "Hello, World!".getBytes();

      IOPath<String> path =
          IOPath.withResource(
              () -> new ByteArrayInputStream(data), in -> new String(in.readAllBytes()));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("Hello, World!");
    }

    @Test
    @DisplayName("withResource() closes resource even when use throws")
    void withResourceClosesResourceEvenWhenUseThrows() {
      AtomicBoolean closed = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.withResource(
              () -> (AutoCloseable) () -> closed.set(true),
              _ -> {
                throw new RuntimeException("Use failed");
              });

      assertThatThrownBy(path::unsafeRun).isInstanceOf(RuntimeException.class);

      assertThat(closed).isTrue();
    }
  }

  @Nested
  @DisplayName("withResourceIO() for AutoCloseable")
  class WithResourceIOTests {

    @Test
    @DisplayName("withResourceIO() works when use returns IOPath")
    void withResourceIOWorksWhenUseReturnsIOPath() {
      AtomicBoolean closed = new AtomicBoolean(false);

      IOPath<String> path =
          IOPath.withResourceIO(
              () -> (AutoCloseable) () -> closed.set(true), _ -> Path.ioPure("result from IO"));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("result from IO");
      assertThat(closed).isTrue();
    }
  }

  @Nested
  @DisplayName("guarantee() Method")
  class GuaranteeTests {

    @Test
    @DisplayName("guarantee() runs finaliser after successful computation")
    void guaranteeRunsFinalizerAfterSuccess() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path = Path.ioPure("result").guarantee(() -> finalized.set(true));

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("result");
      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guarantee() runs finaliser after failure")
    void guaranteeRunsFinalizerAfterFailure() {
      AtomicBoolean finalized = new AtomicBoolean(false);

      IOPath<String> path =
          Path.<String>io(
                  () -> {
                    throw new RuntimeException("Failed");
                  })
              .guarantee(() -> finalized.set(true));

      assertThatThrownBy(path::unsafeRun).isInstanceOf(RuntimeException.class);

      assertThat(finalized).isTrue();
    }

    @Test
    @DisplayName("guarantee() validates null finaliser")
    void guaranteeValidatesNullFinalizer() {
      IOPath<String> path = Path.ioPure("value");

      assertThatNullPointerException()
          .isThrownBy(() -> path.guarantee(null))
          .withMessageContaining("finalizer must not be null");
    }
  }

  @Nested
  @DisplayName("guaranteeIO() Method")
  class GuaranteeIOTests {

    @Test
    @DisplayName("guaranteeIO() runs IOPath finaliser")
    void guaranteeIORunsIOPathFinalizer() {
      AtomicBoolean finalized = new AtomicBoolean(false);
      IOPath<?> finalizer = Path.ioRunnable(() -> finalized.set(true));

      IOPath<String> path = Path.ioPure("result").guaranteeIO(finalizer);

      String result = path.unsafeRun();

      assertThat(result).isEqualTo("result");
      assertThat(finalized).isTrue();
    }
  }

  @Nested
  @DisplayName("A cleanup that throws")
  class CleanupFailureTests {

    private static final String CLEANED_USES =
        "org.higherkindedj.hkt.effect.IOPathResourceAndParallelTest#cleanedUses";

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLEANED_USES)
    @DisplayName("a failing use is reported, with the cleanup's exception suppressed onto it")
    void failingUseKeepsItsException(CleanedUse method) {
      IllegalStateException useFailure = new IllegalStateException("use failed");
      IllegalArgumentException cleanupFailure = new IllegalArgumentException("cleanup failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw useFailure;
                  },
                  () -> {
                    throw cleanupFailure;
                  });

      assertThatThrownBy(path::unsafeRun)
          .isSameAs(useFailure)
          .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(cleanupFailure));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLEANED_USES)
    @DisplayName("a successful use fails with the cleanup's exception")
    void successfulUseFailsWithCleanupException(CleanedUse method) {
      IllegalArgumentException cleanupFailure = new IllegalArgumentException("cleanup failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> "used",
                  () -> {
                    throw cleanupFailure;
                  });

      assertThatThrownBy(path::unsafeRun)
          .isSameAs(cleanupFailure)
          .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLEANED_USES)
    @DisplayName(
        "one exception thrown by both the use and the cleanup is not suppressed onto itself")
    void sharedExceptionIsNotSuppressedOntoItself(CleanedUse method) {
      IllegalStateException shared = new IllegalStateException("shared");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw shared;
                  },
                  () -> {
                    throw shared;
                  });

      assertThatThrownBy(path::unsafeRun)
          .isSameAs(shared)
          .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLEANED_USES)
    @DisplayName(
        "the cleanup after an interrupted use runs with the interrupt status cleared, then restores"
            + " it")
    void cleanupAfterInterruptedUseRunsUninterrupted(CleanedUse method) {
      AtomicBoolean interruptedDuringCleanup = new AtomicBoolean(true);

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                  },
                  () -> interruptedDuringCleanup.set(Thread.currentThread().isInterrupted()));

      try {
        assertThatThrownBy(path::unsafeRun).hasMessage("interrupted");
        assertThat(interruptedDuringCleanup).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLEANED_USES)
    @DisplayName(
        "the cleanup after a use that returns with the interrupt status set runs with it cleared,"
            + " then restores it")
    void cleanupAfterUseThatKeptTheInterruptRunsUninterrupted(CleanedUse method) {
      AtomicBoolean interruptedDuringCleanup = new AtomicBoolean(true);

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    Thread.currentThread().interrupt();
                    return "fallback";
                  },
                  () -> interruptedDuringCleanup.set(Thread.currentThread().isInterrupted()));

      try {
        assertThat(path.unsafeRun()).isEqualTo("fallback");
        assertThat(interruptedDuringCleanup).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }
  }

  @Nested
  @DisplayName("A close() that throws")
  class CloseFailureTests {

    private static final String CLOSING_USES =
        "org.higherkindedj.hkt.effect.IOPathResourceAndParallelTest#closingUses";

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("an unchecked exception from close() fails a successful use")
    void uncheckedCloseFailureFailsSuccessfulUse(ClosingUse method) {
      IllegalStateException closeFailure = new IllegalStateException("close failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> "used");

      assertThatThrownBy(path::unsafeRun).isSameAs(closeFailure);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("an IOException from close() fails a successful use as an UncheckedIOException")
    void ioExceptionFromCloseFailsAsUnchecked(ClosingUse method) {
      IOException closeFailure = new IOException("close failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> "used");

      assertThatThrownBy(path::unsafeRun)
          .isExactlyInstanceOf(UncheckedIOException.class)
          .cause()
          .isSameAs(closeFailure);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("another checked exception from close() fails a successful use as its cause")
    void checkedExceptionFromCloseFailsAsCause(ClosingUse method) {
      Exception closeFailure = new Exception("close failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> "used");

      assertThatThrownBy(path::unsafeRun)
          .isExactlyInstanceOf(RuntimeException.class)
          .cause()
          .isSameAs(closeFailure);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName(
        "an InterruptedException from close() fails the use as VTask.run() reports it, setting the"
            + " interrupt status")
    void interruptedCloseRestoresInterruptStatus(ClosingUse method) {
      InterruptedException closeFailure = new InterruptedException("close interrupted");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> "used");

      try {
        assertThatThrownBy(path::unsafeRun)
            .isExactlyInstanceOf(VTaskExecutionException.class)
            .cause()
            .isSameAs(closeFailure);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName(
        "an InterruptedException from close() after a failing use is suppressed, and sets the"
            + " interrupt status")
    void interruptedCloseAfterFailingUseSetsInterruptStatus(ClosingUse method) {
      IllegalStateException useFailure = new IllegalStateException("use failed");
      InterruptedException closeFailure = new InterruptedException("close interrupted");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> {
                    throw useFailure;
                  });

      try {
        assertThatThrownBy(path::unsafeRun)
            .isSameAs(useFailure)
            .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(closeFailure));
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName(
        "close() after a use that returns with the interrupt status set runs with it cleared, then"
            + " restores it")
    void closeAfterUseThatKeptTheInterruptRunsUninterrupted(ClosingUse method) {
      AtomicBoolean interruptedDuringClose = new AtomicBoolean(true);

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> interruptedDuringClose.set(Thread.currentThread().isInterrupted()),
                  () -> {
                    Thread.currentThread().interrupt();
                    return "fallback";
                  });

      try {
        assertThat(path.unsafeRun()).isEqualTo("fallback");
        assertThat(interruptedDuringClose).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("a resource supplier that returns null fails before the use runs")
    void nullResourceFailsBeforeTheUse(ClosingUse method) {
      AtomicBoolean used = new AtomicBoolean(false);

      IOPath<String> path =
          method
              .build()
              .apply(
                  null,
                  () -> {
                    used.set(true);
                    return "used";
                  });

      assertThatNullPointerException()
          .isThrownBy(path::unsafeRun)
          .withMessage("resourceSupplier must not return null");
      assertThat(used).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("close()'s exception, as thrown, is suppressed onto a failing use's")
    void closeFailureIsSuppressedOntoFailingUse(ClosingUse method) {
      IllegalStateException useFailure = new IllegalStateException("use failed");
      IOException closeFailure = new IOException("close failed");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw closeFailure;
                  },
                  () -> {
                    throw useFailure;
                  });

      assertThatThrownBy(path::unsafeRun)
          .isSameAs(useFailure)
          .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(closeFailure));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource(CLOSING_USES)
    @DisplayName("one exception thrown by both the use and close() is not suppressed onto itself")
    void sharedExceptionIsNotSuppressedOntoItself(ClosingUse method) {
      IllegalStateException shared = new IllegalStateException("shared");

      IOPath<String> path =
          method
              .build()
              .apply(
                  () -> {
                    throw shared;
                  },
                  () -> {
                    throw shared;
                  });

      assertThatThrownBy(path::unsafeRun)
          .isSameAs(shared)
          .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
    }
  }

  // ===== Parallel Execution Tests =====

  @Nested
  @DisplayName("parZipWith() Method")
  class ParZipWithTests {

    @Test
    @DisplayName("parZipWith() combines two IOPaths")
    void parZipWithCombinesTwoIOPaths() {
      IOPath<Integer> first = Path.ioPure(10);
      IOPath<Integer> second = Path.ioPure(20);

      IOPath<Integer> result = first.parZipWith(second, Integer::sum);

      assertThat(result.unsafeRun()).isEqualTo(30);
    }

    @Test
    @DisplayName("parZipWith() executes concurrently")
    void parZipWithExecutesConcurrently() {
      CountDownLatch firstStarted = new CountDownLatch(1);
      CountDownLatch secondStarted = new CountDownLatch(1);
      AtomicBoolean bothStartedBeforeEitherFinished = new AtomicBoolean(false);

      IOPath<String> first =
          Path.io(
              () -> {
                firstStarted.countDown();
                // Wait for second to start
                try {
                  if (secondStarted.await(1, TimeUnit.SECONDS)) {
                    bothStartedBeforeEitherFinished.set(true);
                  }
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "first";
              });

      IOPath<String> second =
          Path.io(
              () -> {
                secondStarted.countDown();
                // Wait for first to start
                try {
                  if (firstStarted.await(1, TimeUnit.SECONDS)) {
                    bothStartedBeforeEitherFinished.set(true);
                  }
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "second";
              });

      String result = first.parZipWith(second, (a, b) -> a + "+" + b).unsafeRun();

      assertThat(result).isEqualTo("first+second");
      assertThat(bothStartedBeforeEitherFinished).isTrue();
    }

    @Test
    @DisplayName("parZipWith() validates null arguments")
    void parZipWithValidatesNullArguments() {
      IOPath<Integer> path = Path.ioPure(10);

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(null, Integer::sum))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.parZipWith(Path.ioPure(20), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("parZipWith() propagates exception from first IOPath")
    void parZipWithPropagatesExceptionFromFirst() {
      IOPath<Integer> first =
          Path.io(
              () -> {
                throw new RuntimeException("First failed");
              });
      IOPath<Integer> second = Path.ioPure(20);

      IOPath<Integer> result = first.parZipWith(second, Integer::sum);

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("First failed");
    }
  }

  @Nested
  @DisplayName("race() Method")
  class RaceTests {

    @Test
    @DisplayName("race() returns the first result to succeed")
    void raceReturnsTheFirstResultToSucceed() {
      IOPath<String> fast = Path.ioPure("fast");
      IOPath<String> slow =
          Path.io(
              () -> {
                try {
                  Thread.sleep(500);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "slow";
              });

      String result = fast.race(slow).unsafeRun();

      assertThat(result).isEqualTo("fast");
    }

    @Test
    @DisplayName("race() validates null argument")
    void raceValidatesNullArgument() {
      IOPath<String> path = Path.ioPure("value");

      assertThatNullPointerException()
          .isThrownBy(() -> path.race(null))
          .withMessageContaining("other must not be null");
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("race() handles thread interruption, cancelling its paths")
    void raceHandlesThreadInterruption() throws InterruptedException {
      CountDownLatch operationStarted = new CountDownLatch(1);
      CountDownLatch canComplete = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      // Both operations wait indefinitely until canComplete is triggered
      IOPath<String> first =
          Path.io(
              () -> {
                operationStarted.countDown();
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  cancelled.countDown();
                  Thread.currentThread().interrupt();
                }
                return "first";
              });

      IOPath<String> second =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "second";
              });

      IOPath<String> raceResult = first.race(second);

      Thread testThread = Thread.currentThread();

      // Schedule an interrupt after the operation starts
      Thread interrupter =
          new Thread(
              () -> {
                try {
                  operationStarted.await();
                  testThread.interrupt();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              });
      interrupter.start();

      assertThatThrownBy(raceResult::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      // race() restores the interrupt status: clear it, or interrupter.join can throw
      assertThat(Thread.interrupted()).isTrue();
      assertThat(cancelled.getCount()).as("the running path was cancelled").isZero();

      // Clean up
      canComplete.countDown();
      interrupter.join(1000);
    }
  }

  // ===== PathOps Parallel Tests =====

  @Nested
  @DisplayName("PathOps.parSequenceIO()")
  class ParSequenceIOTests {

    @Test
    @DisplayName("parSequenceIO() executes all IOPaths and collects results")
    void parSequenceIOExecutesAllAndCollectsResults() {
      List<IOPath<Integer>> paths = List.of(Path.ioPure(1), Path.ioPure(2), Path.ioPure(3));

      IOPath<List<Integer>> result = PathOps.parSequenceIO(paths);

      assertThat(result.unsafeRun()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("parSequenceIO() returns empty list for empty input")
    void parSequenceIOReturnsEmptyListForEmptyInput() {
      List<IOPath<Integer>> paths = List.of();

      IOPath<List<Integer>> result = PathOps.parSequenceIO(paths);

      assertThat(result.unsafeRun()).isEmpty();
    }

    @Test
    @DisplayName("parSequenceIO() executes concurrently")
    void parSequenceIOExecutesConcurrently() {
      AtomicInteger concurrentCount = new AtomicInteger(0);
      AtomicInteger maxConcurrent = new AtomicInteger(0);

      List<IOPath<Integer>> paths =
          List.of(
              createConcurrencyTrackingPath(1, concurrentCount, maxConcurrent),
              createConcurrencyTrackingPath(2, concurrentCount, maxConcurrent),
              createConcurrencyTrackingPath(3, concurrentCount, maxConcurrent));

      List<Integer> result = PathOps.parSequenceIO(paths).unsafeRun();

      assertThat(result).containsExactly(1, 2, 3);
      assertThat(maxConcurrent.get()).isGreaterThan(1);
    }

    private IOPath<Integer> createConcurrencyTrackingPath(
        int value, AtomicInteger concurrentCount, AtomicInteger maxConcurrent) {
      return Path.io(
          () -> {
            int current = concurrentCount.incrementAndGet();
            maxConcurrent.updateAndGet(max -> Math.max(max, current));
            try {
              Thread.sleep(50); // Give time for concurrent execution
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            concurrentCount.decrementAndGet();
            return value;
          });
    }

    @Test
    @DisplayName("parSequenceIO() propagates first exception")
    void parSequenceIOPropagatesFirstException() {
      List<IOPath<Integer>> paths =
          List.of(
              Path.ioPure(1),
              Path.io(
                  () -> {
                    throw new RuntimeException("Failed");
                  }),
              Path.ioPure(3));

      IOPath<List<Integer>> result = PathOps.parSequenceIO(paths);

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("Failed");
    }

    @Test
    @DisplayName("parSequenceIO() validates null argument")
    void parSequenceIOValidatesNullArgument() {
      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parSequenceIO(null))
          .withMessageContaining("paths must not be null");
    }
  }

  @Nested
  @DisplayName("PathOps.parZip3()")
  class ParZip3Tests {

    @Test
    @DisplayName("parZip3() combines three IOPaths")
    void parZip3CombinesThreeIOPaths() {
      IOPath<Integer> first = Path.ioPure(1);
      IOPath<Integer> second = Path.ioPure(2);
      IOPath<Integer> third = Path.ioPure(3);

      IOPath<Integer> result = PathOps.parZip3(first, second, third, (a, b, c) -> a + b + c);

      assertThat(result.unsafeRun()).isEqualTo(6);
    }

    @Test
    @DisplayName("parZip3() validates null arguments")
    void parZip3ValidatesNullArguments() {
      IOPath<Integer> path = Path.ioPure(1);

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip3(null, path, path, (a, _, _) -> a))
          .withMessageContaining("first must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip3(path, null, path, (a, _, _) -> a))
          .withMessageContaining("second must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip3(path, path, null, (a, _, _) -> a))
          .withMessageContaining("third must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip3(path, path, path, null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("parZip3() handles thread interruption, cancelling its paths")
    void parZip3HandlesThreadInterruption() throws InterruptedException {
      CountDownLatch operationStarted = new CountDownLatch(1);
      CountDownLatch canComplete = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      IOPath<Integer> first =
          Path.io(
              () -> {
                operationStarted.countDown();
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  cancelled.countDown();
                  Thread.currentThread().interrupt();
                }
                return 1;
              });

      IOPath<Integer> second =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return 2;
              });

      IOPath<Integer> third =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return 3;
              });

      IOPath<Integer> result = PathOps.parZip3(first, second, third, (a, b, c) -> a + b + c);

      Thread testThread = Thread.currentThread();

      Thread interrupter =
          new Thread(
              () -> {
                try {
                  operationStarted.await();
                  testThread.interrupt();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              });
      interrupter.start();

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      // parZip3() restores the interrupt status: clear it, or interrupter.join can throw
      assertThat(Thread.interrupted()).isTrue();
      assertThat(cancelled.getCount()).as("the running path was cancelled").isZero();

      canComplete.countDown();
      interrupter.join(1000);
    }
  }

  @Nested
  @DisplayName("PathOps.parZip4()")
  class ParZip4Tests {

    @Test
    @DisplayName("parZip4() combines four IOPaths")
    void parZip4CombinesFourIOPaths() {
      IOPath<Integer> first = Path.ioPure(1);
      IOPath<Integer> second = Path.ioPure(2);
      IOPath<Integer> third = Path.ioPure(3);
      IOPath<Integer> fourth = Path.ioPure(4);

      IOPath<Integer> result =
          PathOps.parZip4(first, second, third, fourth, (a, b, c, d) -> a + b + c + d);

      assertThat(result.unsafeRun()).isEqualTo(10);
    }

    @Test
    @DisplayName("parZip4() validates null arguments")
    void parZip4ValidatesNullArguments() {
      IOPath<Integer> path = Path.ioPure(1);

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip4(null, path, path, path, (a, _, _, _) -> a))
          .withMessageContaining("first must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.parZip4(path, path, path, path, null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("parZip4() handles thread interruption, cancelling its paths")
    void parZip4HandlesThreadInterruption() throws InterruptedException {
      CountDownLatch operationStarted = new CountDownLatch(1);
      CountDownLatch canComplete = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      IOPath<Integer> first =
          Path.io(
              () -> {
                operationStarted.countDown();
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  cancelled.countDown();
                  Thread.currentThread().interrupt();
                }
                return 1;
              });

      IOPath<Integer> second =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return 2;
              });

      IOPath<Integer> third =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return 3;
              });

      IOPath<Integer> fourth =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return 4;
              });

      IOPath<Integer> result =
          PathOps.parZip4(first, second, third, fourth, (a, b, c, d) -> a + b + c + d);

      Thread testThread = Thread.currentThread();

      Thread interrupter =
          new Thread(
              () -> {
                try {
                  operationStarted.await();
                  testThread.interrupt();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              });
      interrupter.start();

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      // parZip4() restores the interrupt status: clear it, or interrupter.join can throw
      assertThat(Thread.interrupted()).isTrue();
      assertThat(cancelled.getCount()).as("the running path was cancelled").isZero();

      canComplete.countDown();
      interrupter.join(1000);
    }
  }

  @Nested
  @DisplayName("PathOps.parSequenceFuture()")
  class ParSequenceFutureTests {

    @Test
    @DisplayName("parSequenceFuture() executes all CompletableFuturePaths and collects results")
    void parSequenceFutureExecutesAllAndCollectsResults() {
      List<CompletableFuturePath<Integer>> paths =
          List.of(
              CompletableFuturePath.completed(1),
              CompletableFuturePath.completed(2),
              CompletableFuturePath.completed(3));

      CompletableFuturePath<List<Integer>> result = PathOps.parSequenceFuture(paths);

      assertThat(result.join()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("parSequenceFuture() returns empty list for empty input")
    void parSequenceFutureReturnsEmptyListForEmptyInput() {
      List<CompletableFuturePath<Integer>> paths = List.of();

      CompletableFuturePath<List<Integer>> result = PathOps.parSequenceFuture(paths);

      assertThat(result.join()).isEmpty();
    }

    @Test
    @DisplayName("parSequenceFuture() propagates exception")
    void parSequenceFuturePropagatesException() {
      List<CompletableFuturePath<Integer>> paths =
          List.of(
              CompletableFuturePath.completed(1),
              CompletableFuturePath.failed(new RuntimeException("Failed")),
              CompletableFuturePath.completed(3));

      CompletableFuturePath<List<Integer>> result = PathOps.parSequenceFuture(paths);

      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(RuntimeException.class);
    }
  }

  @Nested
  @DisplayName("PathOps.raceIO()")
  class RaceIOTests {

    @Test
    @DisplayName("raceIO() returns first successful result")
    void raceIOReturnsFirstSuccessfulResult() {
      IOPath<String> fast = Path.ioPure("fast");
      IOPath<String> slow =
          Path.io(
              () -> {
                try {
                  Thread.sleep(500);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "slow";
              });

      IOPath<String> result = PathOps.raceIO(List.of(slow, fast));

      assertThat(result.unsafeRun()).isEqualTo("fast");
    }

    @Test
    @DisplayName("raceIO() returns single element for single-element list")
    void raceIOReturnsSingleElement() {
      IOPath<String> only = Path.ioPure("only");

      IOPath<String> result = PathOps.raceIO(List.of(only));

      assertThat(result.unsafeRun()).isEqualTo("only");
    }

    @Test
    @DisplayName("raceIO() validates null argument")
    void raceIOValidatesNullArgument() {
      assertThatNullPointerException()
          .isThrownBy(() -> PathOps.raceIO((List<IOPath<Integer>>) null))
          .withMessageContaining("paths must not be null");
    }

    @Test
    @DisplayName("raceIO() throws for empty list")
    void raceIOThrowsForEmptyList() {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> PathOps.raceIO(List.of()))
          .withMessageContaining("paths must not be empty");
    }

    @Test
    @DisplayName("raceIO() propagates failure when all fail")
    void raceIOPropagatesFailureWhenAllFail() {
      IOPath<String> fail1 =
          Path.io(
              () -> {
                throw new RuntimeException("Fail 1");
              });
      IOPath<String> fail2 =
          Path.io(
              () -> {
                throw new RuntimeException("Fail 2");
              });

      IOPath<String> result = PathOps.raceIO(List.of(fail1, fail2));

      assertThatThrownBy(result::unsafeRun).isInstanceOf(RuntimeException.class);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("raceIO() handles thread interruption, cancelling its paths")
    void raceIOHandlesThreadInterruption() throws InterruptedException {
      CountDownLatch operationStarted = new CountDownLatch(1);
      CountDownLatch canComplete = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      IOPath<String> first =
          Path.io(
              () -> {
                operationStarted.countDown();
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  cancelled.countDown();
                  Thread.currentThread().interrupt();
                }
                return "first";
              });

      IOPath<String> second =
          Path.io(
              () -> {
                try {
                  canComplete.await();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return "second";
              });

      IOPath<String> result = PathOps.raceIO(List.of(first, second));

      Thread testThread = Thread.currentThread();

      Thread interrupter =
          new Thread(
              () -> {
                try {
                  operationStarted.await();
                  testThread.interrupt();
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
              });
      interrupter.start();

      assertThatThrownBy(result::unsafeRun)
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      // raceIO() restores the interrupt status: clear it, or interrupter.join can throw
      assertThat(Thread.interrupted()).isTrue();
      assertThat(cancelled.getCount()).as("the running path was cancelled").isZero();

      canComplete.countDown();
      interrupter.join(1000);
    }
  }

  @Nested
  @DisplayName("The parallel operators run on virtual threads, and cancel the other paths")
  class OnVirtualThreads {

    @Test
    @DisplayName("Every path runs on a virtual thread of its own")
    void everyPathRunsOnAVirtualThread() {
      IOPath<Boolean> virtual = Path.io(() -> Thread.currentThread().isVirtual());

      assertThat(virtual.parZipWith(virtual, (a, b) -> a && b).unsafeRun()).isTrue();
      assertThat(virtual.race(virtual).unsafeRun()).isTrue();
      assertThat(PathOps.parSequenceIO(List.of(virtual, virtual)).unsafeRun())
          .containsExactly(true, true);
      assertThat(PathOps.parZip3(virtual, virtual, virtual, (a, b, c) -> a && b && c).unsafeRun())
          .isTrue();
      assertThat(
              PathOps.parZip4(virtual, virtual, virtual, virtual, (a, b, c, d) -> a && b && c && d)
                  .unsafeRun())
          .isTrue();
      assertThat(PathOps.raceIO(List.of(virtual, virtual)).unsafeRun()).isTrue();
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("parZipWith() cancels the other path at the first failure, and throws it as it is")
    void parZipWithCancelsTheOtherPath() {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);
      IllegalStateException failure = new IllegalStateException("declined");

      IOPath<Integer> result =
          waitingToBeCancelled(started, cancelled)
              .parZipWith(failingWhenStarted(started, failure), Integer::sum);

      assertThatThrownBy(result::unsafeRun).isSameAs(failure);
      assertThat(cancelled.getCount()).isZero();
    }

    @Test
    @DisplayName("parZipWith() throws an Error as it is")
    void parZipWithThrowsAnErrorAsItIs() {
      AssertionError error = new AssertionError("broken");
      IOPath<Integer> failing =
          Path.io(
              () -> {
                throw error;
              });

      assertThatThrownBy(() -> Path.ioPure(1).parZipWith(failing, Integer::sum).unsafeRun())
          .isSameAs(error);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("race() interrupts the path that loses")
    void raceInterruptsTheLoser() {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      IOPath<Integer> result =
          waitingToBeCancelled(started, cancelled).race(succeedingWhenStarted(started, 7));

      assertThat(result.unsafeRun()).isEqualTo(7);
      assertThat(cancelled.getCount()).isZero();
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName(
        "parSequenceIO(), parZip3() and parZip4() cancel the other paths at the first failure")
    void theListAndArityOperatorsCancelTheOtherPaths() {
      IllegalStateException failure = new IllegalStateException("declined");

      CountDownLatch listStarted = new CountDownLatch(2);
      CountDownLatch listCancelled = new CountDownLatch(2);
      IOPath<List<Integer>> list =
          PathOps.parSequenceIO(
              List.of(
                  waitingToBeCancelled(listStarted, listCancelled),
                  failingWhenStarted(listStarted, failure),
                  waitingToBeCancelled(listStarted, listCancelled)));

      CountDownLatch threeStarted = new CountDownLatch(2);
      CountDownLatch threeCancelled = new CountDownLatch(2);
      IOPath<Integer> three =
          PathOps.parZip3(
              waitingToBeCancelled(threeStarted, threeCancelled),
              waitingToBeCancelled(threeStarted, threeCancelled),
              failingWhenStarted(threeStarted, failure),
              (a, b, c) -> a + b + c);

      CountDownLatch fourStarted = new CountDownLatch(3);
      CountDownLatch fourCancelled = new CountDownLatch(3);
      IOPath<Integer> four =
          PathOps.parZip4(
              failingWhenStarted(fourStarted, failure),
              waitingToBeCancelled(fourStarted, fourCancelled),
              waitingToBeCancelled(fourStarted, fourCancelled),
              waitingToBeCancelled(fourStarted, fourCancelled),
              (a, b, c, d) -> a + b + c + d);

      assertThatThrownBy(list::unsafeRun).isSameAs(failure);
      assertThat(listCancelled.getCount()).isZero();
      assertThatThrownBy(three::unsafeRun).isSameAs(failure);
      assertThat(threeCancelled.getCount()).isZero();
      assertThatThrownBy(four::unsafeRun).isSameAs(failure);
      assertThat(fourCancelled.getCount()).isZero();
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("raceIO() cancels the other paths once one succeeds")
    void raceIOCancelsTheOthers() {
      CountDownLatch started = new CountDownLatch(2);
      CountDownLatch cancelled = new CountDownLatch(2);

      IOPath<Integer> result =
          PathOps.raceIO(
              List.of(
                  waitingToBeCancelled(started, cancelled),
                  succeedingWhenStarted(started, 7),
                  waitingToBeCancelled(started, cancelled)));

      assertThat(result.unsafeRun()).isEqualTo(7);
      assertThat(cancelled.getCount()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"race", "raceIO", "parZipWith"})
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName(
        "An interrupt while a cancelled path stops leaves the result, with the interrupt status set")
    void anInterruptWhileACancelledPathStopsLeavesTheResult(String operator)
        throws InterruptedException {
      IllegalStateException failure = new IllegalStateException("declined");
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);
      CountDownLatch released = new CountDownLatch(1);
      IOPath<Integer> slow = ignoringItsCancellation(started, cancelled, released);
      IOPath<Integer> path =
          switch (operator) {
            case "race" -> slow.race(succeedingWhenStarted(started, 7));
            case "raceIO" -> PathOps.raceIO(List.of(slow, succeedingWhenStarted(started, 7)));
            default -> slow.parZipWith(failingWhenStarted(started, failure), Integer::sum);
          };

      Thread caller = Thread.currentThread();
      Thread interrupter =
          Thread.ofPlatform()
              .start(
                  () -> {
                    try {
                      awaitUninterruptibly(cancelled);
                      await()
                          .atMost(5, TimeUnit.SECONDS)
                          .pollInterval(5, TimeUnit.MILLISECONDS)
                          .until(() -> waitsInClose(caller));
                      caller.interrupt();
                    } finally {
                      released.countDown();
                    }
                  });

      if (operator.equals("parZipWith")) {
        assertThatThrownBy(path::unsafeRun).isSameAs(failure);
      } else {
        assertThat(path.unsafeRun()).isEqualTo(7);
      }
      // Clear the status before joining, which it would interrupt
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
      interrupter.join();
    }

    /** Whether the thread is in a scope's {@code close()}, waiting for a cancelled path to stop. */
    static boolean waitsInClose(Thread thread) {
      return Arrays.stream(thread.getStackTrace())
          .anyMatch(frame -> frame.getMethodName().equals("close"));
    }

    /**
     * A path that says it has started, and when it is cancelled says so, then runs on until it is
     * released.
     */
    static IOPath<Integer> ignoringItsCancellation(
        CountDownLatch started, CountDownLatch cancelled, CountDownLatch released) {
      return Path.io(
          () -> {
            started.countDown();
            try {
              new CountDownLatch(1).await();
            } catch (InterruptedException e) {
              cancelled.countDown();
            }
            awaitUninterruptibly(released);
            return 0;
          });
    }

    /** A path that says it has started, then waits until it is cancelled, which it reports. */
    static IOPath<Integer> waitingToBeCancelled(CountDownLatch started, CountDownLatch cancelled) {
      return Path.io(
          () -> {
            started.countDown();
            try {
              new CountDownLatch(1).await();
              return 0;
            } catch (InterruptedException e) {
              cancelled.countDown();
              Thread.currentThread().interrupt();
              throw new IllegalStateException("cancelled", e);
            }
          });
    }

    /** A path that fails once the others have started. */
    static IOPath<Integer> failingWhenStarted(
        CountDownLatch othersStarted, RuntimeException failure) {
      return Path.io(
          () -> {
            awaitUninterruptibly(othersStarted);
            throw failure;
          });
    }

    /** A path that succeeds once the others have started. */
    static IOPath<Integer> succeedingWhenStarted(CountDownLatch othersStarted, int value) {
      return Path.io(
          () -> {
            awaitUninterruptibly(othersStarted);
            return value;
          });
    }

    static void awaitUninterruptibly(CountDownLatch latch) {
      try {
        latch.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
