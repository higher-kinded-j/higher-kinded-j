package com.example.orders;

/** Thrown by a {@link PaymentGateway} that declines a charge; the message says why. */
public class PaymentException extends Exception {
  public PaymentException(String message) {
    super(message);
  }
}
