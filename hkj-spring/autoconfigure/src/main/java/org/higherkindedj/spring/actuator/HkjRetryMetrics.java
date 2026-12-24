// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryObserver;
import org.higherkindedj.hkt.resilience.RetrySignal;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;

/**
 * Counts higher-kinded-j's retries in Micrometer, whichever policy they follow.
 *
 * <ul>
 *   <li>{@code hkj.retry.retries}, a counter of the attempts that failed and were to be tried
 *       again;
 *   <li>{@code hkj.retry.exhausted}, a counter of the retries that ran out of attempts, whatever
 *       the caller then received.
 * </ul>
 *
 * <p>Each is tagged {@code error_type} with the simple class name of the failure, or of the typed
 * error or HTTP error response a typed retry selected. A failure an asynchronous call wrapped, such
 * as in a {@link CompletionException}, is tagged as the failure itself.
 *
 * <p>The counts come from {@link Retry#observe}, which sees every retry in the JVM. Two application
 * contexts in one JVM therefore each count the other's retries. Closing this stops the counting.
 */
public class HkjRetryMetrics implements MeterBinder, AutoCloseable {

  private final Map<MeterRegistry, Retry.Observation> observations = new ConcurrentHashMap<>();

  /** Creates a binder that counts nothing until it is bound to a registry. */
  public HkjRetryMetrics() {}

  /**
   * Counts retries in this registry from now on. Binding the same registry again changes nothing.
   *
   * @param registry the registry to count in
   */
  @Override
  public void bindTo(MeterRegistry registry) {
    observations.computeIfAbsent(registry, bound -> Retry.observe(new Counting(bound)));
  }

  /** Stops counting in every registry this was bound to. */
  @Override
  public void close() {
    // Each is closed as it is removed, so one bound meanwhile is never dropped still open
    observations
        .keySet()
        .forEach(
            registry ->
                observations.computeIfPresent(
                    registry,
                    (_, observation) -> {
                      observation.close();
                      return null;
                    }));
  }

  private record Counting(MeterRegistry registry) implements RetryObserver {

    @Override
    public void onRetry(RetryEvent event) {
      count(
          "hkj.retry.retries",
          "Attempts that failed and were to be tried again",
          event.lastException());
    }

    @Override
    public void onExhausted(int attempts, Throwable lastException) {
      count("hkj.retry.exhausted", "Retries that ran out of attempts", lastException);
    }

    private void count(String name, String description, Throwable failure) {
      Counter.builder(name)
          .description(description)
          .tag("error_type", errorType(failure))
          .register(registry)
          .increment();
    }

    private static String errorType(Throwable failure) {
      Object error = failure instanceof RetrySignal signal ? signal.selected() : unwrapped(failure);
      // A constant with a body has a class of its own, inside the enum's
      Class<?> type = error instanceof Enum<?> e ? e.getDeclaringClass() : error.getClass();
      // An anonymous class has no simple name
      return type.isAnonymousClass() ? type.getName() : type.getSimpleName();
    }

    private static Throwable unwrapped(Throwable failure) {
      Throwable inner = failure;
      while ((inner instanceof CompletionException
              || inner instanceof ExecutionException
              || inner instanceof VTaskExecutionException)
          && inner.getCause() != null) {
        inner = inner.getCause();
      }
      return inner;
    }
  }
}
