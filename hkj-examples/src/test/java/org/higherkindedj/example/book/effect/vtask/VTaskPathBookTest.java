// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.courier;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.liveRates;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.order;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.price;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.priceGuarded;
import static org.higherkindedj.example.book.effect.vtask.VTaskPathBook.ratesDown;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.vtask.VTaskPathBook.Price;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds the claims the VTaskPath page makes about the order service's price step. */
@DisplayName("VTaskPath: the price step, asked of two services at once")
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class VTaskPathBookTest {

  private static final Price LIVE = new Price(new BigDecimal("46.80"), new BigDecimal("4.10"));
  private static final Price CACHED = new Price(new BigDecimal("46.00"), new BigDecimal("4.03"));

  @Test
  @DisplayName("the price is the goods and the delivery, both at the live rate")
  void pricesAnOrder() {
    assertThatTry(price(liveRates(), courier(), order()).runSafe()).isSuccess().hasValue(LIVE);
  }

  @Test
  @DisplayName("the two services are asked at the same time: each waits for the other to start")
  void asksBothServicesAtTheSameTime() {
    CountDownLatch bothStarted = new CountDownLatch(2);
    Rates rates =
        () -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("1.17");
        };
    Courier courier =
        order -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("3.50");
        };

    // Run one after the other, the first call would wait ten seconds for a second that never came
    assertThatTry(price(rates, courier, order()).runSafe()).isSuccess().hasValue(LIVE);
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
  @DisplayName("a failed rate service fails the price, with the exception it threw")
  void aFailedServiceFailsThePrice() {
    assertThatTry(price(ratesDown(), courier(), order()).runSafe())
        .isFailure()
        .hasExceptionOfType(IOException.class);
  }

  @Test
  @DisplayName("the guarded price uses the stored rate when the rate service is down")
  void fallsBackToTheStoredRate() {
    assertThatTry(priceGuarded(ratesDown(), courier(), order(), Duration.ofSeconds(5)).runSafe())
        .isSuccess()
        .hasValue(CACHED);
  }

  @Test
  @DisplayName("a courier that does not answer in time fails the price with a TimeoutException")
  void aSlowCourierRunsOutOfTime() {
    CountDownLatch never = new CountDownLatch(1);
    Courier stalled =
        order -> {
          try {
            never.await();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
          }
          return BigDecimal.ONE;
        };

    // ANCHOR: time_limit
    VTaskPath<Price> slow = priceGuarded(liveRates(), stalled, order(), Duration.ofMillis(50));

    assertThatTry(slow.runSafe()).isFailure().hasExceptionOfType(TimeoutException.class);
    // ANCHOR_END: time_limit
  }

  @Test
  @DisplayName("checkpoint: two paths built and one run asks the courier once")
  void buildingAsksNothing() {
    AtomicInteger quotes = new AtomicInteger();
    Courier counting =
        order -> {
          quotes.incrementAndGet();
          return new BigDecimal("3.50");
        };

    // ANCHOR: built_twice
    VTaskPath<Price> first = price(liveRates(), counting, order());
    VTaskPath<Price> second = price(liveRates(), counting, order());
    assertThat(quotes).hasValue(0);

    first.runSafe();
    assertThat(quotes).hasValue(1);
    // ANCHOR_END: built_twice

    second.runSafe();
    second.runSafe();
    assertThat(quotes).hasValue(3);
  }

  @Test
  @DisplayName("checkpoint: runSafe holds the IOException, and unsafeRun throws it wrapped")
  void unsafeRunWrapsACheckedException() {
    // ANCHOR: run_methods
    VTaskPath<BigDecimal> rate = Path.vtask(ratesDown()::toEuros);

    assertThatTry(rate.runSafe()).isFailure().hasExceptionOfType(IOException.class);

    assertThatThrownBy(rate::unsafeRun)
        .isInstanceOf(VTaskExecutionException.class)
        .hasCauseInstanceOf(IOException.class);
    // ANCHOR_END: run_methods

    VTaskPath<BigDecimal> broken =
        Path.vtask(
            () -> {
              throw new IllegalStateException("no rate table");
            });
    assertThatThrownBy(broken::unsafeRun).isExactlyInstanceOf(IllegalStateException.class);
  }
}
