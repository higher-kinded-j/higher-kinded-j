// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.foundations;

import java.util.UUID;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;

// ANCHOR: checkout_error
/** The errors that checking out an order adds to the order service's own. */
public sealed interface CheckoutError extends OrderError {

  /** The order that could not be checked out. */
  UUID orderId();

  /** The payment provider refused the charge, for the reason its code gives. */
  record PaymentDeclined(UUID orderId, String code) implements CheckoutError {}

  /** The payment provider did not answer in time, so the charge may or may not have been taken. */
  record PaymentUnavailable(UUID orderId) implements CheckoutError {}

  /** The request to check out was refused, for every fault its fields had. */
  record Rejected(UUID orderId, NonEmptyList<FieldError> faults) implements CheckoutError {}

  /** The order has been paid for already, so it is not charged again. */
  record AlreadyPaid(UUID orderId) implements CheckoutError {}

  static OrderError paymentDeclined(UUID orderId, String code) {
    return new PaymentDeclined(orderId, code);
  }

  static OrderError paymentUnavailable(UUID orderId) {
    return new PaymentUnavailable(orderId);
  }

  static OrderError rejected(UUID orderId, NonEmptyList<FieldError> faults) {
    return new Rejected(orderId, faults);
  }

  static OrderError alreadyPaid(UUID orderId) {
    return new AlreadyPaid(orderId);
  }
}
// ANCHOR_END: checkout_error
