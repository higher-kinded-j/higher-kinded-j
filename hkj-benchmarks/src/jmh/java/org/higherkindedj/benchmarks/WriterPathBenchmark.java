// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.effect.WriterPath;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/**
 * JMH benchmarks for WriterPath log-accumulation cost.
 *
 * <p>Measures the cost of building a chain of {@code via} steps and reading the log once, to
 * quantify the quadratic growth reported in issue #1741.
 *
 * <p>Run with:
 *
 * <pre>{@code
 * ./gradlew :hkj-benchmarks:jmh -Pincludes=WriterPathBenchmark \
 *   -Pjmh.fork=2 -Pjmh.iterations=5 -Pjmh.warmupIterations=3 -Pjmh.profilers=gc
 * }</pre>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Thread)
public class WriterPathBenchmark {

  /** Number of {@code via} steps in the chain. */
  @Param({"3", "100", "10000"})
  private int steps;

  private Monoid<List<String>> listMonoid;
  private Monoid<Integer> intMonoid;

  @Setup
  public void setup() {
    listMonoid = Monoids.list();
    intMonoid = Monoids.integerAddition();
  }

  // ========== List monoid — O(n²) with current implementation ==========

  /**
   * Builds a chain of {@code steps} {@code via} calls and reads the log once.
   *
   * <p>With the current implementation, each step copies the whole log accumulated so far, so time
   * grows with the square of {@code steps} when {@code Monoids.list()} is used.
   */
  @Benchmark
  public void chainAndReadList(Blackhole bh) {
    WriterPath<List<String>, Integer> p = WriterPath.pure(0, listMonoid);
    for (int i = 0; i < steps; i++) {
      final int fi = i;
      p = p.via(v -> WriterPath.writer(v + 1, List.of("entry-" + fi), listMonoid));
    }
    bh.consume(p.written());
  }

  /**
   * Builds the chain without reading the log.
   *
   * <p>Isolates chain-construction cost from log-read cost.
   */
  @Benchmark
  public void chainOnlyList(Blackhole bh) {
    WriterPath<List<String>, Integer> p = WriterPath.pure(0, listMonoid);
    for (int i = 0; i < steps; i++) {
      final int fi = i;
      p = p.via(v -> WriterPath.writer(v + 1, List.of("entry-" + fi), listMonoid));
    }
    bh.consume(p);
  }

  // ========== Integer addition monoid — O(n) even with current implementation ==========

  /**
   * Builds a chain of {@code steps} {@code via} calls with integer addition and reads the sum.
   *
   * <p>Integer addition is cheap to combine — each step costs O(1) — so this benchmark shows the
   * base overhead of chain construction independent of log-copy cost.
   */
  @Benchmark
  public void chainAndReadInt(Blackhole bh) {
    WriterPath<Integer, Integer> p = WriterPath.pure(0, intMonoid);
    for (int i = 0; i < steps; i++) {
      p = p.via(v -> WriterPath.writer(v + 1, 1, intMonoid));
    }
    bh.consume(p.written());
  }

  /**
   * Builds the integer-addition chain without reading the log.
   *
   * <p>Baseline for chain-construction overhead with a cheap monoid.
   */
  @Benchmark
  public void chainOnlyInt(Blackhole bh) {
    WriterPath<Integer, Integer> p = WriterPath.pure(0, intMonoid);
    for (int i = 0; i < steps; i++) {
      p = p.via(v -> WriterPath.writer(v + 1, 1, intMonoid));
    }
    bh.consume(p);
  }
}
