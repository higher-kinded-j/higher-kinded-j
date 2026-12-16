package com.example.orders;

import java.math.BigDecimal;

public interface PaymentGateway {
  /** Charges the customer and returns the payment's id. */
  String charge(String customerId, BigDecimal amount) throws PaymentException;
}
