// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

// Diagnostic probe for the allocation cost of a pull. Build the JMH jar first, then run:
// java --class-path hkj-benchmarks/build/libs/*-jmh.jar \
//   hkj-benchmarks/VStreamPullProbe.java
// This warmed loop is a diagnostic, not a replacement for JMH or the alternating A/B comparison.

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.higherkindedj.hkt.vstream.VStream;

class VStreamPullProbe {
  private static final int SIZE = 10_000;
  private static final int WARMUP = 2_000;
  private static final int MEASURE = 500;
  private static volatile int consumed;

  public static void main(String[] args) {
    ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    if (!threads.isThreadAllocatedMemorySupported()) {
      throw new IllegalStateException("This JVM cannot measure thread allocation");
    }
    threads.setThreadAllocatedMemoryEnabled(true);
    List<Integer> source = IntStream.range(0, SIZE).boxed().toList();
    System.out.println("Pipeline | ns/input element | bytes/input element");
    measure(
        threads,
        "Java Stream map/filter",
        () -> source.stream().map(n -> n + 1).filter(n -> n % 2 == 0).toList());
    measure(
        threads,
        "VStream map/filter",
        () -> VStream.fromList(source).map(n -> n + 1).filter(n -> n % 2 == 0).toList().run());
    measure(
        threads,
        "Java Stream flatMap",
        () -> source.stream().flatMap(n -> Stream.of(n, n)).toList());
    measure(
        threads,
        "VStream flatMap",
        () -> VStream.fromList(source).flatMap(n -> VStream.of(n, n)).toList().run());
    measure(
        threads,
        "VStream map/filter/map",
        () ->
            VStream.fromList(source)
                .map(n -> n + 1)
                .filter(n -> n % 2 == 0)
                .map(n -> n * 3)
                .toList()
                .run());
  }

  private static void measure(ThreadMXBean threads, String name, Supplier<List<Integer>> pipeline) {
    for (int i = 0; i < WARMUP; i++) {
      consumed = pipeline.get().size();
    }
    long allocated = threads.getCurrentThreadAllocatedBytes();
    long started = System.nanoTime();
    for (int i = 0; i < MEASURE; i++) {
      consumed = pipeline.get().size();
    }
    long elapsed = System.nanoTime() - started;
    long bytes = threads.getCurrentThreadAllocatedBytes() - allocated;
    double elements = (double) SIZE * MEASURE;
    System.out.printf("%s | %.3f | %.3f%n", name, elapsed / elements, bytes / elements);
  }
}
