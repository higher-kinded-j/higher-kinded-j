// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.internal;

import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * Carries a typed failure through a scope's failure channel. A task that completes with a {@code
 * Left} has succeeded, so a scope would let the other tasks run on; {@link #leftThrown} throws its
 * error instead, so the scope cancels them, and {@link #settled} turns it back into a {@code Left}
 * once the scope has joined, or fails with a failure the fork added to it after the task ended, as
 * after a {@code Right}. A failure that is not a carried {@code Left} passes through as it is.
 *
 * <p>Each call to {@code settled} must join only tasks made by {@code leftThrown} whose errors are
 * {@code E} or a subtype of it, as {@code VResultPath.allSucceed} and {@code ForPath.par} do.
 *
 * <p>Used internally: the package is not exported.
 */
public final class TypedFailures {

  private TypedFailures() {}

  /**
   * The task, with a {@code Left} thrown, so that the scope it runs in cancels the other tasks.
   *
   * @param task the task that completes with an {@code Either}
   * @param <E> the error type its {@code settled} call reads
   * @param <A> the success type
   * @return a task that succeeds with the {@code Right}'s value, or fails with the carried error
   */
  public static <E, A> VTask<A> leftThrown(VTask<? extends Either<? extends E, ? extends A>> task) {
    return task.flatMap(
        either ->
            either.fold(
                error -> VTask.<A>fail(new LeftCarrier(error)), value -> VTask.<A>succeed(value)));
  }

  /**
   * The joined task's value as a {@code Right}, or a carried error as a {@code Left}. A carried
   * error that holds a failure the fork added after the task ended, such as a failure to put back a
   * registered thread-local, fails with that failure instead, as the path would had the fork ended
   * in a {@code Right}.
   *
   * @param joined the task that joins the scope's tasks
   * @param <E> the error type of every carried error
   * @param <R> the joined value type
   * @return a task that succeeds with an {@code Either}, or fails with any other failure
   */
  public static <E, R> VTask<Either<E, R>> settled(VTask<R> joined) {
    return joined
        .<Either<E, R>>map(Either::right)
        .recoverWith(
            failure ->
                failure instanceof LeftCarrier carrier
                    ? carrier.<E, R>settled()
                    : VTask.fail(failure));
  }

  /**
   * A {@code Left}'s error, thrown. No stack trace: it never leaves the scope that joins it. It
   * keeps the suppressed exceptions added to it after the task ends in this {@code Left}: a
   * registered thread-local that cannot be put back on the fork's thread, the {@code
   * StructureViolationException} of a registered key's binding when the task left a scope open, or
   * a failure to close the scope. Each would fail a fork that ends in a {@code Right} too.
   */
  private static final class LeftCarrier extends RuntimeException {
    private final transient Object error;

    LeftCarrier(Object error) {
      super(null, null, true, false);
      this.error = error;
    }

    // The Left, or the first failure added after it: a Left counts as a success that the scope
    // takes for a failure, so a failure to clean up after it fails the path, as it would after a
    // Right. The first is the fork's own; any others are dropped
    <E, R> VTask<Either<E, R>> settled() {
      Throwable[] puttingBack = getSuppressed();
      return puttingBack.length == 0
          ? VTask.succeed(Either.left(typedError()))
          : VTask.fail(puttingBack[0]);
    }

    @SuppressWarnings("unchecked") // sound by the class contract: each carried error is an E
    <E> E typedError() {
      return (E) error;
    }
  }
}
