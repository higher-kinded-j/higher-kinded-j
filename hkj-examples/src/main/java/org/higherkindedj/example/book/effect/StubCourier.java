// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.io.IOException;
import java.math.BigDecimal;

/** A {@link Courier} for the chapter's examples and their tests. */
public final class StubCourier {

  private StubCourier() {}

  /** A courier that quotes 3.50 for every order. */
  public static Courier quoting() {
    return order -> new BigDecimal("3.50");
  }

  /** A courier that cannot be reached. */
  public static Courier down() {
    return order -> {
      throw new IOException("courier unreachable");
    };
  }
}
