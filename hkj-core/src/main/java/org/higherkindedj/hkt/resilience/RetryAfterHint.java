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
 * <p>A {@link RetryPolicy} reads it when given {@link #read} through {@link RetryPolicy#delayFrom}.
 * A retried failure that carries a hint then waits as long as the hint says, up to the policy's
 * {@link RetryPolicy#maxDelay() maximum delay}, and any other failure waits as the backoff schedule
 * says:
 *
 * <pre>{@code
 * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
 *     .delayFrom(RetryAfterHint::read)
 *     .withMaxDelay(Duration.ofMinutes(1));
 * }</pre>
 *
 * <p>{@link CircuitOpenException} carries one: the time before the circuit lets a call through. A
 * typed error can carry one too. A policy that reads hints with {@link #read} reads a {@code Left}
 * that a railway-aware {@code withRetry(retryOn, policy)} on {@code VResultPath} or {@code
 * EitherPath} retries, as it reads a failure; the typed overload {@code withRetry(retryOn,
 * RetryAfterHint::read, policy)} reads it whatever the policy.
 *
 * @see RetryPolicy#delayFrom
 */
public interface RetryAfterHint {

  /**
   * Returns how long this failure says to wait before trying again, if it says.
   *
   * @return the wait, or empty when this failure gives none; never null
   */
  Optional<Duration> retryAfterHint();

  /**
   * Reads the hint from a value that carries one: a failure, or a typed error, that implements
   * {@code RetryAfterHint}. This is the hint function to give {@link RetryPolicy#delayFrom} and the
   * typed retry overloads.
   *
   * @param value the failure or typed error to read; must not be null
   * @return the value's hint, or empty when it carries none
   * @throws NullPointerException if value is null, or its {@link #retryAfterHint()} returns null
   */
  static Optional<Duration> read(Object value) {
    Objects.requireNonNull(value, "value must not be null");
    return value instanceof RetryAfterHint hint
        ? Objects.requireNonNull(
            hint.retryAfterHint(),
            () -> value.getClass().getName() + ".retryAfterHint() must not return null")
        : Optional.empty();
  }
}
