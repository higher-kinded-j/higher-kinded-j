// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.util;

import java.util.Arrays;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Drives chains of success steps and error handlers on the calling thread. */
public final class EffectRunLoop {
  // Shared by every run: it has no slot to write, and a run copies it before its first push
  private static final @Nullable Object[] NO_STEPS = {};

  private EffectRunLoop() {}

  /** An effect-specific continuation and the task it depends on. */
  public interface Step<T> {
    /** Returns the source of this step. */
    T source();

    /** Returns whether the step takes a failure as its argument. */
    boolean handlesFailure();

    /** Returns whether applying the step gives another task to run. */
    boolean returnsTask();

    /** Applies the step to the source's value or failure. */
    Object apply(Object argument) throws Throwable;
  }

  /** Runs an opaque task at the boundary of a chain. */
  @FunctionalInterface
  public interface Leaf<T> {
    /** Runs the task and returns its value, or throws its failure. */
    Object execute(T task) throws Throwable;
  }

  /**
   * Runs a task and its continuations to completion. The adapter returns a step for a composed task
   * and null for an opaque task. Every step that returns a task supplies one of the adapter's type.
   *
   * @param initial The task to run
   * @param stepFor The adapter from a task to its step, if any
   * @param leaf The operation for running an opaque task
   * @param <T> The effect's task type
   * @return The result of the task
   * @throws Throwable The failure of the task
   */
  public static <T> Object run(T initial, Function<T, @Nullable Step<T>> stepFor, Leaf<T> leaf)
      throws Throwable {
    T current = initial;
    // Keep up to three pending steps in locals. A deeper run gets its own growable array.
    Step<T> first = null;
    Step<T> second = null;
    Step<T> third = null;
    @Nullable Object[] rest = NO_STEPS;
    int size = 0;

    evaluation:
    while (true) {
      Step<T> step;
      while ((step = stepFor.apply(current)) != null) {
        if (third != null) {
          if (size == rest.length) {
            rest = Arrays.copyOf(rest, Math.max(16, size * 2));
          }
          rest[size++] = third;
        }
        third = second;
        second = first;
        first = step;
        current = step.source();
      }

      // The value so far, or the failure when failed is set
      Object outcome;
      boolean failed;
      try {
        outcome = leaf.execute(current);
        failed = false;
      } catch (Throwable error) {
        outcome = error;
        failed = true;
      }

      while (first != null) {
        step = first;
        first = second;
        second = third;
        if (size == 0) {
          third = null;
        } else {
          @SuppressWarnings("unchecked") // The array only holds steps of this effect.
          Step<T> pending = (Step<T>) rest[--size];
          third = pending;
          rest[size] = null;
        }
        if (failed != step.handlesFailure()) {
          continue;
        }
        try {
          Object result = step.apply(outcome);
          failed = false;
          if (step.returnsTask()) {
            @SuppressWarnings("unchecked") // A task-returning step supplies the same effect.
            T next = (T) result;
            current = next;
            continue evaluation;
          }
          outcome = result;
        } catch (Throwable error) {
          outcome = error;
          failed = true;
        }
      }

      if (failed) {
        throw (Throwable) outcome;
      }
      return outcome;
    }
  }
}
