// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.junit.jupiter.api.Nested;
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

  @Nested
  @DisplayName("circuit breakers")
  class CircuitBreakers {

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

      assertThat(registry.get("hkj.circuit_breaker.state").tag("name", "closed").gauge().value())
          .isEqualTo(0);
      assertThat(registry.get("hkj.circuit_breaker.state").tag("name", "halfOpen").gauge().value())
          .isEqualTo(1);
      assertThat(registry.get("hkj.circuit_breaker.state").tag("name", "open").gauge().value())
          .isEqualTo(2);
    }

    @Test
    @DisplayName("hkj.circuit_breaker.calls counts each outcome, read from the breaker")
    void calls() {
      CircuitBreaker payments =
          CircuitBreaker.create(CircuitBreakerConfig.builder().failureThreshold(1).build());
      MeterRegistry registry = bound(Map.of("payments", payments), Map.of());

      payments.protect(VTask.succeed("ok")).runSafe();
      payments.protect(VTask.<String>fail(new IllegalStateException("down"))).runSafe();
      payments.protect(VTask.succeed("ok")).runSafe(); // the breaker is open, so this is rejected

      assertThat(callCount(registry, "successful")).isEqualTo(1);
      assertThat(callCount(registry, "failed")).isEqualTo(1);
      assertThat(callCount(registry, "rejected")).isEqualTo(1);
      assertThat(
              registry
                  .get("hkj.circuit_breaker.transitions")
                  .tag("name", "payments")
                  .functionCounter()
                  .count())
          .isEqualTo(1);
    }

    private double callCount(MeterRegistry registry, String outcome) {
      return registry
          .get("hkj.circuit_breaker.calls")
          .tag("name", "payments")
          .tag("outcome", outcome)
          .functionCounter()
          .count();
    }
  }

  @Nested
  @DisplayName("bulkheads")
  class Bulkheads {

    @Test
    @DisplayName("hkj.bulkhead.active and hkj.bulkhead.available read the bulkhead")
    void gauges() {
      Bulkhead search = Bulkhead.withMaxConcurrent(4);
      MeterRegistry registry = bound(Map.of(), Map.of("search", search));

      assertThat(registry.get("hkj.bulkhead.active").tag("name", "search").gauge().value())
          .isEqualTo(0);
      assertThat(registry.get("hkj.bulkhead.available").tag("name", "search").gauge().value())
          .isEqualTo(4);
    }
  }

  @Nested
  @DisplayName("auto-configuration")
  class AutoConfigured {

    private final ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    HkjAutoConfiguration.class, HkjActuatorAutoConfiguration.class))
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
                assertThat(
                        registry
                            .find("hkj.circuit_breaker.state")
                            .tag("name", "paymentsBreaker")
                            .gauge())
                    .isNotNull();
                assertThat(
                        registry
                            .find("hkj.bulkhead.available")
                            .tag("name", "searchBulkhead")
                            .gauge())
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
}
