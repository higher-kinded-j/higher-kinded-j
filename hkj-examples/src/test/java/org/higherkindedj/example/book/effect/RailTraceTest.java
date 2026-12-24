// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.EffectCastTest.AMOUNT;
import static org.higherkindedj.example.book.effect.EffectCastTest.PLACED;
import static org.higherkindedj.example.book.effect.EffectCastTest.order;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Holds what a page may say of a railway that {@link RailTrace} drew. */
@DisplayName("RailTrace draws the track each step left its value on")
class RailTraceTest {

  private static EitherPath<OrderError, Order> find() {
    return Path.right(order(PLACED));
  }

  private static EitherPath<OrderError, PaymentReceipt> charge(Order order) {
    return Path.right(new PaymentReceipt(order.id(), AMOUNT, "ch_1"));
  }

  private static EitherPath<OrderError, PaymentReceipt> declined(Order order) {
    return Path.left(CheckoutError.paymentDeclined(order.id(), "insufficient_funds"));
  }

  @Test
  @DisplayName("every step on the success track is drawn there, with the type it gave")
  void drawsTheSuccessTrack() {
    RailTrace trace = RailTrace.start();

    trace.observe("find", find()).via(trace.step("charge", RailTraceTest::charge));

    assertThat(trace.text())
        .isEqualTo(
            """
            find    ══● Right(Order)
            charge  ══● Right(PaymentReceipt)
            """);
  }

  @Test
  @DisplayName("a failing step is drawn on the failure track, and the steps after it as skipped")
  void drawsAFailureAndTheStepsItSkips() {
    RailTrace trace = RailTrace.start();
    AtomicInteger notices = new AtomicInteger();

    trace
        .observe("find", find())
        .via(trace.step("charge", RailTraceTest::declined))
        .via(
            trace.step(
                "notify",
                receipt -> {
                  notices.incrementAndGet();
                  return Path.<OrderError, PaymentReceipt>right(receipt);
                }));

    assertThat(trace.text())
        .isEqualTo(
            """
            find    ══● Right(Order)
            charge  ──● Left(PaymentDeclined)
            notify  ──  skipped
            """);
    assertThat(notices).hasValue(0);
  }

  @Test
  @DisplayName("a step named ahead is drawn as skipped when the run never reaches it")
  void drawsAnExpectedStepTheRunNeverReaches() {
    RailTrace trace = RailTrace.start().expecting("find", "charge", "notify");

    trace
        .observe("find", find())
        .via(order -> trace.observe("charge", RailTraceTest.declined(order)))
        .via(receipt -> trace.observe("notify", Path.<OrderError, PaymentReceipt>right(receipt)));

    assertThat(trace.text())
        .isEqualTo(
            """
            find    ══● Right(Order)
            charge  ──● Left(PaymentDeclined)
            notify  ──  skipped
            """);
  }

  @Test
  @DisplayName("a step is expected only once")
  void refusesAStepExpectedTwice() {
    assertThatThrownBy(() -> RailTrace.start().expecting("find", "find"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("already expects a step named find");

    RailTrace trace = RailTrace.start().expecting("find");

    assertThatThrownBy(() -> trace.expecting("find"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("already expects a step named find");
  }

  @Test
  @DisplayName("a step named ahead is still named only once")
  void refusesAStepExpectedAndThenNamedTwice() {
    RailTrace trace = RailTrace.start().expecting("find");
    trace.observe("find", find());

    assertThatThrownBy(() -> trace.observe("find", find()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("already has a step named find");
  }

  @Test
  @DisplayName("a path observed after a recovery is drawn back on the success track")
  void drawsARecovery() {
    RailTrace trace = RailTrace.start();
    EitherPath<OrderError, Order> missing = Path.left(OrderError.notFound(PLACED));

    trace.observe("recover", trace.observe("find", missing).recover(error -> order(PLACED)));

    assertThat(trace.text())
        .isEqualTo(
            """
            find     ──● Left(NotFound)
            recover  ══● Right(Order)
            """);
  }

  @Test
  @DisplayName("a VResultPath's steps are skipped until the path runs, and marked once it has")
  void marksADeferredPathWhenItRuns() {
    RailTrace trace = RailTrace.start();
    VResultPath<OrderError, PaymentReceipt> path =
        trace
            .observe("find", Path.<OrderError, Order>vresultRight(order(PLACED)))
            .via(
                trace.stepWhenRun(
                    "charge",
                    order ->
                        Path.<OrderError, PaymentReceipt>vresultLeft(
                            CheckoutError.paymentUnavailable(order.id()))));

    assertThat(trace.text())
        .isEqualTo(
            """
            find    ──  skipped
            charge  ──  skipped
            """);

    path.run().run();

    assertThat(trace.text())
        .isEqualTo(
            """
            find    ══● Right(Order)
            charge  ──● Left(PaymentUnavailable)
            """);
  }

  @Test
  @DisplayName(
      "a step that throws is drawn as having thrown, and the exception still reaches the caller")
  void drawsAStepThatThrows() {
    RailTrace eager = RailTrace.start();
    EitherPath<OrderError, Order> found = eager.observe("find", find());

    assertThatThrownBy(
            () ->
                found.via(
                    eager.<OrderError, Order, PaymentReceipt>step(
                        "charge",
                        order -> {
                          throw new IllegalStateException("the gateway's client broke");
                        })))
        .isInstanceOf(IllegalStateException.class);
    assertThat(eager.text())
        .isEqualTo(
            """
            find    \u2550\u2550\u25CF Right(Order)
            charge  \u2500\u2500\u25CF threw IllegalStateException
            """);

    RailTrace whenRun = RailTrace.start();
    VResultPath<OrderError, BigDecimal> quoted =
        whenRun
            .observe("find", Path.<OrderError, Order>vresultRight(order(PLACED)))
            .via(
                whenRun.stepWhenRun(
                    "quote",
                    order ->
                        Path.<OrderError, BigDecimal>vresult(
                            VTask.fail(new IOException("the courier is down")))))
            .via(whenRun.stepWhenRun("save", Path::vresultRight));

    assertThat(quoted.run().runSafe().isFailure()).isTrue();
    assertThat(whenRun.text())
        .isEqualTo(
            """
            find   \u2550\u2550\u25CF Right(Order)
            quote  \u2500\u2500\u25CF threw IOException
            save   \u2500\u2500  skipped
            """);
  }

  @Test
  @DisplayName("a step whose function throws an Error is drawn as having thrown it")
  void drawsAStepWhoseFunctionThrowsAnError() {
    AssertionError broken = new AssertionError("a stub was not set up");

    RailTrace eager = RailTrace.start();
    EitherPath<OrderError, Order> found = eager.observe("find", find());
    assertThatThrownBy(
            () ->
                found.via(
                    eager.<OrderError, Order, PaymentReceipt>step(
                        "charge",
                        order -> {
                          throw broken;
                        })))
        .isSameAs(broken);

    RailTrace whenRun = RailTrace.start();
    VResultPath<OrderError, PaymentReceipt> charged =
        whenRun
            .observe("find", Path.<OrderError, Order>vresultRight(order(PLACED)))
            .via(
                whenRun.stepWhenRun(
                    "charge",
                    order -> {
                      throw broken;
                    }));
    assertThatThrownBy(() -> charged.run().run()).isSameAs(broken);

    assertThat(List.of(eager.text(), whenRun.text()))
        .containsOnly(
            """
            find    ══● Right(Order)
            charge  ──● threw AssertionError
            """);
  }

  @Test
  @DisplayName(
      "a step an interrupt stops is drawn as having thrown, and the interrupt still stands")
  void drawsAnInterruptedStep() {
    InterruptedException stop = new InterruptedException("the caller gave up");
    VResultPath<OrderError, Order> stopped = Path.vresult(VTask.fail(stop));

    RailTrace observed = RailTrace.start();
    assertInterruptedBy(stop, observed.observe("find", stopped));
    assertThat(observed.text()).isEqualTo("find  ──● threw InterruptedException\n");

    RailTrace step = RailTrace.start();
    assertInterruptedBy(
        stop,
        step.observe("find", Path.<OrderError, Order>vresultRight(order(PLACED)))
            .via(step.stepWhenRun("charge", order -> stopped))
            .via(step.stepWhenRun("save", Path::vresultRight)));
    assertThat(step.text())
        .isEqualTo(
            """
            find    ══● Right(Order)
            charge  ──● threw InterruptedException
            save    ──  skipped
            """);
  }

  /** The path fails with that very exception, and leaves the thread's interrupt status set. */
  private static void assertInterruptedBy(
      InterruptedException stop, VResultPath<OrderError, Order> path) {
    Try<Either<OrderError, Order>> outcome = path.run().runSafe();
    boolean interrupted = Thread.interrupted(); // read and cleared, so no later test sees it

    assertThat(interrupted).isTrue();
    assertThat(outcome).isEqualTo(Try.failure(stop));
  }

  @Test
  @DisplayName("a time limit's Left is drawn when the path withTimeout returns is the one observed")
  @Timeout(value = 5, unit = TimeUnit.SECONDS)
  void drawsATimeLimit() {
    RailTrace trace = RailTrace.start();
    StubGateway gateway = StubGateway.stalled(new CountDownLatch(1));
    Order order = order(PLACED);
    VResultPath<OrderError, PaymentReceipt> pay =
        Path.<OrderError, PaymentReceipt>vresultDefer(
                () ->
                    gateway
                        .charge(order, AMOUNT)
                        .mapLeft(refused -> CheckoutError.paymentDeclined(PLACED, refused.code())))
            .withTimeout(Duration.ofMillis(20), () -> CheckoutError.paymentUnavailable(PLACED));

    trace.observe("pay", pay).run().run();

    assertThat(trace.text()).isEqualTo("pay  \u2500\u2500\u25CF Left(PaymentUnavailable)\n");
  }

  @Test
  @DisplayName("a collection is drawn as List, Set or Map, and a lambda as value")
  void drawsACollectionByItsInterface() {
    RailTrace trace = RailTrace.start();
    Runnable lambda = () -> {};

    trace.observe("list", Path.<OrderError, List<String>>right(List.of("a", "b", "c")));
    trace.observe("set", Path.<OrderError, Set<String>>right(Set.of("a")));
    trace.observe("map", Path.<OrderError, Map<String, String>>right(Map.of("a", "b")));
    trace.observe("lambda", Path.<OrderError, Runnable>right(lambda));

    assertThat(trace.text())
        .isEqualTo(
            """
            list    \u2550\u2550\u25CF Right(List)
            set     \u2550\u2550\u25CF Right(Set)
            map     \u2550\u2550\u25CF Right(Map)
            lambda  \u2550\u2550\u25CF Right(value)
            """);
  }

  @Test
  @DisplayName("steps marked from many threads are all drawn")
  @Timeout(value = 5, unit = TimeUnit.SECONDS)
  void marksFromManyThreads() throws Exception {
    RailTrace trace = RailTrace.start();
    List<VResultPath<OrderError, Order>> paths = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      paths.add(trace.observe("step" + i, Path.<OrderError, Order>vresultRight(order(PLACED))));
    }

    List<Thread> threads = new ArrayList<>();
    for (int i = paths.size() - 1; i >= 0; i--) {
      VResultPath<OrderError, Order> path = paths.get(i);
      threads.add(Thread.ofVirtual().start(() -> path.run().run()));
    }
    for (Thread thread : threads) {
      thread.join();
    }

    assertThat(trace.text().lines()).hasSize(20).allMatch(line -> line.endsWith("Right(Order)"));
  }

  @Test
  @DisplayName("the page form puts each track in a span that takes the theme's colour")
  void drawsThePageForm() {
    RailTrace trace = RailTrace.start();

    trace
        .observe("find", find())
        .via(trace.step("charge", RailTraceTest::declined))
        .via(trace.step("save & notify", RailTraceTest::charge0));

    assertThat(trace.html())
        .isEqualTo(
            """
            find           <span class="hkj-rail-ok">══● Right(Order)</span>
            charge         <span class="hkj-rail-err">──● Left(PaymentDeclined)</span>
            save &amp; notify  <span class="hkj-rail-err">──  skipped</span>
            """);
  }

  private static EitherPath<OrderError, PaymentReceipt> charge0(PaymentReceipt receipt) {
    return Path.right(receipt);
  }

  @Test
  @DisplayName("a line wider than a page's railway may be is refused, in both forms")
  void refusesALineThatIsTooWide() {
    RailTrace trace = RailTrace.start();
    trace.observe("a step whose name alone fills the railway", find());

    assertThatThrownBy(trace::text)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageStartingWith("a railway line is at most 44 columns, and this one is 59: ");
    assertThatThrownBy(trace::html).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("a step needs a name, and a name is used once")
  void refusesABlankOrRepeatedName() {
    RailTrace trace = RailTrace.start();
    trace.observe("find", find());

    assertThatThrownBy(() -> trace.observe(" ", find()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("a step needs a name");
    assertThatThrownBy(() -> trace.step("find", RailTraceTest::charge))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("the trace already has a step named find");
  }

  @ParameterizedTest
  @ValueSource(strings = {"find\nsave", "find\n", "find\r\nsave", "find\rsave", "find\u2028save"})
  @DisplayName("a name that would break a step's line in two is refused")
  void refusesANameOfMoreThanOneLine(String name) {
    RailTrace trace = RailTrace.start();

    assertThatThrownBy(() -> trace.observe(name, find()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("a step's name is one line, as its drawing is");
    assertThat(trace.text()).isEmpty();
  }

  @Test
  @DisplayName("a trace with no steps draws nothing")
  void drawsNothingForNoSteps() {
    assertThat(RailTrace.start().text()).isEmpty();
    assertThat(RailTrace.start().html()).isEmpty();
  }
}
