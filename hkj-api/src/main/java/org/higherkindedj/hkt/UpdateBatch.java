// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * Updates applied one after another, as the {@code combineAll} of {@link Monoids#update()} gives
 * them.
 *
 * <p>A batch may hold batches, and those hold others. All of them are applied by one loop, so the
 * depth of the call stack grows neither with the number of updates nor with how deeply the batches
 * are nested.
 *
 * <p>A class and not a record, since updates compare by identity.
 *
 * @param <S> the type of the value being updated
 */
final class UpdateBatch<S> implements Update<S> {

  private final List<Update<S>> updates;
  private final boolean holdsBatches;

  /**
   * Creates a batch of the given updates.
   *
   * @param updates the updates in the order they apply; copied
   */
  UpdateBatch(List<Update<S>> updates) {
    this.updates = List.copyOf(updates);
    this.holdsBatches = this.updates.stream().anyMatch(UpdateBatch.class::isInstance);
  }

  @Override
  public S apply(S source) {
    return holdsBatches ? applyNested(source) : applyEach(source);
  }

  private S applyEach(S source) {
    S result = source;
    for (Update<S> update : updates) {
      result = update.apply(result);
    }
    return result;
  }

  /** Applies the updates in order, keeping the batches it is inside on a stack of its own. */
  private S applyNested(S source) {
    S result = source;
    Deque<Iterator<Update<S>>> open = new ArrayDeque<>();
    open.push(updates.iterator());
    while (!open.isEmpty()) {
      Iterator<Update<S>> innermost = open.getFirst();
      if (!innermost.hasNext()) {
        open.pop();
        continue;
      }
      Update<S> next = innermost.next();
      if (next instanceof UpdateBatch<S> batch) {
        open.push(batch.updates.iterator());
      } else {
        result = next.apply(result);
      }
    }
    return result;
  }
}
