// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * The {@link Watermark} that {@link Watermark#boundedLateness} gives.
 *
 * @param lateness how far the watermark stays behind the latest time seen; never negative
 */
record BoundedLateness(Duration lateness) implements Watermark {

  BoundedLateness {
    Objects.requireNonNull(lateness, "lateness must not be null");
    if (lateness.isNegative()) {
      throw new IllegalArgumentException("lateness must not be negative, got: " + lateness);
    }
  }

  /**
   * Whether the watermark is at or past a time, once {@code latest} is the latest time seen. It
   * compares lengths of time, since {@code latest} less a long lateness may be no {@link Instant}.
   */
  boolean hasReached(Instant time, Instant latest) {
    return Duration.between(time, latest).compareTo(lateness) >= 0;
  }
}
