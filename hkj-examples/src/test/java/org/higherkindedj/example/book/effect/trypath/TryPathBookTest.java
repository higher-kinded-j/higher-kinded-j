// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.trypath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.trypath.TryPathBook.LIST_PRICE;
import static org.higherkindedj.example.book.effect.trypath.TryPathBook.describe;
import static org.higherkindedj.example.book.effect.trypath.TryPathBook.feed;
import static org.higherkindedj.example.book.effect.trypath.TryPathBook.priceOf;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the TryPath page makes about a price read from a supplier's feed. */
@DisplayName("TryPath: a step that throws, and what catches it")
class TryPathBookTest {

  @Test
  @DisplayName("a good line gives its price")
  void readsAPrice() {
    assertThat(priceOf(feed(), "LAMP").run()).isEqualTo(Try.success(new BigDecimal("40.00")));
  }

  @Test
  @DisplayName("each step's exception is held as the failure, whichever step threw it")
  void holdsTheExceptionOfWhicheverStepThrew() {
    assertThat(failureOf(priceOf(feed(), "CHAIR"))).isInstanceOf(IOException.class);
    assertThat(failureOf(priceOf(feed(), "DESK")))
        .isInstanceOf(ArrayIndexOutOfBoundsException.class);
    assertThat(failureOf(priceOf(feed(), "RUG"))).isInstanceOf(NumberFormatException.class);
  }

  @Test
  @DisplayName("a step after a failure does not run")
  void skipsTheStepsAfterAFailure() {
    AtomicInteger calls = new AtomicInteger();

    priceOf(feed(), "CHAIR").map(price -> calls.incrementAndGet());

    assertThat(calls).hasValue(0);
  }

  @Test
  @DisplayName("a TryPath is eager: the feed is read as the chain is built, and once")
  void readsTheFeedAsTheChainIsBuilt() {
    AtomicInteger reads = new AtomicInteger();

    // ANCHOR: eager
    TryPath<BigDecimal> price =
        priceOf(
            sku -> {
              reads.incrementAndGet();
              return "LAMP,40.00";
            },
            "LAMP");

    assertThat(reads).hasValue(1); // the feed has been read, and run() has not been called
    price.run();
    price.run();
    assertThat(reads).hasValue(1); // run() hands over the Try and reads nothing
    // ANCHOR_END: eager
  }

  @Test
  @DisplayName("a recover gives a success for every failure, so a recovery after it sees none")
  void recoversEveryFailureSoALaterRecoverySeesNone() {
    AtomicInteger later = new AtomicInteger();

    // ANCHOR: narrowest_first
    TryPath<BigDecimal> price =
        priceOf(feed(), "RUG")
            .recover(thrown -> LIST_PRICE)
            .recoverWith(
                thrown -> {
                  later.incrementAndGet();
                  return Path.failure(thrown);
                });

    assertThat(price.run()).isEqualTo(Try.success(LIST_PRICE));
    assertThat(later).hasValue(0); // recover left nothing for recoverWith to see
    // ANCHOR_END: narrowest_first
  }

  @Test
  @DisplayName("a recovery that throws leaves its own failure for the recovery after it")
  void leavesAFailedRecoveryForTheNextOne() {
    TryPath<BigDecimal> price =
        priceOf(feed(), "RUG")
            .recover(
                thrown -> {
                  throw new IllegalStateException("no list price", thrown);
                })
            .recoverWith(
                thrown ->
                    thrown instanceof IllegalStateException
                        ? Path.success(LIST_PRICE)
                        : Path.failure(thrown));

    assertThat(price.run()).isEqualTo(Try.success(LIST_PRICE));
  }

  @Test
  @DisplayName("via and then hold an Error their function throws")
  void holdsAnErrorFromViaAndThen() {
    TryPath<String> line = Path.success("LAMP,40.00");

    assertThat(failureOf(line.via(text -> overflow()))).isInstanceOf(StackOverflowError.class);
    assertThat(failureOf(line.then(() -> overflow()))).isInstanceOf(StackOverflowError.class);
  }

  @Test
  @DisplayName("tryOf, attempt, map, zipWith and recover throw an Error on")
  void throwsAnErrorOnFromTheOtherSteps() {
    TryPath<String> line = Path.success("LAMP,40.00");
    TryPath<String> failed = Path.failure(new IOException("feed down"));

    assertThatThrownBy(() -> Path.tryOf(() -> overflow())).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(() -> Try.attempt(() -> overflow())).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(() -> line.map(text -> overflow())).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(() -> line.zipWith(line, (first, second) -> overflow()))
        .isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(() -> failed.recover(thrown -> overflow()))
        .isInstanceOf(StackOverflowError.class);
  }

  @Test
  @DisplayName("a null from tryOf or from map is a failure holding a NullPointerException")
  void turnsANullIntoAFailure() {
    // ANCHOR: nulls
    TryPath<String> fromSupplier = Path.tryOf(() -> (String) null);
    TryPath<String> fromMap = Path.success("LAMP").map(sku -> (String) null);

    assertThat(failureOf(fromSupplier)).isInstanceOf(NullPointerException.class);
    assertThat(failureOf(fromMap)).isInstanceOf(NullPointerException.class);
    // ANCHOR_END: nulls
  }

  @Test
  @DisplayName("Path.success refuses null")
  void refusesANullSuccess() {
    assertThatThrownBy(() -> Path.success((String) null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("describe names the exception, before and after mapException")
  void describesTheFailure() {
    assertThat(describe(priceOf(feed(), "LAMP"))).isEqualTo("price 40.00");
    assertThat(describe(priceOf(feed(), "DESK")))
        .isEqualTo("no price: ArrayIndexOutOfBoundsException");
    assertThat(describe(priceOf(feed(), "RUG"))).isEqualTo("no price: NumberFormatException");
    assertThat(describe(priceOf(feed(), "CHAIR"))).isEqualTo("no price: IOException");
    assertThat(describe(priceOf(feed(), "RUG").mapException(IllegalStateException::new)))
        .isEqualTo("no price: IllegalStateException");
  }

  private static <T> T overflow() {
    throw new StackOverflowError();
  }

  private static Throwable failureOf(TryPath<?> path) {
    return path.fold(thrown -> thrown, value -> null);
  }
}
