// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.indexed.IndexedFold;

/** Compares the walk behind {@code reachable} with a recursive one over small graphs. */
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
}
