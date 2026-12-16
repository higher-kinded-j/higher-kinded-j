package com.example.quotes;

/** Neither supplier gave a quote. */
public class NoQuoteException extends RuntimeException {
  public NoQuoteException(String sku) {
    super("No quote for " + sku);
  }
}
