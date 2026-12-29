// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.cumulative.CumulativeCounter;
import io.micrometer.core.instrument.simple.CountingMode;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

@DisplayName("HkjVirtualThreadHealthIndicator Tests")
class HkjVirtualThreadHealthIndicatorTest {

  private MeterRegistry meterRegistry;
  private HkjMetricsService metricsService;
  private HkjVirtualThreadHealthIndicator healthIndicator;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    metricsService = new HkjMetricsService(meterRegistry);
    healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService);
  }

  @Nested
  @DisplayName("Null Metrics Tests")
  class NullMetricsTests {
    @Test
    @DisplayName("Should return OUT_OF_SERVICE when metrics service is null")
    void shouldReturnOutOfServiceWhenMetricsServiceIsNull() {
      HkjVirtualThreadHealthIndicator indicator = new HkjVirtualThreadHealthIndicator(null);
      Health health = indicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
      assertThat(health.getDetails()).containsEntry("reason", "Metrics service is unavailable");
    }
  }

  @Nested
  @DisplayName("No Invocations Tests")
  class NoInvocationsTests {
    @Test
    @DisplayName("Should return UP when there are no invocations")
    void shouldReturnUpWhenNoInvocations() {
      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(health.getDetails()).containsEntry("vtask.successRate", 1.0);
      assertThat(health.getDetails()).containsEntry("vstream.successRate", 1.0);
    }
  }

  @Nested
  @DisplayName("Healthy State Tests")
  class HealthyStateTests {
    @Test
    @DisplayName("Should return UP when error rates are below threshold")
    void shouldReturnUpWhenHealthy() {
      // 90% success rate for VTask
      recordVTask(90, 10);
      // 80% success rate for VStream
      recordVStream(80, 20);

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.UP);
      // Detaylar artık double olduğu için 90.0 ve 80.0 olarak kontrol ediyoruz
      assertThat(health.getDetails()).containsEntry("vtask.successCount", 90.0);
      assertThat(health.getDetails()).containsEntry("vstream.successCount", 80.0);
    }
  }

  @Nested
  @DisplayName("Streams that ended with their request")
  class AbortedStreamTests {
    @Test
    @DisplayName("Should return UP when streams only ended with their request")
    void shouldReturnUpWhenStreamsWereOnlyAborted() {
      recordAborted(10);

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(health.getDetails())
          .containsEntry("vstream.abortedCount", 10.0)
          .containsEntry("vstream.errorCount", 0.0)
          .containsEntry("vstream.totalCount", 0.0);
      assertThat(metricsService.getVStreamErrorCount()).isEqualTo(10.0);
    }

    @Test
    @DisplayName("Should return DOWN when the other streams fail, however many were aborted")
    void shouldReturnDownWhenTheOthersFail() {
      recordVStream(1, 2);
      recordAborted(10);

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.DOWN);
      assertThat(health.getDetails()).containsEntry("vstream.errorCount", 2.0);
    }

    @Test
    @DisplayName("Should compare counts of the same step when the registry reports by step")
    void shouldCompareCountsOfTheSameStep() {
      MockClock clock = new MockClock();
      SimpleMeterRegistry byStep = new SimpleMeterRegistry(STEP_CONFIG, clock);
      metricsService = new HkjMetricsService(byStep);
      healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService);
      recordAborted(10);
      clock.add(STEP_CONFIG.step());
      assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.UP);
      recordVStream(1, 9);
      clock.add(STEP_CONFIG.step());

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.DOWN);
      assertThat(health.getDetails())
          .containsEntry("vstream.errorCount", 9.0)
          .containsEntry("vstream.abortedCount", 0.0);
    }

    @Test
    @DisplayName("Should tell them from failures when a filter drops the error types")
    void shouldTellThemApartWithoutTheErrorTypes() {
      SimpleMeterRegistry filtered = new SimpleMeterRegistry();
      filtered.config().meterFilter(MeterFilter.ignoreTags("error_type"));
      metricsService = new HkjMetricsService(filtered);
      healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService);

      recordAborted(10);
      assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.UP);

      recordVStream(1, 2);
      assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.DOWN);
    }

    @Test
    @DisplayName("Should return UP when a stream is aborted between the reads of its two counts")
    void shouldReturnUpWhenAStreamIsAbortedBetweenTheReads() {
      metricsService =
          new HkjMetricsService(meterRegistry) {
            @Override
            public double getVStreamErrorCount() {
              return thenAbortAStream(super.getVStreamErrorCount());
            }

            @Override
            public double getVStreamAbortedCount() {
              return thenAbortAStream(super.getVStreamAbortedCount());
            }

            private double thenAbortAStream(double count) {
              recordVStreamAborted("StreamAborted");
              return count;
            }
          };
      healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService);

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.UP);
      assertThat(health.getDetails())
          .containsEntry("vstream.errorCount", 0.0)
          .containsEntry("vstream.abortedCount", 1.0);
    }

    @Test
    @DisplayName("Should return UP at every point while an aborted stream is recorded")
    void shouldReturnUpWhileAnAbortedStreamIsRecorded() {
      List<Status> statuses = new ArrayList<>();
      SimpleMeterRegistry checkedAtEachCount =
          new SimpleMeterRegistry() {
            @Override
            protected Counter newCounter(Meter.Id id) {
              return new CumulativeCounter(id) {
                @Override
                public void increment(double amount) {
                  super.increment(amount);
                  statuses.add(healthIndicator.health().getStatus());
                }
              };
            }
          };
      metricsService = new HkjMetricsService(checkedAtEachCount);
      healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService);

      recordAborted(1);
      assertThat(statuses).hasSizeGreaterThan(1).containsOnly(Status.UP);
    }

    private void recordAborted(int count) {
      for (int i = 0; i < count; i++) metricsService.recordVStreamAborted("StreamAborted");
    }

    private static final SimpleConfig STEP_CONFIG =
        new SimpleConfig() {
          @Override
          public String get(String key) {
            return null;
          }

          @Override
          public CountingMode mode() {
            return CountingMode.STEP;
          }
        };
  }

  @Nested
  @DisplayName("Degraded State Tests")
  class DegradedStateTests {
    @Test
    @DisplayName("Should return DOWN when VTask error rate exceeds threshold")
    void shouldReturnDownWhenVTaskDegraded() {
      // 40% success rate (60% error rate > 50% threshold)
      recordVTask(40, 60);
      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.DOWN);
      assertThat(health.getDetails()).containsEntry("vtask.successRate", 0.4);
    }

    @Test
    @DisplayName("Should return DOWN when VStream error rate exceeds threshold")
    void shouldReturnDownWhenVStreamDegraded() {
      // 30% success rate (70% error rate > 50% threshold)
      recordVStream(30, 70);
      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.DOWN);
      assertThat(health.getDetails()).containsEntry("vstream.successRate", 0.3);
    }
  }

  @Nested
  @DisplayName("Custom Threshold Tests")
  class CustomThresholdTests {
    @Test
    @DisplayName("Should use custom threshold for health calculation")
    void shouldHandleCustomThreshold() {
      // Set strict 10% threshold (0.1 error threshold)
      healthIndicator = new HkjVirtualThreadHealthIndicator(metricsService, 0.1);

      // 15% error rate should trigger DOWN
      recordVTask(85, 15);

      Health health = healthIndicator.health();
      assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    }
  }

  private void recordVTask(int success, int error) {
    for (int i = 0; i < success; i++) metricsService.recordVTaskSuccess();
    for (int i = 0; i < error; i++) metricsService.recordVTaskError("Error");
  }

  private void recordVStream(int success, int error) {
    for (int i = 0; i < success; i++) metricsService.recordVStreamSuccess();
    for (int i = 0; i < error; i++) metricsService.recordVStreamError("Error");
  }
}
