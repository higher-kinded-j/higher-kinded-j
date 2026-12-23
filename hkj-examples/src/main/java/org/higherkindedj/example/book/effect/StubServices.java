// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.math.BigDecimal;

/** The rate service and the courier that the chapter's examples and their tests call. */
public final class StubServices {

  private StubServices() {}

  /** A rate service that answers 1.17 euros to the pound. */
  public static Rates liveRates() {
    return () -> new BigDecimal("1.17");
  }

  /** A rate service that cannot be reached. */
  public static Rates ratesDown() {
    return () -> {
      throw new IOException("rates unreachable");
    };
  }

  /** A courier that quotes 3.50 for every order. */
  public static Courier courier() {
    return order -> new BigDecimal("3.50");
  }

  /** A courier that cannot be reached. */
  public static Courier courierDown() {
    return order -> {
      throw new IOException("courier unreachable");
    };
  }
}
