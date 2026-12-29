// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

/**
 * What an {@code EitherPath} chain allocates for each step, on a success and on a failure. The
 * book's Production Readiness page states these costs, and {@code allocation-baseline.txt} holds
 * them.
 *
 * <p>Every step gives back the value it was given, so the figures are the Path's own and hold
 * nothing the step made.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 10, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(value = 2)
public class EitherPathBenchmark {

  @Param({"50"})
  private int chainDepth;

  private EitherPath<String, String> right;
  private EitherPath<String, String> left;
  private Function<String, EitherPath<String, String>> step;

  @Setup
  public void setup() {
    right = Path.right("order");
    left = Path.left("not found");
    step = value -> right; // made once, so the figures leave its own allocation out
  }

  /** A map on a success: the new Either, and the Path that holds it. */
  @Benchmark
  public Either<String, String> mapOnRight() {
    EitherPath<String, String> path = right;
    for (int i = 0; i < chainDepth; i++) {
      path = path.map(String::strip);
    }
    return path.run();
  }

  /** A via on a success: only what the step it calls returns. */
  @Benchmark
  public Either<String, String> viaOnRight() {
    EitherPath<String, String> path = right;
    for (int i = 0; i < chainDepth; i++) {
      path = path.via(step);
    }
    return path.run();
  }

  /** A via on a failure: the step is not called. */
  @Benchmark
  public Either<String, String> viaOnLeft() {
    EitherPath<String, String> path = left;
    for (int i = 0; i < chainDepth; i++) {
      path = path.via(step);
    }
    return path.run();
  }

  /** A map on a failure: the Path again, round the same Either. */
  @Benchmark
  public Either<String, String> mapOnLeft() {
    EitherPath<String, String> path = left;
    for (int i = 0; i < chainDepth; i++) {
      path = path.map(String::strip);
    }
    return path.run();
  }

  /** A recover on a failure: the new Right, and the Path that holds it. */
  @Benchmark
  public void recoverOnLeft(Blackhole blackhole) {
    for (int i = 0; i < chainDepth; i++) {
      blackhole.consume(left.recover(error -> error));
    }
  }

  /** A recover on a success: nothing to recover from. */
  @Benchmark
  public Either<String, String> recoverOnRight() {
    EitherPath<String, String> path = right;
    for (int i = 0; i < chainDepth; i++) {
      path = path.recover(error -> error);
    }
    return path.run();
  }
}
