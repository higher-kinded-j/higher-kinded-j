// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.indexed.IndexedFold;
import org.higherkindedj.optics.util.TreeTraversalsTest.Category;

/**
 * Compares the walk behind {@code reachable} with a recursive one over small graphs, and {@code
 * transformM} and {@code rewrite} with what they rewrite over small trees.
 */
class TreeTraversalsPropertyTest {

  /** Lists each node's children, which may repeat, loop back or be shared. */
  @Provide
  Arbitrary<List<List<Integer>>> graphs() {
    return Arbitraries.integers()
        .between(1, 8)
        .flatMap(
            size ->
                Arbitraries.integers()
                    .between(0, size - 1)
                    .list()
                    .ofMaxSize(3)
                    .list()
                    .ofSize(size));
  }

  /** A node as the recursive walk found it, with the lookups made before it was handed out. */
  private record Visit(int node, List<Integer> ancestors, List<Integer> lookedUp) {}

  private static void walk(
      List<List<Integer>> graph,
      int maxDepth,
      int node,
      List<Integer> ancestors,
      Set<Integer> visited,
      List<Integer> lookedUp,
      List<Visit> visits) {
    if (!visited.add(node)) {
      return;
    }
    visits.add(new Visit(node, ancestors, List.copyOf(lookedUp)));
    if (ancestors.size() < maxDepth) {
      lookedUp.add(node);
      List<Integer> below = new ArrayList<>(ancestors);
      below.add(node);
      for (int child : graph.get(node)) {
        walk(graph, maxDepth, child, below, visited, lookedUp, visits);
      }
    }
  }

  @Property(tries = 50)
  @Label("reachable visits, trails and looks up as a recursive walk does")
  void walksAsARecursiveWalkDoes(
      @ForAll("graphs") List<List<Integer>> graph, @ForAll @IntRange(max = 8) int maxDepth) {
    List<Visit> visits = new ArrayList<>();
    List<Integer> allLookups = new ArrayList<>();
    walk(graph, maxDepth, 0, List.of(), new HashSet<>(), allLookups, visits);
    List<Integer> nodes = visits.stream().map(Visit::node).toList();

    List<Integer> lookedUp = new ArrayList<>();
    Function<Integer, List<Integer>> children =
        node -> {
          lookedUp.add(node);
          return graph.get(node);
        };
    Fold<Integer, Integer> plain = TreeTraversals.reachable(children, maxDepth);
    IndexedFold<Trail<Integer>, Integer, Integer> indexed =
        TreeTraversals.reachableIndexed(children, maxDepth);

    assertThat(plain.getAll(0)).isEqualTo(nodes);
    assertThat(lookedUp).isEqualTo(allLookups);

    lookedUp.clear();
    assertThat(indexed.toIndexedList(0))
        .extracting(found -> found.second(), found -> found.first().ancestors())
        .containsExactlyElementsOf(
            visits.stream().map(visit -> tuple(visit.node(), visit.ancestors())).toList());
    assertThat(lookedUp).isEqualTo(allLookups);

    for (Visit visit : visits) {
      lookedUp.clear();
      assertThat(plain.exists(node -> node == visit.node(), 0)).isTrue();
      assertThat(lookedUp).isEqualTo(visit.lookedUp());

      lookedUp.clear();
      assertThat(indexed.exists(node -> node == visit.node(), 0)).isTrue();
      assertThat(lookedUp).isEqualTo(visit.lookedUp());
    }
  }

  private static final Lens<Category, List<Category>> CHILDREN =
      Lens.of(Category::children, (category, kids) -> new Category(category.name(), kids));

  /** Trees at most four levels deep, each node named by a number below twelve. */
  @Provide
  Arbitrary<Category> trees() {
    return trees(3);
  }

  private static Arbitrary<Category> trees(int below) {
    Arbitrary<List<Category>> kids =
        below == 0 ? Arbitraries.just(List.of()) : trees(below - 1).list().ofMaxSize(3);
    return Combinators.combine(Arbitraries.integers().between(0, 11).map(String::valueOf), kids)
        .as(Category::new);
  }

  @Property
  @Label("transformM under Id rewrites as transform does")
  void transformMRewritesAsTransformDoes(@ForAll("trees") Category tree) {
    Function<Category, Category> reshape =
        category -> {
          int value = Integer.parseInt(category.name()) + category.children().size();
          List<Category> kids = new ArrayList<>(category.children());
          if (value % 5 == 0 && !kids.isEmpty()) {
            kids.removeFirst();
          }
          if (value % 3 == 0) {
            kids.add(Category.leaf("new" + value));
          }
          return new Category(
              value + String.join(",", kids.stream().map(Category::name).toList()), kids);
        };
    Category result =
        ID.unwrap(
            TreeTraversals.transformM(
                CHILDREN, category -> Id.of(reshape.apply(category)), tree, IdMonad.instance()));

    assertThat(result).isEqualTo(TreeTraversals.transform(CHILDREN, reshape, tree));
  }

  /** Lowers a node's number each time it fires, so it cannot fire for ever. */
  private static Optional<Category> countDown(Category category) {
    int value = Integer.parseInt(category.name());
    if (value <= 0) {
      return Optional.empty();
    }
    if (value % 5 == 1 && !category.children().isEmpty()) {
      return Optional.of(category.children().getFirst());
    }
    List<Category> kids = new ArrayList<>(category.children());
    if (value % 3 == 0) {
      kids.add(Category.leaf(String.valueOf(value - 1)));
    }
    return Optional.of(new Category(String.valueOf(value - 1 - value % 2), kids));
  }

  private static Category reference(Category category) {
    Category below =
        new Category(
            category.name(),
            category.children().stream().map(TreeTraversalsPropertyTest::reference).toList());
    return countDown(below).map(TreeTraversalsPropertyTest::reference).orElse(below);
  }

  @Property
  @Label("rewrite gives what the recursive definition gives")
  void rewritesAsARecursiveRewriteDoes(@ForAll("trees") Category tree) {
    assertThat(TreeTraversals.rewrite(CHILDREN, TreeTraversalsPropertyTest::countDown, tree))
        .isEqualTo(reference(tree));
  }
}
