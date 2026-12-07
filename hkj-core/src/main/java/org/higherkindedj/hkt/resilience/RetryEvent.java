// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Event record emitted on each retry attempt, enabling monitoring and logging.
 *
 * <p>{@code RetryEvent} provides detailed information about a retry attempt: which attempt number
 * it was, what exception triggered the retry, how long the next delay will be, where that delay
 * came from, and when the event occurred.
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100))
 *     .onRetry(event -> log.warn(
 *         "Retry attempt {} after {}: {}",
 *         event.attemptNumber(),
 *         event.nextDelay(),
 *         event.lastException().getMessage()));
 * }</pre>
 *
 * @param attemptNumber the 1-based attempt number that just failed
 * @param lastException the exception that triggered this retry; must not be null
 * @param nextDelay the delay before the next attempt; must not be null
 * @param timestamp when this event occurred; must not be null
 * @param delaySource where {@code nextDelay} came from: the policy's backoff schedule, or the
 *     failure's hint; must not be null
 * @see RetryPolicy#onRetry(java.util.function.Consumer)
 */
public record RetryEvent(
    int attemptNumber,
    Throwable lastException,
    Duration nextDelay,
    Instant timestamp,
    DelaySource delaySource) {

  /** Where a retry's delay came from. */
  public enum DelaySource {
    /** The policy's backoff schedule, from the attempt number. */
    BACKOFF,
    /**
     * The hint read from the failure, by the policy's {@link RetryPolicy#delayFrom} or a typed
     * retry's own hint, capped at the policy's maximum delay.
     */
    HINT
  }

  /**
   * Creates a RetryEvent.
   *
   * @param attemptNumber the 1-based attempt number that just failed
   * @param lastException the exception that triggered this retry; must not be null
   * @param nextDelay the delay before the next attempt; must not be null
   * @param timestamp when this event occurred; must not be null
   * @param delaySource where {@code nextDelay} came from; must not be null
   * @throws NullPointerException if any argument but {@code attemptNumber} is null
   */
  public RetryEvent {
    Objects.requireNonNull(lastException, "lastException must not be null");
    Objects.requireNonNull(nextDelay, "nextDelay must not be null");
    Objects.requireNonNull(timestamp, "timestamp must not be null");
    Objects.requireNonNull(delaySource, "delaySource must not be null");
  }

  /**
   * Creates a RetryEvent whose delay came from the policy's backoff schedule.
   *
   * @param attemptNumber the 1-based attempt number that just failed
   * @param lastException the exception that triggered this retry; must not be null
   * @param nextDelay the delay before the next attempt; must not be null
   * @param timestamp when this event occurred; must not be null
   * @throws NullPointerException if any argument but {@code attemptNumber} is null
   */
  public RetryEvent(
      int attemptNumber, Throwable lastException, Duration nextDelay, Instant timestamp) {
    this(attemptNumber, lastException, nextDelay, timestamp, DelaySource.BACKOFF);
  }

  /**
   * Creates a RetryEvent with the current timestamp, whose delay came from the policy's backoff
   * schedule.
   *
   * @param attemptNumber the 1-based attempt number that just failed
   * @param lastException the exception that triggered this retry; must not be null
   * @param nextDelay the delay before the next attempt; must not be null
   * @return a new RetryEvent with the current time as the timestamp
   * @throws NullPointerException if lastException or nextDelay is null
   */
  public static RetryEvent of(int attemptNumber, Throwable lastException, Duration nextDelay) {
    return new RetryEvent(attemptNumber, lastException, nextDelay, Instant.now());
  }
}
