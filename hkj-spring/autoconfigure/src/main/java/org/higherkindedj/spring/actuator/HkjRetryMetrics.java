// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionException;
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
 * <p>Each is tagged {@code error_type} with the simple class name of the failure, or of what a
 * typed retry selected: the typed error, or the exception that carries an HTTP error response. A
 * failure an asynchronous call wrapped, such as in a {@link CompletionException}, is tagged as the
 * failure itself. An anonymous class, which has no simple name, is tagged with its full name, and
 * an enum constant with its enum's name.
 *
 * <p>The counts come from {@link Retry#observe}, which sees every retry in the JVM. Two application
 * contexts in one JVM therefore each count the other's retries. Closing this stops the counting.
 */
public class HkjRetryMetrics implements MeterBinder, AutoCloseable {

  // Both guarded by this, so a binding made during a close is closed or refused, never missed
  private final Map<MeterRegistry, Retry.Observation> observations = new HashMap<>();
  private boolean closed;

  /** Creates a binder that counts nothing until it is bound to a registry. */
  public HkjRetryMetrics() {}

  /**
   * Counts retries in this registry from now on. Binding the same registry again changes nothing,
   * and neither does binding one after {@link #close()}.
   *
   * @param registry the registry to count in; must not be null
   * @throws NullPointerException if registry is null
   */
  @Override
  public synchronized void bindTo(MeterRegistry registry) {
    Objects.requireNonNull(registry, "registry must not be null");
    if (!closed) {
      observations.computeIfAbsent(registry, bound -> Retry.observe(new Counting(bound)));
    }
  }

  /** Stops counting in every registry this was bound to, for good. */
  @Override
  public synchronized void close() {
    closed = true;
    observations.values().forEach(Retry.Observation::close);
    observations.clear();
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

    // OutcomeRecorder.errorType names a handler's error by the same rule; change both together
    private static String errorType(Throwable failure) {
      Object met = failure instanceof RetrySignal signal ? signal.selected() : failure;
      // A typed error may be a wrapped exception too
      Object error = met instanceof Throwable thrown ? unwrapped(thrown) : met;
      // A constant with a body has a class of its own, inside the enum's
      Class<?> type = error instanceof Enum<?> e ? e.getDeclaringClass() : error.getClass();
      try {
        // An anonymous class has no simple name
        return type.isAnonymousClass() ? type.getName() : type.getSimpleName();
      } catch (LinkageError e) {
        // Its enclosing class is missing, so only its full name can be read
        return type.getName();
      }
    }

    private static Throwable unwrapped(Throwable failure) {
      Throwable inner = failure;
      // Each wrapper is opened once, so a chain of causes that loops ends
      Set<Throwable> opened = Collections.newSetFromMap(new IdentityHashMap<>());
      while ((inner instanceof CompletionException
              || inner instanceof ExecutionException
              || inner instanceof VTaskExecutionException)
          && inner.getCause() != null
          && opened.add(inner)) {
        inner = inner.getCause();
      }
      return inner;
    }
  }
}
