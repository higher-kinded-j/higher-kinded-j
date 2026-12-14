// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.util;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.jspecify.annotations.Nullable;

/**
 * Remembers the wait reports made while one timed task stops. The timeout starts cancellation
 * before it interrupts the task. The timeout binds this collector around the task, so that the task
 * and its forks can record the exact exception objects for the timeout to recognise.
 *
 * <p>A timed task runs on its caller's thread, so a timeout nested in another is interrupted by the
 * enclosing one's cancellation, not by a cancellation of its own. A collector therefore also counts
 * as cancelling once the collector bound where it was made, if any, is cancelling.
 *
 * <p>Shared by the timeout and resilience packages within this module.
 */
public final class InterruptedWaitReports {
  private static final ScopedValue<InterruptedWaitReports> CURRENT = ScopedValue.newInstance();

  static {
    // A fork records into the collector its forking thread is inside
    ContextPropagation.register(CURRENT);
  }

  private final Set<Throwable> reports = Collections.newSetFromMap(new IdentityHashMap<>(1));
  private final @Nullable InterruptedWaitReports enclosing;
  private volatile boolean cancelling;

  private InterruptedWaitReports(@Nullable InterruptedWaitReports enclosing) {
    this.enclosing = enclosing;
  }

  /**
   * Makes a collector for a timed task, inside the one bound on the current thread, if any.
   *
   * @return a collector that is not cancelling yet
   */
  public static InterruptedWaitReports forTimedTask() {
    return new InterruptedWaitReports(CURRENT.isBound() ? CURRENT.get() : null);
  }

  /**
   * Runs the timed work with this collector in scope.
   *
   * @param work the timed work
   * @param <A> the work's result type
   * @param <X> the work's exception type
   * @return the result of the work
   * @throws X if the work fails
   */
  public <A extends @Nullable Object, X extends Throwable> A within(
      Cleanup.Work<? extends A, X> work) throws X {
    return ScopedValue.where(CURRENT, this).call(work::get);
  }

  /** Lets the timed task start recording reports before it receives the cancellation. */
  public void beginCancellation() {
    cancelling = true;
  }

  /**
   * Records the report for a cancelling timeout.
   *
   * @param report the wait's exception
   * @param <X> the type of the report
   * @return the original exception to throw
   */
  public static <X extends RuntimeException> X record(X report) {
    if (CURRENT.isBound()) {
      CURRENT.get().recordIfCancelling(report);
    }
    return report;
  }

  private synchronized void recordIfCancelling(Throwable report) {
    if (isCancelling()) {
      reports.add(report);
    }
  }

  private boolean isCancelling() {
    for (InterruptedWaitReports collector = this;
        collector != null;
        collector = collector.enclosing) {
      if (collector.cancelling) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether this exact exception was reported while the timed task was stopping.
   *
   * @param report the exception to look up
   * @return true if this collector holds the report
   */
  public synchronized boolean contains(@Nullable Throwable report) {
    return reports.contains(report);
  }
}
