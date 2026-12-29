// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * JMH benchmarks for a traversal in which every element succeeds (#994), under {@code IdMonad} and
 * under {@code Maybe}'s applicative, every element a {@code Just}.
 *
 * <ul>
 *   <li>{@code leftFold…}: the traversal before #994, one {@code map2Lazy} per element, each effect
 *       joined to everything gathered so far
 *   <li>{@code traverse…}: {@link ListTraverse#traverse} after #994, runs of 32 joined left to
 *       right and the runs joined as a balanced tree
 * </ul>
 *
 * <p>Run with: {@code ./gradlew :hkj-benchmarks:jmh -Pincludes=TraverseBenchmark -Pjmh.fork=2
 * -Pjmh.iterations=5 -Pjmh.warmupIterations=3 -Pjmh.profilers=gc}
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class TraverseBenchmark {

  @Param({"3", "100", "10000"})
  private int size;

  private Kind<ListKind.Witness, Integer> elements;

  private static final Function<Integer, Kind<IdKind.Witness, Integer>> TO_ID = Id::of;
  private static final Function<Integer, Kind<MaybeKind.Witness, Integer>> TO_JUST =
      i -> MAYBE.widen(Maybe.just(i));

  @Setup
  public void setup() {
    elements = LIST.widen(IntStream.range(0, size).boxed().toList());
  }

  /** The traversal before #994 under {@code IdMonad}. */
  @Benchmark
  public Object leftFoldId() {
    return leftFold(IdMonad.instance(), TO_ID, LIST.narrow(elements));
  }

  /** The traversal after #994 under {@code IdMonad}. */
  @Benchmark
  public Object traverseId() {
    return ListTraverse.INSTANCE.traverse(IdMonad.instance(), TO_ID, elements);
  }

  /** The traversal before #994 under {@code Maybe}. */
  @Benchmark
  public Object leftFoldMaybe() {
    return leftFold(MaybeMonad.INSTANCE, TO_JUST, LIST.narrow(elements));
  }

  /** The traversal after #994 under {@code Maybe}. */
  @Benchmark
  public Object traverseMaybe() {
    return ListTraverse.INSTANCE.traverse(MaybeMonad.INSTANCE, TO_JUST, elements);
  }

  /**
   * The traversal before #994: a cons list, one {@code map2Lazy} per element, reversed at the end.
   */
  private static <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> leftFold(
      Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> list) {
    Kind<G, Cons> result = applicative.of(Cons.EMPTY);
    for (Integer element : list) {
      result = applicative.map2Lazy(result, () -> f.apply(element), Cons::new);
    }
    return applicative.map(Cons::toList, result);
  }

  /** The cons cell the left fold gathered into, last element first. */
  private record Cons(Cons tail, Integer head) {
    static final Cons EMPTY = new Cons(null, null);

    static List<Integer> toList(Cons last) {
      List<Integer> values = new ArrayList<>();
      for (Cons c = last; c != EMPTY; c = c.tail) {
        values.add(c.head);
      }
      Collections.reverse(values);
      return Collections.unmodifiableList(values);
    }
  }
}
