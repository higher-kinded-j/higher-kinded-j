// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market.pipeline;

import java.time.Duration;
import java.util.Objects;
import org.higherkindedj.hkt.vstream.Watermark;

/**
 * Configuration for the market data pipeline.
 *
 * @param enrichmentConcurrency max concurrent enrichment lookups
 * @param riskConcurrency max concurrent risk assessments
 * @param windowSize how long each aggregation window is, in the ticks' own time
 * @param watermark how far a tick may be behind the latest one, and still be sure of its window
 * @param maxTicks max ticks to process (safety valve for demos)
 */
public record PipelineConfig(
    int enrichmentConcurrency,
    int riskConcurrency,
    Duration windowSize,
    Watermark watermark,
    int maxTicks) {

  public PipelineConfig {
    if (enrichmentConcurrency <= 0) {
      throw new IllegalArgumentException("enrichmentConcurrency must be positive");
    }
    if (riskConcurrency <= 0) {
      throw new IllegalArgumentException("riskConcurrency must be positive");
    }
    Objects.requireNonNull(windowSize, "windowSize must not be null");
    if (!windowSize.isPositive()) {
      throw new IllegalArgumentException("windowSize must be positive");
    }
    Objects.requireNonNull(watermark, "watermark must not be null");
    if (maxTicks <= 0) {
      throw new IllegalArgumentException("maxTicks must be positive");
    }
  }

  /**
   * Default configuration suitable for demos. The simulated feeds run as fast as they are read, so
   * one can be all 50 ticks, a second apart, ahead of another; a lateness of a minute covers that.
   */
  public static PipelineConfig defaults() {
    return new PipelineConfig(
        8, 4, Duration.ofSeconds(5), Watermark.boundedLateness(Duration.ofMinutes(1)), 50);
  }
}
