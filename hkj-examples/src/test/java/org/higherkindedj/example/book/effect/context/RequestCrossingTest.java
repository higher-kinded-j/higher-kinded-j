// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.PathOps;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Holds the table in the RequestContext page's "Integration with VTask and Scope" section: what a
 * Path operator's work sees of the request, by the thread the work runs on. Each piece of work
 * looks at a registered key, a key nobody registered, a registered thread-local and a {@code
 * ThreadLocal} nobody registered, and every piece a case runs is checked, not only the one whose
 * value the operator gives. This module does not depend on {@code hkj-structured-jdk25}, so its
 * forks run on the default engine, which carries registered keys and thread-locals alone.
 */
@DisplayName("What an operator's work sees of the request")
class RequestCrossingTest {

  private static final ScopedValue<String> UNREGISTERED = ScopedValue.newInstance();
  private static final ThreadLocal<String> THREAD_LOCAL = new ThreadLocal<>();
  private static final ThreadLocal<String> REGISTERED_LOCAL = new ThreadLocal<>();
  private static final Duration LIMIT = Duration.ofSeconds(30);
  private static final RetryPolicy TWICE = RetryPolicy.fixed(2, Duration.ZERO);

  /** What one piece of work found of the request. */
  private record Seen(
      boolean registeredKey,
      boolean unregisteredKey,
      boolean registeredThreadLocal,
      boolean threadLocal) {

    static final Seen EVERYTHING = new Seen(true, true, true, true);
    static final Seen REGISTERED = new Seen(true, false, true, false);
    static final Seen NOTHING = new Seen(false, false, false, false);
  }

  /** The work a case hands to its operator, noting what each run of it finds. */
  private static final class Work implements Supplier<String> {

    private final Queue<Seen> found = new ConcurrentLinkedQueue<>();

    @Override
    public String get() {
      found.add(
          new Seen(
              RequestContext.TRACE_ID.isBound(),
              UNREGISTERED.isBound(),
              REGISTERED_LOCAL.get() != null,
              THREAD_LOCAL.get() != null));
      return "done";
    }

    /** The same work, failing on its first run, so that a retry runs it again. */
    Supplier<String> failingOnce() {
      AtomicBoolean failed = new AtomicBoolean();
      return () -> {
        String done = get();
        if (failed.compareAndSet(false, true)) {
          throw new IllegalStateException("the first run fails");
        }
        return done;
      };
    }

    IOPath<String> io() {
      return Path.io(this);
    }

    VTaskPath<String> vtask() {
      return Path.vtask(this::get);
    }

    VResultPath<String, String> vresult() {
      return vresult(this);
    }

    static VResultPath<String, String> vresult(Supplier<String> work) {
      return Path.vresult(VTask.of(() -> Either.right(work.get())));
    }
  }

  /** Runs one operator over {@code work}. */
  @FunctionalInterface
  private interface Operator {
    void run(Work work);
  }

  private static Arguments operator(String name, int pieces, Operator operator) {
    return Arguments.of(name, pieces, operator);
  }

  static Stream<Arguments> onTheThreadThatRunsThePath() {
    return Stream.of(
        operator(
            "IOPath.withRetry",
            2,
            work -> Path.io(work.failingOnce()).withRetry(TWICE).unsafeRun()),
        operator(
            "IOPath.withBulkhead",
            1,
            work -> work.io().withBulkhead(Bulkhead.withMaxConcurrent(1)).unsafeRun()),
        operator("IOPath.withTimeout", 1, work -> work.io().withTimeout(LIMIT).unsafeRun()),
        operator(
            "IOPath.withCircuitBreaker",
            1,
            work -> work.io().withCircuitBreaker(CircuitBreaker.withDefaults()).unsafeRun()),
        operator(
            "VTaskPath.withRetry",
            2,
            work -> {
              Supplier<String> failingOnce = work.failingOnce();
              Path.vtask(failingOnce::get).withRetry(TWICE).unsafeRun();
            }),
        operator(
            "VTaskPath.withBulkhead",
            1,
            work -> work.vtask().withBulkhead(Bulkhead.withMaxConcurrent(1)).unsafeRun()),
        operator("VTaskPath.withTimeout", 1, work -> work.vtask().withTimeout(LIMIT).unsafeRun()),
        operator(
            "VTaskPath.withCircuitBreaker",
            1,
            work -> work.vtask().withCircuitBreaker(CircuitBreaker.withDefaults()).unsafeRun()),
        operator(
            "VResultPath.withRetry",
            2,
            work -> Work.vresult(work.failingOnce()).withRetry(TWICE).run().run()),
        operator(
            "VResultPath.withBulkhead",
            1,
            work -> work.vresult().withBulkhead(Bulkhead.withMaxConcurrent(1)).run().run()),
        operator(
            "VResultPath.withTimeout",
            1,
            work -> work.vresult().withTimeout(LIMIT, () -> "late").run().run()),
        operator(
            "VResultPath.withCircuitBreaker",
            1,
            work -> work.vresult().withCircuitBreaker(CircuitBreaker.withDefaults()).run().run()),
        operator(
            "ForPath.par over IOPaths",
            2,
            work -> ForPath.par(work.io(), work.io()).yield((a, b) -> a).unsafeRun()),
        operator(
            "PathOps.raceVTask of one path",
            1,
            work -> PathOps.raceVTask(List.of(work.vtask())).unsafeRun()),
        operator(
            "PathOps.raceIO of one path",
            1,
            work -> PathOps.raceIO(List.of(work.io())).unsafeRun()),
        operator(
            "CompletableFuturePath.supplyAsync on an executor that runs it in place",
            1,
            work -> CompletableFuturePath.supplyAsync(work, Runnable::run).join()));
  }

  static Stream<Arguments> onAForkedThread() {
    return Stream.of(
        operator(
            "VTaskPath.zipWith",
            2,
            work -> work.vtask().zipWith(work.vtask(), (a, b) -> a).unsafeRun()),
        operator(
            "VTaskPath.zipWith3",
            3,
            work -> work.vtask().zipWith3(work.vtask(), work.vtask(), (a, b, c) -> a).unsafeRun()),
        operator(
            "VTaskPath.parZipWith",
            2,
            work -> work.vtask().parZipWith(work.vtask(), (a, b) -> a).unsafeRun()),
        operator("VTaskPath.race", 1, work -> work.vtask().race(work.vtask()).unsafeRun()),
        operator(
            "ForPath.par over VTaskPaths",
            2,
            work -> ForPath.par(work.vtask(), work.vtask()).yield((a, b) -> a).unsafeRun()),
        operator(
            "A later par step over VTaskPaths",
            2,
            work ->
                ForPath.from(Path.vtaskPure("start"))
                    .let(a -> a)
                    .par(_ -> work.vtask(), _ -> work.vtask())
                    .yield((a, b, c, d) -> c)
                    .unsafeRun()),
        operator(
            "ForPath.par over VResultPaths",
            2,
            work -> ForPath.par(work.vresult(), work.vresult()).yield((a, b) -> a).unsafeRun()),
        operator(
            "A later par step over VResultPaths",
            2,
            work ->
                ForPath.from(Path.<String, String>vresultRight("start"))
                    .let(a -> a)
                    .par(_ -> work.vresult(), _ -> work.vresult())
                    .yield((a, b, c, d) -> c)
                    .unsafeRun()),
        operator(
            "VResultPath.allSucceed",
            2,
            work -> VResultPath.allSucceed(List.of(work.vresult(), work.vresult())).run().run()),
        operator(
            "VResultPath.allSucceedAccumulating",
            2,
            work ->
                VResultPath.allSucceedAccumulating(List.of(work.vresult(), work.vresult()))
                    .run()
                    .run()),
        operator(
            "VResultPath.firstSuccess",
            1,
            work -> VResultPath.firstSuccess(List.of(work.vresult(), work.vresult())).run().run()),
        operator(
            "PathOps.sequenceVTaskPar",
            2,
            work -> PathOps.sequenceVTaskPar(List.of(work.vtask(), work.vtask())).unsafeRun()),
        operator(
            "PathOps.traverseVTaskPar",
            2,
            work -> PathOps.traverseVTaskPar(List.of(1, 2), _ -> work.vtask()).unsafeRun()),
        operator(
            "PathOps.raceVTask",
            1,
            work -> PathOps.raceVTask(List.of(work.vtask(), work.vtask())).unsafeRun()),
        operator(
            "IOPath.parZipWith",
            2,
            work -> work.io().parZipWith(work.io(), (a, b) -> a).unsafeRun()),
        operator("IOPath.race", 1, work -> work.io().race(work.io()).unsafeRun()),
        operator(
            "PathOps.parSequenceIO",
            2,
            work -> PathOps.parSequenceIO(List.of(work.io(), work.io())).unsafeRun()),
        operator(
            "PathOps.parZip3",
            3,
            work -> PathOps.parZip3(work.io(), work.io(), work.io(), (a, b, c) -> a).unsafeRun()),
        operator(
            "PathOps.parZip4",
            4,
            work ->
                PathOps.parZip4(work.io(), work.io(), work.io(), work.io(), (a, b, c, d) -> a)
                    .unsafeRun()),
        operator(
            "PathOps.raceIO",
            1,
            work -> PathOps.raceIO(List.of(work.io(), work.io())).unsafeRun()));
  }

  static Stream<Arguments> onAThreadNothingCarriesTheRequestTo() {
    return Stream.of(
        operator("VTaskPath.runAsync", 1, work -> work.vtask().runAsync().join()),
        operator("VResultPath.runAsync", 1, work -> work.vresult().runAsync().join()),
        operator(
            "withTimeout in a path run by runAsync",
            1,
            work -> work.vtask().withTimeout(LIMIT).runAsync().join()),
        operator(
            "zipWith in a path run by runAsync",
            2,
            work -> work.vtask().zipWith(work.vtask(), (a, b) -> a).runAsync().join()),
        operator("IOPath.detachOnCancel", 1, work -> work.io().detachOnCancel().unsafeRun()),
        operator("VTaskPath.detachOnCancel", 1, work -> work.vtask().detachOnCancel().unsafeRun()),
        operator(
            "VResultPath.detachOnCancel", 1, work -> work.vresult().detachOnCancel().run().run()),
        operator(
            "CompletableFuturePath.supplyAsync",
            1,
            work -> CompletableFuturePath.supplyAsync(work).join()),
        operator(
            "CompletableFuturePath.supplyAsyncWithRetry",
            2,
            work -> CompletableFuturePath.supplyAsyncWithRetry(work.failingOnce(), TWICE).join()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("onTheThreadThatRunsThePath")
  @DisplayName("work on the thread that runs the path sees everything bound there")
  void seesEverything(String name, int pieces, Operator operator) {
    assertEachPieceSees(Seen.EVERYTHING, pieces, operator);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("onAForkedThread")
  @DisplayName("work that Par or Scope forks sees the registered keys and thread-locals alone")
  void seesWhatIsRegistered(String name, int pieces, Operator operator) {
    assertEachPieceSees(Seen.REGISTERED, pieces, operator);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("onAThreadNothingCarriesTheRequestTo")
  @DisplayName("work on a thread nothing carries the request to sees none of it")
  void seesNothing(String name, int pieces, Operator operator) {
    assertEachPieceSees(Seen.NOTHING, pieces, operator);
  }

  /** At least {@code pieces} pieces run, since a race may cancel its loser before it starts. */
  private static void assertEachPieceSees(Seen expected, int pieces, Operator operator) {
    Work work = new Work();
    THREAD_LOCAL.set("caller");
    REGISTERED_LOCAL.set("caller");
    try (ContextPropagation.Registration _ =
        ContextPropagation.registerThreadLocal(REGISTERED_LOCAL)) {
      ScopedValue.where(RequestContext.TRACE_ID, "req-7")
          .where(UNREGISTERED, "spring")
          .run(() -> operator.run(work));
    } finally {
      THREAD_LOCAL.remove();
      REGISTERED_LOCAL.remove();
    }
    assertThat(work.found).hasSizeGreaterThanOrEqualTo(pieces).containsOnly(expected);
  }
}
