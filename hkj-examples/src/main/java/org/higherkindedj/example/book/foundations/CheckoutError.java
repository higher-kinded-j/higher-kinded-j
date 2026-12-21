// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.foundations;

import java.util.UUID;

// ANCHOR: checkout_error
/** The errors that paying for an order adds to the order service's own. */
public sealed interface CheckoutError extends OrderError {

  /** The order that could not be paid for. */
  UUID orderId();

  /** The payment provider refused the charge, for the reason its code gives. */
  record PaymentDeclined(UUID orderId, String code) implements CheckoutError {}

  /** The payment provider did not answer in time, so the charge may or may not have been taken. */
  record PaymentUnavailable(UUID orderId) implements CheckoutError {}

  static OrderError paymentDeclined(UUID orderId, String code) {
    return new PaymentDeclined(orderId, code);
  }

  static OrderError paymentUnavailable(UUID orderId) {
    return new PaymentUnavailable(orderId);
  }
}
// ANCHOR_END: checkout_error
