// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

/**
 * An exception that stands, inside a retry, for a value the retry selected, such as a typed error
 * in a {@code Left}.
 *
 * <p>A retry repeats failures, so a typed retry throws a selected value to itself inside an
 * exception of its own, and gives the value back at the end. A {@link RetryObserver}, or a listener
 * set with {@link RetryPolicy#onRetry} or a hint given to {@link RetryPolicy#delayFrom}, sees that
 * exception, and reads the value from it here:
 *
 * <pre>{@code
 * Object cause = event.lastException() instanceof RetrySignal signal
 *     ? signal.selected()
 *     : event.lastException();
 * }</pre>
 */
public interface RetrySignal {

  /**
   * The value the retry selected: the error a {@code Left} holds, or the exception that carries an
   * HTTP error response.
   *
   * @return the selected value; never null
   */
  Object selected();
}
