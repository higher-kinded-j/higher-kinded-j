// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * Health indicator for VTask and VStream virtual thread operations.
 *
 * <p>Monitors error rates for virtual thread based computations to ensure system stability. Health
 * is determined by comparing the failure rate against a configurable threshold.
 *
 * <p>A VStream cut off once its response had started, by its timeout or by its client going away,
 * did not fail. A healthy endless stream ends no other way, so such a stream counts neither as a
 * success nor as an error here, though {@code hkj.vstream.errors} records it. One whose timeout
 * answered with a 504 is an error, as it is for a VTask.
 *
 * <p>Example health response:
 *
 * <pre>{@code
 * {
 * "status": "UP",
 * "details": {
 * "vtask.successCount": 100.0,
 * "vtask.errorCount": 0.0,
 * "vtask.totalCount": 100.0,
 * "vtask.successRate": 1.0,
 * "vstream.successCount": 50.0,
 * "vstream.errorCount": 5.0,
 * "vstream.abortedCount": 12.0,
 * "vstream.totalCount": 55.0,
 * "vstream.successRate": 0.909
 * }
 * }
 * }</pre>
 */
public class HkjVirtualThreadHealthIndicator implements HealthIndicator {

  private final HkjMetricsService metricsService;
  private final double errorThreshold;

  /**
   * Creates a new HkjVirtualThreadHealthIndicator with a default error threshold of 50%.
   *
   * @param metricsService the service providing VTask and VStream metrics
   */
  public HkjVirtualThreadHealthIndicator(HkjMetricsService metricsService) {
    this(metricsService, 0.5);
  }

  /**
   * Creates a new HkjVirtualThreadHealthIndicator with a custom error threshold.
   *
   * @param metricsService the service providing VTask and VStream metrics
   * @param errorThreshold the error rate threshold (0.0 to 1.0) above which status becomes DOWN
   */
  public HkjVirtualThreadHealthIndicator(HkjMetricsService metricsService, double errorThreshold) {
    this.metricsService = metricsService;
    this.errorThreshold = errorThreshold;
  }

  @Override
  public Health health() {
    if (metricsService == null) {
      return Health.outOfService().withDetail("reason", "Metrics service is unavailable").build();
    }

    try {
      double vTaskSuccess = metricsService.getVTaskSuccessCount();
      double vTaskError = metricsService.getVTaskErrorCount();
      double vStreamSuccess = metricsService.getVStreamSuccessCount();
      // The errors include the aborted streams. They are read first, so a stream aborted meanwhile
      // shows in the second count alone, and never as a failure. A registry that counts by step may
      // still give the two from different steps, and so show such a stream as a failure for a step
      double vStreamErrorOrAborted = metricsService.getVStreamErrorCount();
      double vStreamAborted = metricsService.getVStreamAbortedCount();
      double vStreamError = Math.max(0, vStreamErrorOrAborted - vStreamAborted);

      double vTaskSuccessRate = calculateSuccessRate(vTaskSuccess, vTaskError);
      double vStreamSuccessRate = calculateSuccessRate(vStreamSuccess, vStreamError);

      boolean vTaskDegraded = (1.0 - vTaskSuccessRate) > errorThreshold;
      boolean vStreamDegraded = (1.0 - vStreamSuccessRate) > errorThreshold;

      Health.Builder builder = (vTaskDegraded || vStreamDegraded) ? Health.down() : Health.up();

      return builder
          .withDetail("vtask.successCount", vTaskSuccess)
          .withDetail("vtask.errorCount", vTaskError)
          .withDetail("vtask.totalCount", vTaskSuccess + vTaskError)
          .withDetail("vtask.successRate", vTaskSuccessRate)
          .withDetail("vstream.successCount", vStreamSuccess)
          .withDetail("vstream.errorCount", vStreamError)
          .withDetail("vstream.abortedCount", vStreamAborted)
          .withDetail("vstream.totalCount", vStreamSuccess + vStreamError)
          .withDetail("vstream.successRate", vStreamSuccessRate)
          .build();
    } catch (Exception e) {
      return Health.down().withDetail("error", e.getMessage()).build();
    }
  }

  private double calculateSuccessRate(double success, double error) {
    double total = success + error;
    return total > 0 ? success / total : 1.0;
  }
}
