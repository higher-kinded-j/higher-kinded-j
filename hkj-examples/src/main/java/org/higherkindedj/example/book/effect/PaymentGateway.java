// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.math.BigDecimal;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.either.Either;

// ANCHOR: payment_gateway
/** The payment provider: a charge blocks until the gateway answers, and a refusal is an answer. */
public interface PaymentGateway {

  /** Takes the amount for the order. The card is charged by the time this returns a receipt. */
  Either<GatewayDeclined, PaymentReceipt> charge(Order order, BigDecimal amount);
}
// ANCHOR_END: payment_gateway
