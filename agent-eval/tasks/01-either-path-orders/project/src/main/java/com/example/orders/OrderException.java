package com.example.orders;

/** Thrown by {@link OrderService#placeOrder} when an order cannot be placed. */
public class OrderException extends Exception {
  public OrderException(String message) {
    super(message);
  }
}
