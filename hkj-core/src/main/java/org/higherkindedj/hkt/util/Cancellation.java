// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.util;

/**
 * Tells a run that was cancelled from one whose work failed. {@code VTask.memoize} and {@code Lazy}
 * keep no failure of a cancelled run, so a run waiting on it does the work instead, and both read a
 * failure by this one rule. A recovery reads a failure by a narrower one, {@code
 * vtask.internal.Interrupts}, which looks at the failure alone.
 *
 * <p>Used internally: the package is not exported.
 */
public final class Cancellation {

  private Cancellation() {}

  /**
   * Whether a run failed because it was cancelled: its thread is interrupted, or an {@link
   * InterruptedException} is the failure or one of its causes, at any depth, as when the work wraps
   * it in an exception of its own. That interrupt is not the waiting runs' own, so one of them does
   * the work instead of failing with it.
   *
   * @param failure the failure the run ended with
   * @return true if the run was cancelled
   */
  public static boolean cancelled(Throwable failure) {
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
