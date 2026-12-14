// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.util.EffectRunLoop;
import org.higherkindedj.hkt.util.EffectRunLoop.Step;
import org.higherkindedj.hkt.util.validation.Operation;
import org.higherkindedj.hkt.util.validation.Validation;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.jspecify.annotations.Nullable;

/** A composition step the run loop can inspect. Like a plain task, it compares by identity. */
final class VTaskStep<A> implements VTask<A>, Step<VTask<?>> {
  private final VTask<?> source;
  private final StepKind kind;
  private final Object action;

  private VTaskStep(VTask<?> source, StepKind kind, Object action) {
    this.source = source;
    this.kind = kind;
    this.action = action;
  }

  static <A, B> VTask<B> map(VTask<A> source, Function<? super A, ? extends B> f) {
    return new VTaskStep<>(source, StepKind.MAP, f);
  }

  static <A, B> VTask<B> flatMap(VTask<A> source, Function<? super A, ? extends VTask<B>> f) {
    return new VTaskStep<>(source, StepKind.FLAT_MAP, f);
  }

  static <B> VTask<B> then(VTask<?> source, Supplier<? extends VTask<B>> next) {
    return new VTaskStep<>(source, StepKind.THEN, next);
  }

  static <A> VTask<A> peek(VTask<A> source, Consumer<? super A> action) {
    return new VTaskStep<>(source, StepKind.PEEK, action);
  }

  static <A> VTask<A> recover(VTask<A> source, Function<? super Throwable, ? extends A> f) {
    return new VTaskStep<>(source, StepKind.RECOVER, f);
  }

  static <A> VTask<A> recoverWith(
      VTask<A> source, Function<? super Throwable, ? extends VTask<A>> f) {
    return new VTaskStep<>(source, StepKind.RECOVER_WITH, f);
  }

  static <A> VTask<A> mapError(
      VTask<A> source, Function<? super Throwable, ? extends Throwable> f) {
    return new VTaskStep<>(source, StepKind.MAP_ERROR, f);
  }

  @Override
  @SuppressWarnings("unchecked") // Each factory pairs the source and action with the result type.
  public A execute() throws Throwable {
    return (A) EffectRunLoop.<VTask<?>>run(this, VTaskStep::stepFor, VTask::execute);
  }

  @Override
  public VTask<?> source() {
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
  public @Nullable Object apply(@Nullable Object argument) throws Throwable {
    return switch (kind) {
      case MAP -> Objects.requireNonNull(function().apply(argument), "f must not return null");
      case FLAT_MAP -> {
        Object next = function().apply(argument);
        Validation.function().requireNonNullResult(next, "f", Operation.FLAT_MAP);
        yield next;
      }
      case THEN ->
          Objects.requireNonNull(((Supplier<?>) action).get(), "next supplier returned null");
      case PEEK -> {
        observe(argument);
        yield argument;
      }
      case RECOVER -> {
        Interrupts.throwIfInterrupt((Throwable) argument);
        yield Objects.requireNonNull(
            function().apply(argument), "recoveryFunction must not return null");
      }
      case RECOVER_WITH -> {
        Interrupts.throwUnlessHandled((Throwable) argument, action);
        Object next = function().apply(argument);
        Validation.function()
            .requireNonNullResult(next, "recoveryFunction", Operation.RECOVER_WITH);
        yield next;
      }
      case MAP_ERROR -> {
        Interrupts.throwIfInterrupt((Throwable) argument);
        throw (Throwable) function().apply(argument);
      }
    };
  }

  private static @Nullable Step<VTask<?>> stepFor(VTask<?> task) {
    return task instanceof VTaskStep<?> step ? step : null;
  }

  @SuppressWarnings("unchecked") // The factory pairs this function with its source or Throwable.
  private Function<@Nullable Object, ?> function() {
    return (Function<@Nullable Object, ?>) action;
  }

  @SuppressWarnings("unchecked") // The peek factory pairs the consumer with its source type.
  private void observe(@Nullable Object value) {
    ((Consumer<@Nullable Object>) action).accept(value);
  }

  private enum StepKind {
    MAP(false, false),
    FLAT_MAP(false, true),
    THEN(false, true),
    PEEK(false, false),
    RECOVER(true, false),
    RECOVER_WITH(true, true),
    MAP_ERROR(true, false);

    private final boolean handlesFailure;
    private final boolean returnsTask;

    StepKind(boolean handlesFailure, boolean returnsTask) {
      this.handlesFailure = handlesFailure;
      this.returnsTask = returnsTask;
    }
  }
}
