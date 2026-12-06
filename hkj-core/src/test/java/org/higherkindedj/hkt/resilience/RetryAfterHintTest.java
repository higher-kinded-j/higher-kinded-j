// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.higherkindedj.hkt.resilience.RetryEvent.DelaySource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RetryAfterHint and the RetryEvent delay source")
class RetryAfterHintTest {

  /** A typed error that carries a hint, as a decoded Unavailable(retryAfter) would. */
  record Unavailable(Duration retryAfter) implements RetryAfterHint {
    @Override
    public Optional<Duration> retryAfterHint() {
      return Optional.of(retryAfter);
    }
  }

  @Test
  @DisplayName("of() reads the hint of a value that carries one, failure or typed error")
  void ofReadsAHintCarrier() {
    assertThat(
            RetryAfterHint.of(
                new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(3))))
        .contains(Duration.ofSeconds(3));
    assertThat(RetryAfterHint.of(new Unavailable(Duration.ofSeconds(30))))
        .contains(Duration.ofSeconds(30));
  }

  @Test
  @DisplayName("of() reads nothing from a value that carries no hint")
  void ofReadsNothingElse() {
    assertThat(RetryAfterHint.of(new IOException("reset"))).isEmpty();
    assertThat(RetryAfterHint.of("not a failure")).isEmpty();
  }

  @Test
  @DisplayName("of() refuses null")
  void ofRefusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> RetryAfterHint.of(null))
        .withMessage("value must not be null");
  }

  @Test
  @DisplayName("a CircuitOpenException's hint is its retryAfter, open or half-open")
  void circuitOpenExceptionHint() {
    assertThat(
            new CircuitOpenException(CircuitBreaker.Status.HALF_OPEN, Duration.ofSeconds(10))
                .retryAfterHint())
        .contains(Duration.ofSeconds(10));
  }

  @Test
  @DisplayName("a RetryEvent made without a delay source names the backoff schedule")
  void retryEventDefaultsToBackoff() {
    Instant now = Instant.now();
    IOException failure = new IOException("reset");

    assertThat(new RetryEvent(1, failure, Duration.ofMillis(5), now).delaySource())
        .isEqualTo(DelaySource.BACKOFF);
    assertThat(RetryEvent.of(1, failure, Duration.ofMillis(5)).delaySource())
        .isEqualTo(DelaySource.BACKOFF);
    assertThat(new RetryEvent(1, failure, Duration.ofMillis(5), now, DelaySource.HINT))
        .isNotEqualTo(new RetryEvent(1, failure, Duration.ofMillis(5), now));
  }

  @Test
  @DisplayName("a RetryEvent refuses a null delay source")
  void retryEventRefusesNullSource() {
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryEvent(1, new IOException(), Duration.ZERO, Instant.now(), null))
        .withMessage("delaySource must not be null");
  }
}
