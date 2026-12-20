// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.spring.autoconfigure.HkjActuatorAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@DisplayName("HkjCircuitBreakerHealthIndicator")
class HkjCircuitBreakerHealthIndicatorTest {

  private static Map<String, Object> detailsOf(Health health, String breaker) {
    @SuppressWarnings("unchecked") // the indicator writes each breaker's details as a map
    Map<String, Object> details = (Map<String, Object>) health.getDetails().get(breaker);
    return details;
  }

  @Nested
  @DisplayName("status")
  class Statuses {

    @Test
    @DisplayName("is UP, with each breaker's status and counts, while every breaker is closed")
    void upWhileClosed() {
      CircuitBreaker payments = CircuitBreaker.withDefaults();
      CircuitBreaker search = CircuitBreaker.withDefaults();

      Health health =
          new HkjCircuitBreakerHealthIndicator(
                  Map.of("payments", payments, "search", search), Status.UP)
              .health();

      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(health.getDetails()).containsOnlyKeys("payments", "search");
      assertThat(detailsOf(health, "payments"))
          .containsEntry("status", "CLOSED")
          .containsEntry("successfulCalls", 0L)
          .containsEntry("failedCalls", 0L)
          .containsEntry("rejectedCalls", 0L)
          .containsKey("lastStateChange");
    }

    @Test
    @DisplayName("stays UP by default while a breaker is open, and names it in the details")
    void openLeavesItUpByDefault() {
      CircuitBreaker payments = CircuitBreaker.withDefaults();
      payments.tripOpen();

      Health health =
          new HkjCircuitBreakerHealthIndicator(Map.of("payments", payments), Status.UP).health();

      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(detailsOf(health, "payments")).containsEntry("status", "OPEN");
    }

    @Test
    @DisplayName("reports the configured status while any breaker is open")
    void openReportsTheConfiguredStatus() {
      CircuitBreaker payments = CircuitBreaker.withDefaults();
      CircuitBreaker search = CircuitBreaker.withDefaults();
      payments.tripOpen();

      Health health =
          new HkjCircuitBreakerHealthIndicator(
                  Map.of("payments", payments, "search", search), Status.OUT_OF_SERVICE)
              .health();

      assertThat(health.getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
      assertThat(detailsOf(health, "search")).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("is UP while a breaker is half-open, since it is letting a trial call through")
    void halfOpenIsUp() {
      CircuitBreaker payments =
          CircuitBreaker.create(CircuitBreakerConfig.builder().openDuration(Duration.ZERO).build());
      payments.tripOpen();

      Health health =
          new HkjCircuitBreakerHealthIndicator(Map.of("payments", payments), Status.DOWN).health();

      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(detailsOf(health, "payments")).containsEntry("status", "HALF_OPEN");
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
    static class Breakers {
      @Bean
      CircuitBreaker paymentsBreaker() {
        CircuitBreaker breaker = CircuitBreaker.withDefaults();
        breaker.tripOpen();
        return breaker;
      }
    }

    @Test
    @DisplayName("registers the indicator over every CircuitBreaker bean, by bean name")
    void registersOverTheBreakers() {
      runner
          .withUserConfiguration(Breakers.class)
          .run(
              context -> {
                Health health = context.getBean(HkjCircuitBreakerHealthIndicator.class).health();
                assertThat(health.getStatus()).isEqualTo(Status.UP);
                assertThat(health.getDetails()).containsOnlyKeys("paymentsBreaker");
              });
    }

    @Test
    @DisplayName("registers nothing when the application has no CircuitBreaker bean")
    void absentWithoutBreakers() {
      runner.run(
          context -> assertThat(context).doesNotHaveBean(HkjCircuitBreakerHealthIndicator.class));
    }

    @Test
    @DisplayName("registers nothing when management.health.hkj-circuit-breakers.enabled is false")
    void absentWhenDisabled() {
      runner
          .withUserConfiguration(Breakers.class)
          .withPropertyValues("management.health.hkj-circuit-breakers.enabled=false")
          .run(
              context ->
                  assertThat(context).doesNotHaveBean(HkjCircuitBreakerHealthIndicator.class));
    }

    @Test
    @DisplayName("reads hkj.actuator.circuit-breaker-open-status, in either case")
    void readsTheOpenStatus() {
      runner
          .withUserConfiguration(Breakers.class)
          .withPropertyValues("hkj.actuator.circuit-breaker-open-status=down")
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(HkjCircuitBreakerHealthIndicator.class)
                              .health()
                              .getStatus())
                      .isEqualTo(Status.DOWN));
    }
  }
}
