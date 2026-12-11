// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * Utility class for combining multiple resilience patterns into a single protected operation.
 *
 * <p>Provides convenience methods for common combinations, and a {@link ResilienceBuilder} for
 * composing arbitrary patterns with explicit ordering.
 *
 * <h2>Pattern Application Order</h2>
 *
 * <p>When multiple patterns are combined, they are applied in this order (outermost to innermost):
 *
 * <ol>
 *   <li><b>Timeout</b> (outermost) cancels the whole operation, retries included, when its time
 *       runs out
 *   <li><b>Bulkhead</b> limits concurrent access to the protected resource
 *   <li><b>Retry</b> retries the inner operation on failure
 *   <li><b>Circuit Breaker</b> (innermost) each attempt checks circuit state
 * </ol>
 *
 * <p>This ordering ensures that the circuit breaker sees each retry attempt individually. A retry
 * round a circuit breaker, these helpers' and one you build with {@link Retry} alike, stops at the
 * first attempt the open circuit turns away, so the caller gets its {@link CircuitOpenException} at
 * once, and no later attempt waits out its backoff. A policy whose predicate selects the rejection
 * and that reads its wait, through {@link RetryPolicy#delayFrom}, waits as long as the rejection
 * says instead, up to its {@code maxDelay}.
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * VTask<String> resilient = Resilience.<String>builder(
 *         VTask.of(() -> httpClient.get(url)))
 *     .withCircuitBreaker(serviceCircuitBreaker)
 *     .withRetry(RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200)))
 *     .withBulkhead(Bulkhead.withMaxConcurrent(10))
 *     .withTimeout(Duration.ofSeconds(30))
 *     .withFallback(ex -> "default response")
 *     .build();
 * }</pre>
 *
 * @see ResilienceBuilder
 */
public final class Resilience {

  private Resilience() {
    // Utility class
  }

  /**
   * Wraps a task with circuit breaker protection and retry.
   *
   * <p>The retry stops at a {@link CircuitOpenException}, unless {@code retryPolicy} reads a wait
   * from it through {@link RetryPolicy#delayFrom}.
   *
   * @param task the task to protect
   * @param circuitBreaker the circuit breaker
   * @param retryPolicy the retry policy
   * @param <A> the result type
   * @return a protected VTask
   */
  public static <A> VTask<A> withCircuitBreakerAndRetry(
      VTask<A> task, CircuitBreaker circuitBreaker, RetryPolicy retryPolicy) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    Objects.requireNonNull(retryPolicy, "retryPolicy must not be null");
    return Retry.retryTask(circuitBreaker.protect(task), retryPolicy);
  }

  /**
   * Wraps a task with all three core resilience patterns.
   *
   * <p>The retry stops at a {@link CircuitOpenException}, unless {@code retryPolicy} reads a wait
   * from it through {@link RetryPolicy#delayFrom}.
   *
   * @param task the task to protect
   * @param circuitBreaker the circuit breaker
   * @param retryPolicy the retry policy
   * @param bulkhead the bulkhead
   * @param <A> the result type
   * @return a protected VTask
   */
  public static <A> VTask<A> protect(
      VTask<A> task, CircuitBreaker circuitBreaker, RetryPolicy retryPolicy, Bulkhead bulkhead) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    Objects.requireNonNull(retryPolicy, "retryPolicy must not be null");
    Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    // Order: bulkhead -> retry -> circuit breaker -> task
    return bulkhead.protect(Retry.retryTask(circuitBreaker.protect(task), retryPolicy));
  }

  /**
   * Returns a builder for composing resilience patterns around the given task.
   *
   * @param task the task to protect
   * @param <A> the result type
   * @return a new ResilienceBuilder
   */
  public static <A> ResilienceBuilder<A> builder(VTask<A> task) {
    return ResilienceBuilder.of(task);
  }

  // ===== Stream Convenience Methods =====

  /**
   * Convenience for applying per-element retry to a stream via VTask composition.
   *
   * <p>Equivalent to: {@code stream.mapTask(a -> f.apply(a).retry(policy))}
   *
   * @param f the effectful function to apply to each element
   * @param policy the retry policy
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a function that applies retry to each element's processing
   */
  public static <A, B> Function<A, VTask<B>> withRetryPerElement(
      Function<A, VTask<B>> f, RetryPolicy policy) {
    Objects.requireNonNull(f, "f must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    return a -> Retry.retryTask(f.apply(a), policy);
  }

  /**
   * Convenience for applying circuit breaker protection to a per-element function.
   *
   * <p>Equivalent to: {@code stream.mapTask(a -> cb.protect(f.apply(a)))}
   *
   * @param f the effectful function to apply to each element
   * @param circuitBreaker the circuit breaker
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a function that protects each element's processing with the circuit breaker
   */
  public static <A, B> Function<A, VTask<B>> withCircuitBreakerPerElement(
      Function<A, VTask<B>> f, CircuitBreaker circuitBreaker) {
    Objects.requireNonNull(f, "f must not be null");
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    return a -> circuitBreaker.protect(f.apply(a));
  }
}
