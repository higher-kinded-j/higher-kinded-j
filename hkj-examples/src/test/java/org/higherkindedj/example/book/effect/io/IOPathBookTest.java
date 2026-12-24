// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.io;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.io.IOPathBook.receipt;
import static org.higherkindedj.example.book.effect.io.IOPathBook.recordPayment;

import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.io.IOPathBook.Ledger;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the IOPath page makes about a write that is described, then run. */
@DisplayName("IOPath: work described now and run later")
class IOPathBookTest {

  @Test
  @DisplayName("building the path opens nothing and writes nothing")
  void doesNothingUntilRun() {
    Ledger ledger = new Ledger();

    // ANCHOR: deferred
    IOPath<Integer> write = recordPayment(ledger, receipt()).map(lines -> lines * 10);

    assertThat(ledger.opened()).isZero(); // built and mapped, and still nothing has happened
    assertThat(ledger.lines()).isEmpty();
    // ANCHOR_END: deferred
    assertThat(write.unsafeRun()).isEqualTo(10);
  }

  @Test
  @DisplayName("each run does the work again")
  void runsTheWorkOnEachRun() {
    Ledger ledger = new Ledger();
    IOPath<Integer> write = recordPayment(ledger, receipt());

    write.unsafeRun();
    write.unsafeRun();

    assertThat(ledger.lines()).hasSize(2);
    assertThat(ledger.opened()).isEqualTo(2);
  }

  @Test
  @DisplayName("bracket closes the writer when the write throws")
  void closesTheWriterWhenTheUseThrows() {
    // ANCHOR: released
    Ledger full = Ledger.full();

    assertThat(recordPayment(full, receipt()).runSafe().isFailure()).isTrue();
    assertThat(full.opened()).isEqualTo(1);
    assertThat(full.closed()).isEqualTo(1); // the writer was closed although the write threw
    // ANCHOR_END: released
  }

  @Test
  @DisplayName("zipWith joins two results when the path runs")
  void joinsTwoResults() {
    Ledger ledger = new Ledger();
    recordPayment(ledger, receipt()).unsafeRun();

    String summary =
        Path.io(() -> ledger.lines().size())
            .zipWith(
                Path.ioCallable(ledger::lastLine), (lines, line) -> lines + " lines, last: " + line)
            .unsafeRun();

    assertThat(summary).isEqualTo("1 lines, last: 00000000-0000-0000-0000-000000000001 paid 40.00");
  }

  @Test
  @DisplayName("toTryPath runs the work at once")
  void runsAtOnceOnTheWayToATryPath() {
    Ledger ledger = new Ledger();

    TryPath<Integer> ran = recordPayment(ledger, receipt()).toTryPath();

    assertThat(ledger.lines()).hasSize(1);
    assertThat(ran.getOrElse(0)).isEqualTo(1);
  }

  @Test
  @DisplayName("a handleError gives a value for every failure, so a recovery after it sees none")
  void recoversEveryFailureSoALaterRecoverySeesNone() {
    AtomicInteger later = new AtomicInteger();
    Ledger empty = new Ledger();

    String line =
        Path.ioCallable(empty::lastLine)
            .handleError(thrown -> "no payments")
            .handleErrorWith(
                thrown -> {
                  later.incrementAndGet();
                  return Path.ioPure("unreached");
                })
            .unsafeRun();

    assertThat(line).isEqualTo("no payments");
    assertThat(later).hasValue(0);
  }

  @Test
  @DisplayName("guarantee runs its action after a failure, and the failure stays")
  void runsTheGuaranteeAfterAFailure() {
    AtomicInteger cleaned = new AtomicInteger();
    Ledger empty = new Ledger();

    assertThat(
            Path.ioCallable(empty::lastLine)
                .guarantee(cleaned::incrementAndGet)
                .runSafe()
                .isFailure())
        .isTrue();
    assertThat(cleaned).hasValue(1);
  }

  @Test
  @DisplayName("ioPure refuses null, and a map that returns null fails when the path runs")
  void refusesNull() {
    // ANCHOR: nulls
    assertThatThrownBy(() -> Path.ioPure((String) null)).isInstanceOf(NullPointerException.class);

    IOPath<String> mapped = Path.ioPure("LAMP").map(sku -> (String) null);

    assertThat(mapped.runSafe().isFailure()).isTrue(); // built without complaint, fails when run
    // ANCHOR_END: nulls
  }
}
