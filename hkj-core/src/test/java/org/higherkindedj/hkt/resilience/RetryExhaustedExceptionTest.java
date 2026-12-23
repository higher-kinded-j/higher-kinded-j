// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RetryExhaustedException Test Suite")
class RetryExhaustedExceptionTest {

  @Test
  @DisplayName("it refuses a null cause")
  @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
  void refusesANullCause() {
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryExhaustedException("exhausted", null, 3))
        .withMessage("cause must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> RetryExhaustedException.of(null, 3))
        .withMessage("cause must not be null");
  }

  @Test
  @DisplayName("its cause is the last failure, and its attempts the count made")
  void holdsTheLastFailure() {
    IllegalStateException last = new IllegalStateException("last");

    RetryExhaustedException exhausted = RetryExhaustedException.of(last, 3);

    assertThat(exhausted.getCause()).isSameAs(last);
    assertThat(exhausted.getAttempts()).isEqualTo(3);
    assertThat(exhausted).hasMessage("Retry exhausted after 3 attempts");
  }
}
