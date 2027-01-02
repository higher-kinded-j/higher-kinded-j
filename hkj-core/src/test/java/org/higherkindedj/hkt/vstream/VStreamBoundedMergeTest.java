// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Bounded VStream merge")
@Timeout(20)
class VStreamBoundedMergeTest {
  private static final Duration WAIT = Duration.ofSeconds(5);

  @ParameterizedTest
  @CsvSource({"1, 2", "2, 2", "16, 8"})
  void limitsReadAheadOfEverySource(int limit, int sourceCount) throws Throwable {
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch full = new CountDownLatch(limit * sourceCount);
    List<ReadingSource> readers = new ArrayList<>();
    List<VStream<Integer>> sources = new ArrayList<>();
    sources.add(VStream.of(-1));
    for (int i = 0; i < sourceCount; i++) {
      ReadingSource reader = fillsBuffer(start, full, limit, i);
      readers.add(reader);
      sources.add(reader.stream());
    }

    var first = nextValue(VStreamPar.merge(sources, limit));
    try {
      assertThat(first.value()).isEqualTo(-1);
      start.countDown();
      awaitLatch(full);
      for (ReadingSource reader : readers) {
        awaitPermitOrExtraRead(reader.thread(), reader.reads(), limit);
        assertThat(reader.reads().get()).as("read-ahead of one source").isLessThanOrEqualTo(limit);
      }
      // Each source reached the full latch before the consumer asked for another value.
      assertThat(readers.stream().mapToInt(reader -> reader.reads().get()).sum())
          .isEqualTo(limit * sourceCount);
    } finally {
      first.tail().close().run();
    }
  }

  @Test
  void deliversEveryFiniteSourceInItsOwnOrder() {
    VStream<Integer> skipped = () -> VTask.succeed(new VStream.Step.Skip<>(VStream.of(1, 2, 3)));
    List<Integer> values =
        VStreamPar.merge(List.of(skipped, VStream.of(10, 20), VStream.of(100, 200, 300)), 1)
            .toList()
            .run();

    assertThat(values).containsExactlyInAnyOrder(1, 2, 3, 10, 20, 100, 200, 300);
    assertThat(values.stream().filter(n -> n < 10)).containsExactly(1, 2, 3);
    assertThat(values.stream().filter(n -> n >= 10 && n < 100)).containsExactly(10, 20);
    assertThat(values.stream().filter(n -> n >= 100)).containsExactly(100, 200, 300);
  }

  @Test
  void deliversTheRemainingElementsAndEndsAfterAPause() throws Throwable {
    CountDownLatch full = new CountDownLatch(3);
    var first =
        nextValue(
            VStreamPar.merge(
                List.of(
                    VStream.of(1, 2, 3).peek(_ -> full.countDown()),
                    VStream.of(4, 5, 6).peek(_ -> full.countDown())),
                1));

    try {
      awaitLatch(full);
      List<Integer> all = new ArrayList<>();
      all.add(first.value());
      all.addAll(first.tail().toList().run());
      assertThat(all).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6);
    } finally {
      first.tail().close().run();
    }
  }

  @Test
  void deliversAFailedElementAfterTheReaderPauses() throws Throwable {
    int limit = 3;
    CountDownLatch longSourceFull = new CountDownLatch(limit + 1);
    CountDownLatch releaseFailure = new CountDownLatch(1);
    AtomicReference<Thread> longThread = new AtomicReference<>();
    AtomicReference<Thread> failingThread = new AtomicReference<>();
    AtomicInteger longReads = new AtomicInteger();
    VStream<Integer> longSource =
        VStream.range(0, 100)
            .peek(
                _ -> {
                  longThread.set(Thread.currentThread());
                  longReads.incrementAndGet();
                  longSourceFull.countDown();
                });
    var original = new IllegalStateException("source failed");
    VStream<Integer> failed =
        () ->
            VTask.delay(
                () -> {
                  failingThread.set(Thread.currentThread());
                  return new VStream.Step.Fail<>(original, VStream.empty());
                });
    VStream<Integer> failing = VStream.of(100, 101).concat(failed);
    var first =
        nextValue(VStreamPar.merge(List.of(longSource, after(releaseFailure, failing)), limit));

    try {
      awaitLatch(longSourceFull);
      await().atMost(WAIT).until(() -> isWaitingForPermit(longThread.get()));
      releaseFailure.countDown();
      await().atMost(WAIT).until(() -> hasEnded(failingThread.get()));

      // Free one slot after failure has arrived. The woken source must observe cancellation.
      var buffered = nextValue(first.tail());
      assertThat(buffered.value()).isEqualTo(1);
      await().atMost(WAIT).until(() -> hasEnded(longThread.get()));
      assertThat(longReads).hasValue(limit + 1);
      assertThatThrownBy(() -> buffered.tail().toList().execute()).isSameAs(original);
    } finally {
      first.tail().close().run();
    }
  }

  @Test
  void closesTheTailOfAFailedElement() {
    var original = new IllegalStateException("source failed");
    var finalised = new AtomicInteger();
    VStream<Integer> tail =
        VStream.<Integer>empty().onFinalize(VTask.exec(finalised::incrementAndGet));
    VStream<Integer> failing = () -> VTask.succeed(new VStream.Step.Fail<>(original, tail));

    assertThatThrownBy(
            () -> VStreamPar.merge(List.of(failing, VStream.of(2)), 1).toList().execute())
        .isSameAs(original);
    assertThat(finalised).hasValue(1);
  }

  @Test
  void doesNotCloseAFinishedSource() throws Throwable {
    var closes = new AtomicInteger();
    VStream<Integer> finished =
        new VStream<>() {
          @Override
          public VTask<Step<Integer>> pull() {
            return VTask.succeed(new Step.Done<>());
          }

          @Override
          public VTask<Unit> close() {
            return VTask.exec(closes::incrementAndGet);
          }
        };
    VStream<Integer> silent = after(new CountDownLatch(1), VStream.empty());

    // The only signal is the finished source's end. Closing the tail waits for cleanup.
    var end = VStreamPar.merge(List.of(finished, silent), 1).pull().execute();
    assertThat(end).isInstanceOf(VStream.Step.Skip.class);
    ((VStream.Step.Skip<Integer>) end).tail().close().run();

    assertThat(closes).hasValue(0);
  }

  @Test
  void closingWhenFullFinalisesEverySourceAndEndsTheTail() throws Throwable {
    int sourceCount = 4;
    // Each source holds one element, and the one consumed is replaced.
    CountDownLatch full = new CountDownLatch(sourceCount + 1);
    AtomicIntegerArray finalised = new AtomicIntegerArray(sourceCount);
    List<VStream<Integer>> sources = new ArrayList<>();
    for (int source = 0; source < sourceCount; source++) {
      int index = source;
      sources.add(
          VStream.repeat(index)
              .peek(_ -> full.countDown())
              .onFinalize(VTask.exec(() -> finalised.incrementAndGet(index))));
    }
    var first = nextValue(VStreamPar.merge(sources, 1));

    try {
      awaitLatch(full);
    } finally {
      first.tail().close().run();
    }
    for (int i = 0; i < sourceCount; i++) {
      assertThat(finalised.get(i)).isEqualTo(1);
    }
    assertThat(first.tail().pull().run()).isInstanceOf(VStream.Step.Done.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 4})
  void keepsPullingValuesAlongsideSilentSources(int silentCount) {
    CountDownLatch silentStarted = new CountDownLatch(silentCount);
    CountDownLatch stopSilent = new CountDownLatch(1);
    VStream<Integer> silent =
        () ->
            VTask.of(
                () -> {
                  silentStarted.countDown();
                  stopSilent.await();
                  return new VStream.Step.Done<>();
                });
    List<VStream<Integer>> sources = new ArrayList<>();
    for (int i = 0; i < silentCount; i++) {
      sources.add(silent);
    }
    sources.add(after(silentStarted, VStream.range(0, 50)));

    try {
      List<Integer> values = VStreamPar.merge(sources, 1).take(50).toList().run();
      assertThat(values).containsExactlyElementsOf(IntStream.range(0, 50).boxed().toList());
    } finally {
      stopSilent.countDown();
    }
  }

  @Test
  void aSourceThatEndsInterruptedStillCompletes() {
    VStream<Integer> endsInterrupted =
        () ->
            VTask.delay(
                () -> {
                  Thread.currentThread().interrupt();
                  return new VStream.Step.Done<>();
                });

    assertThat(VStreamPar.merge(List.of(endsInterrupted, VStream.of(2)), 1).toList().run())
        .containsExactly(2);
  }

  @Test
  void aSourceThatDropsItsInterruptedLastElementStillCompletes() {
    VStream<Integer> lastIsDropped =
        VStream.of(1, 2)
            .peek(
                n -> {
                  if (n == 2) {
                    Thread.currentThread().interrupt();
                  }
                })
            .filter(n -> n < 2);

    assertThat(VStreamPar.merge(List.of(lastIsDropped, VStream.of(3)), 1).toList().run())
        .containsExactlyInAnyOrder(1, 3);
  }

  @Test
  void deliversTheOriginalInterruptedExceptionFromASource() {
    var original = new InterruptedException("source interrupted");
    VStream<Integer> interrupted =
        () ->
            VTask.of(
                () -> {
                  throw original;
                });

    try {
      assertThatThrownBy(
              () -> VStreamPar.merge(List.of(interrupted, VStream.of(2)), 1).toList().execute())
          .isSameAs(original);
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void replayOfAHeldTailDoesNotFreeAnotherPermit() throws Throwable {
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch readSecond = new CountDownLatch(1);
    CountDownLatch returnSecond = new CountDownLatch(1);
    CountDownLatch secondReturning = new CountDownLatch(1);
    CountDownLatch stop = new CountDownLatch(1);
    AtomicInteger reads = new AtomicInteger();
    AtomicReference<Thread> reader = new AtomicReference<>();
    VStream<Integer> counted =
        VStream.unfold(
            0,
            index ->
                VTask.of(
                    () -> {
                      start.await();
                      reader.set(Thread.currentThread());
                      reads.incrementAndGet();
                      if (index == 1) {
                        readSecond.countDown();
                        returnSecond.await();
                        secondReturning.countDown();
                      } else if (index > 1) {
                        stop.await();
                      }
                      return Optional.of(new VStream.Seed<>(index, index + 1));
                    }));
    var first =
        nextValue(
            VStreamPar.merge(
                List.of(VStream.of(-1).concat(after(stop, VStream.empty())), counted), 1));
    VStream<Integer> held = first.tail();

    try {
      start.countDown();
      var step = held.pull().execute();
      assertThat(step).isInstanceOf(VStream.Step.Emit.class);
      awaitLatch(readSecond);
      for (int i = 0; i < 50; i++) {
        assertThat(held.pull().execute()).isSameAs(step);
      }
      returnSecond.countDown();
      awaitLatch(secondReturning);
      awaitPermitOrExtraRead(reader, reads, 2);
      assertThat(reads.get()).isLessThanOrEqualTo(2);
    } finally {
      held.close().run();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  void rejectsANonPositiveLimitByName(int limit) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> VStreamPar.merge(List.of(VStream.of(1)), limit))
        .withMessage("maxBufferedPerSource must be positive, got: " + limit);
  }

  @Test
  void handlesZeroAndOneSource() {
    VStream<Integer> only = VStream.of(1);

    assertThat(VStreamPar.merge(List.of(only), 1)).isSameAs(only);
    assertThat(VStreamPar.<Integer>merge(List.of(), 1).toList().run()).isEmpty();
  }

  private static ReadingSource fillsBuffer(
      CountDownLatch start, CountDownLatch full, int limit, int value) {
    var reads = new AtomicInteger();
    var thread = new AtomicReference<Thread>();
    CountDownLatch extraRead = new CountDownLatch(1);
    VStream<Integer> stream =
        VStream.unfold(
            0,
            index ->
                VTask.of(
                    () -> {
                      start.await();
                      thread.set(Thread.currentThread());
                      reads.incrementAndGet();
                      if (index < limit) {
                        full.countDown();
                      } else {
                        // Gives the test a stable witness if a producer reads without a permit.
                        extraRead.await();
                      }
                      return Optional.of(new VStream.Seed<>(value, index + 1));
                    }));
    return new ReadingSource(stream, reads, thread);
  }

  private static <A> VStream<A> after(CountDownLatch ready, VStream<A> stream) {
    return () ->
        () -> {
          ready.await();
          return stream.pull().execute();
        };
  }

  private static <A> VStream.Step.Emit<A> nextValue(VStream<A> stream) throws Throwable {
    var cursor = stream;
    while (true) {
      switch (Executing.pulled(cursor)) {
        case VStream.Step.Emit<A> emit -> {
          return emit;
        }
        case VStream.Step.Skip<A> skip -> cursor = skip.tail();
        case VStream.Step.Fail<A> fail -> throw fail.error();
        case VStream.Step.Done<A> _ -> throw new AssertionError("Expected an element");
      }
    }
  }

  private static void awaitLatch(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(WAIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
  }

  private static void awaitPermitOrExtraRead(
      AtomicReference<Thread> worker, AtomicInteger reads, int expected) {
    await().atMost(WAIT).until(() -> reads.get() > expected || isWaitingForPermit(worker.get()));
  }

  private static boolean isWaitingForPermit(Thread thread) {
    return thread != null
        && thread.getState() == Thread.State.WAITING
        && Arrays.stream(thread.getStackTrace())
            .anyMatch(frame -> frame.getClassName().equals(Semaphore.class.getName()));
  }

  private static boolean hasEnded(Thread thread) {
    return thread != null && thread.getState() == Thread.State.TERMINATED;
  }

  private record ReadingSource(
      VStream<Integer> stream, AtomicInteger reads, AtomicReference<Thread> thread) {}
}
