// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.trees;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.optics.util.Traversals;
import org.higherkindedj.optics.util.TreeTraversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Holds the claims the Tree Traversals page makes: the order each walk visits in, what a write
 * keeps, the depth each node is found at, where a lookup that loops or a depth limit ends a walk,
 * and what each rewrite from the leaves up gives.
 */
@DisplayName("the Tree Traversals page: each shape of tree, read and written")
class TreesBookTest {

  @Test
  @DisplayName("nested reads parents before children and rewrites every name in place")
  void nested() {
    TreesBook.Nested nested = TreesBook.nested();

    assertThat(nested.names())
        .containsExactly("all", "garden", "tools", "seeds", "home", "lighting");
    assertThat(
            Traversals.getAll(
                TreeTraversals.nested(CategoryNodeLenses.children())
                    .andThen(CategoryNodeLenses.name()),
                nested.shouted()))
        .containsExactly("ALL", "GARDEN", "TOOLS", "SEEDS", "HOME", "LIGHTING");
    assertThat(nested.shouted().children()).hasSize(2);
    assertThat(nested.shouted().children().getFirst().children()).hasSize(2);
  }

  @Test
  @DisplayName("nested replaces what the function does to a node's children")
  void discarded() {
    CategoryNode catalogue = TreesBook.nested().source();

    assertThat(TreesBook.discarded(catalogue)).isEqualTo(catalogue);
  }

  @Test
  @DisplayName("rows lists unordered rows depth-first, siblings in list order")
  void rows() {
    TreesBook.Listing listing = TreesBook.rows();

    assertThat(listing.depthFirst())
        .extracting(CategoryRow::code)
        .containsExactly("all", "home", "garden", "seeds", "tools");
  }

  @Test
  @DisplayName("rows treats the top of a loaded subtree as a root and writes rows back in place")
  void move() {
    TreesBook.Move move = TreesBook.move();

    assertThat(move.moved())
        .extracting(CategoryRow::code)
        .containsExactly("spades", "tools", "forks");
    assertThat(move.moved())
        .extracting(CategoryRow::ancestors)
        .containsExactly(
            List.of("all", "home", "tools"),
            List.of("all", "home"),
            List.of("all", "home", "tools"));
    assertThat(
            Traversals.getAll(
                TreeTraversals.rows(CategoryRow::code, CategoryRow::parentCode), move.source()))
        .extracting(CategoryRow::code)
        .containsExactly("tools", "spades", "forks");
    assertThat(move.moved())
        .as("a pure modify through rows gives what forList gives")
        .isEqualTo(
            Traversals.modify(
                Traversals.<CategoryRow>forList().andThen(CategoryRowLenses.ancestors()),
                ancestors ->
                    ancestors.stream().map(code -> code.equals("garden") ? "home" : code).toList(),
                move.source()));
  }

  @Test
  @DisplayName("reachable skips a step back to a visited key, and stops at its depth limit")
  void reachable() {
    TreesBook.Reached reached = TreesBook.reachable();

    assertThat(reached.everything()).containsExactly("all", "garden", "tools", "seeds", "home");
    assertThat(reached.oneStep()).containsExactly("all", "garden", "home");
  }

  @Test
  @DisplayName("transformM relabels every category, or stops at the first with no label")
  void labelled() {
    Either<String, CategoryNode> labelled = TreesBook.labelled(TreesBook.nested().source());

    assertThat(
            Traversals.getAll(
                TreeTraversals.nested(CategoryNodeLenses.children())
                    .andThen(CategoryNodeLenses.name()),
                labelled.getRight()))
        .containsExactly("Everything", "Garden", "Tools", "Seeds", "Home", "Lighting");
    assertThat(
            TreesBook.labelled(
                new CategoryNode(
                    "all",
                    List.of(
                        new CategoryNode("toys", List.of()),
                        new CategoryNode("games", List.of())))))
        .isEqualTo(Either.left("no label for toys"));
  }

  @Test
  @DisplayName("rewrite drops an archive, then joins the categories left with one child")
  void pruned() {
    assertThat(TreesBook.pruned())
        .isEqualTo(
            new CategoryNode(
                "all",
                List.of(
                    new CategoryNode("garden/tools", List.of()),
                    new CategoryNode("home/lighting", List.of()))));
  }

  @Test
  @DisplayName("nestedIndexed gives each node's depth, which indents a listing")
  void indented() {
    assertThat(TreesBook.indented(TreesBook.nested().source()))
        .containsExactly("all", "  garden", "    tools", "    seeds", "  home", "    lighting");
  }
}
