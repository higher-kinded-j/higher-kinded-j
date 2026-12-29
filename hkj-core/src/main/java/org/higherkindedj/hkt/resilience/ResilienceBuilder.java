// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.jspecify.annotations.Nullable;

/**
 * A builder for composing multiple resilience patterns around a {@link VTask}.
 *
 * <p>Patterns are applied in a fixed order regardless of the order in which they are specified on
 * the builder:
 *
 * <ol>
 *   <li><b>Timeout</b> (outermost) cancels the whole operation, retries included, when its time
 *       runs out
 *   <li><b>Bulkhead</b> limits concurrent access to the protected resource
 *   <li><b>Retry</b> retries the inner operation on failure
 *   <li><b>Circuit Breaker</b> (innermost) each attempt checks circuit state
 * </ol>
 *
 * <p>A retry round a circuit breaker stops once the open circuit turns an attempt away: the caller
 * gets the {@link CircuitOpenException}, rather than a {@link RetryExhaustedException} after each
 * remaining attempt has waited out its backoff, as with every retry. A policy whose predicate
 * selects the rejection and that reads its wait, through {@link RetryPolicy#delayFrom}, waits as
 * long as the rejection says instead, up to its {@code maxDelay}.
 *
 * <p>Optionally, a fallback function is applied after all other patterns.
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * VTask<String> resilient = ResilienceBuilder.of(
 *         VTask.of(() -> httpClient.get(url)))
 *     .withCircuitBreaker(serviceCircuitBreaker)
 *     .withRetry(RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200))
 *         .retryOn(IOException.class))
 *     .withBulkhead(Bulkhead.withMaxConcurrent(10))
 *     .withTimeout(Duration.ofSeconds(30))
 *     .withFallback(ex -> "default response")
 *     .build();
 * }</pre>
 *
 * @param <A> the result type of the protected task
 * @see Resilience
 */
public final class ResilienceBuilder<A> {

  private final VTask<A> task;
  private @Nullable CircuitBreaker circuitBreaker;
  private @Nullable RetryPolicy retryPolicy;
  private @Nullable Bulkhead bulkhead;
  private @Nullable Duration timeout;
  private @Nullable Function<Throwable, A> fallback;

  private ResilienceBuilder(VTask<A> task) {
    this.task = task;
  }

  /**
   * Creates a new ResilienceBuilder for the given task.
   *
   * @param task the task to protect; must not be null
   * @param <A> the result type
   * @return a new ResilienceBuilder
   */
  static <A> ResilienceBuilder<A> of(VTask<A> task) {
    Objects.requireNonNull(task, "task must not be null");
    return new ResilienceBuilder<>(task);
  }

  /**
   * Adds circuit breaker protection.
   *
   * @param cb the circuit breaker; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withCircuitBreaker(CircuitBreaker cb) {
    this.circuitBreaker = Objects.requireNonNull(cb, "circuitBreaker must not be null");
    return this;
  }

  /**
   * Adds circuit breaker protection with the given configuration.
   *
   * @param config the circuit breaker configuration; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withCircuitBreaker(CircuitBreakerConfig config) {
    this.circuitBreaker = CircuitBreaker.create(config);
    return this;
  }

  /**
   * Adds retry with the given policy.
   *
   * <p>With a circuit breaker, the retry stops at the first attempt the open circuit turns away,
   * and the caller gets that {@link CircuitOpenException}, unless {@code policy} reads a wait from
   * it through {@link RetryPolicy#delayFrom}.
   *
   * @param policy the retry policy; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withRetry(RetryPolicy policy) {
    this.retryPolicy = Objects.requireNonNull(policy, "policy must not be null");
    return this;
  }

  /**
   * Adds bulkhead concurrency limiting.
   *
   * @param bh the bulkhead; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withBulkhead(Bulkhead bh) {
    this.bulkhead = Objects.requireNonNull(bh, "bulkhead must not be null");
    return this;
  }

  /**
   * Adds bulkhead concurrency limiting with the given configuration.
   *
   * @param config the bulkhead configuration; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withBulkhead(BulkheadConfig config) {
    this.bulkhead = Bulkhead.create(config);
    return this;
  }

  /**
   * Adds a timeout for the entire protected operation, retries included. When it runs out, the
   * operation is interrupted, and fails with a {@code TimeoutException} once it has stopped, as
   * {@link VTask#timeout} describes. During retry back-off the timeout keeps the last attempt's
   * failure as suppressed. An interrupted wait for a bulkhead permit counts as part of the
   * cancellation. Failures from cleanup are kept in either case.
   *
   * <p>To fail when the time runs out instead, whether or not the attempt can stop at once, build
   * from {@code Resilience.builder(task.detachOnCancel())}. An attempt cancelled that way may run
   * on: it no longer counts against a bulkhead's limit, and each retry can leave one more behind,
   * as {@link VTask#detachOnCancel()} explains.
   *
   * @param duration the timeout duration; must not be null
   * @return this builder
   */
  public ResilienceBuilder<A> withTimeout(Duration duration) {
    this.timeout = Objects.requireNonNull(duration, "duration must not be null");
    return this;
  }

  /**
   * Adds a fallback function that produces a value when the protected operation fails.
   *
   * <p>An {@code InterruptedException}, bare or as {@code VTask.run()} wraps it in a {@code
   * VTaskExecutionException}, is a cancellation, not a failure, so it passes through as thrown, and
   * the fallback does not run, as {@code VTask.recover} lets one through. A bulkhead wait, or a
   * retry that an interrupt stops between attempts, throws its own exception instead, {@link
   * BulkheadFullException} or {@link RetryExhaustedException}, with the interrupt status set, and
   * the fallback runs for that.
   *
   * <p>With {@link #withTimeout}, deadline expiry reaches the fallback as a {@code
   * TimeoutException} with its suppressed failures. An interrupt of the caller reaches the builder
   * as the timeout's {@code InterruptedException}, which passes through, unless the time ran out
   * before the task stopped: the fallback then has the {@code TimeoutException}.
   *
   * @param fallbackFn the fallback function; must not be null, and must not return null: a null
   *     result fails the task with a {@link NullPointerException}
   * @return this builder
   */
  public ResilienceBuilder<A> withFallback(Function<Throwable, A> fallbackFn) {
    this.fallback = Objects.requireNonNull(fallbackFn, "fallback must not be null");
    return this;
  }

  /**
   * Builds the protected VTask with all configured resilience patterns applied in the correct
   * order.
   *
   * @return the protected VTask
   */
  public VTask<A> build() {
    // Apply patterns from innermost to outermost:
    // Circuit Breaker (innermost) -> Retry -> Bulkhead -> Timeout (outermost)
    VTask<A> result = task;

    if (circuitBreaker != null) {
      result = circuitBreaker.protect(result);
    }

    @Nullable RetryPolicy policy = retryPolicy;
    if (policy != null) {
      result = Retry.retryTask(result, policy);
    }

    if (bulkhead != null) {
      result = bulkhead.protect(result);
    }

    if (timeout != null) {
      result = result.timeout(timeout);
    }

    @Nullable Function<Throwable, A> fallbackFn = fallback;
    if (fallbackFn != null) {
      result = fallingBack(result, fallbackFn);
    }

    return result;
  }

  private static <A> VTask<A> fallingBack(VTask<A> task, Function<Throwable, A> fallback) {
    return () -> {
      try {
        return task.execute();
      } catch (Throwable t) {
        Interrupts.throwIfInterrupt(t);
        return Objects.requireNonNull(fallback.apply(t), "fallbackFn must not return null");
      }
    };
  }
}
