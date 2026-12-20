// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.reader_t;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;
import static org.higherkindedj.hkt.reader_t.ReaderTKindHelper.READER_T;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.io.IOKind;
import org.higherkindedj.hkt.io.IOMonad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("ReaderT chains")
class ReaderTStackSafetyTest {

  // Far deeper than the default thread stack holds when each step nests the run before it
  private static final int DEPTH = 100_000;
  private static final String ENV = "env";

  /** An outer monad, and how to read the value out of one of its results. */
  private interface Outer<F extends WitnessArity<TypeArity.Unary>> {
    Monad<F> monad();

    <A> A value(Kind<F, A> result);
  }

  private record OverId() implements Outer<IdKind.Witness> {
    @Override
    public Monad<IdKind.Witness> monad() {
      return IdMonad.instance();
    }

    @Override
    public <A> A value(Kind<IdKind.Witness, A> result) {
      return ID.narrow(result).value();
    }

    @Override
    public String toString() {
      return "Id";
    }
  }

  private record OverIO() implements Outer<IOKind.Witness> {
    @Override
    public Monad<IOKind.Witness> monad() {
      return IOMonad.INSTANCE;
    }

    @Override
    public <A> A value(Kind<IOKind.Witness, A> result) {
      return IO_OP.narrow(result).unsafeRunSync();
    }

    @Override
    public String toString() {
      return "IO";
    }
  }

  static Stream<Outer<?>> outers() {
    return Stream.of(new OverId(), new OverIO());
  }

  @Nested
  @DisplayName("A long chain runs on a platform thread")
  class LongChains {

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTStackSafetyTest#outers")
    @DisplayName("a hundred thousand maps")
    void deepMap(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMapOver(outer))).isEqualTo(DEPTH);
    }

    private <F extends WitnessArity<TypeArity.Unary>> Integer deepMapOver(Outer<F> outer) {
      ReaderTMonad<F, String> m = new ReaderTMonad<>(outer.monad());
      Kind<ReaderTKind.Witness<F, String>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain = m.map(x -> x + 1, chain);
      }
      return outer.value(READER_T.narrow(chain).run().apply(ENV));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTStackSafetyTest#outers")
    @DisplayName("a hundred thousand flatMaps")
    void deepFlatMap(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepFlatMapOver(outer))).isEqualTo(DEPTH);
    }

    private <F extends WitnessArity<TypeArity.Unary>> Integer deepFlatMapOver(Outer<F> outer) {
      ReaderTMonad<F, String> m = new ReaderTMonad<>(outer.monad());
      Kind<ReaderTKind.Witness<F, String>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain = m.flatMap(x -> m.of(x + 1), chain);
      }
      return outer.value(READER_T.narrow(chain).run().apply(ENV));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTStackSafetyTest#outers")
    @DisplayName("a hundred thousand map2 calls, the chain on the function side of each ap")
    void deepMap2OnFunctionSide(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMap2Over(outer, true))).isEqualTo(DEPTH);
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTStackSafetyTest#outers")
    @DisplayName("a hundred thousand map2 calls, the chain on the argument side of each ap")
    void deepMap2OnArgumentSide(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMap2Over(outer, false))).isEqualTo(DEPTH);
    }

    private <F extends WitnessArity<TypeArity.Unary>> Integer deepMap2Over(
        Outer<F> outer, boolean chainFirst) {
      ReaderTMonad<F, String> m = new ReaderTMonad<>(outer.monad());
      Kind<ReaderTKind.Witness<F, String>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain =
            chainFirst
                ? m.map2(chain, m.of(1), Integer::sum)
                : m.map2(m.of(1), chain, Integer::sum);
      }
      return outer.value(READER_T.narrow(chain).run().apply(ENV));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTStackSafetyTest#outers")
    @DisplayName("a hundred thousand mapT calls, each run after the source when run is applied")
    void deepMapT(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMapTOver(outer))).isEqualTo(DEPTH);
    }

    private <F extends WitnessArity<TypeArity.Unary>> Integer deepMapTOver(Outer<F> outer) {
      Monad<F> monad = outer.monad();
      AtomicInteger calls = new AtomicInteger();
      AtomicInteger callsBeforeSource = new AtomicInteger(-1);
      ReaderT<F, String, Integer> readerT =
          ReaderT.of(
              env -> {
                callsBeforeSource.set(calls.get());
                return monad.of(DEPTH);
              });
      for (int i = 0; i < DEPTH; i++) {
        readerT =
            readerT.mapT(
                result -> {
                  calls.incrementAndGet();
                  return result;
                });
      }

      Kind<F, Integer> result = readerT.run().apply(ENV);

      assertThat(callsBeforeSource).hasValue(0);
      assertThat(calls).hasValue(DEPTH);
      return outer.value(result);
    }
  }

  @Nested
  @DisplayName("Each run function runs when, and as often as, it did before")
  class WhenRunFunctionsRun {
    private final List<String> log = new ArrayList<>();
    private String phase = "apply";

    /** A run function that logs its call, and over IO an IO that logs each of its runs. */
    private <F extends WitnessArity<TypeArity.Unary>, A> ReaderT<F, String, A> logged(
        boolean overIO, String name, A value) {
      return ReaderT.of(env -> loggedResult(overIO, name, value));
    }

    @SuppressWarnings("unchecked") // F is IOKind.Witness when overIO, else IdKind.Witness
    private <F extends WitnessArity<TypeArity.Unary>, A> Kind<F, A> loggedResult(
        boolean overIO, String name, A value) {
      log.add(phase + ": " + name + ".run");
      if (overIO) {
        return (Kind<F, A>)
            IO_OP.widen(
                IO.delay(
                    () -> {
                      log.add(phase + ": " + name + ".io");
                      return value;
                    }));
      }
      return (Kind<F, A>) Id.of(value);
    }

    /** Applies the run function, then runs the IO it gives twice. */
    private <F extends WitnessArity<TypeArity.Unary>> List<String> runTwice(
        ReaderT<F, String, ?> readerT) {
      Kind<F, ?> result = readerT.run().apply(ENV);
      if (result instanceof IO<?> io) {
        phase = "IO run 1";
        io.unsafeRunSync();
        phase = "IO run 2";
        io.unsafeRunSync();
      }
      return log;
    }

    private <F extends WitnessArity<TypeArity.Unary>> ReaderT<F, String, Integer> chain(
        boolean overIO, Monad<F> monad) {
      ReaderTMonad<F, String> m = new ReaderTMonad<>(monad);
      ReaderT<F, String, Integer> source = logged(overIO, "src", 1);
      ReaderT<F, String, Integer> next = logged(overIO, "next", 2);
      return READER_T.narrow(
          m.map(
              x -> x + 1,
              m.flatMap(x -> READER_T.widen(next), m.map(x -> x * 10, READER_T.widen(source)))));
    }

    private <F extends WitnessArity<TypeArity.Unary>> ReaderT<F, String, Integer> ap(
        boolean overIO, Monad<F> monad, String functionName, String argumentName) {
      ReaderTMonad<F, String> m = new ReaderTMonad<>(monad);
      ReaderT<F, String, Function<Integer, Integer>> function =
          logged(overIO, functionName, x -> x + 1);
      ReaderT<F, String, Integer> argument = logged(overIO, argumentName, 3);
      return READER_T.narrow(m.ap(READER_T.widen(function), READER_T.widen(argument)));
    }

    @Test
    @DisplayName("over Id, a chain runs each run function at apply, the source first")
    void chainOverId() {
      assertThat(runTwice(chain(false, IdMonad.instance())))
          .containsExactly("apply: src.run", "apply: next.run");
    }

    @Test
    @DisplayName("over IO, a chain runs its source once at apply, and a flatMap step in each run")
    void chainOverIO() {
      assertThat(runTwice(chain(true, IOMonad.INSTANCE)))
          .containsExactly(
              "apply: src.run",
              "IO run 1: src.io",
              "IO run 1: next.run",
              "IO run 1: next.io",
              "IO run 2: src.io",
              "IO run 2: next.run",
              "IO run 2: next.io");
    }

    @Test
    @DisplayName("over Id, ap runs its function side, then its argument side, at apply")
    void apOverId() {
      assertThat(runTwice(ap(false, IdMonad.instance(), "fn", "arg")))
          .containsExactly("apply: fn.run", "apply: arg.run");
    }

    @Test
    @DisplayName("over IO, ap runs both sides once at apply, the function side first")
    void apOverIO() {
      assertThat(runTwice(ap(true, IOMonad.INSTANCE, "fn", "arg")))
          .containsExactly(
              "apply: fn.run",
              "apply: arg.run",
              "IO run 1: fn.io",
              "IO run 1: arg.io",
              "IO run 2: fn.io",
              "IO run 2: arg.io");
    }

    @Test
    @DisplayName("over IO, an ap of two aps runs the whole function side first")
    void nestedApOverIO() {
      ReaderTMonad<IOKind.Witness, String> m = new ReaderTMonad<>(IOMonad.INSTANCE);
      ReaderT<IOKind.Witness, String, Integer> left = ap(true, IOMonad.INSTANCE, "fn1", "arg1");
      ReaderT<IOKind.Witness, String, Integer> right = ap(true, IOMonad.INSTANCE, "fn2", "arg2");

      ReaderT<IOKind.Witness, String, Integer> both =
          READER_T.narrow(
              m.map2(READER_T.widen(left), m.map(x -> x * 2, READER_T.widen(right)), Integer::sum));

      assertThat(runTwice(both))
          .containsExactly(
              "apply: fn1.run",
              "apply: arg1.run",
              "apply: fn2.run",
              "apply: arg2.run",
              "IO run 1: fn1.io",
              "IO run 1: arg1.io",
              "IO run 1: fn2.io",
              "IO run 1: arg2.io",
              "IO run 2: fn1.io",
              "IO run 2: arg1.io",
              "IO run 2: fn2.io",
              "IO run 2: arg2.io");
    }

    @Test
    @DisplayName("over IO, mapT runs its function once at apply, after the source")
    void mapTOverIO() {
      ReaderT<IOKind.Witness, String, Integer> source = logged(true, "src", 1);

      ReaderT<IOKind.Witness, String, Integer> mapped =
          source.mapT(
              result -> {
                log.add(phase + ": mapT");
                return result;
              });

      assertThat(runTwice(mapped))
          .containsExactly("apply: src.run", "apply: mapT", "IO run 1: src.io", "IO run 2: src.io");
    }
  }

  private static <A> A onPlatformThread(Callable<A> action)
      throws InterruptedException, ExecutionException {
    FutureTask<A> result = new FutureTask<>(action);
    Thread.ofPlatform().start(result).join();
    return result.get();
  }
}
