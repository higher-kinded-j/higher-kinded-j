// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.math.BigDecimal;

// ANCHOR: rates
/** The exchange-rate service: the call blocks until it answers, and may throw. */
public interface Rates {
  BigDecimal toEuros() throws IOException;
}
// ANCHOR_END: rates
