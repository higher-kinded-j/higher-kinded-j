// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.foundations.sharedstate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.ORDER;
import static org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.bookCourier;
import static org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.pack;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.DepotDirectory;
import org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.DispatchDesk;
import org.higherkindedj.example.book.foundations.sharedstate.SharedStateBook.TokenService;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Promise;
import org.higherkindedj.hkt.vtask.Ref;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Holds the claims the Shared State page makes about Ref, Promise and {@code memoize}. */
@DisplayName("Shared State: Ref, Promise and memoisation")
class SharedStateBookTest {

  /** Waits until {@code thread} parks, as a task waiting on a Promise does. */
  private static void awaitParked(Thread thread) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (thread.getState() != Thread.State.WAITING) {
      assertThat(System.nanoTime()).as("the thread parks within five seconds").isLessThan(deadline);
      Thread.sleep(1);
    }
  }

  @Nested
  @DisplayName("Ref")
  class RefClaims {

    @Test
    @DisplayName("Ref.of makes a new cell on each run, so a program run twice counts afresh")
    void ofMakesANewCellEachRun() {
      VTask<Integer> parcels =
          Ref.of(0)
              .flatMap(
                  packed ->
                      Par.traverse(
                              ORDER.lines(),
                              line -> pack(line).flatMap(p -> packed.update(n -> n + p.quantity())))
                          .flatMap(_ -> packed.get()));

      assertThat(parcels.run()).isEqualTo(3);
      assertThat(parcels.run()).isEqualTo(3);
    }

    @Test
    @DisplayName("building an operation changes nothing until its task runs")
    void operationsActOnlyWhenRun() {
      Ref<Integer> stock = Ref.unsafeCreate(10);

      VTask<?> unused = stock.set(0);

      assertThat(unused).isNotNull();
      assertThat(stock.get().run()).isEqualTo(10);
    }

    @Test
    @DisplayName("modify gives each task at the same time a number of its own")
    void modifyGivesDistinctNumbers() {
      VTask<List<String>> labels =
          Ref.of(1000)
              .flatMap(
                  next ->
                      Par.all(
                          List.of(
                              next.modify(n -> Pair.of(n + 1, "TRK-" + n)),
                              next.modify(n -> Pair.of(n + 1, "TRK-" + n)),
                              next.modify(n -> Pair.of(n + 1, "TRK-" + n)))));

      assertThat(labels.run()).containsExactlyInAnyOrder("TRK-1000", "TRK-1001", "TRK-1002");
    }

    @Test
    @DisplayName(
        "an update's function runs again on the newer value when another write lands first")
    void updateRunsAgainAfterAnotherWrite() {
      AtomicInteger calls = new AtomicInteger();
      Ref<Integer> stock = Ref.unsafeCreate(10);

      int left =
          stock
              .updateAndGet(
                  n -> {
                    if (calls.incrementAndGet() == 1) {
                      stock.set(7).run();
                    }
                    return n - 1;
                  })
              .run();

      assertThat(left).isEqualTo(6);
      assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("a Ref holds no null: set refuses one at the call")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void refRefusesNull() {
      Ref<String> ref = Ref.unsafeCreate("kept");

      assertThatNullPointerException()
          .isThrownBy(() -> ref.set(null))
          .withMessage("Ref.set value cannot be null");
    }
  }

  @Nested
  @DisplayName("Promise")
  class PromiseClaims {

    @Test
    @DisplayName("the packing slip waits for the tracking number the booking hands over")
    void handsOverTheTrackingNumber() {
      VTask<SharedStateBook.Slip> slip =
          Promise.<String>create()
              .flatMap(
                  label ->
                      Par.map2(
                          bookCourier(ORDER).flatMap(label::complete),
                          SharedStateBook.packingList(ORDER)
                              .flatMap(
                                  lines ->
                                      label
                                          .get()
                                          .map(
                                              tracking ->
                                                  new SharedStateBook.Slip(
                                                      "Ada", lines, tracking))),
                          (_, printed) -> printed));

      assertThat(slip.run())
          .isEqualTo(new SharedStateBook.Slip("Ada", List.of("2 x LAMP", "1 x SHADE"), "TRK-4471"));
    }

    @Test
    @DisplayName("only the first complete sets the value; the second gives false")
    void onlyTheFirstCompletionCounts() {
      Promise<String> label = Promise.unsafeCreate();

      assertThat(label.complete("TRK-4471").run()).isTrue();
      assertThat(label.complete("TRK-9999").run()).isFalse();
      assertThatMaybe(label.tryGet().run()).hasValue("TRK-4471");
    }

    @Test
    @DisplayName("an interrupted reader stops waiting and fails with InterruptedException")
    void interruptedReaderStops() throws InterruptedException {
      Promise<String> never = Promise.unsafeCreate();
      AtomicReference<Try<String>> read = new AtomicReference<>();
      Thread reader = Thread.ofVirtual().start(() -> read.set(never.get().runSafe()));

      awaitParked(reader);
      reader.interrupt();

      assertThat(reader.join(Duration.ofSeconds(5))).isTrue();
      assertThatTry(read.get()).isFailure().hasExceptionOfType(InterruptedException.class);
    }

    @Test
    @DisplayName("the loser of a race, waiting on a Promise nobody completes, is not left waiting")
    void raceLoserStops() {
      Promise<String> never = Promise.unsafeCreate();

      String winner =
          Par.race(List.of(never.get(), VTask.delay(() -> "TRK-4471")))
              .timeout(Duration.ofSeconds(5))
              .run();

      assertThat(winner).isEqualTo("TRK-4471");
    }

    @Test
    @DisplayName("a thousand waiting readers leave the carriers free for the task that completes")
    void waitingReadersLeaveCarriersFree() {
      Promise<String> label = Promise.unsafeCreate();
      List<VTask<String>> tasks = new ArrayList<>(Collections.nCopies(1000, label.get()));
      tasks.add(VTask.delay(() -> "booked").flatMap(b -> label.complete("TRK-4471").map(_ -> b)));

      List<String> results = Par.all(tasks).timeout(Duration.ofSeconds(10)).run();

      assertThat(results).hasSize(1001).containsOnly("TRK-4471", "booked");
    }
  }

  @Nested
  @DisplayName("memoize")
  class MemoizeClaims {

    @Test
    @DisplayName("every quote in a run shares one token, and the next run fetches a new one")
    void oneTokenPerRun() {
      TokenService tokens = new TokenService();
      VTask<List<String>> quotes =
          tokens
              .fetch()
              .memoize()
              .flatMap(
                  token ->
                      Par.traverse(
                          List.of("Swift", "Parcelo"),
                          courier -> token.flatMap(t -> SharedStateBook.quote(courier, t))));

      assertThat(quotes.run()).containsExactly("Swift with token-1", "Parcelo with token-1");
      assertThat(quotes.run()).containsExactly("Swift with token-2", "Parcelo with token-2");
    }

    @Test
    @DisplayName("a failure is not cached: the next run of the memoised task tries again")
    void failureIsNotCached() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<String> busyOnce =
          VTask.of(
              () -> {
                if (attempts.incrementAndGet() == 1) {
                  throw new IOException("the token service is busy");
                }
                return "token-" + attempts.get();
              });
      VTask<String> token = busyOnce.memoize().run();

      assertThatTry(token.runSafe()).isFailure().hasExceptionOfType(IOException.class);
      assertThatTry(token.runSafe()).hasValue("token-2");
      assertThatTry(token.runSafe()).hasValue("token-2");
      assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("memoising a task of Try keeps a failure too")
    void memoisingATryKeepsTheFailure() {
      AtomicInteger attempts = new AtomicInteger();
      VTask<String> busy =
          VTask.of(
              () -> {
                attempts.incrementAndGet();
                throw new IOException("the token service is busy");
              });
      VTask<Try<String>> token =
          busy.map(Try::success)
              .recoverWith(
                  e ->
                      e instanceof InterruptedException
                              || e.getCause() instanceof InterruptedException
                              || Thread.currentThread().isInterrupted()
                          ? VTask.fail(e)
                          : VTask.succeed(Try.failure(e)))
              .memoize()
              .run();

      assertThatTry(token.run()).isFailure();
      assertThatTry(token.run()).isFailure();
      assertThat(attempts).hasValue(1);
    }
  }

  @Nested
  @DisplayName("The dispatch desk")
  class DeskClaims {

    @Test
    @DisplayName("a dispatch waits until the desk opens, and the depot is looked up once")
    void dispatchWaitsForTheDesk() throws InterruptedException {
      DepotDirectory directory = new DepotDirectory();
      DispatchDesk desk = new DispatchDesk(directory);
      assertThat(directory.lookups()).isZero();
      AtomicReference<Try<String>> dispatched = new AtomicReference<>();
      Thread dispatcher = Thread.ofVirtual().start(() -> dispatched.set(desk.dispatch().runSafe()));

      awaitParked(dispatcher);
      assertThat(dispatched.get()).isNull();
      assertThat(desk.open().run()).isTrue();

      assertThat(dispatcher.join(Duration.ofSeconds(5))).isTrue();
      assertThatTry(dispatched.get()).hasValue("dispatch 1 from Leeds");
      assertThat(desk.dispatch().run()).isEqualTo("dispatch 2 from Leeds");
      assertThat(directory.lookups()).isEqualTo(1);
      assertThat(desk.open().run()).isFalse();
    }
  }
}
