// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("Promise<A> Test Suite")
// A wait that never ends fails the test rather than hanging the build
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PromiseTest {

  /** Waits until {@code thread} parks, which a reader does only once it waits for a value. */
  static void awaitParked(Thread thread) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (thread.getState() != Thread.State.WAITING) {
      assertThat(System.nanoTime()).as("the thread parks within five seconds").isLessThan(deadline);
      Thread.sleep(1);
    }
  }

  @Nested
  @DisplayName("Creation")
  class Creation {

    @Test
    @DisplayName("create() gives a new, empty Promise each time its task runs")
    void createGivesANewPromiseEachRun() {
      VTask<Promise<String>> create = Promise.create();

      Promise<String> first = create.run();
      Promise<String> second = create.run();
      first.complete("done").run();

      assertThat(second).isNotSameAs(first);
      assertThatMaybe(first.tryGet().run()).hasValue("done");
      assertThatMaybe(second.tryGet().run()).isNothing();
    }

    @Test
    @DisplayName("unsafeCreate() gives an empty Promise at once")
    void unsafeCreateGivesAnEmptyPromise() {
      assertThatMaybe(Promise.<String>unsafeCreate().tryGet().run()).isNothing();
    }
  }

  @Nested
  @DisplayName("Completion")
  class Completion {

    @Test
    @DisplayName("the first complete() sets the value and gives true; later ones give false")
    void onlyTheFirstCompletionCounts() {
      Promise<String> promise = Promise.unsafeCreate();

      assertThat(promise.complete("first").run()).isTrue();
      assertThat(promise.complete("second").run()).isFalse();
      assertThat(promise.get().run()).isEqualTo("first");
    }

    @Test
    @DisplayName("complete() does nothing until its task runs")
    void completeActsOnlyWhenRun() {
      Promise<String> promise = Promise.unsafeCreate();

      VTask<Boolean> completion = promise.complete("value");
      assertThatMaybe(promise.tryGet().run()).isNothing();

      assertThat(completion.run()).isTrue();
      assertThat(completion.run()).isFalse();
    }

    @Test
    @DisplayName("complete() rejects a null value")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void completeRejectsNull() {
      Promise<String> promise = Promise.unsafeCreate();

      assertThatNullPointerException()
          .isThrownBy(() -> promise.complete(null))
          .withMessage("Promise.complete value cannot be null");
    }

    @Test
    @DisplayName("exactly one of many virtual threads completing at once sets the value")
    void exactlyOneRacingCompletionWins() {
      int tasks = 200;
      Promise<Integer> promise = Promise.unsafeCreate();

      List<Boolean> outcomes =
          Par.traverse(IntStream.range(0, tasks).boxed().toList(), promise::complete).run();

      assertThat(outcomes).filteredOn(set -> set).hasSize(1);
      assertThat(promise.get().run()).isEqualTo(outcomes.indexOf(true));
    }
  }

  @Nested
  @DisplayName("Reading")
  class Reading {

    @Test
    @DisplayName("tryGet() gives nothing before completion, and the value after, without waiting")
    void tryGetDoesNotWait() {
      Promise<String> promise = Promise.unsafeCreate();
      VTask<Maybe<String>> peek = promise.tryGet();

      assertThatMaybe(peek.run()).isNothing();
      promise.complete("value").run();
      assertThatMaybe(peek.run()).hasValue("value");
    }

    @Test
    @DisplayName("get() waits until a value arrives")
    void getWaitsForTheValue() throws InterruptedException {
      Promise<String> promise = Promise.unsafeCreate();
      AtomicReference<Try<String>> read = new AtomicReference<>();
      Thread reader = Thread.ofVirtual().start(() -> read.set(promise.get().runSafe()));

      awaitParked(reader);
      assertThat(read.get()).isNull();
      promise.complete("value").run();

      assertThat(reader.join(Duration.ofSeconds(5))).isTrue();
      assertThatTry(read.get()).isSuccess().hasValue("value");
    }

    @Test
    @DisplayName(
        "the class javadoc example hands a value from a producer to a reader running beside it")
    void handsOverBetweenParallelTasks() {
      VTask<String> producer = VTask.delay(() -> "produced");

      VTask<String> handedOver =
          Promise.<String>create()
              .flatMap(
                  p -> Par.zip(producer.flatMap(p::complete), p.get()).map(Par.Tuple2::second));

      assertThat(handedOver.run()).isEqualTo("produced");
    }

    @Test
    @DisplayName("a thousand readers waiting at once leave carrier threads free for the writer")
    void waitingReadersDoNotPinCarriers() {
      int readers = 1000;
      Promise<String> promise = Promise.unsafeCreate();
      VTask<String> writer =
          VTask.exec(() -> sleepQuietly(50)).then(() -> promise.complete("go")).map(_ -> "writer");
      List<VTask<String>> tasks = new ArrayList<>(Collections.nCopies(readers, promise.get()));
      tasks.add(writer);

      List<String> results = Par.all(tasks).timeout(Duration.ofSeconds(10)).run();

      assertThat(results).hasSize(readers + 1).containsOnly("go", "writer");
    }

    @Test
    @DisplayName("Path.vtaskPath() lifts get() into a VTaskPath")
    void liftsIntoAPath() {
      Promise<Integer> promise = Promise.unsafeCreate();
      promise.complete(20).run();

      assertThat(Path.vtaskPath(promise.get()).map(n -> n + 1).unsafeRun()).isEqualTo(21);
    }
  }

  @Nested
  @DisplayName("Cancellation")
  class Cancellation {

    @Test
    @DisplayName(
        "an interrupted reader stops waiting and fails, and later readers still get the value")
    void interruptedReaderStops() throws InterruptedException {
      Promise<String> promise = Promise.unsafeCreate();
      AtomicReference<Try<String>> read = new AtomicReference<>();
      Thread reader = Thread.ofVirtual().start(() -> read.set(promise.get().runSafe()));

      awaitParked(reader);
      reader.interrupt();

      assertThat(reader.join(Duration.ofSeconds(5))).as("the reader stopped waiting").isTrue();
      assertThatTry(read.get()).isFailure().hasExceptionOfType(InterruptedException.class);
      promise.complete("value").run();
      assertThat(promise.get().run()).isEqualTo("value");
    }

    @Test
    @DisplayName("the losing reader in a race stops waiting, so the race returns")
    void raceLoserStopsWaiting() {
      Promise<String> never = Promise.unsafeCreate();
      CountDownLatch loserStopped = new CountDownLatch(1);
      VTask<String> waitsForever = never.get();
      AtomicReference<Throwable> loserFailure = new AtomicReference<>();
      VTask<String> loser =
          () -> {
            try {
              return waitsForever.execute();
            } catch (Throwable stopped) {
              loserFailure.set(stopped);
              throw stopped;
            } finally {
              loserStopped.countDown();
            }
          };

      String winner =
          Par.race(List.of(loser, VTask.delay(() -> "fast"))).timeout(Duration.ofSeconds(5)).run();

      assertThat(winner).isEqualTo("fast");
      // A race returns only once every task it started has finished
      assertThat(loserStopped.getCount()).isZero();
      // The race interrupted it
      assertThat(loserFailure.get()).isInstanceOf(InterruptedException.class);
      assertThatMaybe(never.tryGet().run()).isNothing();
    }
  }

  private static void sleepQuietly(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
