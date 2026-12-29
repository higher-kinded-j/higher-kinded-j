// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

/**
 * Sees the retries of every policy in the JVM, once given to {@link Retry#observe}.
 *
 * <p>A listener set with {@link RetryPolicy#onRetry} belongs to one policy, and hears of its
 * retries only. An observer needs no policy changed, and hears when a retry runs out of attempts
 * too, so it suits metrics. It sees every retry the library runs: {@link Retry}'s own, a Path's
 * {@code withRetry}, {@link ResilienceBuilder}'s and a generated HTTP client's.
 *
 * <p>An observer only watches: an exception it throws is dropped, and the retry goes on as if it
 * had returned. An {@link InterruptedException} among that exception's causes still stops the
 * retry, with the interrupt status set: the thread was cancelled, so {@link
 * Retry#retryTaskWithRecovery} starts no recovery task either, even after the last attempt. An
 * {@link Error} it throws is not dropped, and reaches the retry's caller.
 *
 * <p>It runs on the retrying thread, so it should return quickly, and many threads may call it at
 * once. An interrupt status already set is cleared while it runs, and set again afterwards. It must
 * not itself retry through this library: it would be told of its own retries, without end when they
 * fail.
 *
 * <p>An exception that is a {@link RetrySignal} stands for a value the retry selected, such as a
 * typed error.
 *
 * @see Retry#observe(RetryObserver)
 */
public interface RetryObserver {

  /**
   * An attempt failed, and another is to follow. Called after the policy's own listener, which may
   * stop the retry by throwing, and before the wait.
   *
   * @param event the event the policy's listener receives; never null
   */
  default void onRetry(RetryEvent event) {}

  /**
   * The last attempt the policy allows failed, with a failure the policy would retry.
   *
   * <p>This is called whatever the caller then receives: a {@link RetryExhaustedException}, the
   * last typed error, an open circuit's {@link CircuitOpenException}, or a fallback's value. A
   * policy of one attempt is reported too, though nothing was retried.
   *
   * <p>It is not called when a retry stops with attempts left, as at an interrupt or an open
   * circuit, nor when an attempt, the last included, fails in a way the policy does not retry or
   * throws an {@link InterruptedException}, bare or in a {@code VTaskExecutionException}. A last
   * attempt that wraps one in any other exception is reported.
   *
   * @param attempts the number of attempts made
   * @param lastException the last attempt's failure; never null
   */
  default void onExhausted(int attempts, Throwable lastException) {}
}
