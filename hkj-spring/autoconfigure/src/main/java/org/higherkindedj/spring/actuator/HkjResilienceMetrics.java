// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;

/**
 * Binds the application's {@link CircuitBreaker} and {@link Bulkhead} beans to Micrometer, each
 * tagged {@code name} with its bean name.
 *
 * <p>For each circuit breaker:
 *
 * <ul>
 *   <li>{@code hkj.circuit_breaker.state}, a gauge: 0 closed, 1 half-open, 2 open;
 *   <li>{@code hkj.circuit_breaker.calls}, a counter tagged {@code outcome}: {@code successful},
 *       {@code failed} or {@code rejected};
 *   <li>{@code hkj.circuit_breaker.transitions}, a counter of its changes of state.
 * </ul>
 *
 * <p>For each bulkhead, the gauges {@code hkj.bulkhead.active}, the calls running now, and {@code
 * hkj.bulkhead.available}, the permits free.
 *
 * <p>Each meter reads the breaker's or bulkhead's own counts when it is scraped, so this keeps no
 * counts of its own.
 */
public class HkjResilienceMetrics implements MeterBinder {

  private final Map<String, CircuitBreaker> breakers;
  private final Map<String, Bulkhead> bulkheads;

  /**
   * Creates a binder over the given breakers and bulkheads.
   *
   * @param breakers the circuit breakers to bind, by bean name
   * @param bulkheads the bulkheads to bind, by bean name
   */
  public HkjResilienceMetrics(
      Map<String, CircuitBreaker> breakers, Map<String, Bulkhead> bulkheads) {
    this.breakers = new TreeMap<>(breakers);
    this.bulkheads = new TreeMap<>(bulkheads);
  }

  @Override
  public void bindTo(MeterRegistry registry) {
    breakers.forEach(
        (name, breaker) -> {
          Gauge.builder("hkj.circuit_breaker.state", breaker, b -> stateOf(b.currentStatus()))
              .description("Circuit breaker state: 0 closed, 1 half-open, 2 open")
              .tag("name", name)
              .register(registry);
          calls(registry, name, breaker, "successful", b -> b.metrics().successfulCalls());
          calls(registry, name, breaker, "failed", b -> b.metrics().failedCalls());
          calls(registry, name, breaker, "rejected", b -> b.metrics().rejectedCalls());
          FunctionCounter.builder(
                  "hkj.circuit_breaker.transitions", breaker, b -> b.metrics().stateTransitions())
              .description("Circuit breaker changes of state")
              .tag("name", name)
              .register(registry);
        });
    bulkheads.forEach(
        (name, bulkhead) -> {
          Gauge.builder("hkj.bulkhead.active", bulkhead, Bulkhead::activeCount)
              .description("Calls the bulkhead is running now")
              .tag("name", name)
              .register(registry);
          Gauge.builder("hkj.bulkhead.available", bulkhead, Bulkhead::availablePermits)
              .description("Permits the bulkhead has free")
              .tag("name", name)
              .register(registry);
        });
  }

  private static void calls(
      MeterRegistry registry,
      String name,
      CircuitBreaker breaker,
      String outcome,
      ToDoubleFunction<CircuitBreaker> count) {
    FunctionCounter.builder("hkj.circuit_breaker.calls", breaker, count)
        .description("Calls through the circuit breaker, by outcome")
        .tag("name", name)
        .tag("outcome", outcome)
        .register(registry);
  }

  private static double stateOf(CircuitBreaker.Status status) {
    return switch (status) {
      case CLOSED -> 0;
      case HALF_OPEN -> 1;
      case OPEN -> 2;
    };
  }
}
