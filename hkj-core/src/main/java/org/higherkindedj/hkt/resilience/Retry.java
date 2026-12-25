// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.util.InterruptedWaitReports;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.jspecify.annotations.Nullable;

/**
 * Utility class for executing operations with retry logic.
 *
 * <p>{@code Retry} provides static methods to execute operations with configurable retry policies.
 * It handles delays between attempts, respects the retry predicate, and throws {@link
 * RetryExhaustedException} when all attempts are exhausted.
 *
 * <p>A {@link CircuitOpenException} an attempt throws, matched by the class thrown rather than its
 * cause, stops a retry and reaches the caller as thrown, whatever the predicate says of it: the
 * backoff schedule does not know when the circuit half-opens. A policy that reads a wait from the
 * rejection, through {@link RetryPolicy#delayFrom} with {@code RetryAfterHint::read}, waits as long
 * as the rejection says instead, and a retry that runs out of attempts on the rejection rethrows
 * the rejection itself. A thread interrupted between attempts stops the retry first, as it does for
 * any failure.
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100))
 *     .retryOn(IOException.class);
 *
 * // Execute with retry
 * String response = Retry.execute(policy, () -> httpClient.get(url));
 *
 * // Or for void operations
 * Retry.execute(policy, () -> httpClient.post(url, body));
 * }</pre>
 *
 * <p>The {@code VTask} methods see a failed attempt's exception as thrown, so a policy that retries
 * on {@code IOException} retries a task that throws one, and {@link RetryExhaustedException} holds
 * it as its cause.
 *
 * <p>An interrupt stops the retry, whatever the policy's predicate. An attempt that throws an
 * {@code InterruptedException}, bare or as {@code VTask.run()} wraps it in a {@code
 * VTaskExecutionException}, is not run again. The {@code VTask} methods throw it as is, as they
 * would with no retry; {@link #execute(RetryPolicy, Supplier)}, whose {@code Supplier} declares no
 * checked exception, reports a bare one as {@code run()} does, in a {@code
 * VTaskExecutionException}, and sets the interrupt status. A thread interrupted before the next
 * attempt starts stops the retry too: the interrupt status is set, and {@link
 * RetryExhaustedException} is thrown with the last attempt's exception as its cause. So does an
 * attempt whose exception, of another kind, holds an {@code InterruptedException} among its causes,
 * though the attempt cleared the interrupt status: the status is set again. {@link
 * #retryTaskWithFallback} still falls back from that, with the status set, and {@link
 * #retryTaskWithRecovery} throws it rather than start its recovery task: a cancelled retry starts
 * no new work.
 *
 * <p>{@link #observe} watches every retry in the JVM, for metrics.
 *
 * @see RetryPolicy
 * @see RetryExhaustedException
 */
public final class Retry {

  // Replaced, never changed, so a retry reads one consistent list without a lock
  private static final AtomicReference<List<Observation>> OBSERVATIONS =
      new AtomicReference<>(List.of());

  private Retry() {
    // Utility class - no instantiation
  }

  /**
   * Tells an observer of every retry in the JVM, until the observation is closed.
   *
   * <p>The registry is one for the whole JVM, so an observer registered by one application context
   * sees the retries of every other. Each call registers anew: an observer registered twice is told
   * twice. An observation nobody closes lasts as long as the JVM.
   *
   * @param observer the observer to tell; must not be null
   * @return the observation, which stops telling the observer when closed
   * @throws NullPointerException if observer is null
   */
  public static Observation observe(RetryObserver observer) {
    Observation observation =
        new Observation(Objects.requireNonNull(observer, "observer must not be null"));
    OBSERVATIONS.updateAndGet(
        open -> Stream.concat(open.stream(), Stream.of(observation)).toList());
    return observation;
  }

  /**
   * An observer's place among those told of each retry, from {@link #observe}. Closing it stops the
   * observer being told.
   */
  public static final class Observation implements AutoCloseable {

    private final RetryObserver observer;

    private Observation(RetryObserver observer) {
      this.observer = observer;
    }

    /**
     * Stops the observer being told of retries. A retry already telling its observers may still
     * tell this one. Closing again does nothing.
     */
    @Override
    public void close() {
      OBSERVATIONS.updateAndGet(open -> open.stream().filter(other -> other != this).toList());
    }
  }

  // An observer only watches, so what it throws does not change the retry
  private static void tell(List<Observation> observations, Consumer<RetryObserver> what) {
    boolean interrupted = Thread.currentThread().isInterrupted();
    for (Observation observation : observations) {
      try {
        what.accept(observation.observer);
      } catch (Exception e) {
        // Dropped, as RetryObserver says, but not an interrupt it reports, which stops the retry
        interrupted |= reportsInterrupt(e);
      } finally {
        // An observer that clears the status does not hide an interrupt that came before it
        interrupted |= Thread.currentThread().isInterrupted();
        if (interrupted) {
          Thread.currentThread().interrupt();
        }
      }
    }
  }

  /**
   * Executes an operation with retry according to the given policy.
   *
   * <p>The operation is attempted up to {@code policy.maxAttempts()} times. If an attempt fails
   * with an exception that matches the retry predicate, the next attempt is made after the
   * appropriate delay.
   *
   * @param policy the retry policy; must not be null
   * @param supplier the operation to execute; must not be null, and must not return null: a null
   *     result fails that attempt with a {@link NullPointerException}, and the policy retries it as
   *     any other failure
   * @param <A> the result type
   * @return the result of the operation; never null
   * @throws RetryExhaustedException if all attempts fail, or an interrupt stops the retry
   * @throws CircuitOpenException if an open circuit stops the retry
   * @throws NullPointerException if policy or supplier is null, or the supplier returns null under
   *     a policy that does not retry that
   */
  public static <A> A execute(RetryPolicy policy, Supplier<A> supplier) {
    Objects.requireNonNull(policy, "policy must not be null");
    Objects.requireNonNull(supplier, "supplier must not be null");
    try {
      return retrying(
          policy, () -> Objects.requireNonNull(supplier.get(), "supplier must not return null"));
    } catch (RuntimeException | Error e) {
      throw e;
    } catch (Throwable t) {
      // Only a sneaky throw gets here, since a Supplier declares no checked exception
      if (t instanceof InterruptedException) {
        // As VTask.run() reports it, so a recovery further along lets it through
        Thread.currentThread().interrupt();
        throw new VTaskExecutionException(t);
      }
      throw new RuntimeException(t);
    }
  }

  /**
   * Executes a void operation with retry according to the given policy.
   *
   * @param policy the retry policy; must not be null
   * @param runnable the operation to execute; must not be null
   * @throws RetryExhaustedException if all attempts fail, or an interrupt stops the retry
   * @throws CircuitOpenException if an open circuit stops the retry
   * @throws NullPointerException if policy or runnable is null
   */
  public static void execute(RetryPolicy policy, Runnable runnable) {
    Objects.requireNonNull(runnable, "runnable must not be null");
    execute(
        policy,
        () -> {
          runnable.run();
          return Unit.INSTANCE;
        });
  }

  /**
   * Executes an operation with simple exponential backoff retry.
   *
   * <p>This is a convenience method that uses exponential backoff with jitter.
   *
   * @param maxAttempts maximum number of attempts
   * @param initialDelay initial delay between attempts
   * @param supplier the operation to execute; must not be null, and must not return null (see
   *     {@link #execute(RetryPolicy, Supplier)})
   * @param <A> the result type
   * @return the result of the operation
   * @throws RetryExhaustedException if all attempts fail, or an interrupt stops the retry
   * @throws CircuitOpenException if an open circuit stops the retry
   * @throws NullPointerException if initialDelay or supplier is null
   * @throws IllegalArgumentException if maxAttempts is less than 1
   */
  public static <A> A withExponentialBackoff(
      int maxAttempts, Duration initialDelay, Supplier<A> supplier) {
    return execute(RetryPolicy.exponentialBackoffWithJitter(maxAttempts, initialDelay), supplier);
  }

  /**
   * Executes an operation with fixed delay retry.
   *
   * <p>This is a convenience method that uses fixed delay between attempts.
   *
   * @param maxAttempts maximum number of attempts
   * @param delay delay between attempts
   * @param supplier the operation to execute; must not be null, and must not return null (see
   *     {@link #execute(RetryPolicy, Supplier)})
   * @param <A> the result type
   * @return the result of the operation
   * @throws RetryExhaustedException if all attempts fail, or an interrupt stops the retry
   * @throws CircuitOpenException if an open circuit stops the retry
   * @throws NullPointerException if delay or supplier is null
   * @throws IllegalArgumentException if maxAttempts is less than 1
   */
  public static <A> A withFixedDelay(int maxAttempts, Duration delay, Supplier<A> supplier) {
    return execute(RetryPolicy.fixed(maxAttempts, delay), supplier);
  }

  // ===== VTask-Native Retry =====

  /**
   * Returns a lazy {@link VTask} that retries the given task according to the policy.
   *
   * <p>The returned task is lazy: nothing executes until {@code run()}, {@code runSafe()}, or
   * {@code runAsync()} is called. Each execution attempt runs the original task; on failure, the
   * policy determines whether to retry.
   *
   * @param task the task to retry; must not be null
   * @param policy the retry policy; must not be null
   * @param <A> the result type
   * @return a new VTask that retries according to the policy
   * @throws NullPointerException if task or policy is null
   */
  public static <A> VTask<A> retryTask(VTask<A> task, RetryPolicy policy) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    return () -> retrying(policy, task);
  }

  /**
   * Returns a lazy {@link VTask} that retries the given task with default exponential backoff and
   * jitter.
   *
   * @param task the task to retry; must not be null
   * @param maxAttempts the maximum number of attempts
   * @param <A> the result type
   * @return a new VTask that retries with exponential backoff
   * @throws NullPointerException if task is null
   * @throws IllegalArgumentException if maxAttempts is less than 1
   */
  public static <A> VTask<A> retryTask(VTask<A> task, int maxAttempts) {
    return retryTask(
        task, RetryPolicy.exponentialBackoffWithJitter(maxAttempts, Duration.ofMillis(100)));
  }

  /**
   * Returns a lazy {@link VTask} that retries the given task and falls back to a value on
   * exhaustion, or when an open circuit's {@link CircuitOpenException} stops the retry.
   *
   * @param task the task to retry; must not be null
   * @param policy the retry policy; must not be null
   * @param fallback a function that produces a fallback value from the last exception; must not be
   *     null, and must not return null: a null result fails the task with a {@link
   *     NullPointerException}
   * @param <A> the result type
   * @return a new VTask that retries, then falls back on exhaustion
   * @throws NullPointerException if any argument is null
   */
  public static <A> VTask<A> retryTaskWithFallback(
      VTask<A> task, RetryPolicy policy, Function<Throwable, A> fallback) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    Objects.requireNonNull(fallback, "fallback must not be null");
    return () -> {
      Throwable last;
      try {
        return retrying(policy, task);
      } catch (RetryExhaustedException e) {
        last = e.getCause();
      } catch (CircuitOpenException open) {
        last = open;
      }
      return Objects.requireNonNull(fallback.apply(last), "fallback must not return null");
    };
  }

  /**
   * Returns a lazy {@link VTask} that retries the given task and runs a recovery task on
   * exhaustion, or when an open circuit's {@link CircuitOpenException} stops the retry.
   *
   * @param task the task to retry; must not be null
   * @param policy the retry policy; must not be null
   * @param recovery a function that produces a recovery task from the last exception; must not be
   *     null
   * @param <A> the result type
   * @return a new VTask that retries, then runs the recovery task on exhaustion
   * @throws NullPointerException if any argument is null
   */
  public static <A> VTask<A> retryTaskWithRecovery(
      VTask<A> task, RetryPolicy policy, Function<Throwable, VTask<A>> recovery) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    Objects.requireNonNull(recovery, "recovery must not be null");
    return () -> {
      RuntimeException stopped;
      try {
        return retrying(policy, task);
      } catch (RetryExhaustedException e) {
        stopped = e;
      } catch (CircuitOpenException open) {
        stopped = open;
      }
      // A cancelled retry starts no new work
      if (Thread.currentThread().isInterrupted()) {
        throw stopped;
      }
      VTask<A> recoveryTask =
          recovery.apply(stopped instanceof RetryExhaustedException e ? e.getCause() : stopped);
      Objects.requireNonNull(recoveryTask, "recovery function returned null");
      return recoveryTask.execute();
    };
  }

  // The one retry loop. Each attempt runs with execute(), so its exception reaches the policy's
  // predicate as thrown: a VTask's checked exception arrives unwrapped
  private static <A> A retrying(RetryPolicy policy, VTask<A> attempt) throws Throwable {
    int attempts = 0;
    while (true) {
      attempts++;
      try {
        return attempt.execute();
      } catch (Throwable t) {
        // A cancelled attempt is not run again, and its interrupt is thrown as is
        if (Interrupts.isInterrupt(t) || !policy.shouldRetry(t)) {
          throw t;
        }
        if (attempts >= policy.maxAttempts()) {
          // The last attempt's wrapped interrupt sets the status again too, so no recovery starts
          if (reportsInterrupt(t)) {
            Thread.currentThread().interrupt();
          }
          int made = attempts;
          tell(OBSERVATIONS.get(), observer -> observer.onExhausted(made, t));
          // An open circuit's rejection reaches the caller as thrown, not as a retry that ran out
          if (t instanceof CircuitOpenException) {
            throw t;
          }
          throw RetryExhaustedException.of(t, policy.maxAttempts());
        }
        // An interrupted thread stops here, before a retry is announced or waited for, and so does
        // an attempt that wrapped an InterruptedException and cleared the status
        if (Thread.currentThread().isInterrupted() || reportsInterrupt(t)) {
          throw retryInterrupted(t, attempts);
        }

        // The failure's hint, where the policy reads one, else the backoff schedule. An open
        // circuit's rejection is waited out only for a policy that reads its wait: the backoff
        // schedule does not know when the circuit half-opens
        Optional<Duration> hint = policy.hintedDelay(t);
        if (hint.isEmpty() && t instanceof CircuitOpenException) {
          throw t;
        }
        Duration delay = hint.isPresent() ? hint.get() : policy.delayForAttempt(attempts);
        @Nullable Consumer<RetryEvent> listener = policy.retryListener();
        List<Observation> observations = OBSERVATIONS.get();
        if (listener != null || !observations.isEmpty()) {
          RetryEvent event =
              new RetryEvent(
                  attempts,
                  t,
                  delay,
                  Instant.now(),
                  hint.isPresent() ? RetryEvent.DelaySource.HINT : RetryEvent.DelaySource.BACKOFF);
          // The policy's listener goes first: it may throw to stop the retry, and that is no retry
          if (listener != null) {
            listener.accept(event);
          }
          tell(observations, observer -> observer.onRetry(event));
        }

        // Wait before the next attempt; an interrupt while waiting stops the retry, and so does
        // one that arrived while the listener ran when there is no wait
        if (!delay.isZero() && !delay.isNegative()) {
          try {
            Thread.sleep(delay);
          } catch (InterruptedException e) {
            throw retryInterrupted(t, attempts);
          }
        } else if (Thread.currentThread().isInterrupted()) {
          throw retryInterrupted(t, attempts);
        }
      }
    }
  }

  // Whether an InterruptedException is among a failure's causes. Each cause is read once, so
  // a chain that loops ends
  private static boolean reportsInterrupt(Throwable failure) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (@Nullable Throwable cause = failure;
        cause != null && seen.add(cause);
        cause = cause.getCause()) {
      if (cause instanceof InterruptedException) {
        return true;
      }
    }
    return false;
  }

  // Sets the interrupt status again, and reports the retry as stopped by it
  private static RetryExhaustedException retryInterrupted(Throwable last, int attempts) {
    Thread.currentThread().interrupt();
    return InterruptedWaitReports.record(
        new RetryExhaustedException(
            "Retry interrupted after " + attempts + " attempts", last, attempts));
  }
}
