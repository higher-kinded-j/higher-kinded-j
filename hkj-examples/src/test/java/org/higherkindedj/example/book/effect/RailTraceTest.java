// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.EffectCastTest.AMOUNT;
import static org.higherkindedj.example.book.effect.EffectCastTest.PLACED;
import static org.higherkindedj.example.book.effect.EffectCastTest.order;

import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds what a page may say of a railway that {@link RailTrace} drew. */
@DisplayName("RailTrace draws the track each step left its value on")
class RailTraceTest {

  private static EitherPath<OrderError, Order> find() {
    return Path.right(order(PLACED));
  }

  private static EitherPath<OrderError, Receipt> charge(Order order) {
    return Path.right(new Receipt(order.id(), AMOUNT, "ch_1"));
  }

  private static EitherPath<OrderError, Receipt> declined(Order order) {
    return Path.left(OrderError.paymentDeclined(order.id(), "insufficient_funds"));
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
            charge  ══● Right(Receipt)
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
                  return Path.<OrderError, Receipt>right(receipt);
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
    VResultPath<OrderError, Receipt> path =
        trace
            .observe("find", Path.<OrderError, Order>vresultRight(order(PLACED)))
            .via(
                trace.deferredStep(
                    "charge",
                    order ->
                        Path.<OrderError, Receipt>vresultLeft(
                            OrderError.paymentUnavailable(order.id()))));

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

  private static EitherPath<OrderError, Receipt> charge0(Receipt receipt) {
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

  @Test
  @DisplayName("a trace with no steps draws nothing")
  void drawsNothingForNoSteps() {
    assertThat(RailTrace.start().text()).isEmpty();
    assertThat(RailTrace.start().html()).isEmpty();
  }
}
