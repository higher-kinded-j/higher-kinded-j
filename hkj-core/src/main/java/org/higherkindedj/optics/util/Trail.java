// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Where a tree walk found a node: how deep, and under which ancestors. It is the index of {@link
 * TreeTraversals#nestedIndexed}, {@link TreeTraversals#rowsIndexed} and {@link
 * TreeTraversals#reachableIndexed}, which make one for each node they visit.
 *
 * <p>The node a walk starts from has depth zero and no ancestors. A modify does not change a trail:
 * its ancestors are the nodes as they were before the modify.
 *
 * <p>{@link #depth()} reads a field. {@link #ancestors()} builds its list on each call, so calling
 * it for every node of a deep chain takes time quadratic in the chain's length.
 *
 * <p>{@code equals} and {@code hashCode} are {@code Object}'s, so a trail equals only itself: to
 * compare two, compare what {@code depth()} and {@code ancestors()} give. {@code toString} gives
 * the depth alone. A nested record's own methods walk down its children, so methods here that
 * called them could overflow the stack on a deep tree.
 *
 * @param <A> The node type.
 */
@NullMarked
public final class Trail<A> {

  private final A node;
  private final @Nullable Trail<A> parent;
  private final int depth;

  /**
   * Creates the trail of a node found under a parent, or where a walk starts.
   *
   * @param node The node the walk found.
   * @param parent The trail of the node's parent, or null where the walk starts.
   */
  Trail(final A node, final @Nullable Trail<A> parent) {
    this.node = node;
    this.parent = parent;
    this.depth = parent == null ? 0 : parent.depth + 1;
  }

  /**
   * Gives the number of steps from the node the walk started at.
   *
   * @return The depth, zero for the node the walk started at.
   */
  public int depth() {
    return depth;
  }

  /**
   * Lists the nodes above this one, from the root down to the parent, as they were before any
   * modify. The list is built on each call, in time linear in the depth.
   *
   * @return An unmodifiable list of the ancestors, empty for the node the walk started at.
   */
  public List<A> ancestors() {
    final List<A> ancestors = new ArrayList<>(depth);
    for (Trail<A> above = parent; above != null; above = above.parent) {
      ancestors.add(above.node);
    }
    Collections.reverse(ancestors);
    return Collections.unmodifiableList(ancestors);
  }

  /** Gives the node this trail leads to, for the walk that made it. */
  A node() {
    return node;
  }

  @Override
  public String toString() {
    return "Trail[depth=" + depth + "]";
  }
}
