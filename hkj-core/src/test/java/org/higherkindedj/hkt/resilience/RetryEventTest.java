// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import org.higherkindedj.hkt.resilience.RetryEvent.DelaySource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RetryEvent Test Suite")
class RetryEventTest {

  private final IOException failure = new IOException("reset");
  private final Instant now = Instant.now();

  @Test
  @DisplayName("an event made without a delay source names the backoff schedule")
  void defaultsToBackoff() {
    assertThat(new RetryEvent(1, failure, Duration.ofMillis(5), now).delaySource())
        .isEqualTo(DelaySource.BACKOFF);
    assertThat(RetryEvent.of(1, failure, Duration.ofMillis(5)).delaySource())
        .isEqualTo(DelaySource.BACKOFF);
  }

  @Test
  @DisplayName("two events that differ only in their delay source are not equal")
  void delaySourceTakesPartInEquality() {
    assertThat(new RetryEvent(1, failure, Duration.ofMillis(5), now, DelaySource.HINT))
        .isNotEqualTo(new RetryEvent(1, failure, Duration.ofMillis(5), now));
  }

  @Test
  @DisplayName("an event refuses a null component")
  void refusesNullComponents() {
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryEvent(1, null, Duration.ZERO, now, DelaySource.BACKOFF))
        .withMessage("lastException must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryEvent(1, failure, null, now, DelaySource.BACKOFF))
        .withMessage("nextDelay must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryEvent(1, failure, Duration.ZERO, null, DelaySource.BACKOFF))
        .withMessage("timestamp must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> new RetryEvent(1, failure, Duration.ZERO, now, null))
        .withMessage("delaySource must not be null");
  }
}
