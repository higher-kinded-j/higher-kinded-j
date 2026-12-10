// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.test.fixtures;

import java.util.ArrayList;
import java.util.List;
import org.higherkindedj.hkt.Monoid;

/**
 * A list monoid that counts how a fold uses it. Its {@code combineAll} reads its elements once, in
 * order, into one new list, as {@code Monoids.list()} does, and counts the calls; its {@code
 * combine} counts the calls too.
 *
 * <p>A fold that combines through {@link Monoid#combineMapped} calls {@code combineAll} once and
 * {@code combine} never. One that combines one element at a time calls {@code combine} once per
 * element, copying everything gathered so far each time, and never {@code combineAll}. Create one
 * per test.
 *
 * @param <A> the type of the list's elements
 */
public final class CountingListMonoid<A> implements Monoid<List<A>> {

  private int combineCalls;
  private int combineAllCalls;

  @Override
  public List<A> empty() {
    return List.of();
  }

  @Override
  public List<A> combine(List<A> first, List<A> second) {
    combineCalls++;
    List<A> combined = new ArrayList<>(first);
    combined.addAll(second);
    return combined;
  }

  @Override
  public List<A> combineAll(Iterable<List<A>> elements) {
    combineAllCalls++;
    List<A> combined = new ArrayList<>();
    for (List<A> element : elements) {
      combined.addAll(element);
    }
    return combined;
  }

  /** How many times {@code combine} was called. */
  public int combineCalls() {
    return combineCalls;
  }

  /** How many times {@code combineAll} was called. */
  public int combineAllCalls() {
    return combineAllCalls;
  }
}
