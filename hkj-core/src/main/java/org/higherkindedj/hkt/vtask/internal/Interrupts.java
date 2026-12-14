// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.internal;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;

/**
 * How a recovery treats an interrupt. An interrupt is a stop, not a failure, so a recovery that
 * catches every failure, such as {@code VTask.recover}, {@code IOPath.handleError} or a stream's
 * {@code recover}, lets it through rather than handing it to its function. Library code that must
 * act on an interrupt too, to close what it holds or to capture the outcome, uses {@link
 * #recoverWithAnyFailure}.
 *
 * <p>This is the narrow rule, read from the failure alone. {@code util.Cancellation} keeps the wide
 * one, for a memoised run handing over its work: an interrupt at any depth of causes, or any
 * failure while the thread is interrupted. A recovery uses the narrow one, so a retry stopped
 * between attempts, or a bulkhead wait cut short, still reaches its fallback, as {@code
 * ResilienceBuilder} documents.
 *
 * <p>Used internally: the package is not exported.
 */
public final class Interrupts {

  private Interrupts() {}

  /**
   * Whether a failure is an interrupt: an {@link InterruptedException}, bare or as {@link
   * VTask#run()} wraps it in a {@link VTaskExecutionException}. Any other exception is a failure,
   * even one a cancellation caused, such as the {@code RetryExhaustedException} a retry that an
   * interrupt stops throws.
   *
   * @param failure the failure to read
   * @return true if the failure is an interrupt
   */
  public static boolean isInterrupt(Throwable failure) {
    return failure instanceof InterruptedException
        || (failure instanceof VTaskExecutionException wrapped
            && wrapped.getCause() instanceof InterruptedException);
  }

  /**
   * Throws {@code failure} as it is if it is an interrupt, by {@link #isInterrupt}, and returns
   * otherwise. A recovery that catches every failure calls this first, so an interrupt passes
   * through it unchanged and never reaches its function. The throw is unchecked, so a recovery
   * inside a {@code Supplier} can make it too.
   *
   * @param failure the failure the recovery caught
   * @param <T> inferred as {@code RuntimeException} at a call that names no other, so the call
   *     declares no checked exception
   * @throws T the failure itself, when it is an interrupt
   */
  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  public static <T extends Throwable> void throwIfInterrupt(Throwable failure) throws T {
    if (isInterrupt(failure)) {
      throw (T) failure;
    }
  }

  /**
   * Throws an interrupt as {@link #throwIfInterrupt} does, unless {@code recovery} came from {@link
   * #recoverWithAnyFailure}, which sees one too. The run loop calls this before it hands a failure
   * to the function of a {@code recoverWith}.
   *
   * @param failure the failure the recovery would see
   * @param recovery the function it would go to
   */
  public static void throwUnlessHandled(Throwable failure, Object recovery) {
    if (!(recovery instanceof AnyFailure<?>)) {
      throwIfInterrupt(failure);
    }
  }

  /**
   * Throws an interrupt as {@link VTask#run()} reports it, and returns for any other failure. A
   * bare {@link InterruptedException} is wrapped in a {@link VTaskExecutionException}, with the
   * interrupt status set again, as {@code run()} sets it. A wrapped one is thrown as it is, leaving
   * the status alone, since it may come from another thread. A recovery inside a {@code Supplier},
   * as on an {@code IOPath}, calls this rather than {@link #throwIfInterrupt}, so a checked
   * exception never leaves a method that declares none, and the cancellation is not lost.
   *
   * @param failure the failure the recovery caught
   */
  public static void throwIfInterruptUnchecked(Throwable failure) {
    if (failure instanceof InterruptedException interrupt) {
      Thread.currentThread().interrupt();
      throw new VTaskExecutionException(interrupt);
    }
    if (isInterrupt(failure)) {
      throw (VTaskExecutionException) failure;
    }
  }

  /**
   * A task that hands every failure of {@code task} to {@code recovery}, an interrupt included, and
   * runs the task it gives. This is {@code VTask.recoverWith} without its interrupt rule, for
   * library code that closes what it holds on any failure, or captures the outcome as a value. It
   * is a step of the same run loop, so a chain of them takes no stack.
   *
   * @param task the task to run
   * @param recovery gives the task to run in place of a failure; must not return null
   * @param <A> the task's result type
   * @return the task
   */
  public static <A> VTask<A> recoverWithAnyFailure(
      VTask<A> task, Function<? super Throwable, ? extends VTask<A>> recovery) {
    // From a step of ours, since a task class of the user's own may override recoverWith, and wrap
    // the function it is given, which would lose the mark
    return VTask.succeed(Unit.INSTANCE).flatMap(_ -> task).recoverWith(new AnyFailure<>(recovery));
  }

  /** Marks a recovery that sees an interrupt too, for the run loop to read. */
  private record AnyFailure<A>(Function<? super Throwable, ? extends VTask<A>> recovery)
      implements Function<Throwable, VTask<A>> {

    @Override
    public VTask<A> apply(Throwable failure) {
      return Objects.requireNonNull(recovery.apply(failure), "recovery must not return null");
    }
  }
}
