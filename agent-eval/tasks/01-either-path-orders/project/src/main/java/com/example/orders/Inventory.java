package com.example.orders;

import java.math.BigDecimal;

public interface Inventory {
  /** The unit price of a product, or null when the product is unknown. */
  BigDecimal priceOf(String sku);

  /** Reserves stock, and answers false when there is not enough. */
  boolean reserve(String sku, int quantity);
}
