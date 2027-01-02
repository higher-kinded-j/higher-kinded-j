// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.spring.UnnameableFailure;
import org.higherkindedj.spring.autoconfigure.HkjActuatorAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisplayName("HkjRetryMetrics")
class HkjRetryMetricsTest {

  // The counts cover the JVM, so each test counts error types of this class's own
  private static final class RemoteDown extends RuntimeException {}

  // The protected constructor leaves the cause to be set
  private static final class Looping extends CompletionException {}

  private record Busy(String service) {}

  private enum Refusal {
    CLOSED {
      @Override
      String reason() {
        return "closed";
      }
    };

    abstract String reason();
  }

  private static void runOutOfAttempts(RuntimeException failure) {
    assertThatThrownBy(
            () ->
                Retry.execute(
                    RetryPolicy.fixed(3, Duration.ZERO),
                    () -> {
                      throw failure;
                    }))
        .isInstanceOf(RetryExhaustedException.class);
  }

  private static double count(MeterRegistry registry, String meter, String errorType) {
    Counter counter = registry.find(meter).tag("error_type", errorType).counter();
    return counter == null ? 0 : counter.count();
  }

  @Nested
  @DisplayName("bound to a registry")
  class Bound {

    @Test
    @DisplayName("counts each retry, and the retry that ran out, by the failure's type")
    void countsByFailure() {
      MeterRegistry registry = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        runOutOfAttempts(new RemoteDown());
      }

      assertThat(count(registry, "hkj.retry.retries", "RemoteDown")).isEqualTo(2);
      assertThat(count(registry, "hkj.retry.exhausted", "RemoteDown")).isEqualTo(1);
    }

    @Test
    @DisplayName("counts a retried Left by the typed error's type")
    void countsByTypedError() {
      MeterRegistry registry = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        EitherPath<Busy, String> result =
            EitherPath.withRetry(
                () -> Path.<Busy, String>left(new Busy("stock")),
                _ -> true,
                RetryPolicy.fixed(3, Duration.ZERO));
        assertThat(result.run().isLeft()).isTrue();
      }

      assertThat(count(registry, "hkj.retry.retries", "Busy")).isEqualTo(2);
      assertThat(count(registry, "hkj.retry.exhausted", "Busy")).isEqualTo(1);
    }

    @Test
    @DisplayName("names the enum of a typed error whose constant has a body")
    void namesTheEnumOfAConstantWithABody() {
      MeterRegistry registry = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        EitherPath.withRetry(
                () -> Path.<Refusal, String>left(Refusal.CLOSED),
                _ -> true,
                RetryPolicy.fixed(3, Duration.ZERO))
            .run();
      }

      assertThat(count(registry, "hkj.retry.exhausted", "Refusal")).isEqualTo(1);
    }

    @Test
    @DisplayName("names the failure an asynchronous call wrapped, and a wrapper that holds none")
    void namesTheWrappedFailure() {
      MeterRegistry registry = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        runOutOfAttempts(
            new CompletionException(
                new ExecutionException(new VTaskExecutionException(new RemoteDown()))));
        runOutOfAttempts(new CompletionException("no cause", null));
      }

      assertThat(count(registry, "hkj.retry.exhausted", "RemoteDown")).isEqualTo(1);
      assertThat(count(registry, "hkj.retry.exhausted", "CompletionException")).isEqualTo(1);
    }

    @Test
    @DisplayName("names the failure inside a typed error that is a wrapped exception")
    void namesTheFailureInsideATypedError() {
      MeterRegistry registry = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        EitherPath.withRetry(
                () -> Path.<Throwable, String>left(new CompletionException(new RemoteDown())),
                _ -> true,
                RetryPolicy.fixed(3, Duration.ZERO))
            .run();
      }

      assertThat(count(registry, "hkj.retry.exhausted", "RemoteDown")).isEqualTo(1);
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("counts a failure whose causes loop")
    void countsAFailureWhoseCausesLoop() {
      MeterRegistry registry = new SimpleMeterRegistry();
      CompletionException looping = new Looping();
      looping.initCause(new CompletionException(looping));
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        runOutOfAttempts(looping);
      }

      assertThat(count(registry, "hkj.retry.exhausted", "Looping")).isEqualTo(1);
    }

    @Test
    @DisplayName("names an anonymous failure class, which has no simple name")
    void namesAnAnonymousClass() {
      MeterRegistry registry = new SimpleMeterRegistry();
      RuntimeException anonymous = new RuntimeException("down") {};
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);
        runOutOfAttempts(anonymous);
      }

      assertThat(count(registry, "hkj.retry.exhausted", anonymous.getClass().getName()))
          .isEqualTo(1);
    }

    @Test
    @DisplayName("lets a retry go on when its failure's enclosing class is missing")
    void namesAFailureWhoseEnclosingClassIsMissing() throws Exception {
      MeterRegistry registry = new SimpleMeterRegistry();
      RuntimeException unnameable = UnnameableFailure.create();
      AtomicInteger attempts = new AtomicInteger();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(registry);

        String answer =
            Retry.execute(
                RetryPolicy.fixed(3, Duration.ZERO),
                () -> {
                  if (attempts.incrementAndGet() < 3) {
                    throw unnameable;
                  }
                  return "answered";
                });

        assertThat(answer).isEqualTo("answered");
      }
      assertThat(count(registry, "hkj.retry.retries", unnameable.getClass().getName()))
          .isEqualTo(2);
    }

    @Test
    @DisplayName("counts once in a registry bound twice, and in each of two registries")
    void bindsEachRegistryOnce() {
      MeterRegistry first = new SimpleMeterRegistry();
      MeterRegistry second = new SimpleMeterRegistry();
      try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
        metrics.bindTo(first);
        metrics.bindTo(first);
        metrics.bindTo(second);
        runOutOfAttempts(new RemoteDown());
      }
      runOutOfAttempts(new RemoteDown()); // after close, so neither registry counts it

      assertThat(count(first, "hkj.retry.exhausted", "RemoteDown")).isEqualTo(1);
      assertThat(count(second, "hkj.retry.exhausted", "RemoteDown")).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("counts nothing in a registry bound after it was closed")
  void closedForGood() {
    MeterRegistry registry = new SimpleMeterRegistry();
    HkjRetryMetrics metrics = new HkjRetryMetrics();
    metrics.close();
    metrics.bindTo(registry);
    runOutOfAttempts(new RemoteDown());

    assertThat(registry.getMeters()).isEmpty();
  }

  @Test
  @DisplayName("refuses a null registry")
  void refusesANullRegistry() {
    try (HkjRetryMetrics metrics = new HkjRetryMetrics()) {
      assertThatNullPointerException()
          .isThrownBy(() -> metrics.bindTo(null))
          .withMessage("registry must not be null");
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

    @Test
    @DisplayName("counts once per retry in the application's registry, until the context closes")
    void countsUntilTheContextCloses() {
      AtomicReference<MeterRegistry> registry = new AtomicReference<>();
      runner.run(
          context -> {
            registry.set(context.getBean(MeterRegistry.class));
            context.getBean(HkjRetryMetrics.class).bindTo(registry.get());
            runOutOfAttempts(new RemoteDown());
            assertThat(count(registry.get(), "hkj.retry.retries", "RemoteDown")).isEqualTo(2);
          });

      runOutOfAttempts(new RemoteDown());
      assertThat(count(registry.get(), "hkj.retry.retries", "RemoteDown")).isEqualTo(2);
    }

    @Test
    @DisplayName("registers nothing when hkj.actuator.metrics-enabled is false")
    void absentWhenDisabled() {
      runner
          .withPropertyValues("hkj.actuator.metrics-enabled=false")
          .run(context -> assertThat(context).doesNotHaveBean(HkjRetryMetrics.class));
    }
  }
}
