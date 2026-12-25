// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.reader_t;

import static org.higherkindedj.hkt.reader_t.ReaderTKindHelper.READER_T;
import static org.higherkindedj.hkt.util.validation.Operation.FLAT_MAP;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * A run function that {@link ReaderTMonad}'s {@code map}, {@code flatMap} and {@code ap}, and
 * {@link ReaderT#mapT}, build. Each step holds the run function before it and what to do with that
 * function's result.
 *
 * <p>Calling a step walks down the chain to the first run function that is not a step, calls it
 * once, then applies the steps outward in a loop. So a chain of any length runs without overflowing
 * the stack, and each run function is called when, and as often as, a nested lambda would call it.
 * An {@code ap} runs its function side before its argument side.
 *
 * @param <F> The witness type of the outer monad of the result.
 * @param <R> The type of the environment.
 * @param <A> The type of the value in the result.
 */
abstract sealed class ReaderTStep<F extends WitnessArity<TypeArity.Unary>, R, A>
    implements Function<R, Kind<F, A>> {

  /**
   * The run function this step reads first: for an {@code ap}, its function side.
   *
   * @return the run function before this step. Never null.
   */
  abstract Function<R, ? extends Kind<?, ?>> source();

  @Override
  @SuppressWarnings("unchecked") // the last step applied is this one, which gives Kind<F, A>
  public final Kind<F, A> apply(R environment) {
    return (Kind<F, A>) run(this, environment);
  }

  /** Runs the chain that ends in {@code top}, with the steps on a stack rather than nested. */
  @SuppressWarnings("unchecked") // each step is given the result of the run function before it
  private static <R> Kind<?, ?> run(ReaderTStep<?, R, ?> top, R environment) {
    // Each entry is a step, or an ArgumentPending
    Object[] stack = new Object[depth(top)];
    int size = 0;
    Function<R, ? extends Kind<?, ?>> next = top;
    while (true) {
      while (next instanceof ReaderTStep<?, ?, ?> step) {
        stack[size++] = step;
        next = (Function<R, ? extends Kind<?, ?>>) step.source();
      }
      Kind<?, ?> result = next.apply(environment);
      next = null;
      while (next == null) {
        if (size == 0) {
          return result;
        }
        Object frame = stack[--size];
        if (frame instanceof ArgumentPending pending) {
          result = pending.applied().combine(pending.function(), result);
        } else if (frame instanceof Mapped<?, ?, ?, ?> mapped) {
          result = mapped.applyTo(result);
        } else if (frame instanceof FlatMapped<?, ?, ?, ?> flatMapped) {
          result = flatMapped.applyTo(result, environment);
        } else if (frame instanceof Transformed<?, ?, ?, ?> transformed) {
          result = transformed.applyTo(result);
        } else {
          // An ap whose function side has run: keep that result, and run the argument side next
          Applied<?, ?, ?, ?> applied = (Applied<?, ?, ?, ?>) frame;
          stack[size++] = new ArgumentPending(applied, result);
          next = (Function<R, ? extends Kind<?, ?>>) applied.argument;
          int needed = size + depth(next);
          if (needed > stack.length) {
            Object[] grown = new Object[Math.max(needed, 2 * stack.length)];
            System.arraycopy(stack, 0, grown, 0, size);
            stack = grown;
          }
        }
      }
    }
  }

  /** Counts the steps between {@code run} and the first run function that is not a step. */
  private static int depth(Function<?, ?> run) {
    int depth = 0;
    for (Function<?, ?> next = run;
        next instanceof ReaderTStep<?, ?, ?> step;
        next = step.source()) {
      depth++;
    }
    return depth;
  }

  /** An {@code ap} whose function side has run, waiting for its argument side. */
  private record ArgumentPending(Applied<?, ?, ?, ?> applied, Kind<?, ?> function) {}

  /** The step {@code map} builds. */
  static final class Mapped<F extends WitnessArity<TypeArity.Unary>, R, A, B>
      extends ReaderTStep<F, R, B> {
    private final Monad<F> monad;
    private final Function<R, Kind<F, A>> source;
    private final Function<? super A, ? extends B> f;

    Mapped(Monad<F> monad, Function<R, Kind<F, A>> source, Function<? super A, ? extends B> f) {
      this.monad = monad;
      this.source = source;
      this.f = f;
    }

    @Override
    Function<R, Kind<F, A>> source() {
      return source;
    }

    @SuppressWarnings("unchecked") // the result of source
    private Kind<F, B> applyTo(Kind<?, ?> result) {
      return monad.map(
          a -> Objects.requireNonNull(f.apply(a), "f must not return null"), (Kind<F, A>) result);
    }
  }

  /** The step {@code flatMap} builds. */
  static final class FlatMapped<F extends WitnessArity<TypeArity.Unary>, R, A, B>
      extends ReaderTStep<F, R, B> {
    private final Monad<F> monad;
    private final Function<R, Kind<F, A>> source;
    private final Function<? super A, ? extends Kind<ReaderTKind.Witness<F, R>, B>> f;

    FlatMapped(
        Monad<F> monad,
        Function<R, Kind<F, A>> source,
        Function<? super A, ? extends Kind<ReaderTKind.Witness<F, R>, B>> f) {
      this.monad = monad;
      this.source = source;
      this.f = f;
    }

    @Override
    Function<R, Kind<F, A>> source() {
      return source;
    }

    @SuppressWarnings("unchecked") // the result of source, and the environment of the run
    private Kind<F, B> applyTo(Kind<?, ?> result, Object environment) {
      return monad.flatMap(
          a -> {
            Kind<ReaderTKind.Witness<F, R>, B> next = f.apply(a);
            Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
            return READER_T.narrow(next).run().apply((R) environment);
          },
          (Kind<F, A>) result);
    }
  }

  /** The step {@code ap} builds. */
  static final class Applied<F extends WitnessArity<TypeArity.Unary>, R, A, B>
      extends ReaderTStep<F, R, B> {
    private final Monad<F> monad;
    private final Function<R, ? extends Kind<F, ? extends Function<A, B>>> function;
    private final Function<R, Kind<F, A>> argument;

    Applied(
        Monad<F> monad,
        Function<R, ? extends Kind<F, ? extends Function<A, B>>> function,
        Function<R, Kind<F, A>> argument) {
      this.monad = monad;
      this.function = function;
      this.argument = argument;
    }

    @Override
    Function<R, ? extends Kind<F, ? extends Function<A, B>>> source() {
      return function;
    }

    @SuppressWarnings("unchecked") // the results of function and argument
    private Kind<F, B> combine(Kind<?, ?> functionResult, Kind<?, ?> argumentResult) {
      Kind<F, Function<A, B>> checked =
          monad.map(
              Applied::<A, B>nonNullResult, (Kind<F, ? extends Function<A, B>>) functionResult);
      return monad.ap(checked, (Kind<F, A>) argumentResult);
    }

    /** Wraps a function so a null result fails, as the transformer's value is never null. */
    private static <A, B> Function<A, B> nonNullResult(Function<A, B> function) {
      return a -> Objects.requireNonNull(function.apply(a), "f must not return null");
    }
  }

  /**
   * The step {@link ReaderT#mapT} builds, which changes the outer monad from {@code F} to {@code
   * G}.
   */
  static final class Transformed<
          F extends WitnessArity<TypeArity.Unary>, G extends WitnessArity<TypeArity.Unary>, R, A>
      extends ReaderTStep<G, R, A> {
    private final Function<R, Kind<F, A>> source;
    private final Function<Kind<F, A>, Kind<G, A>> f;

    Transformed(Function<R, Kind<F, A>> source, Function<Kind<F, A>, Kind<G, A>> f) {
      this.source = source;
      this.f = f;
    }

    @Override
    Function<R, Kind<F, A>> source() {
      return source;
    }

    @SuppressWarnings("unchecked") // the result of source
    private Kind<G, A> applyTo(Kind<?, ?> result) {
      return f.apply((Kind<F, A>) result);
    }
  }
}
