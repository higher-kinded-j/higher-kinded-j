// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.focus;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/** Package-private helper: the label lists of optic paths, and joining two of them. */
final class Segments {

  // A view nested deeper than this is copied flat, so a lookup's cost stays bounded.
  private static final int MAX_DEPTH = 8;

  private Segments() {}

  /**
   * Joins two label lists without copying either, so a path built inline costs what a stored one
   * does.
   */
  static List<String> concat(List<String> left, List<String> right) {
    if (left.isEmpty()) {
      return right;
    }
    if (right.isEmpty()) {
      return left;
    }
    Joined joined = new Joined(left, right);
    return joined.depth > MAX_DEPTH ? List.copyOf(joined) : joined;
  }

  /** The labels as an unmodifiable list: a joined view as it is, anything else copied. */
  static List<String> immutable(List<String> segments) {
    return segments instanceof Joined ? segments : List.copyOf(segments);
  }

  private static int depth(List<String> segments) {
    return segments instanceof Joined joined ? joined.depth : 0;
  }

  /** Two unmodifiable label lists read as one. */
  private static final class Joined extends AbstractList<String> implements RandomAccess {
    private final List<String> left;
    private final List<String> right;
    private final int leftSize;
    private final int size;
    private final int depth;

    Joined(List<String> left, List<String> right) {
      this.left = left;
      this.right = right;
      this.leftSize = left.size();
      this.size = leftSize + right.size();
      this.depth = Math.max(depth(left), depth(right)) + 1;
    }

    @Override
    public String get(int index) {
      Objects.checkIndex(index, size);
      return index < leftSize ? left.get(index) : right.get(index - leftSize);
    }

    @Override
    public int size() {
      return size;
    }
  }
}
