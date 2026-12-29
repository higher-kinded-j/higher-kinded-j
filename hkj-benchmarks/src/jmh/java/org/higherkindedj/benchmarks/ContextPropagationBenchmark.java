// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;

/**
 * What a fork pays to carry the forking thread's context: a two-task and a three-task {@code Par}
 * zip, carrying nothing, a registered {@code ScopedValue} key, a registered thread-local, or both.
 *
 * <p>The thread-local stands in for the logging MDC: like Logback's, it gives a copy of its map
 * when read and keeps a copy when written, three entries here. Each run binds one key around the
 * zip, registered when the key is carried and not otherwise. Every variant registers the same keys,
 * so the variants differ only in what the forks carry.
 *
 * <p>Run it on one thread, as the {@code jmh} task does: each benchmark thread registers the
 * thread-local anew, so with more threads each fork would carry it once for each.
 *
 * <p>Expect {@code nothing} to match {@code VTaskParBenchmark}'s {@code zipTwoTasks} and {@code
 * zip3Tasks}, and the others to cost a little more per fork: a binding, or a map copied twice and
 * written back.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Thread)
public class ContextPropagationBenchmark {

  // A key nobody registers, bound when the forks are to carry no key
  private static final ScopedValue<String> UNREGISTERED = ScopedValue.newInstance();

  // Holds a map, as the logging MDC does
  private static final ThreadLocal<Map<String, String>> MDC_LIKE = new ThreadLocal<>();

  /** What the forks carry: nothing, key, threadLocal or both. */
  @Param({"nothing", "key", "threadLocal", "both"})
  private String carried;

  private ScopedValue<String> key;
  private ContextPropagation.@Nullable Registration registration;
  private VTask<Integer> zipTwo;
  private VTask<Integer> zipThree;

  @Setup(Level.Trial)
  public void setup() {
    VTask<Integer> a = VTask.succeed(1);
    VTask<Integer> b = VTask.succeed(2);
    VTask<Integer> c = VTask.succeed(3);
    zipTwo = Par.map2(a, b, Integer::sum);
    zipThree = Par.map3(a, b, c, (x, y, z) -> x + y + z);
    // Naming a key loads RequestContext, which registers its keys, so every variant walks them
    ScopedValue<String> registered = RequestContext.TRACE_ID;
    key = carried.equals("key") || carried.equals("both") ? registered : UNREGISTERED;
    if (carried.equals("threadLocal") || carried.equals("both")) {
      registration =
          ContextPropagation.registerThreadLocal(
              ContextPropagationBenchmark::copyOfMdc,
              map -> MDC_LIKE.set(new HashMap<>(map)),
              MDC_LIKE::remove);
      // On the thread that runs the benchmark, which is the one that forks
      MDC_LIKE.set(new HashMap<>(Map.of("traceId", "req-7", "spanId", "span-1", "user", "ada")));
    }
  }

  @TearDown(Level.Trial)
  public void tearDown() {
    if (registration != null) {
      registration.close();
    }
    MDC_LIKE.remove();
  }

  private static @Nullable Map<String, String> copyOfMdc() {
    Map<String, String> held = MDC_LIKE.get();
    return held == null ? null : new HashMap<>(held);
  }

  /** Two tasks zipped by {@code Par.map2}. */
  @Benchmark
  public Integer zipTwoTasks() {
    return ScopedValue.where(key, "req-7").call(zipTwo::run);
  }

  /** Three tasks zipped by {@code Par.map3}. */
  @Benchmark
  public Integer zip3Tasks() {
    return ScopedValue.where(key, "req-7").call(zipThree::run);
  }
}
