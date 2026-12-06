// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * A failure that says how long to wait before trying again, such as a remote service's {@code
 * Retry-After} or the time left before an open circuit lets a call through.
 *
 * <p>A {@link RetryPolicy} reads it when given {@link #of} through {@link RetryPolicy#delayFrom}. A
 * retried failure that carries a hint then waits as long as the hint says, and any other failure
 * waits as the backoff schedule says:
 *
 * <pre>{@code
 * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
 *     .delayFrom(RetryAfterHint::of)
 *     .withMaxDelay(Duration.ofMinutes(1));
 * }</pre>
 *
 * <p>{@link CircuitOpenException} carries one: the time before the circuit lets a call through. A
 * typed error can carry one too, read by {@link #of} through the typed retry overloads, such as
 * {@code VResultPath.withRetry(retryOn, RetryAfterHint::of, policy)}.
 *
 * @see RetryPolicy#delayFrom
 */
public interface RetryAfterHint {

  /**
   * Returns how long this failure says to wait before trying again, if it says.
   *
   * @return the wait, or empty when this failure gives none
   */
  Optional<Duration> retryAfterHint();

  /**
   * Reads the hint from a value that carries one: a failure, or a typed error, that implements
   * {@code RetryAfterHint}. This is the hint function to give {@link RetryPolicy#delayFrom} and the
   * typed retry overloads.
   *
   * @param value the failure or typed error to read; must not be null
   * @return the value's hint, or empty when it carries none
   * @throws NullPointerException if value is null
   */
  static Optional<Duration> of(Object value) {
    Objects.requireNonNull(value, "value must not be null");
    return value instanceof RetryAfterHint hint ? hint.retryAfterHint() : Optional.empty();
  }
}
