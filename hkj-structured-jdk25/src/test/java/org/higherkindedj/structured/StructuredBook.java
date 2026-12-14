// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.StructuredTaskScope;
import org.higherkindedj.hkt.vtask.ScopeJoiner;

/**
 * The code the book's Structured Concurrency page shows for a {@code ScopeJoiner} used with a
 * {@code StructuredTaskScope} opened by hand. The page {@code {{#include}}}s the anchored region,
 * and {@code StructuredScopeEngineTest} holds its claim.
 */
@SuppressWarnings("preview") // StructuredTaskScope is a preview API in JDK 25
final class StructuredBook {

  private StructuredBook() {}

  // ANCHOR: by_hand
  static List<BigDecimal> twoQuotesByHand(ScopeJoiner<BigDecimal, List<BigDecimal>> policy)
      throws InterruptedException {
    try (var scope = StructuredTaskScope.open(StructuredJoiners.of(policy))) {
      scope.fork(() -> new BigDecimal("7.99"));
      scope.fork(() -> new BigDecimal("6.50"));
      return scope.join();
      // [7.99, 6.50]
    }
  }
  // ANCHOR_END: by_hand
}
