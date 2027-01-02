// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.test.fixtures;

import java.util.ArrayList;
import java.util.List;
import org.higherkindedj.hkt.Semigroup;

/**
 * A list semigroup that concatenates as {@code Semigroups.list()} does, copying both sides into a
 * new list, and counts the elements it copies.
 *
 * <p>Under {@code Validated}, a traversal that joins each failure to everything gathered so far
 * copies about n²/2 elements for {@code n} failures; one that joins them as a balanced tree copies
 * about n log<sub>2</sub>(n). Create one per test.
 *
 * @param <A> the type of the list's elements
 */
public final class CopyCountingSemigroup<A> implements Semigroup<List<A>> {

  private long copies;

  @Override
  public List<A> combine(List<A> first, List<A> second) {
    copies += first.size() + second.size();
    List<A> combined = new ArrayList<>(first.size() + second.size());
    combined.addAll(first);
    combined.addAll(second);
    return combined;
  }

  /** How many elements {@code combine} has copied so far. */
  public long copies() {
    return copies;
  }
}
