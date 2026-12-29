// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.state_t;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;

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
import org.higherkindedj.hkt.state.StateTuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("StateT chains")
class StateTStackSafetyTest {

  // Far deeper than the default thread stack holds when each step nests the run before it
  private static final int DEPTH = 100_000;
  private static final String STATE = "s0";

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
    @MethodSource("org.higherkindedj.hkt.state_t.StateTStackSafetyTest#outers")
    @DisplayName("a hundred thousand maps")
    void deepMap(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMapOver(outer))).isEqualTo(StateTuple.of(STATE, DEPTH));
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateTuple<String, Integer> deepMapOver(
        Outer<F> outer) {
      StateTMonad<String, F> m = StateTMonad.instance(outer.monad());
      Kind<StateTKind.Witness<String, F>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain = m.map(x -> x + 1, chain);
      }
      return outer.value(StateTKind.narrow(chain).runStateT(STATE));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.state_t.StateTStackSafetyTest#outers")
    @DisplayName("a hundred thousand flatMaps, each reading the state the one before left")
    void deepFlatMap(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepFlatMapOver(outer)))
          .isEqualTo(StateTuple.of(DEPTH, DEPTH));
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateTuple<Integer, Integer> deepFlatMapOver(
        Outer<F> outer) {
      Monad<F> monad = outer.monad();
      StateTMonad<Integer, F> m = StateTMonad.instance(monad);
      Kind<StateTKind.Witness<Integer, F>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain =
            m.flatMap(
                x -> StateT.<Integer, F, Integer>create(s -> monad.of(StateTuple.of(s + 1, x + 1))),
                chain);
      }
      return outer.value(StateTKind.narrow(chain).runStateT(0));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.state_t.StateTStackSafetyTest#outers")
    @DisplayName("a hundred thousand map2 calls")
    void deepMap2(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMap2Over(outer)))
          .isEqualTo(StateTuple.of(STATE, DEPTH));
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateTuple<String, Integer> deepMap2Over(
        Outer<F> outer) {
      StateTMonad<String, F> m = StateTMonad.instance(outer.monad());
      Kind<StateTKind.Witness<String, F>, Integer> chain = m.of(0);
      for (int i = 0; i < DEPTH; i++) {
        chain = m.map2(chain, m.of(1), Integer::sum);
      }
      return outer.value(StateTKind.narrow(chain).runStateT(STATE));
    }

    @ParameterizedTest(name = "over {0}")
    @MethodSource("org.higherkindedj.hkt.state_t.StateTStackSafetyTest#outers")
    @DisplayName(
        "a hundred thousand mapT calls, each run after the source when runStateT is called")
    void deepMapT(Outer<?> outer) throws Exception {
      assertThat(onPlatformThread(() -> deepMapTOver(outer)))
          .isEqualTo(StateTuple.of(STATE, DEPTH));
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateTuple<String, Integer> deepMapTOver(
        Outer<F> outer) {
      Monad<F> monad = outer.monad();
      AtomicInteger calls = new AtomicInteger();
      AtomicInteger callsBeforeSource = new AtomicInteger(-1);
      StateT<String, F, Integer> stateT =
          StateT.create(
              s -> {
                callsBeforeSource.set(calls.get());
                return monad.of(StateTuple.of(s, DEPTH));
              });
      for (int i = 0; i < DEPTH; i++) {
        stateT =
            stateT.mapT(
                result -> {
                  calls.incrementAndGet();
                  return result;
                });
      }

      Kind<F, StateTuple<String, Integer>> result = stateT.runStateT(STATE);

      assertThat(callsBeforeSource).hasValue(0);
      assertThat(calls).hasValue(DEPTH);
      return outer.value(result);
    }
  }

  @Nested
  @DisplayName("Each state function runs when, and as often as, it did before")
  class WhenStateFunctionsRun {
    private final List<String> log = new ArrayList<>();
    private String phase = "apply";

    /** A state function that logs its call, and over IO an IO that logs each of its runs. */
    private <F extends WitnessArity<TypeArity.Unary>, A> StateT<String, F, A> logged(
        boolean overIO, String name, A value) {
      return StateT.create(s -> loggedResult(overIO, name, StateTuple.of(s, value)));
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

    /** Calls runStateT, then runs the IO it gives twice. */
    private <F extends WitnessArity<TypeArity.Unary>> List<String> runTwice(
        StateT<String, F, ?> stateT) {
      Kind<F, ?> result = stateT.runStateT(STATE);
      if (result instanceof IO<?> io) {
        phase = "IO run 1";
        io.unsafeRunSync();
        phase = "IO run 2";
        io.unsafeRunSync();
      }
      return log;
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateT<String, F, Integer> chain(
        boolean overIO, Monad<F> monad) {
      StateTMonad<String, F> m = StateTMonad.instance(monad);
      StateT<String, F, Integer> source = logged(overIO, "src", 1);
      StateT<String, F, Integer> next = logged(overIO, "next", 2);
      return StateTKind.narrow(m.map(x -> x + 1, m.flatMap(x -> next, m.map(x -> x * 10, source))));
    }

    private <F extends WitnessArity<TypeArity.Unary>> StateT<String, F, Integer> ap(
        boolean overIO, Monad<F> monad) {
      StateTMonad<String, F> m = StateTMonad.instance(monad);
      StateT<String, F, Function<Integer, Integer>> function = logged(overIO, "fn", x -> x + 1);
      StateT<String, F, Integer> argument = logged(overIO, "arg", 3);
      return StateTKind.narrow(m.ap(function, argument));
    }

    @Test
    @DisplayName("over Id, a chain runs each state function at runStateT, the source first")
    void chainOverId() {
      assertThat(runTwice(chain(false, IdMonad.instance())))
          .containsExactly("apply: src.run", "apply: next.run");
    }

    @Test
    @DisplayName(
        "over IO, a chain runs its source once at runStateT, and a flatMap step in each run")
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
    @DisplayName("over Id, ap runs its function side, then its argument side, at runStateT")
    void apOverId() {
      assertThat(runTwice(ap(false, IdMonad.instance())))
          .containsExactly("apply: fn.run", "apply: arg.run");
    }

    @Test
    @DisplayName(
        "over IO, ap runs its function side at runStateT, and its argument side in each run")
    void apOverIO() {
      assertThat(runTwice(ap(true, IOMonad.INSTANCE)))
          .containsExactly(
              "apply: fn.run",
              "IO run 1: fn.io",
              "IO run 1: arg.run",
              "IO run 1: arg.io",
              "IO run 2: fn.io",
              "IO run 2: arg.run",
              "IO run 2: arg.io");
    }

    @Test
    @DisplayName("over IO, mapT runs its function once at runStateT, after the source")
    void mapTOverIO() {
      StateT<String, IOKind.Witness, Integer> source = logged(true, "src", 1);

      StateT<String, IOKind.Witness, Integer> mapped =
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
