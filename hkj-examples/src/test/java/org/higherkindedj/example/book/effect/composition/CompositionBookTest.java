// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.composition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.FIRST;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.SECOND;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.charge;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.combinedTotal;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.combinedTotalChained;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.deliveryInEuros;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.find;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.firstQuote;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.order;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.orders;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.payTraced;
import static org.higherkindedj.example.book.effect.composition.CompositionBook.quoteLogged;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the Composition Patterns page makes about joining the order service's steps. */
@DisplayName("Composition: one after another, side by side, and at the same time")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class CompositionBookTest {

  private static final Order ORDER = order(FIRST, "40.00");

  @Test
  @DisplayName("then runs its steps in order, and nothing runs until the path does")
  void runsThenStepsInOrder() {
    List<String> log = new ArrayList<>();

    IOPath<BigDecimal> quote = quoteLogged(StubCourier.quoting(), ORDER, log);

    assertThat(log).isEmpty();
    assertThat(quote.unsafeRun()).isEqualByComparingTo("3.50");
    assertThat(log).containsExactly("asking the courier", "quoted 3.50");
  }

  @Test
  @DisplayName("zipWith and the chained form give the same answer")
  void joinsTwoSearches() {
    assertThatEither(combinedTotal(orders(), FIRST, SECOND).run())
        .hasRight(new BigDecimal("65.00"));
    assertThatEither(combinedTotalChained(orders(), FIRST, SECOND).run())
        .hasRight(new BigDecimal("65.00"));
  }

  @Test
  @DisplayName("zipWith's argument has run before zipWith is called, whatever the first path holds")
  void runsTheArgumentOfZipWithEvenAfterAFailure() {
    // ANCHOR: zip_runs_both
    StubGateway gateway = StubGateway.accepting();

    EitherPath<OrderError, PaymentReceipt> paid =
        find(orders(), UNKNOWN).zipWith(charge(gateway, ORDER), (found, receipt) -> receipt);

    assertThatEither(paid.run()).hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(gateway.charges()).isEqualTo(1); // charged, for an order that was never found
    // ANCHOR_END: zip_runs_both
  }

  @Test
  @DisplayName("via does not run its step after a failure")
  void skipsAViaStepAfterAFailure() {
    // ANCHOR: via_skips
    StubGateway gateway = StubGateway.accepting();

    EitherPath<OrderError, PaymentReceipt> paid =
        find(orders(), UNKNOWN).via(found -> charge(gateway, found));

    assertThatEither(paid.run()).hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(gateway.charges()).isZero();
    // ANCHOR_END: via_skips
  }

  @Test
  @DisplayName("parZipWith makes both calls at the same time")
  void makesBothCallsAtTheSameTime() {
    // ANCHOR: at_once
    CountDownLatch rateAsked = new CountDownLatch(1);
    CountDownLatch courierAsked = new CountDownLatch(1);
    // Each service waits until the other has been asked, so one after another could not pass
    Rates rates =
        () -> {
          rateAsked.countDown();
          await(courierAsked);
          return new BigDecimal("1.17");
        };
    Courier courier =
        order -> {
          courierAsked.countDown();
          await(rateAsked);
          return new BigDecimal("3.50");
        };

    assertThat(deliveryInEuros(rates, courier, ORDER).unsafeRun()).isEqualByComparingTo("4.10");
    // ANCHOR_END: at_once
  }

  @Test
  @DisplayName("parZipWith fails when either side fails")
  void failsWhenEitherSideFails() {
    assertThat(
            deliveryInEuros(StubRates.down(), StubCourier.quoting(), ORDER).runSafe().isFailure())
        .isTrue();
  }

  @Test
  @DisplayName("a race gives the answer of the side that succeeds, when the other fails first")
  void givesTheSuccessWhenTheOtherSideFailsFirst() {
    // ANCHOR: race_failure
    CountDownLatch failed = new CountDownLatch(1);
    Courier down =
        order -> {
          failed.countDown();
          throw new IOException("courier unreachable");
        };
    Courier slow =
        order -> {
          await(failed); // answers only once the other is on its way to failing
          return new BigDecimal("3.50");
        };

    assertThat(firstQuote(down, slow, ORDER).unsafeRun()).isEqualByComparingTo("3.50");
    // ANCHOR_END: race_failure
  }

  @Test
  @DisplayName("the traced helper logs each step that succeeded, and stops at the one that failed")
  void logsEachStepThatSucceeded() {
    List<String> log = new ArrayList<>();

    payTraced(orders(), StubGateway.declining("insufficient_funds"), FIRST, log);

    assertThat(log).containsExactly("find: ok");
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("the other call never started");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
