// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * A configurable policy for retry behaviour.
 *
 * <p>{@code RetryPolicy} defines how operations should be retried: how many times, with what delay
 * between attempts, and which exceptions should trigger retries. {@link Retry} never retries an
 * {@code InterruptedException}, whatever the predicate: an interrupt stops the retry, as {@link
 * Retry} describes.
 *
 * <p>The wait before a retry comes from the backoff schedule, by attempt number, unless the policy
 * reads a hint from the failure: {@link #delayFrom} gives it a function that may name the wait,
 * such as {@link RetryAfterHint#read}, which reads a server's {@code Retry-After} or an open
 * circuit's time left. A hinted wait replaces the scheduled one, and {@link #maxDelay()} caps it,
 * as it caps every scheduled wait.
 *
 * <h2>Built-in Policies</h2>
 *
 * <ul>
 *   <li>{@link #fixed(int, Duration)} - Fixed delay between attempts
 *   <li>{@link #exponentialBackoff(int, Duration)} - Exponentially increasing delays
 *   <li>{@link #exponentialBackoffWithJitter(int, Duration)} - Exponential backoff with
 *       randomisation
 *   <li>{@link #noRetry()} - No retries (fail immediately)
 * </ul>
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100))
 *     .withMaxDelay(Duration.ofSeconds(10))
 *     .retryOn(IOException.class);
 *
 * String result = Retry.execute(policy, () -> httpClient.get(url));
 * }</pre>
 *
 * @see Retry
 */
public final class RetryPolicy {

  /** The strategy used to calculate delays between retry attempts. */
  enum BackoffStrategy {
    /** Fixed or exponential delay: {@code initialDelay * multiplier^(attempt-1)}. */
    EXPONENTIAL,
    /** Linearly increasing delay: {@code initialDelay * attempt}. */
    LINEAR
  }

  /** The cap the factories and the builder put on a delay, unless the delay itself is longer. */
  private static final Duration DEFAULT_MAX_DELAY = Duration.ofMinutes(5);

  /** The hint function of a policy that reads no hint, so every wait follows the schedule. */
  private static final Function<Throwable, Optional<Duration>> NO_HINT = _ -> Optional.empty();

  private final int maxAttempts;
  private final Duration initialDelay;
  private final double backoffMultiplier;
  private final Duration maxDelay;
  private final boolean useJitter;
  private final Predicate<Throwable> retryPredicate;
  private final @Nullable Consumer<RetryEvent> retryListener;
  private final BackoffStrategy backoffStrategy;
  private final Function<? super Throwable, Optional<Duration>> delayHint;

  private RetryPolicy(
      int maxAttempts,
      Duration initialDelay,
      double backoffMultiplier,
      Duration maxDelay,
      boolean useJitter,
      Predicate<Throwable> retryPredicate,
      @Nullable Consumer<RetryEvent> retryListener) {
    this(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        BackoffStrategy.EXPONENTIAL,
        NO_HINT);
  }

  private RetryPolicy(
      int maxAttempts,
      Duration initialDelay,
      double backoffMultiplier,
      Duration maxDelay,
      boolean useJitter,
      Predicate<Throwable> retryPredicate,
      @Nullable Consumer<RetryEvent> retryListener,
      BackoffStrategy backoffStrategy,
      Function<? super Throwable, Optional<Duration>> delayHint) {
    this.maxAttempts = maxAttempts;
    this.initialDelay = initialDelay;
    this.backoffMultiplier = backoffMultiplier;
    this.maxDelay = maxDelay;
    this.useJitter = useJitter;
    this.retryPredicate = retryPredicate;
    this.retryListener = retryListener;
    this.backoffStrategy = backoffStrategy;
    this.delayHint = delayHint;
  }

  // ===== Factory Methods =====

  /**
   * Creates a policy with fixed delay between attempts.
   *
   * <p>Its maximum delay is 5 minutes, or the delay itself when that is longer, so a hint read
   * through {@link #delayFrom} may ask for a longer wait than the fixed one.
   *
   * @param maxAttempts maximum number of attempts (must be at least 1)
   * @param delay the fixed delay between attempts; must not be null
   * @return a RetryPolicy with fixed delay
   * @throws IllegalArgumentException if maxAttempts is less than 1
   * @throws NullPointerException if delay is null
   */
  public static RetryPolicy fixed(int maxAttempts, Duration delay) {
    validateMaxAttempts(maxAttempts);
    Objects.requireNonNull(delay, "delay must not be null");
    Duration maxDelay = delay.compareTo(DEFAULT_MAX_DELAY) > 0 ? delay : DEFAULT_MAX_DELAY;
    return new RetryPolicy(maxAttempts, delay, 1.0, maxDelay, false, _ -> true, null);
  }

  /**
   * Creates a policy with exponentially increasing delays.
   *
   * <p>Each subsequent delay is multiplied by 2: delay, delay*2, delay*4, etc.
   *
   * @param maxAttempts maximum number of attempts (must be at least 1)
   * @param initialDelay the initial delay; must not be null
   * @return a RetryPolicy with exponential backoff
   * @throws IllegalArgumentException if maxAttempts is less than 1
   * @throws NullPointerException if initialDelay is null
   */
  public static RetryPolicy exponentialBackoff(int maxAttempts, Duration initialDelay) {
    validateMaxAttempts(maxAttempts);
    Objects.requireNonNull(initialDelay, "initialDelay must not be null");
    return new RetryPolicy(
        maxAttempts, initialDelay, 2.0, DEFAULT_MAX_DELAY, false, _ -> true, null);
  }

  /**
   * Creates a policy with exponential backoff plus jitter.
   *
   * <p>Jitter adds randomisation to delays to prevent the "thundering herd" problem when many
   * clients retry simultaneously.
   *
   * @param maxAttempts maximum number of attempts (must be at least 1)
   * @param initialDelay the initial delay; must not be null
   * @return a RetryPolicy with exponential backoff and jitter
   * @throws IllegalArgumentException if maxAttempts is less than 1
   * @throws NullPointerException if initialDelay is null
   */
  public static RetryPolicy exponentialBackoffWithJitter(int maxAttempts, Duration initialDelay) {
    validateMaxAttempts(maxAttempts);
    Objects.requireNonNull(initialDelay, "initialDelay must not be null");
    return new RetryPolicy(
        maxAttempts, initialDelay, 2.0, DEFAULT_MAX_DELAY, true, _ -> true, null);
  }

  /**
   * Creates a policy with linearly increasing delays.
   *
   * <p>Each subsequent delay increases by the initial delay: delay, delay*2, delay*3, etc.
   *
   * @param maxAttempts maximum number of attempts (must be at least 1)
   * @param initialDelay the initial delay; must not be null
   * @return a RetryPolicy with linear backoff
   * @throws IllegalArgumentException if maxAttempts is less than 1
   * @throws NullPointerException if initialDelay is null
   */
  public static RetryPolicy linear(int maxAttempts, Duration initialDelay) {
    validateMaxAttempts(maxAttempts);
    Objects.requireNonNull(initialDelay, "initialDelay must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        1.0,
        DEFAULT_MAX_DELAY,
        false,
        _ -> true,
        null,
        BackoffStrategy.LINEAR,
        NO_HINT);
  }

  /**
   * Creates a policy that doesn't retry (fails immediately on first error).
   *
   * @return a RetryPolicy with no retries
   */
  public static RetryPolicy noRetry() {
    return new RetryPolicy(1, Duration.ZERO, 1.0, Duration.ZERO, false, _ -> false, null);
  }

  /**
   * Returns a builder for creating custom retry policies.
   *
   * @return a new Builder
   */
  public static Builder builder() {
    return new Builder();
  }

  // ===== Configuration Methods =====

  /**
   * Returns a copy of this policy with a different maximum number of attempts.
   *
   * @param maxAttempts the new maximum attempts (must be at least 1)
   * @return a new RetryPolicy with the updated setting
   * @throws IllegalArgumentException if maxAttempts is less than 1
   */
  public RetryPolicy withMaxAttempts(int maxAttempts) {
    validateMaxAttempts(maxAttempts);
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy with a different initial delay.
   *
   * @param initialDelay the new initial delay; must not be null
   * @return a new RetryPolicy with the updated setting
   * @throws NullPointerException if initialDelay is null
   */
  public RetryPolicy withInitialDelay(Duration initialDelay) {
    Objects.requireNonNull(initialDelay, "initialDelay must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy with a different backoff multiplier.
   *
   * @param multiplier the new multiplier (must be at least 1.0)
   * @return a new RetryPolicy with the updated setting
   * @throws IllegalArgumentException if multiplier is less than 1.0
   */
  public RetryPolicy withBackoffMultiplier(double multiplier) {
    if (multiplier < 1.0) {
      throw new IllegalArgumentException("backoffMultiplier must be at least 1.0");
    }
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        multiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy with a different maximum delay. It caps every wait, a {@linkplain
   * #delayFrom hinted} one included.
   *
   * @param maxDelay the new maximum delay; must not be null
   * @return a new RetryPolicy with the updated setting
   * @throws NullPointerException if maxDelay is null
   */
  public RetryPolicy withMaxDelay(Duration maxDelay) {
    Objects.requireNonNull(maxDelay, "maxDelay must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy that only retries for exceptions of the given type.
   *
   * @param exceptionClass the exception class to retry on
   * @return a new RetryPolicy that only retries on the specified exception type
   * @throws NullPointerException if exceptionClass is null
   */
  public RetryPolicy retryOn(Class<? extends Throwable> exceptionClass) {
    Objects.requireNonNull(exceptionClass, "exceptionClass must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        ex -> exceptionClass.isInstance(ex),
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy that retries based on a custom predicate.
   *
   * @param predicate the predicate to determine if a retry should occur
   * @return a new RetryPolicy with the custom retry predicate
   * @throws NullPointerException if predicate is null
   */
  public RetryPolicy retryIf(Predicate<Throwable> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        predicate,
        retryListener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy with a retry event listener.
   *
   * <p>The listener is called before each retry attempt with a {@link RetryEvent} containing
   * details about the failed attempt: attempt number, exception, next delay, and whether that delay
   * came from the backoff schedule or the failure's {@linkplain #delayFrom hint}. A typed retry's
   * selected error reaches the listener as a {@link RetrySignal}, which gives the error.
   *
   * <p>The listener hears this policy's retries only, and not that the attempts ran out. {@link
   * Retry#observe} hears both, for every policy.
   *
   * @param listener the listener to notify on each retry; must not be null
   * @return a new RetryPolicy with the retry listener
   * @throws NullPointerException if listener is null
   */
  public RetryPolicy onRetry(Consumer<RetryEvent> listener) {
    Objects.requireNonNull(listener, "listener must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        listener,
        backoffStrategy,
        delayHint);
  }

  /**
   * Returns a copy of this policy that reads the wait before each retry from the failure, where the
   * failure names one: a server's {@code Retry-After}, say, or the time left before an open circuit
   * lets a call through.
   *
   * <p>When a failure is to be retried, the policy asks {@code hint} first. A present duration is
   * the wait, with no jitter, capped at {@link #maxDelay()}, so a server cannot hold the retry for
   * longer than the policy allows; a negative one waits no time. An empty one leaves the wait to
   * the backoff schedule. A hint replaces any given before, and the policy asks it only of a
   * failure it retries. A hint that throws ends the retry with its exception. An open circuit's
   * {@link CircuitOpenException} is retried only when the hint gives a wait for it, and then waits
   * as long as the hint says: otherwise the retry stops at the rejection, since the backoff
   * schedule does not know when the circuit half-opens. {@code RetryAfterHint::read} reads a
   * server's {@code Retry-After} and the circuit's wait alike; to stop at the circuit while waiting
   * for a server, name what the policy retries with {@link #retryOn}. {@link RetryAfterHint#read}
   * reads every failure that implements {@link RetryAfterHint}, and a typed {@code Left} that
   * implements it when a railway-aware {@code withRetry(retryOn, policy)} retries it:
   *
   * <pre>{@code
   * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
   *     .delayFrom(RetryAfterHint::read)
   *     .withMaxDelay(Duration.ofMinutes(1));
   * }</pre>
   *
   * <p>A railway-aware {@code withRetry(retryOn, policy)} asks the hint of each {@code Left} it
   * retries too. The {@code Left} arrives as a {@link RetrySignal}, an exception that also
   * implements {@link RetryAfterHint} with the {@code Left}'s own hint, and that the policy's
   * predicate never sees. So test with {@code instanceof} rather than cast, and expect a hint that
   * answers every failure to answer for those {@code Left}s too. The typed {@code
   * withRetry(retryOn, delayHint, policy)} keeps them from this hint.
   *
   * <p>The {@link RetryEvent} for a retry says which of the two gave its delay. The cap is per
   * wait: to bound the whole retry, put a timeout round it. When the cap cuts a wait short, the
   * retry comes before the server asked, and may be turned away again.
   *
   * @param hint reads the wait from a failure, or gives empty to follow the schedule; must not be
   *     null, and must not return null: a null result fails the retried computation with a {@link
   *     NullPointerException}
   * @return a new RetryPolicy that reads hints with {@code hint}
   * @throws NullPointerException if hint is null
   */
  public RetryPolicy delayFrom(Function<? super Throwable, Optional<Duration>> hint) {
    Objects.requireNonNull(hint, "hint must not be null");
    return new RetryPolicy(
        maxAttempts,
        initialDelay,
        backoffMultiplier,
        maxDelay,
        useJitter,
        retryPredicate,
        retryListener,
        backoffStrategy,
        hint);
  }

  // ===== Accessors =====

  /**
   * Returns the maximum number of attempts.
   *
   * @return the maximum attempts
   */
  public int maxAttempts() {
    return maxAttempts;
  }

  /**
   * Returns the initial delay.
   *
   * @return the initial delay
   */
  public Duration initialDelay() {
    return initialDelay;
  }

  /**
   * Returns the backoff multiplier.
   *
   * @return the backoff multiplier
   */
  public double backoffMultiplier() {
    return backoffMultiplier;
  }

  /**
   * Returns the maximum delay, which caps every wait, a {@linkplain #delayFrom hinted} one
   * included.
   *
   * @return the maximum delay
   */
  public Duration maxDelay() {
    return maxDelay;
  }

  /**
   * Returns whether jitter is enabled.
   *
   * @return true if jitter is enabled
   */
  public boolean useJitter() {
    return useJitter;
  }

  /**
   * Tests whether the given exception should trigger a retry.
   *
   * @param throwable the exception to test
   * @return true if a retry should be attempted
   */
  public boolean shouldRetry(Throwable throwable) {
    return retryPredicate.test(throwable);
  }

  /**
   * Returns the wait {@link Retry} takes after the given failure when it retries it, as this
   * policy's {@linkplain #delayFrom hint} names it: the hint's duration, with no jitter, capped at
   * {@link #maxDelay()}, and never negative. It is empty when the policy has no hint or the hint
   * gives none, and the wait is then {@link #delayForAttempt}'s. An exception the hint throws
   * propagates.
   *
   * @param failure the failure to read; must not be null
   * @return the hinted wait, or empty when the backoff schedule decides
   * @throws NullPointerException if failure is null, or if the hint returns null
   */
  public Optional<Duration> hintedDelay(Throwable failure) {
    Objects.requireNonNull(failure, "failure must not be null");
    return Objects.requireNonNull(delayHint.apply(failure), "delayFrom hint must not return null")
        .map(this::capped);
  }

  // A hinted wait capped at maxDelay, and never negative
  private Duration capped(Duration hint) {
    Duration capped = hint.compareTo(maxDelay) > 0 ? maxDelay : hint;
    return capped.isNegative() ? Duration.ZERO : capped;
  }

  /**
   * Returns the retry event listener, or {@code null} if none is set.
   *
   * @return the retry event listener, or null
   */
  public @Nullable Consumer<RetryEvent> retryListener() {
    return retryListener;
  }

  /**
   * Calculates the backoff schedule's delay for a given attempt number: the wait {@link Retry}
   * takes when {@link #hintedDelay} is empty.
   *
   * @param attemptNumber the attempt number (1-based)
   * @return the delay duration for this attempt
   */
  public Duration delayForAttempt(int attemptNumber) {
    if (attemptNumber <= 1) {
      return initialDelay.compareTo(maxDelay) > 0 ? maxDelay : initialDelay;
    }

    // Durations convert saturating, and the products are taken in double, whose cast to long
    // saturates too, so a delay too long for a long caps rather than overflows
    long initialNanos = TimeUnit.NANOSECONDS.convert(initialDelay);
    long delayNanos;
    if (backoffStrategy == BackoffStrategy.LINEAR) {
      // Linear: initialDelay * attemptNumber
      delayNanos = (long) ((double) initialNanos * attemptNumber);
    } else {
      // Exponential: initialDelay * multiplier^(attemptNumber-1)
      double multiplier = Math.pow(backoffMultiplier, attemptNumber - 1);
      delayNanos = (long) (initialNanos * multiplier);
    }

    // Cap at maxDelay, leaving room for the jitter's inclusive bound
    delayNanos =
        Math.min(delayNanos, Math.min(TimeUnit.NANOSECONDS.convert(maxDelay), Long.MAX_VALUE - 1));

    // Apply jitter if enabled (full jitter: 0 to delay)
    if (useJitter && delayNanos > 0) {
      delayNanos = ThreadLocalRandom.current().nextLong(delayNanos + 1);
    }

    return Duration.ofNanos(delayNanos);
  }

  // ===== Validation =====

  private static void validateMaxAttempts(int maxAttempts) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1");
    }
  }

  // ===== Builder =====

  /**
   * Builder for creating custom RetryPolicy instances.
   *
   * <p>Example:
   *
   * <pre>{@code
   * RetryPolicy policy = RetryPolicy.builder()
   *     .maxAttempts(5)
   *     .initialDelay(Duration.ofMillis(100))
   *     .backoffMultiplier(2.0)
   *     .maxDelay(Duration.ofSeconds(30))
   *     .useJitter(true)
   *     .retryIf(ex -> ex instanceof IOException)
   *     .build();
   * }</pre>
   */
  public static final class Builder {

    private int maxAttempts = 3;
    private Duration initialDelay = Duration.ofMillis(100);
    private double backoffMultiplier = 2.0;
    private Duration maxDelay = DEFAULT_MAX_DELAY;
    private boolean useJitter = false;
    private Predicate<Throwable> retryPredicate = _ -> true;
    private @Nullable Consumer<RetryEvent> retryListener = null;
    private BackoffStrategy backoffStrategy = BackoffStrategy.EXPONENTIAL;
    private Function<? super Throwable, Optional<Duration>> delayHint = NO_HINT;

    private Builder() {}

    /**
     * Sets the maximum number of attempts.
     *
     * @param maxAttempts the maximum attempts (must be at least 1)
     * @return this builder
     * @throws IllegalArgumentException if maxAttempts is less than 1
     */
    public Builder maxAttempts(int maxAttempts) {
      validateMaxAttempts(maxAttempts);
      this.maxAttempts = maxAttempts;
      return this;
    }

    /**
     * Sets the initial delay.
     *
     * @param initialDelay the initial delay; must not be null
     * @return this builder
     * @throws NullPointerException if initialDelay is null
     */
    public Builder initialDelay(Duration initialDelay) {
      this.initialDelay = Objects.requireNonNull(initialDelay, "initialDelay must not be null");
      return this;
    }

    /**
     * Sets the backoff multiplier.
     *
     * @param multiplier the multiplier (must be at least 1.0)
     * @return this builder
     * @throws IllegalArgumentException if multiplier is less than 1.0
     */
    public Builder backoffMultiplier(double multiplier) {
      if (multiplier < 1.0) {
        throw new IllegalArgumentException("backoffMultiplier must be at least 1.0");
      }
      this.backoffMultiplier = multiplier;
      return this;
    }

    /**
     * Sets the maximum delay, which caps every wait, a hinted one included.
     *
     * @param maxDelay the maximum delay; must not be null
     * @return this builder
     * @throws NullPointerException if maxDelay is null
     */
    public Builder maxDelay(Duration maxDelay) {
      this.maxDelay = Objects.requireNonNull(maxDelay, "maxDelay must not be null");
      return this;
    }

    /**
     * Sets whether to use jitter.
     *
     * @param useJitter true to enable jitter
     * @return this builder
     */
    public Builder useJitter(boolean useJitter) {
      this.useJitter = useJitter;
      return this;
    }

    /**
     * Sets the retry predicate.
     *
     * @param predicate the predicate to determine retries
     * @return this builder
     * @throws NullPointerException if predicate is null
     */
    public Builder retryIf(Predicate<Throwable> predicate) {
      this.retryPredicate = Objects.requireNonNull(predicate, "predicate must not be null");
      return this;
    }

    /**
     * Sets the retry predicate to retry only on the specified exception type.
     *
     * @param exceptionClass the exception class to retry on
     * @return this builder
     * @throws NullPointerException if exceptionClass is null
     */
    public Builder retryOn(Class<? extends Throwable> exceptionClass) {
      Objects.requireNonNull(exceptionClass, "exceptionClass must not be null");
      this.retryPredicate = ex -> exceptionClass.isInstance(ex);
      return this;
    }

    /**
     * Sets a retry event listener.
     *
     * @param listener the listener to notify on each retry
     * @return this builder
     * @throws NullPointerException if listener is null
     */
    public Builder onRetry(Consumer<RetryEvent> listener) {
      this.retryListener = Objects.requireNonNull(listener, "listener must not be null");
      return this;
    }

    /**
     * Sets the function that reads the wait before a retry from the failure, as {@link
     * RetryPolicy#delayFrom} describes.
     *
     * @param hint reads the wait from a failure, or gives empty to follow the schedule; must not be
     *     null, and must not return null
     * @return this builder
     * @throws NullPointerException if hint is null
     */
    public Builder delayFrom(Function<? super Throwable, Optional<Duration>> hint) {
      this.delayHint = Objects.requireNonNull(hint, "hint must not be null");
      return this;
    }

    /**
     * Uses linear backoff strategy instead of exponential.
     *
     * @return this builder
     */
    public Builder linearBackoff() {
      this.backoffStrategy = BackoffStrategy.LINEAR;
      return this;
    }

    /**
     * Builds the RetryPolicy.
     *
     * @return the configured RetryPolicy
     */
    public RetryPolicy build() {
      return new RetryPolicy(
          maxAttempts,
          initialDelay,
          backoffMultiplier,
          maxDelay,
          useJitter,
          retryPredicate,
          retryListener,
          backoffStrategy,
          delayHint);
    }
  }

  @Override
  public String toString() {
    return "RetryPolicy{"
        + "maxAttempts="
        + maxAttempts
        + ", initialDelay="
        + initialDelay
        + ", backoffMultiplier="
        + backoffMultiplier
        + ", maxDelay="
        + maxDelay
        + ", useJitter="
        + useJitter
        + '}';
  }
}
