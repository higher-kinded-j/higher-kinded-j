// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerMetrics;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;

/**
 * Health indicator for the application's {@link CircuitBreaker} beans.
 *
 * <p>Each breaker appears in the details under its bean name, with its status and its call counts.
 * An open breaker is protecting the application from a dependency that is failing, which restarting
 * or removing this instance would not mend. So by default an open breaker leaves the indicator
 * {@code UP}, and the details say which breaker is open. Set {@code
 * hkj.actuator.circuit-breaker-open-status} to report an open breaker as another status, such as
 * {@code OUT_OF_SERVICE} or {@code DOWN}.
 *
 * <p>Example health response, with the default open status:
 *
 * <pre>{@code
 * {
 *   "status": "UP",
 *   "details": {
 *     "paymentsBreaker": {
 *       "status": "OPEN",
 *       "successfulCalls": 120,
 *       "failedCalls": 5,
 *       "rejectedCalls": 17,
 *       "lastStateChange": "2026-12-06T10:15:30Z"
 *     }
 *   }
 * }
 * }</pre>
 */
public class HkjCircuitBreakerHealthIndicator implements HealthIndicator {

  private final Map<String, CircuitBreaker> breakers;
  private final Status openStatus;

  /**
   * Creates an indicator over the given breakers.
   *
   * @param breakers the breakers to report, by bean name
   * @param openStatus the status to report while any breaker is open
   */
  public HkjCircuitBreakerHealthIndicator(Map<String, CircuitBreaker> breakers, Status openStatus) {
    this.breakers = new TreeMap<>(breakers);
    this.openStatus = openStatus;
  }

  @Override
  public Health health() {
    Map<String, Object> details = new LinkedHashMap<>();
    boolean anyOpen = false;
    for (Map.Entry<String, CircuitBreaker> entry : breakers.entrySet()) {
      CircuitBreaker.Status status = entry.getValue().currentStatus();
      anyOpen |= status == CircuitBreaker.Status.OPEN;
      details.put(entry.getKey(), detailsOf(status, entry.getValue().metrics()));
    }
    return Health.status(anyOpen ? openStatus : Status.UP).withDetails(details).build();
  }

  private static Map<String, Object> detailsOf(
      CircuitBreaker.Status status, CircuitBreakerMetrics metrics) {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("status", status.name());
    details.put("successfulCalls", metrics.successfulCalls());
    details.put("failedCalls", metrics.failedCalls());
    details.put("rejectedCalls", metrics.rejectedCalls());
    details.put("lastStateChange", metrics.lastStateChange().toString());
    return details;
  }
}
