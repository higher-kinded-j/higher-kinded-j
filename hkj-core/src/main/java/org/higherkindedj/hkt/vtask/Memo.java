// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.Objects;
import org.higherkindedj.hkt.Pair;

/**
 * The cache behind {@link VTask#memoize()}, built from the two primitives: a {@link Ref} that says
 * where the cache stands, and a {@link Promise} for each run that computes the value, which the
 * runs that start meanwhile wait on.
 *
 * @param <A> the type of the value
 */
final class Memo<A> {

  private static final String NULL_RESULT =
      "the task returned null, and a VTask always gives a value";

  /** Where the cache stands: empty, being computed, or holding the value. */
  private sealed interface Phase<A> permits Empty, Computing, Cached {}

  /** No run has computed the value, and none is computing it. */
  private record Empty<A>() implements Phase<A> {}

  /** A run is computing the value, and the runs that find it wait on {@code outcome}. */
  private record Computing<A>(Promise<Outcome<A>> outcome) implements Phase<A> {}

  /** A run has computed the value, which every later run gives. */
  private record Cached<A>(A value) implements Phase<A> {}

  /** How a run that computed the value ended, as the runs waiting on it see it. */
  private sealed interface Outcome<A> permits Computed, Failed, Abandoned {}

  /** The run gave a value, which the runs waiting on it give too. */
  private record Computed<A>(A value) implements Outcome<A> {}

  /** The run failed, and the runs waiting on it fail with the same exception. */
  private record Failed<A>(Throwable cause) implements Outcome<A> {}

  /** The run was cancelled, so a run waiting on it computes the value instead. */
  private record Abandoned<A>() implements Outcome<A> {}

  private final VTask<A> task;
  private final Ref<Phase<A>> state;

  private Memo(VTask<A> task, Ref<Phase<A>> state) {
    this.task = task;
    this.state = state;
  }

  /** A task that makes a new, empty cache for {@code task}, and gives the task that reads it. */
  static <A> VTask<VTask<A>> of(VTask<A> task) {
    return Ref.<Phase<A>>of(new Empty<>()).map(state -> new Memo<>(task, state).run());
  }

  /**
   * One run of the memoised task: the cached value, a wait on the run computing it, or, when there
   * is neither, a run that computes it.
   */
  private VTask<A> run() {
    return Promise.<Outcome<A>>create()
        .flatMap(
            mine ->
                state.<VTask<A>>modify(
                    current ->
                        switch (current) {
                          case Empty<A> _ -> Pair.of(new Computing<>(mine), compute(mine));
                          case Computing<A>(Promise<Outcome<A>> theirs) ->
                              Pair.of(current, await(theirs));
                          case Cached<A>(A value) -> Pair.of(current, VTask.succeed(value));
                        }))
        .flatMap(next -> next);
  }

  /** Runs the task, caches a value, and settles {@code mine} for the runs waiting on it. */
  private VTask<A> compute(Promise<Outcome<A>> mine) {
    return () -> {
      A value;
      try {
        value = Objects.requireNonNull(task.execute(), NULL_RESULT);
      } catch (Throwable failure) {
        // A failure is not cached, so the next run computes the value again
        Outcome<A> outcome = cancelled(failure) ? new Abandoned<>() : new Failed<>(failure);
        settle(new Empty<>(), mine, outcome).execute();
        throw failure;
      }
      settle(new Cached<>(value), mine, new Computed<>(value)).execute();
      return value;
    };
  }

  /** Records where the cache now stands, then wakes the runs waiting on {@code mine}. */
  private VTask<Boolean> settle(Phase<A> next, Promise<Outcome<A>> mine, Outcome<A> outcome) {
    return state.set(next).then(() -> mine.complete(outcome));
  }

  /** Waits for the run computing the value, and gives what it gave, or computes the value. */
  private VTask<A> await(Promise<Outcome<A>> theirs) {
    return theirs
        .get()
        .flatMap(
            outcome ->
                switch (outcome) {
                  case Computed<A>(A value) -> VTask.succeed(value);
                  case Failed<A>(Throwable cause) -> VTask.fail(cause);
                  case Abandoned<A> _ -> run();
                });
  }

  /**
   * Whether a run failed because it was cancelled: an interrupt that is not the waiting runs' own,
   * so one of them computes the value instead of failing with it.
   */
  private static boolean cancelled(Throwable failure) {
    return failure instanceof InterruptedException || Thread.currentThread().isInterrupted();
  }
}
