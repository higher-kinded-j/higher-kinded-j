// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.util.Objects;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * A library stage with one implementation of its next step. A public pull defers that step until
 * its task runs; library callers can run the same step without building that task.
 *
 * @param <A> the element type
 */
abstract class SteppedStream<A> implements VStream<A> {

  /** Computes one step on the calling thread, when a direct caller or public pull runs it. */
  abstract Step<A> step() throws Throwable;

  /** Keeps direct execution's null and interrupt handling identical to task execution's. */
  final Step<A> checkedStep() throws Throwable {
    try {
      return Objects.requireNonNull(
          step(), "the task returned null, and a VTask always gives a value");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw e;
    }
  }

  @Override
  public final VTask<Step<A>> pull() {
    return this::checkedStep;
  }

  /**
   * A converted stage's {@code step()} runs on the calling thread through {@link #checkedStep()},
   * so a hand-written stream whose {@code pull()} throws between two converted stages surfaces its
   * throw directly to {@code recover} or {@code mapError}, rather than as a failed task. A stage
   * you write yourself still goes through its public {@code pull()}, so its throws are wrapped in a
   * task as before.
   */

  /** A direct stage whose close forwards to its upstream, as {@link DerivedStream} does. */
  abstract static class Derived<U, A> extends SteppedStream<A> {
    final VStream<U> upstream;

    Derived(VStream<U> upstream) {
      this.upstream = upstream;
    }

    @Override
    public VTask<Unit> close() {
      return upstream.close();
    }
  }
}
