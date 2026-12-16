package com.example.orders;

public interface CustomerRepository {
  /** The customer with this id, or null when there is none. */
  Customer findById(String id);
}
