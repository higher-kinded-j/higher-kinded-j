// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RetryAfterHint Test Suite")
class RetryAfterHintTest {

  /** A typed error that carries a hint, as a decoded Unavailable(retryAfter) would. */
  record Unavailable(Duration retryAfter) implements RetryAfterHint {
    @Override
    public Optional<Duration> retryAfterHint() {
      return Optional.of(retryAfter);
    }
  }

  /** A hint that breaks its contract. */
  static final class Broken implements RetryAfterHint {
    @Override
    public Optional<Duration> retryAfterHint() {
      return null; // on purpose, to test the refusal
    }
  }

  @Test
  @DisplayName("read() reads the hint of a value that carries one, failure or typed error")
  void readsAHintCarrier() {
    assertThat(
            RetryAfterHint.read(
                new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(3))))
        .contains(Duration.ofSeconds(3));
    assertThat(RetryAfterHint.read(new Unavailable(Duration.ofSeconds(30))))
        .contains(Duration.ofSeconds(30));
  }

  @Test
  @DisplayName("read() reads nothing from a value that carries no hint")
  void readsNothingElse() {
    assertThat(RetryAfterHint.read(new IOException("reset"))).isEmpty();
    assertThat(RetryAfterHint.read("not a failure")).isEmpty();
  }

  @Test
  @DisplayName("read() refuses null, and a hint that returns null, naming its class")
  void readRefusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> RetryAfterHint.read(null))
        .withMessage("value must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> RetryAfterHint.read(new Broken()))
        .withMessage(Broken.class.getName() + ".retryAfterHint() must not return null");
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
  @DisplayName("a CircuitOpenException refuses a null status or retryAfter")
  void circuitOpenExceptionRefusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> new CircuitOpenException(null, Duration.ZERO))
        .withMessage("status must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> new CircuitOpenException(CircuitBreaker.Status.OPEN, null))
        .withMessage("retryAfter must not be null");
  }
}
