package com.example.orders;

import java.math.BigDecimal;

public class OrderService {

  private final CustomerRepository customers;
  private final Inventory inventory;
  private final PaymentGateway payments;

  public OrderService(CustomerRepository customers, Inventory inventory, PaymentGateway payments) {
    this.customers = customers;
    this.inventory = inventory;
    this.payments = payments;
  }

  public Receipt placeOrder(String customerId, String sku, int quantity) throws OrderException {
    Customer customer = customers.findById(customerId);
    if (customer == null) {
      throw new OrderException("No customer " + customerId);
    }
    Address address = customer.address();
    if (address == null || address.country() == null) {
      throw new OrderException("No shipping country for " + customerId);
    }
    BigDecimal price = inventory.priceOf(sku);
    if (price == null) {
      throw new OrderException("Out of stock: " + sku);
    }
    if (!inventory.reserve(sku, quantity)) {
      throw new OrderException("Out of stock: " + sku);
    }
    BigDecimal total = price.multiply(BigDecimal.valueOf(quantity));
    String paymentId;
    try {
      paymentId = payments.charge(customerId, total);
    } catch (PaymentException e) {
      throw new OrderException("Payment declined: " + e.getMessage());
    }
    return new Receipt(customerId, sku, quantity, total, paymentId, address.country());
  }
}
