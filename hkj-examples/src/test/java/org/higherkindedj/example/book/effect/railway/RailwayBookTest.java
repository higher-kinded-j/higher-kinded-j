// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.HANDLING;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.PLACED;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.SHIPPED;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.STANDARD_DELIVERY;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.bill;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.billBefore;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.order;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.orders;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.quote;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.quoting;
import static org.higherkindedj.example.book.effect.railway.RailwayBook.unreachable;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.RailTrace;
import org.higherkindedj.example.book.effect.railway.RailwayBook.Bill;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims The Railway page makes about the order service's bill. */
@DisplayName("The Railway: one bill, written with and without the two tracks")
class RailwayBookTest {

  private static final BigDecimal GOODS = new BigDecimal("40.00");
  private static final BigDecimal QUOTED = new BigDecimal("3.50");

  /** A courier that counts how often it is asked. */
  private static Courier counting(AtomicInteger asked) {
    return order -> {
      asked.incrementAndGet();
      return QUOTED;
    };
  }

  @Test
  @DisplayName("the method before reports a failure three ways: a null, a throw and a fallback")
  void theMethodBeforeReportsFailureThreeWays() {
    JpaOrders orders = orders();

    assertThat(billBefore(orders, quoting("3.50"), PLACED))
        .isEqualTo(new Bill(PLACED, GOODS, QUOTED));
    assertThat(billBefore(orders, quoting("3.50"), UNKNOWN)).isNull();
    assertThatThrownBy(() -> billBefore(orders, quoting("3.50"), SHIPPED))
        .isInstanceOf(IllegalStateException.class);
    assertThat(billBefore(orders, unreachable(), PLACED))
        .isEqualTo(new Bill(PLACED, GOODS, STANDARD_DELIVERY));
  }

  @Test
  @DisplayName("the chain gives the same bill, and a typed error where the other gave a null")
  void theChainGivesTheSameBillAndTypedErrors() {
    JpaOrders orders = orders();

    assertThatEither(bill(orders, quoting("3.50"), PLACED).run())
        .isRight()
        .hasRight(new Bill(PLACED, GOODS, QUOTED));
    assertThatEither(bill(orders, unreachable(), PLACED).run())
        .isRight()
        .hasRight(new Bill(PLACED, GOODS, STANDARD_DELIVERY));
    assertThatEither(bill(orders, quoting("3.50"), UNKNOWN).run())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThatEither(bill(orders, quoting("3.50"), SHIPPED).run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
  }

  @Test
  @DisplayName("a step after a failure does not run: the courier is not asked for a missing order")
  void stepsAfterAFailureDoNotRun() {
    AtomicInteger asked = new AtomicInteger();

    // ANCHOR: skipped
    bill(orders(), counting(asked), UNKNOWN);
    bill(orders(), counting(asked), SHIPPED);

    assertThat(asked).hasValue(0);
    // ANCHOR_END: skipped

    bill(orders(), counting(asked), PLACED);
    assertThat(asked).hasValue(1);
  }

  @Test
  @DisplayName("the page's railway is the one a missing order draws through the bill's steps")
  void drawsTheMissingOrder() {
    JpaOrders orders = orders();
    Courier courier = quoting("3.50");
    RailTrace trace = RailTrace.start();

    trace
        .observe("find", RailwayBook.find(orders, UNKNOWN))
        .via(trace.step("requireNotShipped", RailwayBook::requireNotShipped))
        .via(
            trace.step(
                "bill",
                order ->
                    Path.right(
                        new Bill(
                            order.id(),
                            RailwayBook.goods(order),
                            RailwayBook.delivery(courier, order)))));

    assertThat(trace.html())
        .as(
            "the railway The Railway page includes; if the change is intended, replace"
                + " hkj-examples/src/test/resources/golden/effect-railway-missing.html.golden"
                + " with:%n%s",
            trace.html())
        .isEqualTo(golden("effect-railway-missing.html.golden"));
  }

  @Test
  @DisplayName("recover leaves a success as it is, and puts a value in place of a failure")
  void recoverSwitchesBackToTheSuccessTrack() {
    Order order = order(PLACED, OrderStatus.NEW);

    assertThatTry(quote(unreachable(), order).run()).isFailure();
    assertThatTry(quote(unreachable(), order).recover(thrown -> STANDARD_DELIVERY).run())
        .isSuccess()
        .hasValue(STANDARD_DELIVERY);
    assertThatTry(quote(quoting("3.50"), order).recover(thrown -> STANDARD_DELIVERY).run())
        .isSuccess()
        .hasValue(QUOTED);
  }

  @Test
  @DisplayName("map is not called for a failure, and recover is not called for a success")
  void aSkippedStepsFunctionIsNotCalled() {
    Order order = order(PLACED, OrderStatus.NEW);
    AtomicInteger mapped = new AtomicInteger();
    AtomicInteger recovered = new AtomicInteger();

    RailwayBook.find(orders(), UNKNOWN)
        .map(
            found -> {
              mapped.incrementAndGet();
              return found.status();
            });
    quote(quoting("3.50"), order)
        .recover(
            thrown -> {
              recovered.incrementAndGet();
              return STANDARD_DELIVERY;
            });

    assertThat(mapped).hasValue(0);
    assertThat(recovered).hasValue(0);
  }

  @Test
  @DisplayName("checkpoint: a map above recover is skipped for a failure, and one below it runs")
  void aStepAboveRecoverIsSkipped() {
    Order order = order(PLACED, OrderStatus.NEW);
    Courier down = unreachable();

    // ANCHOR: recover_order
    TryPath<BigDecimal> handlingFirst =
        quote(down, order).map(charge -> charge.add(HANDLING)).recover(thrown -> STANDARD_DELIVERY);
    assertThatTry(handlingFirst.run()).isSuccess().hasValue(new BigDecimal("4.99"));

    TryPath<BigDecimal> recoverFirst =
        quote(down, order).recover(thrown -> STANDARD_DELIVERY).map(charge -> charge.add(HANDLING));
    assertThatTry(recoverFirst.run()).isSuccess().hasValue(new BigDecimal("6.99"));
    // ANCHOR_END: recover_order
  }

  @Test
  @DisplayName("peek sees a success and is not called for a failure")
  void peekSeesOnlyTheSuccessTrack() {
    List<String> seen = new ArrayList<>();

    RailwayBook.find(orders(), UNKNOWN).peek(found -> seen.add("found"));
    assertThat(seen).isEmpty();

    RailwayBook.find(orders(), PLACED).peek(found -> seen.add("found"));
    assertThat(seen).containsExactly("found");
  }

  @Test
  @DisplayName("fold gives one value from either track, with the failure's function first")
  void foldTakesTheFailureFirst() {
    String billed =
        bill(orders(), quoting("3.50"), PLACED)
            .fold(error -> "no bill: " + error, made -> "delivery " + made.delivery());
    String missing =
        bill(orders(), quoting("3.50"), UNKNOWN)
            .fold(error -> "no bill", made -> "delivery " + made.delivery());

    assertThat(billed).isEqualTo("delivery 3.50");
    assertThat(missing).isEqualTo("no bill");
  }

  @Test
  @DisplayName("a deferred Path asks the courier when it is run, and each time it is run")
  void aDeferredPathWaitsToBeRun() {
    AtomicInteger asked = new AtomicInteger();
    Courier courier = counting(asked);
    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: waits
    IOPath<BigDecimal> later = Path.ioCallable(() -> courier.quote(order));
    assertThat(asked).hasValue(0);

    Try<BigDecimal> first = later.runSafe();
    later.runSafe();
    assertThat(asked).hasValue(2);
    // ANCHOR_END: waits

    assertThatTry(first).isSuccess().hasValue(QUOTED);
  }

  private static String golden(String name) {
    try (InputStream in = RailwayBookTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("golden file " + name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
