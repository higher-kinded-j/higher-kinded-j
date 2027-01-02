// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Exception thrown when a {@link CircuitBreaker} rejects a call: it is open, or it is half-open and
 * every probe place is taken.
 *
 * <p>This exception indicates that the circuit breaker has determined the protected service is
 * unhealthy, or is still testing whether it has recovered, and is not letting this call through.
 * {@link #status()} says which. For an open circuit, {@link #retryAfter()} is approximately how
 * long before it half-opens and lets a probe through. For a half-open one, it is the call timeout,
 * by which a running probe that stops when interrupted has given up its place. Neither promises
 * that a call will then be admitted: a probe that fails or times out re-opens the circuit for its
 * open duration.
 *
 * <p>As a {@link RetryAfterHint}, it gives the same duration to a {@link RetryPolicy} that reads
 * hints through {@link RetryPolicy#delayFrom}, so a retry that retries this rejection waits for the
 * circuit rather than for its backoff schedule. A retry whose policy reads no wait from it stops at
 * it and rethrows it, as does one that runs out of attempts on it, so the caller gets the rejection
 * rather than a {@link RetryExhaustedException}. A retry matches the class thrown, not a cause: a
 * rejection wrapped in another exception is retried as that exception is.
 *
 * <p>The exception a breaker throws records no stack trace. A breaker turns calls away at the rate
 * they arrive, which is when the service behind it can least afford the cost, and a trace would
 * cost more than the call it stands for. Its message names the breaker, where it was created with
 * {@link CircuitBreaker#create(String, CircuitBreakerConfig)}. One made with the public constructor
 * records its trace, as any exception does.
 *
 * @see CircuitBreaker
 */
public class CircuitOpenException extends RuntimeException implements RetryAfterHint {

  // Pinned to the class's computed value, so a form an earlier release serialised reads back
  private static final long serialVersionUID = 7816206292341457535L;

  private final CircuitBreaker.Status status;
  private final Duration retryAfter;

  /**
   * Creates a new CircuitOpenException.
   *
   * @param status the status of the circuit breaker when it rejected the call: {@code OPEN}, or
   *     {@code HALF_OPEN} when every probe place was taken; must not be null
   * @param retryAfter for {@code OPEN}, approximately the time before the circuit half-opens; for
   *     {@code HALF_OPEN}, the call timeout; must not be null
   * @throws NullPointerException if status or retryAfter is null
   */
  public CircuitOpenException(CircuitBreaker.Status status, Duration retryAfter) {
    Objects.requireNonNull(status, "status must not be null");
    Objects.requireNonNull(retryAfter, "retryAfter must not be null");
    super("Circuit breaker is " + status + ", retry after " + retryAfter);
    this.status = status;
    this.retryAfter = retryAfter;
  }

  /**
   * Creates the exception a breaker turns a call away with, which records no stack trace.
   *
   * @param status the status of the circuit breaker when it rejected the call; must not be null
   * @param retryAfter as for the public constructor; must not be null
   * @param breakerName the breaker's name, or empty for a breaker created without one
   */
  CircuitOpenException(CircuitBreaker.Status status, Duration retryAfter, String breakerName) {
    Objects.requireNonNull(status, "status must not be null");
    Objects.requireNonNull(retryAfter, "retryAfter must not be null");
    super(
        "Circuit breaker "
            + (breakerName.isEmpty() ? "" : "'" + breakerName + "' ")
            + "is "
            + status
            + ", retry after "
            + retryAfter,
        null,
        true,
        false);
    this.status = status;
    this.retryAfter = retryAfter;
  }

  /**
   * Returns the status of the circuit breaker when the call was rejected.
   *
   * @return the circuit breaker status
   */
  public CircuitBreaker.Status status() {
    return status;
  }

  /**
   * Returns how long to wait before trying again: for an open circuit, approximately the time
   * before it half-opens; for a half-open one, the call timeout, by which a running probe that
   * stops when interrupted has given up its place. It does not promise that the next call is
   * admitted.
   *
   * @return the retry-after duration
   */
  public Duration retryAfter() {
    return retryAfter;
  }

  /**
   * Returns {@link #retryAfter()} as the hint a {@link RetryPolicy} reads through {@link
   * RetryPolicy#delayFrom}.
   *
   * @return the retry-after duration, always present
   */
  @Override
  public Optional<Duration> retryAfterHint() {
    return Optional.of(retryAfter);
  }
}
