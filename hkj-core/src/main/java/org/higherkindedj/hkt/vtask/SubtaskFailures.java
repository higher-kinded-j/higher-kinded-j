// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.internal.Interrupts;

/**
 * Records each forked subtask's failure so the run can carry cancelled subtasks' cleanup failures
 * as suppressed exceptions on the failure the run throws.
 *
 * <p>A cancellation echo (an {@link InterruptedException}, bare or wrapped in a {@link
 * VTaskExecutionException}) is dropped, but its suppressed exceptions are kept. That lets nested
 * runs keep their failures: when an inner run's {@code InterruptedException} carries suppressed
 * cleanup failures, the outer run keeps them instead of dropping the whole echo.
 */
final class SubtaskFailures {

  private final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

  SubtaskFailures() {}

  /**
   * Wraps {@code task} so that every failure is recorded here, allowing the run to carry cancelled
   * subtasks' cleanup failures as suppressed exceptions.
   */
  <A> Callable<A> recorded(VTask<A> task) {
    return () -> executeUnchecked(task);
  }

  /** Runs the task, recording its failure, and throwing it without declaring it. */
  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  private <A, T extends Throwable> A executeUnchecked(VTask<A> task) throws T {
    try {
      return task.execute();
    } catch (Throwable t) {
      failures.add(t);
      throw (T) t;
    }
  }

  /**
   * Returns {@code primary}, with each recorded failure that is not a cancellation echo suppressed
   * onto it. A cancellation echo's suppressed exceptions are kept, so nested runs do not lose their
   * failures.
   */
  Throwable carriedBy(Throwable primary) {
    for (Throwable failure : failures) {
      if (Interrupts.isInterrupt(failure)) {
        for (Throwable suppressed : failure.getSuppressed()) {
          Cleanup.suppress(primary, suppressed);
        }
        if (failure instanceof VTaskExecutionException wrapped && wrapped.getCause() != null) {
          for (Throwable suppressed : wrapped.getCause().getSuppressed()) {
            Cleanup.suppress(primary, suppressed);
          }
        }
      } else {
        Cleanup.suppress(primary, failure);
      }
    }
    return primary;
  }
}
