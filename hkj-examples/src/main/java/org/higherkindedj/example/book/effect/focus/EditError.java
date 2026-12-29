// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.focus;

import java.util.UUID;

// ANCHOR: edit_error
/** Why a change to a stored order was refused. */
public sealed interface EditError {
  record NoSuchOrder(UUID orderId) implements EditError {}

  record NoSuchLine(UUID orderId, String sku) implements EditError {}

  record BadQuantity(int quantity) implements EditError {}

  record BadEmail(String address) implements EditError {}

  // Each gives an EditError, so a chain that starts with one is typed on the whole family
  static EditError noSuchOrder(UUID orderId) {
    return new NoSuchOrder(orderId);
  }

  static EditError noSuchLine(UUID orderId, String sku) {
    return new NoSuchLine(orderId, sku);
  }

  static EditError badQuantity(int quantity) {
    return new BadQuantity(quantity);
  }

  static EditError badEmail(String address) {
    return new BadEmail(address);
  }
}
// ANCHOR_END: edit_error
