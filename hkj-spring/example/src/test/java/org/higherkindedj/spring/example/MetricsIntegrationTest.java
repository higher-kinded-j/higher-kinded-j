// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The metrics test that {@code hkj-spring/ACTUATOR.md} shows under "Testing Metrics Collection";
 * change both together. It shares its application context with {@link EndToEndIntegrationTest}.
 */
@SpringBootTest(classes = HkjSpringExampleApplication.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("Metrics Integration Tests")
class MetricsIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Autowired private MeterRegistry meterRegistry;

  @Test
  @DisplayName("Should count an Either once its request is answered")
  void shouldRecordEitherMetrics() throws Exception {
    Counter successes = meterRegistry.counter("hkj.either.invocations", "result", "success");
    double before = successes.count();

    mockMvc.perform(get("/api/users/1")).andExpect(status().isOk());

    assertThat(successes.count()).isEqualTo(before + 1);
  }
}
