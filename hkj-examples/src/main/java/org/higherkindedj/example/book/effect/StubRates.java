// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.math.BigDecimal;

/** A {@link Rates} for the chapter's examples and their tests. */
public final class StubRates {

  private StubRates() {}

  /** A rate service that answers 1.17 euros to the pound. */
  public static Rates live() {
    return () -> new BigDecimal("1.17");
  }

  /** A rate service that cannot be reached. */
  public static Rates down() {
    return () -> {
      throw new IOException("rates unreachable");
    };
  }
}
