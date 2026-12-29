// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisplayName("HkjActuatorAutoConfiguration")
class HkjActuatorAutoConfigurationTest {

  // A registry added with withBean is always defined first, and would hide a wrong order
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  HkjAutoConfiguration.class, HkjActuatorAutoConfiguration.class));

  @Test
  @DisplayName("starts without HKJ's metrics when there is no registry")
  void startsWithoutRegistry() {
    runner.run(
        context ->
            assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(MeterRegistry.class)
                .doesNotHaveBean(HkjMetricsService.class));
  }

  @Test
  @DisplayName("finds the registry that Spring Boot configures")
  void findsBootsRegistry() {
    runner
        .withConfiguration(
            AutoConfigurations.of(
                MetricsAutoConfiguration.class,
                SimpleMetricsExportAutoConfiguration.class,
                CompositeMeterRegistryAutoConfiguration.class))
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(MeterRegistry.class)
                    .hasSingleBean(HkjMetricsService.class));
  }
}
