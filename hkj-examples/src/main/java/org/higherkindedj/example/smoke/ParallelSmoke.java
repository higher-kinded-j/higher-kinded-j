// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.smoke;

import java.util.List;
import java.util.Objects;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamPar;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * Runs each kind of parallel operation once and checks its result, as an application would from the
 * published jars. The build's {@code consumerSmoke} task runs it with no JVM flag, on the JDK
 * {@code -PtestJdk} names, so a JDK the library stops running on fails here by name.
 */
public final class ParallelSmoke {

  private ParallelSmoke() {}

  /**
   * Prints the Java version, then runs each kind of parallel operation once and checks its result.
   *
   * @param args ignored
   * @throws AssertionError if an operation returns something other than what it should, naming the
   *     operation
   * @throws Exception if an operation fails, or the scoped value cannot be read in a fork
   */
  public static void main(String[] args) throws Exception {
    System.out.println("Java " + Runtime.version());

    check("Par.map2", 3, Par.map2(VTask.of(() -> 1), VTask.of(() -> 2), Integer::sum).run());

    check(
        "Scope.allSucceed",
        List.of("a", "b"),
        Scope.<String>allSucceed()
            .fork(VTask.of(() -> "a"))
            .fork(VTask.of(() -> "b"))
            .join()
            .run());

    check(
        "VStreamPar.parEvalMap",
        List.of(2, 4, 6),
        VStreamPar.parEvalMap(VStream.fromList(List.of(1, 2, 3)), 2, n -> VTask.of(() -> n * 2))
            .toList()
            .run());

    VTask<String> traceInAFork =
        Par.map2(VTask.of(RequestContext.TRACE_ID::get), VTask.of(() -> "seen"), (id, word) -> id);
    check(
        "A registered key in a fork",
        "req-1",
        ScopedValue.where(RequestContext.TRACE_ID, "req-1").call(traceInAFork::run));
  }

  private static void check(String name, Object expected, Object actual) {
    if (!Objects.equals(expected, actual)) {
      throw new AssertionError(name + ": expected " + expected + " but got " + actual);
    }
    System.out.println("ok  " + name);
  }
}
