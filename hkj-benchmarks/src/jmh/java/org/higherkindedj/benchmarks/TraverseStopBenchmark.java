// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdKindHelper;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListKindHelper;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeKindHelper;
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
 * The cost of traversing a list in which nothing fails, under an applicative that can stop at a
 * failure ({@code Maybe}) and one that cannot ({@code Id}).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class TraverseStopBenchmark {

  private static final Function<Integer, Kind<IdKind.Witness, Integer>> ID_INC =
      i -> IdKindHelper.ID.widen(Id.of(i + 1));

  private static final Function<Integer, Kind<MaybeKind.Witness, Integer>> MAYBE_INC =
      i -> MaybeKindHelper.MAYBE.widen(Maybe.just(i + 1));

  @Param({"3", "100", "10000"})
  public int size;

  private Kind<ListKind.Witness, Integer> list;

  @Setup
  public void setup() {
    List<Integer> elements = IntStream.range(0, size).boxed().toList();
    list = ListKindHelper.LIST.widen(elements);
  }

  @Benchmark
  public Kind<IdKind.Witness, Kind<ListKind.Witness, Integer>> id() {
    return ListTraverse.INSTANCE.traverse(IdMonad.instance(), ID_INC, list);
  }

  @Benchmark
  public Kind<MaybeKind.Witness, Kind<ListKind.Witness, Integer>> maybe() {
    return ListTraverse.INSTANCE.traverse(MaybeMonad.INSTANCE, MAYBE_INC, list);
  }
}
