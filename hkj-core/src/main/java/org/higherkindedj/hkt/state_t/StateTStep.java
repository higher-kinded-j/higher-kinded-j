// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.state_t;

import static org.higherkindedj.hkt.util.validation.Operation.FLAT_MAP;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * A state function that {@link StateTMonad}'s {@code map}, {@code flatMap} and {@code ap}, and
 * {@link StateT#mapT}, build. Each step holds the state function before it and what to do with that
 * function's result.
 *
 * <p>Calling a step walks down the chain to the first state function that is not a step, calls it
 * once, then applies the steps outward in a loop. So a chain of any length runs without overflowing
 * the stack, and each state function is called when, and as often as, a nested lambda would call
 * it. The argument side of an {@code ap} runs inside the outer monad's {@code flatMap}, as it needs
 * the state the function side leaves.
 *
 * @param <S> The type of the state.
 * @param <F> The witness type of the outer monad of the result.
 * @param <A> The type of the value in the result.
 */
abstract sealed class StateTStep<S, F extends WitnessArity<TypeArity.Unary>, A>
    implements Function<S, Kind<F, StateTuple<S, A>>> {

  /**
   * The state function this step reads: for an {@code ap}, its function side.
   *
   * @return the state function before this step. Never null.
   */
  abstract Function<S, ? extends Kind<?, ?>> source();

  /**
   * Applies this step to the result of {@link #source()}.
   *
   * @param result the result of {@link #source()}.
   * @return the result of this step. Never null.
   */
  abstract Kind<F, StateTuple<S, A>> applyTo(Kind<?, ?> result);

  @Override
  @SuppressWarnings("unchecked") // the last step applied is this one, which gives this type
  public final Kind<F, StateTuple<S, A>> apply(S initialState) {
    StateTStep<?, ?, ?>[] steps = new StateTStep<?, ?, ?>[depth(this)];
    Function<?, ? extends Kind<?, ?>> next = this;
    for (int i = 0; next instanceof StateTStep<?, ?, ?> step; next = step.source()) {
      steps[i++] = step;
    }
    Kind<?, ?> result = ((Function<S, ? extends Kind<?, ?>>) next).apply(initialState);
    for (int i = steps.length - 1; i >= 0; i--) {
      result = steps[i].applyTo(result);
    }
    return (Kind<F, StateTuple<S, A>>) result;
  }

  /** Counts the steps between {@code run} and the first state function that is not a step. */
  private static int depth(Function<?, ?> run) {
    int depth = 0;
    for (Function<?, ?> next = run;
        next instanceof StateTStep<?, ?, ?> step;
        next = step.source()) {
      depth++;
    }
    return depth;
  }

  /** The step {@code map} builds. */
  static final class Mapped<S, F extends WitnessArity<TypeArity.Unary>, A, B>
      extends StateTStep<S, F, B> {
    private final Monad<F> monad;
    private final Function<S, Kind<F, StateTuple<S, A>>> source;
    private final Function<? super A, ? extends B> f;

    Mapped(
        Monad<F> monad,
        Function<S, Kind<F, StateTuple<S, A>>> source,
        Function<? super A, ? extends B> f) {
      this.monad = monad;
      this.source = source;
      this.f = f;
    }

    @Override
    Function<S, Kind<F, StateTuple<S, A>>> source() {
      return source;
    }

    @Override
    @SuppressWarnings("unchecked") // the result of source
    Kind<F, StateTuple<S, B>> applyTo(Kind<?, ?> result) {
      return monad.map(
          tuple ->
              StateTuple.of(
                  tuple.state(),
                  Objects.requireNonNull(f.apply(tuple.value()), "f must not return null")),
          (Kind<F, StateTuple<S, A>>) result);
    }
  }

  /** The step {@code flatMap} builds. */
  static final class FlatMapped<S, F extends WitnessArity<TypeArity.Unary>, A, B>
      extends StateTStep<S, F, B> {
    private final Monad<F> monad;
    private final Function<S, Kind<F, StateTuple<S, A>>> source;
    private final Function<? super A, ? extends Kind<StateTKind.Witness<S, F>, B>> f;

    FlatMapped(
        Monad<F> monad,
        Function<S, Kind<F, StateTuple<S, A>>> source,
        Function<? super A, ? extends Kind<StateTKind.Witness<S, F>, B>> f) {
      this.monad = monad;
      this.source = source;
      this.f = f;
    }

    @Override
    Function<S, Kind<F, StateTuple<S, A>>> source() {
      return source;
    }

    @Override
    @SuppressWarnings("unchecked") // the result of source
    Kind<F, StateTuple<S, B>> applyTo(Kind<?, ?> result) {
      return monad.flatMap(
          tuple -> {
            Kind<StateTKind.Witness<S, F>, B> next = f.apply(tuple.value());
            Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
            return StateTKind.narrow(next).runStateT(tuple.state());
          },
          (Kind<F, StateTuple<S, A>>) result);
    }
  }

  /** The step {@code ap} builds. */
  static final class Applied<S, F extends WitnessArity<TypeArity.Unary>, A, B>
      extends StateTStep<S, F, B> {
    private final Monad<F> monad;
    private final Function<S, ? extends Kind<F, ? extends StateTuple<S, ? extends Function<A, B>>>>
        function;
    private final StateT<S, F, A> argument;

    Applied(
        Monad<F> monad,
        Function<S, ? extends Kind<F, ? extends StateTuple<S, ? extends Function<A, B>>>> function,
        StateT<S, F, A> argument) {
      this.monad = monad;
      this.function = function;
      this.argument = argument;
    }

    @Override
    Function<S, ? extends Kind<F, ? extends StateTuple<S, ? extends Function<A, B>>>> source() {
      return function;
    }

    @Override
    @SuppressWarnings("unchecked") // the result of source
    Kind<F, StateTuple<S, B>> applyTo(Kind<?, ?> result) {
      return monad.flatMap(
          tupleF -> {
            Function<A, B> fn = tupleF.value();
            return monad.map(
                tupleA ->
                    StateTuple.of(
                        tupleA.state(),
                        Objects.requireNonNull(fn.apply(tupleA.value()), "f must not return null")),
                argument.runStateT(tupleF.state()));
          },
          (Kind<F, StateTuple<S, Function<A, B>>>) result);
    }
  }

  /**
   * The step {@link StateT#mapT} builds, which changes the outer monad from {@code F} to {@code G}.
   */
  static final class Transformed<
          S, F extends WitnessArity<TypeArity.Unary>, G extends WitnessArity<TypeArity.Unary>, A>
      extends StateTStep<S, G, A> {
    private final Function<S, Kind<F, StateTuple<S, A>>> source;
    private final Function<Kind<F, StateTuple<S, A>>, Kind<G, StateTuple<S, A>>> f;

    Transformed(
        Function<S, Kind<F, StateTuple<S, A>>> source,
        Function<Kind<F, StateTuple<S, A>>, Kind<G, StateTuple<S, A>>> f) {
      this.source = source;
      this.f = f;
    }

    @Override
    Function<S, Kind<F, StateTuple<S, A>>> source() {
      return source;
    }

    @Override
    @SuppressWarnings("unchecked") // the result of source
    Kind<G, StateTuple<S, A>> applyTo(Kind<?, ?> result) {
      return f.apply((Kind<F, StateTuple<S, A>>) result);
    }
  }
}
