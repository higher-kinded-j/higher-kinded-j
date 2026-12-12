// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.autoconfigure.HkjActuatorAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@DisplayName("HkjResilienceMetrics")
class HkjResilienceMetricsTest {
  private static MeterRegistry bound(
      Map<String, CircuitBreaker> breakers, Map<String, Bulkhead> bulkheads) {
    MeterRegistry registry = new SimpleMeterRegistry();
    new HkjResilienceMetrics(breakers, bulkheads).bindTo(registry);
    return registry;
  }

  private static double gauge(MeterRegistry registry, String meter, String name) {
    return registry.get(meter).tag("name", name).gauge().value();
  }

  private static Gauge findGauge(MeterRegistry registry, String meter, String name) {
    return registry.find(meter).tag("name", name).gauge();
  }

  private static double calls(MeterRegistry registry, String name, String outcome) {
    return registry
        .get("hkj.circuit_breaker.calls")
        .tag("name", name)
        .tag("outcome", outcome)
        .functionCounter()
        .count();
  }

  @Test
  @DisplayName("hkj.circuit_breaker.state reads 0 closed, 1 half-open and 2 open")
  void state() {
    CircuitBreaker closed = CircuitBreaker.withDefaults();
    CircuitBreaker open = CircuitBreaker.withDefaults();
    open.tripOpen();
    CircuitBreaker halfOpen =
        CircuitBreaker.create(CircuitBreakerConfig.builder().openDuration(Duration.ZERO).build());
    halfOpen.tripOpen();
    MeterRegistry registry =
        bound(Map.of("closed", closed, "open", open, "halfOpen", halfOpen), Map.of());
    assertThat(gauge(registry, "hkj.circuit_breaker.state", "closed")).isEqualTo(0);
    assertThat(gauge(registry, "hkj.circuit_breaker.state", "halfOpen")).isEqualTo(1);
    assertThat(gauge(registry, "hkj.circuit_breaker.state", "open")).isEqualTo(2);
  }

  @Test
  @DisplayName("hkj.circuit_breaker.calls counts each outcome, read from the breaker")
  void callsByOutcome() {
    CircuitBreaker payments =
        CircuitBreaker.create(CircuitBreakerConfig.builder().failureThreshold(1).build());
    MeterRegistry registry = bound(Map.of("payments", payments), Map.of());
    payments.protect(VTask.succeed("ok")).runSafe();
    payments.protect(VTask.<String>fail(new IllegalStateException("down"))).runSafe();
    payments.protect(VTask.succeed("ok")).runSafe();
    assertThat(calls(registry, "payments", "successful")).isEqualTo(1);
    assertThat(calls(registry, "payments", "failed")).isEqualTo(1);
    assertThat(calls(registry, "payments", "rejected")).isEqualTo(1);
    assertThat(
            registry
                .get("hkj.circuit_breaker.transitions")
                .tag("name", "payments")
                .functionCounter()
                .count())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("hkj.bulkhead.active and hkj.bulkhead.available read the bulkhead")
  void bulkheadGauges() {
    MeterRegistry registry = bound(Map.of(), Map.of("search", Bulkhead.withMaxConcurrent(4)));
    assertThat(gauge(registry, "hkj.bulkhead.active", "search")).isEqualTo(0);
    assertThat(gauge(registry, "hkj.bulkhead.available", "search")).isEqualTo(4);
  }

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(HkjAutoConfiguration.class, HkjActuatorAutoConfiguration.class))
          .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

  @Configuration(proxyBeanMethods = false)
  static class Resilience {
    @Bean
    CircuitBreaker paymentsBreaker() {
      return CircuitBreaker.withDefaults();
    }

    @Bean
    Bulkhead searchBulkhead() {
      return Bulkhead.withMaxConcurrent(4);
    }
  }

  @Test
  @DisplayName("binds every CircuitBreaker and Bulkhead bean, tagged with its bean name")
  void bindsTheBeans() {
    runner
        .withUserConfiguration(Resilience.class)
        .run(
            context -> {
              MeterRegistry registry = new SimpleMeterRegistry();
              context.getBean(HkjResilienceMetrics.class).bindTo(registry);
              assertThat(findGauge(registry, "hkj.circuit_breaker.state", "paymentsBreaker"))
                  .isNotNull();
              assertThat(findGauge(registry, "hkj.bulkhead.available", "searchBulkhead"))
                  .isNotNull();
            });
  }

  @Test
  @DisplayName("binds nothing, and starts, when the application has no breaker or bulkhead")
  void startsWithNone() {
    runner.run(
        context -> {
          MeterRegistry registry = new SimpleMeterRegistry();
          context.getBean(HkjResilienceMetrics.class).bindTo(registry);
          assertThat(registry.getMeters()).isEmpty();
        });
  }

  @Test
  @DisplayName("registers nothing when hkj.actuator.metrics-enabled is false")
  void absentWhenDisabled() {
    runner
        .withUserConfiguration(Resilience.class)
        .withPropertyValues("hkj.actuator.metrics-enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(HkjResilienceMetrics.class));
  }
}
