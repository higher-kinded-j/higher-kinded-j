// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.util.TreeTraversals;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * JMH benchmarks for a fold from {@link TreeTraversals#reachable} when nothing fails and nothing
 * copies (#2045), over a binary tree of {@code size} nodes.
 *
 * <ul>
 *   <li>{@code getAll}: reads every node into a list
 *   <li>{@code foldMapIntegerAddition}: folds with a cheap monoid, whose {@code combineAll} is the
 *       default loop
 *   <li>{@code modifyFMaybe}: runs an effect at every node, each of which succeeds
 * </ul>
 *
 * <p>The lookup of children is a read from a list, as cheap as a lookup gets, so what the walk
 * itself costs shows as much as it can.
 *
 * <p>Run with: {@code ./gradlew :hkj-benchmarks:jmh -Pincludes=ReachableBenchmark -Pjmh.fork=2
 * -Pjmh.iterations=4 -Pjmh.warmupIterations=3 -Pjmh.profilers=gc}
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class ReachableBenchmark {

  @Param({"3", "100", "10000"})
  private int size;

  private Fold<Integer, Integer> reachable;

  @Setup
  public void setup() {
    List<List<Integer>> children =
        IntStream.range(0, size)
            .mapToObj(
                node ->
                    IntStream.of(2 * node + 1, 2 * node + 2)
                        .filter(child -> child < size)
                        .boxed()
                        .toList())
            .toList();
    reachable = TreeTraversals.reachable(children::get);
  }

  /** Every node, in a list. */
  @Benchmark
  public List<Integer> getAll() {
    return reachable.getAll(0);
  }

  /** The sum of the nodes. */
  @Benchmark
  public Integer foldMapIntegerAddition() {
    return reachable.foldMap(Monoids.integerAddition(), node -> node, 0);
  }

  /** An effect at every node, none of them failing. */
  @Benchmark
  public Kind<MaybeKind.Witness, Integer> modifyFMaybe() {
    return reachable.modifyF(MAYBE::just, 0, MaybeMonad.INSTANCE);
  }
}
