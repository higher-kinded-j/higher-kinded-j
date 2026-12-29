// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Trail")
class TrailTest {

  record Node(String name, List<Node> children) {}

  private static final Trail<String> ROOT = new Trail<>("a", null);
  private static final Trail<String> LEAF = new Trail<>("c", new Trail<>("b", ROOT));

  @Test
  @DisplayName("has depth zero and no ancestors at the root")
  void startsAtTheRoot() {
    assertThat(ROOT.depth()).isZero();
    assertThat(ROOT.ancestors()).isEmpty();
  }

  @Test
  @DisplayName("lists its ancestors from the root down, without its own node")
  void listsAncestorsRootFirst() {
    assertThat(LEAF.depth()).isEqualTo(2);
    assertThat(LEAF.ancestors()).containsExactly("a", "b");
  }

  @Test
  @DisplayName("gives an unmodifiable list of ancestors")
  void givesUnmodifiableAncestors() {
    List<String> ancestors = LEAF.ancestors();

    assertThatThrownBy(() -> ancestors.add("x")).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  @DisplayName("equals only itself, and prints its depth alone, over a deep nested record")
  void readsNoNodeToCompareOrPrint() {
    Node node = new Node("0", List.of());
    for (int level = 1; level < 50_000; level++) {
      node = new Node(String.valueOf(level), List.of(node));
    }
    Trail<Node> trail = new Trail<>(node, null);
    Trail<Node> same = new Trail<>(node, null);

    assertThat(trail.equals(trail)).isTrue();
    assertThat(trail.equals(same)).isFalse();
    assertThat(trail.hashCode()).isEqualTo(System.identityHashCode(trail));
    assertThat(trail.toString()).isEqualTo("Trail[depth=0]");
    assertThat(LEAF.toString()).isEqualTo("Trail[depth=2]");
  }

  @Test
  @DisplayName("has no public constructor")
  void hasNoPublicConstructor() {
    assertThat(Trail.class.getConstructors()).isEmpty();
  }
}
