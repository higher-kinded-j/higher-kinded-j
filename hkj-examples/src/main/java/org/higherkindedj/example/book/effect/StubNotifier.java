// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.EmailAddress;

/**
 * A {@link Notifier} for the chapter's examples and their tests. It counts the notices it is asked
 * to send, so a test can say whether a customer was told.
 */
public final class StubNotifier implements Notifier {

  private final AtomicInteger asked = new AtomicInteger();
  private final boolean down;

  private StubNotifier(boolean down) {
    this.down = down;
  }

  /** A notifier that sends every notice. */
  public static StubNotifier sending() {
    return new StubNotifier(false);
  }

  /** A notifier that cannot be reached, and throws for every notice. */
  public static StubNotifier down() {
    return new StubNotifier(true);
  }

  /** How many notices this notifier has been asked to send, whether or not it sent them. */
  public int asked() {
    return asked.get();
  }

  @Override
  public void confirm(EmailAddress to, PaymentReceipt receipt) throws IOException {
    asked.incrementAndGet();
    if (down) {
      throw new IOException("mail server unreachable");
    }
  }
}
