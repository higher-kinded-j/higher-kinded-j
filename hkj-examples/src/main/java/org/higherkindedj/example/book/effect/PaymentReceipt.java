// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.math.BigDecimal;
import java.util.UUID;

/** What the payment gateway gives back for a charge it took. */
public record PaymentReceipt(UUID orderId, BigDecimal amount, String reference) {}
