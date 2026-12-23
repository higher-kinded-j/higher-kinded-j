// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.forpath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.PLACED;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.SHIPPED;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.charge;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.courier;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.liveRates;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.open;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.orders;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.pay;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.payNested;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.payWhenRun;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.quote;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.ratesDown;
import static org.higherkindedj.example.book.effect.forpath.ForPathBook.total;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.forpath.ForPathBook.Confirmation;
import org.higherkindedj.example.book.effect.forpath.ForPathBook.Quote;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.tuple.Tuple2;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the ForPath page makes about the order service's pay and price steps. */
@DisplayName("ForPath: the pay step with every earlier value in scope, and the price step at once")
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class ForPathBookTest {

  private static final Confirmation PAID =
      new Confirmation("Ada", new BigDecimal("40.00"), "ch_00000000");

  @Test
  @DisplayName("the comprehension and the nested chain give the same answer for every order")
  void theComprehensionMatchesTheNestedChain() {
    JpaOrders orders = orders();

    for (UUID id : new UUID[] {PLACED, SHIPPED, UNKNOWN}) {
      assertThat(pay(orders, StubGateway.accepting(), id).run())
          .isEqualTo(payNested(orders, StubGateway.accepting(), id).run());
    }
    assertThatEither(pay(orders, StubGateway.accepting(), PLACED).run()).isRight().hasRight(PAID);
    assertThatEither(pay(orders, StubGateway.declining("insufficient_funds"), PLACED).run())
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
    assertThatEither(payNested(orders, StubGateway.declining("insufficient_funds"), PLACED).run())
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  @Test
  @DisplayName("on an EitherPath every line has run by the time the method returns")
  void anEagerComprehensionHasRunWhenItReturns() {
    StubGateway gateway = StubGateway.accepting();

    pay(orders(), gateway, PLACED);

    assertThat(gateway.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("a failed generator skips the steps after it: no charge for a shipped order")
  void aFailedGeneratorSkipsTheRest() {
    StubGateway gateway = StubGateway.accepting();

    assertThatEither(pay(orders(), gateway, SHIPPED).run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThatEither(pay(orders(), gateway, UNKNOWN).run())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(gateway.charges()).isZero();
  }

  @Test
  @DisplayName("checkpoint: the third step is given the two earlier values as one tuple")
  void theThirdStepReceivesEveryEarlierValue() {
    StubGateway gateway = StubGateway.accepting();
    AtomicReference<Object> received = new AtomicReference<>();

    // ANCHOR: third_step
    ForPath.from(open(orders(), PLACED))
        .let(order -> total(order))
        .from(
            bound -> {
              received.set(bound);
              return charge(gateway, bound._1(), bound._2());
            })
        .yield((order, amount, receipt) -> receipt);

    assertThat(received.get()).isInstanceOf(Tuple2.class);
    Tuple2<?, ?> bound = (Tuple2<?, ?>) received.get();
    assertThat(bound._1()).isInstanceOf(Order.class);
    assertThat(bound._2()).isEqualTo(new BigDecimal("40.00"));
    // ANCHOR_END: third_step
  }

  @Test
  @DisplayName("on a VResultPath the comprehension charges when it is run, once for each run")
  void aDeferredComprehensionWaitsToBeRun() {
    StubGateway gateway = StubGateway.accepting();

    // ANCHOR: waits
    VResultPath<OrderError, Confirmation> later = payWhenRun(orders(), gateway, PLACED);
    assertThat(gateway.charges()).isZero();

    later.unsafeRun();
    assertThat(gateway.charges()).isEqualTo(1);

    later.unsafeRun();
    assertThat(gateway.charges()).isEqualTo(2);
    // ANCHOR_END: waits

    assertThatEither(later.unsafeRun()).isRight().hasRight(PAID);
  }

  private static final Quote QUOTED =
      new Quote(new BigDecimal("1.17"), new BigDecimal("3.50"), new BigDecimal("50.90"));

  @Test
  @DisplayName("par() asks both services at the same time: each waits for the other to start")
  void parAsksBothServicesAtTheSameTime() {
    // ANCHOR: at_once
    CountDownLatch bothStarted = new CountDownLatch(2);
    Set<Boolean> onAVirtualThread = ConcurrentHashMap.newKeySet();
    Rates rates =
        () -> {
          onAVirtualThread.add(Thread.currentThread().isVirtual());
          awaitTheOther(bothStarted);
          return new BigDecimal("1.17");
        };
    Courier courier =
        order -> {
          onAVirtualThread.add(Thread.currentThread().isVirtual());
          awaitTheOther(bothStarted);
          return new BigDecimal("3.50");
        };

    // Run one after the other, the first call would wait for a second that never came
    assertThatTry(quote(rates, courier, order()).runSafe()).isSuccess().hasValue(QUOTED);
    assertThat(onAVirtualThread).containsExactly(true);
    // ANCHOR_END: at_once
  }

  private static void awaitTheOther(CountDownLatch bothStarted) throws IOException {
    bothStarted.countDown();
    try {
      if (!bothStarted.await(10, TimeUnit.SECONDS)) {
        throw new IOException("the other service was never asked");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
  }

  @Test
  @DisplayName("a rate service that fails cancels the courier's call, and the quote fails with it")
  void aFailedPathCancelsTheOther() {
    // ANCHOR: cancels
    CountDownLatch courierAsked = new CountDownLatch(1);
    AtomicBoolean courierInterrupted = new AtomicBoolean();
    Courier stalled =
        order -> {
          courierAsked.countDown();
          try {
            new CountDownLatch(1).await(); // an answer that never comes
          } catch (InterruptedException e) {
            courierInterrupted.set(true);
            throw new IOException(e);
          }
          return BigDecimal.ZERO;
        };
    Rates failing =
        () -> {
          awaitTheOther(courierAsked);
          throw new IOException("rates unreachable");
        };

    assertThatTry(quote(failing, stalled, order()).runSafe())
        .isFailure()
        .hasExceptionOfType(IOException.class);
    assertThat(courierInterrupted).isTrue();
    // ANCHOR_END: cancels
  }

  @Test
  @DisplayName("a par() comprehension asks nothing until it is run, and asks again on each run")
  void aParComprehensionWaitsToBeRun() {
    AtomicInteger asked = new AtomicInteger();
    Rates counting =
        () -> {
          asked.incrementAndGet();
          return new BigDecimal("1.17");
        };

    VTaskPath<Quote> later = quote(counting, courier(), order());
    assertThat(asked).hasValue(0);

    assertThatTry(later.runSafe()).isSuccess().hasValue(QUOTED);
    assertThatTry(later.runSafe()).isSuccess().hasValue(QUOTED);
    assertThat(asked).hasValue(2);
  }

  @Test
  @DisplayName("a rate service that fails fails the quote, with the exception it threw")
  void aFailedServiceFailsTheQuote() {
    assertThatTry(quote(ratesDown(), courier(), order()).runSafe())
        .isFailure()
        .hasExceptionOfType(IOException.class);
    assertThatTry(quote(liveRates(), courier(), order()).runSafe()).isSuccess().hasValue(QUOTED);
  }

  private static Order order() {
    return ForPathBook.order(PLACED, OrderStatus.NEW);
  }
}
