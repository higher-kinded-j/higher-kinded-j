// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.Objects;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;

/**
 * The cache behind {@link VTask#memoize()}, built from the two primitives: a {@link Ref} that says
 * where the cache stands, and a {@link Promise} for each run that computes the value, which the
 * runs that start meanwhile wait on. A run that finds the value cached, or being computed, writes
 * nothing and makes no {@code Promise}.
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

  // Built once, so a failed run needs little stack to empty the cache. Empty holds nothing, so one
  // instance serves every reset: a run that read it before a reset may still claim the work.
  private final VTask<Unit> empty;
  private final Outcome<A> abandoned = new Abandoned<>();

  private Memo(VTask<A> task, Ref<Phase<A>> state) {
    this.task = task;
    this.state = state;
    this.empty = state.set(new Empty<>());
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
    return state
        .<VTask<A>>modify(
            current ->
                switch (current) {
                  case Empty<A> _ -> {
                    // Only the run that claims the work makes a Promise; an unshared one is pure
                    Promise<Outcome<A>> mine = Promise.unsafeCreate();
                    yield Pair.of(new Computing<>(mine), compute(mine));
                  }
                  case Computing<A>(Promise<Outcome<A>> theirs) -> Pair.of(current, await(theirs));
                  case Cached<A>(A value) -> Pair.of(current, VTask.succeed(value));
                })
        .flatMap(next -> next);
  }

  /** Runs the task, caches a value, and settles {@code mine} for the runs waiting on it. */
  private VTask<A> compute(Promise<Outcome<A>> mine) {
    // Built before the task runs, as empty is, so that settling a failure takes little stack
    VTask<Boolean> abandon = mine.complete(abandoned);
    return () -> {
      A value;
      try {
        value = Objects.requireNonNull(task.execute(), NULL_RESULT);
      } catch (Throwable failure) {
        // A failure is not cached, so the next run computes the value again. The cache is emptied
        // first, so that no later run waits on a Promise nothing will complete.
        empty.execute();
        (cancelled(failure) ? abandon : mine.complete(new Failed<>(failure))).execute();
        throw failure;
      }
      // Cached first, so a run woken by the Promise and every later run see the same value
      state.set(new Cached<>(value)).execute();
      mine.complete(new Computed<>(value)).execute();
      return value;
    };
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
   * Whether a run failed because it was cancelled: its thread is interrupted, or an {@link
   * InterruptedException} is the failure or one of its causes, at any depth, as when the task wraps
   * it in an exception of its own. That interrupt is not the waiting runs' own, so one of them
   * computes the value instead of failing with it.
   */
  private static boolean cancelled(Throwable failure) {
    // Brent's cycle finding, as a chain of causes may loop back on itself: the mark jumps to the
    // current cause at each power of two, so a loop brings the walk back to the mark once every
    // cause in it has been checked. It allocates nothing, so a failure near the stack's limit
    // still settles.
    Throwable mark = failure;
    int sinceMark = 0;
    int window = 1;
    Throwable cause = failure;
    while (cause != null) {
      if (cause instanceof InterruptedException) {
        return true;
      }
      cause = cause.getCause();
      if (cause == mark) {
        break;
      }
      if (++sinceMark == window) {
        mark = cause;
        sinceMark = 0;
        window *= 2;
      }
    }
    return Thread.currentThread().isInterrupted();
  }
}
