// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.io;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.UUID;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The code the IOPath page shows: a payment written to the order service's ledger, described first
 * and run later, and each operation the page lists. {@code IOPathBookTest} holds the claims the
 * page makes, and the book's output gate runs {@link #main} against the comments in the regions.
 */
public final class IOPathBook {

  private IOPathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");

  /** The ledger of payments taken. It counts the writers it opens and closes, for the tests. */
  static final class Ledger {
    private final List<String> lines = new ArrayList<>();
    private int opened;
    private int closed;
    private boolean full;

    LedgerWriter open() {
      opened++;
      return new LedgerWriter(this);
    }

    /** A ledger whose writers refuse every line. */
    static Ledger full() {
      Ledger ledger = new Ledger();
      ledger.full = true;
      return ledger;
    }

    /** Reads the ledger's last line, as a call over the network would: it may throw. */
    String lastLine() throws IOException {
      if (lines.isEmpty()) {
        throw new IOException("ledger is empty");
      }
      return lines.getLast();
    }

    List<String> lines() {
      return List.copyOf(lines);
    }

    int opened() {
      return opened;
    }

    int closed() {
      return closed;
    }
  }

  /** A writer on the ledger, to be closed when the write is done. */
  record LedgerWriter(Ledger ledger) {

    /** Adds a line, and gives the number of lines the ledger then holds. */
    int append(String line) {
      if (ledger.full) {
        throw new IllegalStateException("ledger is full");
      }
      ledger.lines.add(line);
      return ledger.lines.size();
    }

    void close() {
      ledger.closed++;
    }
  }

  // ANCHOR: record
  // Describes the write. No writer is opened, and no line written, until the path is run
  static IOPath<Integer> recordPayment(Ledger ledger, PaymentReceipt receipt) {
    return IOPath.bracket(
        ledger::open,
        writer -> writer.append(receipt.orderId() + " paid " + receipt.amount()),
        LedgerWriter::close);
  }

  // ANCHOR_END: record

  static PaymentReceipt receipt() {
    return new PaymentReceipt(PLACED, new BigDecimal("40.00"), "ch_00000000");
  }

  public static void main(String[] args) {
    Ledger ledger = new Ledger();
    PaymentReceipt receipt = receipt();

    // ANCHOR: outcomes
    IOPath<Integer> write = recordPayment(ledger, receipt);
    int linesBeforeRunning = ledger.lines().size();
    // 0
    int afterOneRun = write.unsafeRun();
    // 1
    int afterTwoRuns = write.unsafeRun(); // each run does the work again
    // 2
    // ANCHOR_END: outcomes
    System.out.println(linesBeforeRunning);
    System.out.println(afterOneRun);
    System.out.println(afterTwoRuns);

    // ANCHOR: creation
    // A value that is already there: no work to do
    IOPath<Integer> pure = Path.ioPure(42);

    // Work to do when the path runs
    IOPath<Integer> count = Path.io(() -> ledger.lines().size());

    // Work that may throw a checked exception
    IOPath<String> last = Path.ioCallable(ledger::lastLine);

    // Work with nothing to return, which gives Unit
    IOPath<Unit> marked = Path.ioRunnable(() -> ledger.open().close());

    // From an IO that a method already returned
    IOPath<Integer> wrapped = Path.ioPath(IO.delay(() -> ledger.lines().size()));
    // ANCHOR_END: creation

    // ANCHOR: core
    // Each of these builds a longer description. None of them runs anything
    IOPath<String> shout = last.map(String::toUpperCase);
    IOPath<Integer> writeThenCount = write.via(written -> count);
    IOPath<String> both = count.zipWith(last, (lines, line) -> lines + " lines, last: " + line);
    IOPath<Integer> markThenCount = marked.then(() -> count);
    // ANCHOR_END: core

    // ANCHOR: execution
    // Run it, and let a failure be thrown
    String summary = both.unsafeRun();
    // 2 lines, last: 00000000-0000-0000-0000-000000000001 paid 40.00

    // Run it, and hold a failure as a Try
    Try<String> held = Path.ioCallable(new Ledger()::lastLine).runSafe();

    // Run it now, and carry the result on as a TryPath
    TryPath<Integer> ranAtOnce = writeThenCount.toTryPath();
    // ANCHOR_END: execution
    System.out.println(summary);
    System.out.println(held.isFailure() + " " + ranAtOnce.run());

    Ledger empty = new Ledger();

    // ANCHOR: errors
    // handleError puts a value in place of a failure
    String orNone =
        Path.ioCallable(empty::lastLine).handleError(thrown -> "no payments").unsafeRun();
    // no payments

    // handleErrorWith runs another IOPath in place of the failure
    String fromOther =
        Path.ioCallable(empty::lastLine)
            .handleErrorWith(thrown -> Path.ioCallable(ledger::lastLine))
            .unsafeRun();

    // guarantee runs its action whatever happens; a failure stays a failure
    Try<String> stillFailed =
        Path.ioCallable(empty::lastLine).guarantee(() -> empty.open().close()).runSafe();
    // ANCHOR_END: errors
    System.out.println(orNone);
    System.out.println(fromOther.endsWith("paid 40.00") + " " + stillFailed.isFailure());

    // ANCHOR: with_resource
    // For an AutoCloseable: close() is called when the use is done, or has thrown
    IOPath<String> firstWord =
        IOPath.withResource(() -> new Scanner(summary), scanner -> scanner.next());
    // ANCHOR_END: with_resource
    System.out.println(firstWord.unsafeRun());
    System.out.println(
        pure.unsafeRun()
            + " "
            + wrapped.unsafeRun()
            + " "
            + shout.unsafeRun().length()
            + " "
            + markThenCount.unsafeRun());
  }
}
