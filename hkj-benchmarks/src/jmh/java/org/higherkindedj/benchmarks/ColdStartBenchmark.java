// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.vtask.VTask;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Cold-start benchmarks: how long the first call that builds VTask, IO or CompletableFuture values
 * takes in a fresh JVM.
 *
 * <p>Each fork calls the method once, with no warm-up, so the time includes loading and
 * initialising the classes the call reaches, and the slower code that runs before the JIT compiler
 * has compiled it. One fork gives one sample, so the fork count sets how many samples there are.
 * The methods do the same work as their namesakes in {@link MemoryFootprintBenchmark}, which
 * measures them warm.
 *
 * <p>The {@code jmh} task leaves this class out, because the warm-up, iteration and fork settings
 * it passes to JMH would override the ones here. Run it with {@code ./gradlew
 * :hkj-benchmarks:jmhColdStart}, which writes {@code build/reports/jmh/cold-start.json}.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 0)
@Measurement(iterations = 1)
@Fork(10)
@State(Scope.Thread)
public class ColdStartBenchmark {

  @Param({"100", "1000", "10000"})
  private int count;

  /** The first VTask values a JVM builds. */
  @Benchmark
  public List<VTask<Integer>> vtask_constructMany() {
    List<VTask<Integer>> tasks = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      tasks.add(VTask.succeed(i));
    }
    return tasks;
  }

  /** The first IO values a JVM builds. */
  @Benchmark
  public List<IO<Integer>> io_constructMany() {
    List<IO<Integer>> ios = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      final int val = i;
      ios.add(IO.delay(() -> val));
    }
    return ios;
  }

  /** The first CompletableFuture values a JVM builds, as a baseline from the JDK. */
  @Benchmark
  public List<CompletableFuture<Integer>> completableFuture_constructMany() {
    List<CompletableFuture<Integer>> futures = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      futures.add(CompletableFuture.completedFuture(i));
    }
    return futures;
  }
}
