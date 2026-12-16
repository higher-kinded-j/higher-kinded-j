package com.example.orders;

import java.math.BigDecimal;

/** What a successful order returns. */
public record Receipt(
    String customerId,
    String sku,
    int quantity,
    BigDecimal total,
    String paymentId,
    String country) {}
