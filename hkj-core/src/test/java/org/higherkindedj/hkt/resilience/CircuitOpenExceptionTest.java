// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("CircuitOpenException Test Suite")
class CircuitOpenExceptionTest {

  @Test
  @DisplayName("it refuses a null status or retryAfter")
  void refusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> new CircuitOpenException(null, Duration.ZERO))
        .withMessage("status must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> new CircuitOpenException(CircuitBreaker.Status.OPEN, null))
        .withMessage("retryAfter must not be null");
  }

  @Test
  @DisplayName("its hint is its retryAfter, open or half-open")
  void hintIsRetryAfter() {
    assertThat(
            new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ofSeconds(3))
                .retryAfterHint())
        .contains(Duration.ofSeconds(3));
    assertThat(
            new CircuitOpenException(CircuitBreaker.Status.HALF_OPEN, Duration.ofSeconds(10))
                .retryAfterHint())
        .contains(Duration.ofSeconds(10));
  }
}
