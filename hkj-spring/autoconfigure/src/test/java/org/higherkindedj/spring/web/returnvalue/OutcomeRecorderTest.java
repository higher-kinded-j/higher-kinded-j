// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.higherkindedj.spring.UnnameableFailure;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

@DisplayName("OutcomeRecorder")
class OutcomeRecorderTest {

  private static OutcomeRecorder recorder(@Nullable HkjMetricsService metrics) {
    return new OutcomeRecorder(
        LoggerFactory.getLogger(OutcomeRecorderTest.class), "a Reply", metrics);
  }

  @Nested
  @DisplayName("recording")
  class Recording {

    @Test
    @DisplayName("gives the outcome the metrics service")
    void recordsWithTheService() {
      HkjMetricsService metrics = mock(HkjMetricsService.class);

      recorder(metrics).recording(HkjMetricsService::recordEitherSuccess);

      verify(metrics).recordEitherSuccess();
    }

    @Test
    @DisplayName("does nothing where there is no metrics service")
    void nothingWithoutAService() {
      // Kept and checked outside: recording would swallow a failure thrown inside the outcome
      List<HkjMetricsService> given = new ArrayList<>();

      recorder(null).recording(given::add);

      assertThat(given).isEmpty();
    }

    static Stream<Throwable> failures() {
      return Stream.of(
          new IllegalStateException("the registry refused the meter"),
          new NoClassDefFoundError("io/example/Registry"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    @DisplayName("logs a failure to record, an Error included, and carries on")
    void failureIsLoggedAndGoesNoFurther(Throwable failure) {
      HkjMetricsService metrics = mock(HkjMetricsService.class);
      doThrow(failure).when(metrics).recordEitherSuccess();

      try (CapturedLog log = CapturedLog.of(OutcomeRecorderTest.class)) {
        assertThatCode(() -> recorder(metrics).recording(HkjMetricsService::recordEitherSuccess))
            .doesNotThrowAnyException();

        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().getFirst();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).isEqualTo("Failed to record a Reply's outcome");
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(failure.getClass().getName());
      }
    }
  }

  record NotFound(String id) {}

  enum OrderError {
    LATE,
    LOST {
      @Override
      public String toString() {
        return "lost";
      }
    }
  }

  static Stream<Arguments> errorTypes() throws Exception {
    Object anonymous = new Object() {};
    Object unnameable = UnnameableFailure.create();
    return Stream.of(
        Arguments.of("a record", new NotFound("7"), "NotFound"),
        Arguments.of("a String", "not found", "String"),
        Arguments.of("an enum constant", OrderError.LATE, "OrderError"),
        Arguments.of("an enum constant with a body", OrderError.LOST, "OrderError"),
        Arguments.of("an anonymous class", anonymous, anonymous.getClass().getName()),
        Arguments.of(
            "a class whose enclosing class is missing",
            unnameable,
            unnameable.getClass().getName()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("errorTypes")
  @DisplayName("errorType names a typed error by its class, and is never empty")
  void errorType(String shape, Object error, String expected) {
    assertThat(OutcomeRecorder.errorType(error)).isEqualTo(expected).isNotEmpty();
  }
}
