// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.time.Duration;
import java.util.Objects;

/**
 * How {@link VStream#windowByTime} decides that a window is complete. Elements can arrive out of
 * order, so an element from after a window's end does not mean that every element of the window has
 * arrived. The watermark is the time up to which the stream takes the elements to have arrived, and
 * a window closes when the watermark reaches its end.
 *
 * <p>It moves only as elements arrive, by the times they hold, and never by the wall clock.
 *
 * @see VStream#windowByTime
 */
public sealed interface Watermark permits BoundedLateness {

  /**
   * How far the watermark stays behind the latest time seen, as {@link #boundedLateness} was given
   * it. It is here for code that holds a watermark and has to say what it allows, such as a
   * configuration that logs its settings.
   *
   * @return The lateness. Never null, and never negative.
   */
  Duration lateness();

  /**
   * A watermark that stays {@code lateness} behind the latest time seen, so an element whose time
   * is less than that much earlier is still in its window, however long it took to arrive. With
   * {@link Duration#ZERO}, a window closes at the first element from its end or later, which suits
   * a source whose elements are in time order.
   *
   * <p>A longer lateness puts more elements in their windows, but gives each window later and holds
   * more of them in memory, as {@link VStream#windowByTime} describes.
   *
   * @param lateness How far behind the latest time seen an element may be. Must not be null or
   *     negative.
   * @return The watermark. Never null.
   * @throws NullPointerException if {@code lateness} is null.
   * @throws IllegalArgumentException if {@code lateness} is negative.
   */
  static Watermark boundedLateness(Duration lateness) {
    Objects.requireNonNull(lateness, "lateness must not be null");
    if (lateness.isNegative()) {
      throw new IllegalArgumentException("lateness must not be negative, got: " + lateness);
    }
    return new BoundedLateness(lateness);
  }
}
