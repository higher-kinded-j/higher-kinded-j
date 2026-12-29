// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.math.BigDecimal;
import org.higherkindedj.example.book.optics.cast.Order;

// ANCHOR: courier
/** A courier's quote for an order: the call blocks until it answers, and may throw. */
public interface Courier {
  BigDecimal quote(Order order) throws IOException;
}
// ANCHOR_END: courier
