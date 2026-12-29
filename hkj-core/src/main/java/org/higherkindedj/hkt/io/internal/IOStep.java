// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.io.internal;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.util.EffectRunLoop;
import org.higherkindedj.hkt.util.EffectRunLoop.Step;
import org.higherkindedj.hkt.util.validation.Operation;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * A composition step of an {@link IO} that the run loop can inspect: {@code IO.flatMap}, and the
 * error handlers {@code IOPath} builds. Like a plain {@code IO}, it compares by identity.
 *
 * <p>Used internally: the package is not exported.
 *
 * @param <A> The type of the value the step gives
 */
public final class IOStep<A> implements IO<A>, Step<IO<?>> {
  private final IO<?> source;
  private final StepKind kind;
  private final Function<?, ?> function;

  private IOStep(IO<?> source, StepKind kind, Function<?, ?> function) {
    this.source = source;
    this.kind = kind;
    this.function = function;
  }

  /**
   * Runs {@code source}, then the {@code IO} that {@code f} gives for its value.
   *
   * @param source The {@code IO} to run first
   * @param f The function that gives the next {@code IO} for the source's value. It must not return
   *     null.
   * @param <A> The type of the source's value
   * @param <B> The type of the value the next {@code IO} gives
   * @return An {@code IO} that runs {@code source}, then the {@code IO} that {@code f} gives
   */
  public static <A, B> IO<B> flatMap(IO<A> source, Function<? super A, ? extends IO<B>> f) {
    return new IOStep<>(source, StepKind.FLAT_MAP, f);
  }

  /**
   * Runs {@code source}, and if it fails, gives the value {@code f} gives for the failure.
   *
   * @param source The {@code IO} to run
   * @param f The function that gives a value in place of the source's failure
   * @param <A> The type of the value
   * @return An {@code IO} that gives the source's value, or {@code f}'s value if the source fails
   */
  public static <A> IO<A> recover(IO<A> source, Function<? super Throwable, ? extends A> f) {
    return new IOStep<>(source, StepKind.RECOVER, f);
  }

  /**
   * Runs {@code source}, and if it fails, runs the {@code IO} that {@code f} gives for it.
   *
   * @param source The {@code IO} to run
   * @param f The function that gives an {@code IO} to run in place of the source's failure. It must
   *     not return null.
   * @param <A> The type of the value
   * @return An {@code IO} that gives the source's value, or the value of {@code f}'s {@code IO} if
   *     the source fails
   */
  public static <A> IO<A> recoverWith(
      IO<A> source, Function<? super Throwable, ? extends IO<A>> f) {
    return new IOStep<>(source, StepKind.RECOVER_WITH, f);
  }

  @Override
  public A unsafeRunSync() {
    return IOStep.<A, RuntimeException>runLoop(this);
  }

  /** Runs the loop, throwing a failure as it was thrown, without declaring it: an IO cannot. */
  @SuppressWarnings("unchecked") // Each factory pairs the source and function with A; T is erased
  private static <A, T extends Throwable> A runLoop(IOStep<A> step) throws T {
    try {
      return (A) EffectRunLoop.<IO<?>>run(step, IOStep::stepFor, IO::unsafeRunSync);
    } catch (Throwable failure) {
      throw (T) failure;
    }
  }

  @Override
  public IO<?> source() {
    return source;
  }

  @Override
  public boolean handlesFailure() {
    return kind.handlesFailure;
  }

  @Override
  public boolean returnsTask() {
    return kind.returnsTask;
  }

  @Override
  public Object apply(Object argument) {
    @SuppressWarnings("unchecked") // The factory pairs this function with its source or Throwable.
    Function<@Nullable Object, ?> f = (Function<@Nullable Object, ?>) function;
    Object result = f.apply(argument);
    return switch (kind) {
      case FLAT_MAP -> Validation.function().requireNonNullResult(result, "f", Operation.FLAT_MAP);
      case RECOVER_WITH ->
          Validation.function().requireNonNullResult(result, "f", Operation.RECOVER_WITH);
      case RECOVER -> Objects.requireNonNull(result, "f must not return null");
    };
  }

  private static @Nullable Step<IO<?>> stepFor(IO<?> io) {
    return io instanceof IOStep<?> step ? step : null;
  }

  private enum StepKind {
    FLAT_MAP(false, true),
    RECOVER(true, false),
    RECOVER_WITH(true, true);

    private final boolean handlesFailure;
    private final boolean returnsTask;

    StepKind(boolean handlesFailure, boolean returnsTask) {
      this.handlesFailure = handlesFailure;
      this.returnsTask = returnsTask;
    }
  }
}
