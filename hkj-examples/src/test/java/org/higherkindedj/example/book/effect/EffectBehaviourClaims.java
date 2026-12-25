// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Phaser;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Holds what the Effect chapter says about when a Path's steps run, and on which thread. Each test
 * is one row of the "When Does It Run, and Where?" table on the Path Types Overview page, which
 * includes the regions here beside the sentences they prove.
 *
 * <p>A test whose paths wait for each other has its timeout on a separate thread, as a {@link
 * Phaser} does not stop waiting when interrupted.
 */
@DisplayName("When a Path's steps run, and on which thread")
class EffectBehaviourClaims {

  @Test
  @DisplayName("MaybePath, EitherPath, TryPath and ValidationPath run each step on its own line")
  void pathsThatHoldAValueRunAtOnce() {
    // ANCHOR: at_once
    AtomicInteger charges = new AtomicInteger();
    Thread builder = Thread.currentThread();
    AtomicReference<Thread> ranOn = new AtomicReference<>();

    EitherPath<String, Integer> charged =
        Path.<String, String>right("order-1")
            .map(
                order -> {
                  ranOn.set(Thread.currentThread());
                  return charges.incrementAndGet();
                });

    // Nothing has called run(), and the step has run, on the thread that built the chain
    assertThat(charges).hasValue(1);
    assertThat(ranOn).hasValue(builder);

    // run() hands over the result, and runs nothing again
    Either<String, Integer> result = charged.run();
    assertThat(charges).hasValue(1);
    // ANCHOR_END: at_once
    assertThat(result).isEqualTo(Either.right(1));

    MaybePath<Integer> maybe = Path.just("order-1").map(order -> charges.incrementAndGet());
    assertThat(charges).hasValue(2);
    assertThat(maybe.run()).isEqualTo(Maybe.just(2));

    TryPath<Integer> tried = Path.tryOf(charges::incrementAndGet);
    assertThat(charges).hasValue(3);
    assertThat(tried.run().isSuccess()).isTrue();

    ValidationPath<String, Integer> valid =
        Path.<String, String>valid("order-1", Semigroups.string())
            .map(order -> charges.incrementAndGet());
    assertThat(charges).hasValue(4);
    assertThat(valid.run().isValid()).isTrue();
  }

  @Test
  @DisplayName("an IOPath runs nothing until it is run, then runs again on each call")
  void ioPathWaitsToBeRun() {
    // ANCHOR: io
    AtomicInteger charges = new AtomicInteger();
    Thread caller = Thread.currentThread();
    AtomicReference<Thread> ranOn = new AtomicReference<>();

    IOPath<Integer> charge =
        Path.io(
            () -> {
              ranOn.set(Thread.currentThread());
              return charges.incrementAndGet();
            });
    IO<Integer> unwrapped = charge.run();

    // Building the path ran nothing, and neither did run()
    assertThat(charges).hasValue(0);

    // unsafeRun() runs it, on the thread that calls it, and a second call runs it again
    charge.unsafeRun();
    assertThat(ranOn).hasValue(caller);
    ranOn.set(null);
    charge.runSafe();
    assertThat(ranOn).hasValue(caller);
    assertThat(charges).hasValue(2);

    // toTryPath() runs it too, at once, and holds what it gave
    ranOn.set(null);
    TryPath<Integer> held = charge.toTryPath();
    assertThat(charges).hasValue(3);
    assertThat(ranOn).hasValue(caller);
    // ANCHOR_END: io
    assertThat(held.run()).isEqualTo(Try.success(3));
    assertThat(unwrapped.unsafeRunSync()).isEqualTo(4);
  }

  @Test
  @DisplayName("a step after a value on the other track never runs")
  void aStepOnTheOtherTrackNeverRuns() {
    AtomicInteger charges = new AtomicInteger();

    Path.<String, String>left("no order").map(order -> charges.incrementAndGet());
    Path.<String>nothing().map(order -> charges.incrementAndGet());
    Path.<String>failure(new IllegalStateException("no order"))
        .map(order -> charges.incrementAndGet());
    Path.<String, String>invalid("no order", Semigroups.string())
        .map(order -> charges.incrementAndGet());

    assertThat(charges).hasValue(0);
  }

  @Test
  @DisplayName("a VTaskPath runs on the caller's thread, and on a virtual thread from runAsync()")
  void vtaskPathWaitsToBeRun() {
    // ANCHOR: vtask
    AtomicInteger quotes = new AtomicInteger();
    Thread caller = Thread.currentThread();
    AtomicReference<Thread> ranOn = new AtomicReference<>();

    VTaskPath<Integer> quote =
        Path.vtask(
            () -> {
              ranOn.set(Thread.currentThread());
              return quotes.incrementAndGet();
            });
    VTask<Integer> unwrapped = quote.run();

    // Building the path ran nothing, and neither did run()
    assertThat(quotes).hasValue(0);

    // unsafeRun() and runSafe() run it on the thread that calls them, once for each call
    quote.unsafeRun();
    assertThat(ranOn).hasValue(caller);
    ranOn.set(null);
    quote.runSafe();
    assertThat(ranOn).hasValue(caller);
    assertThat(quotes).hasValue(2);

    // toTryPath() runs it too, at once, and holds what it gave
    quote.toTryPath();
    assertThat(quotes).hasValue(3);

    // runAsync() runs it on a new virtual thread
    quote.runAsync().join();
    assertThat(ranOn.get().isVirtual()).isTrue();
    assertThat(ranOn.get()).isNotEqualTo(caller);
    // ANCHOR_END: vtask
    assertThat(unwrapped.run()).isEqualTo(5);
  }

  @Test
  @DisplayName("a VResultPath waits to be run as a VTaskPath does, and gives an Either")
  void vresultPathWaitsToBeRun() {
    // ANCHOR: vresult
    AtomicInteger charges = new AtomicInteger();
    Thread caller = Thread.currentThread();
    AtomicReference<Thread> ranOn = new AtomicReference<>();

    VResultPath<String, Integer> charge =
        Path.vresultDefer(
            () -> {
              ranOn.set(Thread.currentThread());
              return Either.right(charges.incrementAndGet());
            });
    VTask<Either<String, Integer>> unwrapped = charge.run();

    // Building the path ran nothing, and neither did run()
    assertThat(charges).hasValue(0);

    // unsafeRun() runs it on the thread that calls it, and gives the Either
    Either<String, Integer> first = charge.unsafeRun();
    assertThat(first).isEqualTo(Either.right(1));
    assertThat(ranOn).hasValue(caller);

    // runAsync() runs it again, on a new virtual thread
    charge.runAsync().join();
    assertThat(charges).hasValue(2);
    assertThat(ranOn.get().isVirtual()).isTrue();
    assertThat(ranOn.get()).isNotEqualTo(caller);
    // ANCHOR_END: vresult
    assertThat(unwrapped.run()).isEqualTo(Either.right(3));
  }

  @Test
  @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  @DisplayName("a VTaskPath's zipWith and parZipWith run both paths at once, on virtual threads")
  void vtaskPathZipsRunBothAtOnce() {
    // ANCHOR: par
    Phaser bothStarted = new Phaser(2);
    AtomicReference<Thread> rateThread = new AtomicReference<>();
    AtomicReference<Thread> quoteThread = new AtomicReference<>();

    VTaskPath<Integer> rate =
        Path.vtask(
            () -> {
              rateThread.set(Thread.currentThread());
              bothStarted.arriveAndAwaitAdvance(); // returns once the other path has started too
              return 2;
            });
    VTaskPath<Integer> quote =
        Path.vtask(
            () -> {
              quoteThread.set(Thread.currentThread());
              bothStarted.arriveAndAwaitAdvance();
              return 20;
            });

    assertThat(rate.parZipWith(quote, (r, q) -> r * q).unsafeRun()).isEqualTo(40);
    assertThat(rateThread.get().isVirtual()).isTrue();
    assertThat(quoteThread.get().isVirtual()).isTrue();
    assertThat(rateThread.get()).isNotEqualTo(quoteThread.get());

    // zipWith forks in the same way
    assertThat(rate.zipWith(quote, (r, q) -> r * q).unsafeRun()).isEqualTo(40);
    // ANCHOR_END: par
    assertThat(rateThread.get().isVirtual()).isTrue();
    assertThat(quoteThread.get().isVirtual()).isTrue();
    assertThat(rateThread.get()).isNotEqualTo(quoteThread.get());
  }

  @Test
  @DisplayName("an IOPath's zipWith runs one path after the other, on the caller's thread")
  void ioPathZipWithRunsInOrder() {
    // ANCHOR: io_zip
    Thread caller = Thread.currentThread();
    List<String> events = new ArrayList<>();

    IOPath<Integer> rate =
        Path.io(
            () -> {
              events.add("rate starts");
              assertThat(Thread.currentThread()).isEqualTo(caller);
              events.add("rate ends");
              return 2;
            });
    IOPath<Integer> quote =
        Path.io(
            () -> {
              events.add("quote starts");
              assertThat(Thread.currentThread()).isEqualTo(caller);
              return 20;
            });

    assertThat(rate.zipWith(quote, (r, q) -> r * q).unsafeRun()).isEqualTo(40);
    assertThat(events).containsExactly("rate starts", "rate ends", "quote starts");
    // ANCHOR_END: io_zip
  }

  @Test
  @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  @DisplayName("an IOPath's parZipWith runs both paths at once, each on a virtual thread")
  void ioPathParZipWithRunsBothAtOnce() {
    // ANCHOR: io_par
    Phaser bothStarted = new Phaser(2);
    AtomicReference<Thread> rateThread = new AtomicReference<>();
    AtomicReference<Thread> quoteThread = new AtomicReference<>();

    IOPath<Integer> rate =
        Path.io(
            () -> {
              rateThread.set(Thread.currentThread());
              bothStarted.arriveAndAwaitAdvance(); // returns once the other path has started too
              return 2;
            });
    IOPath<Integer> quote =
        Path.io(
            () -> {
              quoteThread.set(Thread.currentThread());
              bothStarted.arriveAndAwaitAdvance();
              return 20;
            });

    assertThat(rate.parZipWith(quote, (r, q) -> r * q).unsafeRun()).isEqualTo(40);
    assertThat(rateThread.get().isVirtual()).isTrue();
    assertThat(quoteThread.get().isVirtual()).isTrue();
    // ANCHOR_END: io_par
    assertThat(rateThread.get()).isNotEqualTo(quoteThread.get());
  }
}
