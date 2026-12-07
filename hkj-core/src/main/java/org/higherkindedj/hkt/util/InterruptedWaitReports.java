// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.util;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Remembers the wait reports made while one timed task stops. The timeout starts cancellation
 * before interrupting its worker. The worker binds this collector so it and its structured forks
 * can record the exact exception objects for the timeout to recognise.
 *
 * <p>Shared by the timeout and resilience packages within this module.
 */
public final class InterruptedWaitReports {
  private static final ScopedValue<InterruptedWaitReports> CURRENT = ScopedValue.newInstance();

  private final Set<Throwable> reports = Collections.newSetFromMap(new IdentityHashMap<>(1));
  private boolean cancelling;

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

  /** Lets the timed worker start recording reports before it receives the cancellation. */
  public synchronized void beginCancellation() {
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
    if (cancelling) {
      reports.add(report);
    }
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
