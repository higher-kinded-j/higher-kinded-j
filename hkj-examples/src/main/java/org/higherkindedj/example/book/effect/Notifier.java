// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import org.higherkindedj.example.book.optics.cast.EmailAddress;

// ANCHOR: notifier
/** The service that tells a customer their order is paid for: the call blocks, and may throw. */
public interface Notifier {
  void confirm(EmailAddress to, PaymentReceipt receipt) throws IOException;
}
// ANCHOR_END: notifier
