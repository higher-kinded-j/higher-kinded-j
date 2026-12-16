package com.example.quotes;

import java.math.BigDecimal;

/** A supplier's price service. A call blocks until the supplier answers, and may throw. */
public interface QuoteSource {
  BigDecimal quote(String sku) throws Exception;
}
