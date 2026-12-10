// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.trees;

// ANCHOR: imports
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.util.Traversals;
import org.higherkindedj.optics.util.TreeTraversals;

// ANCHOR_END: imports

/**
 * The code shown on the book's <a
 * href="https://higher-kinded-j.github.io/latest/optics/tree_traversals.html">Tree Traversals</a>
 * page, one region for each shape a tree arrives in. The page {@code {{#include}}}s the anchored
 * regions, and {@code TreesBookTest} holds the claims the page makes about this code.
 */
public final class TreesBook {

  private TreesBook() {}

  /** The nested example's tree, the names read from it, and the tree with every name rewritten. */
  record Nested(Category source, List<String> names, Category shouted) {}

  /** The rows example's rows as the query returned them, and as the traversal lists them. */
  record Listing(List<CategoryRow> source, List<CategoryRow> depthFirst) {}

  /** The move example's subtree before and after its ancestors are rewritten. */
  record Move(List<CategoryRow> source, List<CategoryRow> moved) {}

  /** The lookup example's two reads: every category reached, and those one step from the start. */
  record Reached(List<String> everything, List<String> oneStep) {}

  static Nested nested() {
    // ANCHOR: nested
    Category catalogue =
        new Category(
            "all",
            List.of(
                new Category(
                    "garden",
                    List.of(new Category("tools", List.of()), new Category("seeds", List.of()))),
                new Category("home", List.of(new Category("lighting", List.of())))));

    Traversal<Category, String> everyName =
        TreeTraversals.nested(CategoryLenses.children()).andThen(CategoryLenses.name());

    List<String> names = Traversals.getAll(everyName, catalogue);
    // all, garden, tools, seeds, home, lighting: a parent before its children

    Category shouted = Traversals.modify(everyName, String::toUpperCase, catalogue);
    // every name in capitals, in a tree of the same shape
    // ANCHOR_END: nested
    return new Nested(catalogue, names, shouted);
  }

  static Listing rows() {
    // ANCHOR: rows
    // the rows in the order a query happened to return them
    List<CategoryRow> rows =
        List.of(
            new CategoryRow("seeds", Optional.of("garden"), List.of("all", "garden")),
            new CategoryRow("home", Optional.of("all"), List.of("all")),
            new CategoryRow("all", Optional.empty(), List.of()),
            new CategoryRow("tools", Optional.of("garden"), List.of("all", "garden")),
            new CategoryRow("garden", Optional.of("all"), List.of("all")));

    Traversal<List<CategoryRow>, CategoryRow> depthFirst =
        TreeTraversals.rows(CategoryRow::code, CategoryRow::parentCode);

    List<CategoryRow> listing = Traversals.getAll(depthFirst, rows);
    // all, home, garden, seeds, tools: each parent, then its children in the list's order
    // ANCHOR_END: rows
    return new Listing(rows, listing);
  }

  static Move move() {
    // ANCHOR: move
    // "tools" has moved from "garden" to "home"; these are the rows at and under it
    List<CategoryRow> subtree =
        List.of(
            new CategoryRow("spades", Optional.of("tools"), List.of("all", "garden", "tools")),
            new CategoryRow("tools", Optional.of("home"), List.of("all", "garden")),
            new CategoryRow("forks", Optional.of("tools"), List.of("all", "garden", "tools")));

    Traversal<List<CategoryRow>, List<String>> everyAncestry =
        TreeTraversals.rows(CategoryRow::code, CategoryRow::parentCode)
            .andThen(CategoryRowLenses.ancestors());

    List<CategoryRow> moved =
        Traversals.modify(
            everyAncestry,
            ancestors ->
                ancestors.stream().map(code -> code.equals("garden") ? "home" : code).toList(),
            subtree);
    // the same three rows in the same positions, each with "home" where "garden" was
    // ANCHOR_END: move
    return new Move(subtree, moved);
  }

  static Reached reachable() {
    // ANCHOR: reachable
    // stands in for a query; the entry for "tools" is bad data that points back up the tree
    Map<String, List<String>> childCodes =
        Map.of(
            "all", List.of("garden", "home"),
            "garden", List.of("tools", "seeds"),
            "tools", List.of("garden"));

    Fold<String, String> descendants =
        TreeTraversals.reachable(code -> code, code -> childCodes.getOrDefault(code, List.of()));

    List<String> everything = descendants.getAll("all");
    // all, garden, tools, seeds, home: the step from "tools" back to "garden" is skipped

    Fold<String, String> children =
        TreeTraversals.reachable(code -> code, code -> childCodes.getOrDefault(code, List.of()), 1);

    List<String> oneStep = children.getAll("all");
    // all, garden, home
    // ANCHOR_END: reachable
    return new Reached(everything, oneStep);
  }
}
