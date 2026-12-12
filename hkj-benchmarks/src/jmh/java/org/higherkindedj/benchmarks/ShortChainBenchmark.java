// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.vtask.VTask;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Splits execution of a prebuilt chain from work that builds and runs the chain. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ShortChainBenchmark {
  @Param({"3", "50"})
  public int steps;

  private int input;
  private VTask<Integer> mapChain;
  private VTask<Integer> flatMapChain;

  @Setup
  public void setup() {
    input = 1;
    mapChain = mapChain();
    flatMapChain = flatMapChain();
  }

  @Benchmark
  public int mapExecution() {
    return mapChain.run();
  }

  @Benchmark
  public int flatMapExecution() {
    return flatMapChain.run();
  }

  @Benchmark
  public int mapBuildAndRun() {
    return mapChain().run();
  }

  @Benchmark
  public int flatMapBuildAndRun() {
    return flatMapChain().run();
  }

  private VTask<Integer> mapChain() {
    VTask<Integer> task = VTask.delay(() -> input);
    for (int i = 0; i < steps; i++) {
      task = task.map(value -> value + 1);
    }
    return task;
  }

  private VTask<Integer> flatMapChain() {
    VTask<Integer> task = VTask.delay(() -> input);
    for (int i = 0; i < steps; i++) {
      task = task.flatMap(value -> VTask.succeed(value + 1));
    }
    return task;
  }
}
