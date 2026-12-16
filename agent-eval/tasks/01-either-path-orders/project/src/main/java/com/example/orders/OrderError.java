package com.example.orders;

/** Why an order could not be placed. */
public sealed interface OrderError {

  record CustomerNotFound(String customerId) implements OrderError {}

  record NoShippingCountry(String customerId) implements OrderError {}

  record OutOfStock(String sku) implements OrderError {}

  record PaymentDeclined(String reason) implements OrderError {}
}
