// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.util.Traversals;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * JMH benchmarks for how a {@code foldMap} combines its mapped elements (#1693).
 *
 * <ul>
 *   <li>{@code loop}: the fold before #1693, one {@code combine} per element, left to right, as the
 *       library's folds and the generated folds used to do
 *   <li>{@code combineMapped}: the fold after #1693, a call to {@link Monoid#combineMapped}, which
 *       hands {@link Monoid#combineAll} a view that applies the function as it is read. The
 *       library's folds and the generated folds now make this call.
 *   <li>{@code traversalAsFold}: a fold built from {@link Traversals#forList()} via {@code
 *       asFold()}, combining through the {@code Const} applicative (#1815).
 * </ul>
 *
 * <p>{@code integerAddition} is a cheap monoid, whose {@code combineAll} is the default loop;
 * {@code list} copies on every {@code combine}, and its {@code combineAll} is linear.
 *
 * <p>Run with: {@code ./gradlew :hkj-benchmarks:jmh -Pincludes=FoldMapBenchmark -Pjmh.fork=2
 * -Pjmh.iterations=4 -Pjmh.warmupIterations=3 -Pjmh.profilers=gc}
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class FoldMapBenchmark {

  @Param({"3", "100", "10000"})
  private int size;

  @Param({"integerAddition", "list"})
  private String monoidName;

  private List<Integer> elements;
  private Monoid<Object> monoid;
  private Function<Integer, Object> f;
  private Fold<List<Integer>, Integer> traversalFold;

  @Setup
  @SuppressWarnings({"unchecked", "rawtypes"}) // one benchmark body over two monoid types
  public void setup() {
    elements = IntStream.range(0, size).boxed().toList();
    traversalFold = Traversals.<Integer>forList().asFold();
    if (monoidName.equals("list")) {
      monoid = (Monoid) Monoids.<Integer>list();
      f = List::of;
    } else {
      monoid = (Monoid) Monoids.integerAddition();
      f = i -> i;
    }
  }

  /** The fold before #1693. */
  @Benchmark
  public Object loop() {
    Object result = monoid.empty();
    for (Integer element : elements) {
      result = monoid.combine(result, f.apply(element));
    }
    return result;
  }

  /** The fold after #1693, as the library's folds and the generated folds now write it. */
  @Benchmark
  public Object combineMapped() {
    return monoid.<Integer>combineMapped(elements, f);
  }

  /** A fold built from {@code Traversals.forList()}. */
  @Benchmark
  public Object traversalAsFold() {
    return traversalFold.foldMap(monoid, f, elements);
  }
}
