// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.effect.capability.Effectful;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.VTaskKind;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link VTask} values.
 *
 * <p>{@code VTaskPath} provides a chainable API for composing deferred computations, which may
 * block or throw checked exceptions. It implements {@link Effectful} to provide methods for
 * executing the deferred computation.
 *
 * <h2>Virtual Threads</h2>
 *
 * <p>{@link #unsafeRun()} and {@link #runSafe()} run the computation on the calling thread, as
 * {@link VTask#run()} does. {@link #runAsync()} runs it on a new virtual thread, and {@link
 * #zipWith}, {@link #zipWith3}, {@link #parZipWith} and {@link #race} run their paths on virtual
 * threads, at the same time. Virtual threads are managed by the JVM and can scale to millions of
 * concurrent tasks with minimal memory overhead, which suits I/O-bound workloads.
 *
 * <h2>Failures</h2>
 *
 * <p>Every operation that observes a failure, such as {@link #handleError}, {@link #catching},
 * {@link #runSafe()} or {@link #toTryPath()}, sees the exception the computation threw, a checked
 * one included. Only {@link #unsafeRun()}, which cannot throw a checked exception, wraps one in a
 * {@link org.higherkindedj.hkt.vtask.VTaskExecutionException}, and so does the {@code IOPath} that
 * {@link #toIOPath()} gives, since an {@code IO} cannot throw one either.
 *
 * <p>An interrupt is a stop, not a failure. It passes {@link #handleError}, {@link #catching} and
 * the other recoveries, which do not see it, and sets the thread's interrupt status again on its
 * way. {@link #runSafe()}, {@link #asTry()} and {@link #toTryPath()} hold one as a value.
 *
 * <h2>Creating VTaskPath instances</h2>
 *
 * <p>Use the {@link Path} factory class to create instances:
 *
 * <pre>{@code
 * VTaskPath<String> path = Path.vtask(() -> Files.readString(file));
 * VTaskPath<Unit> action = Path.vtaskExec(() -> System.out.println("Hello"));
 * VTaskPath<Integer> pure = Path.vtaskPure(42);
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <p>VTaskPath operations are lazy; they describe a computation but do not execute it until {@link
 * #unsafeRun()} or {@link #runSafe()} is called.
 *
 * <pre>{@code
 * VTaskPath<Config> config = Path.vtask(() -> readConfigFile())
 *     .map(Config::parse)
 *     .via(c -> Path.vtask(() -> validate(c)));
 *
 * // Nothing has happened yet!
 * Config result = config.unsafeRun();  // Now the computation runs
 * }</pre>
 *
 * <h2>Executing the computation</h2>
 *
 * <pre>{@code
 * // Unsafe - exceptions propagate
 * String content = Path.vtask(() -> Files.readString(path)).unsafeRun();
 *
 * // Safe - exceptions are captured
 * Try<String> result = Path.vtask(() -> Files.readString(path)).runSafe();
 *
 * // Async - returns CompletableFuture
 * CompletableFuture<String> future = Path.vtask(() -> Files.readString(path)).runAsync();
 * }</pre>
 *
 * <h2>Comparison with IOPath</h2>
 *
 * <p>Both {@code IOPath} and {@code VTaskPath} represent deferred side-effecting computations. The
 * key differences are:
 *
 * <ul>
 *   <li>{@code VTaskPath}'s {@code zipWith} runs both paths at the same time on virtual threads,
 *       and {@code IOPath}'s one after another
 *   <li>{@code VTaskPath} provides parallel combinators via {@link org.higherkindedj.hkt.vtask.Par}
 *   <li>{@code VTaskPath}'s computation may throw a checked exception, and {@code IOPath}'s may not
 * </ul>
 *
 * @param <A> the type of the value produced by the computation
 * @see VTask
 * @see IOPath
 * @see org.higherkindedj.hkt.vtask.Par
 */
public sealed interface VTaskPath<A> extends VTaskKind<A>, Effectful<VTaskPath<?>, A>, Deferred<A>
    permits DefaultVTaskPath {

  /**
   * Returns the underlying VTask value.
   *
   * @return the wrapped VTask
   */
  VTask<A> run();

  // ===== Effectful implementation =====

  /**
   * Runs the computation on the calling thread, blocking until it completes.
   *
   * <p>An unchecked exception is thrown as it is. A checked exception is wrapped in a {@link
   * org.higherkindedj.hkt.vtask.VTaskExecutionException}, as {@link VTask#run()} wraps one.
   *
   * @return the computation's result
   */
  @Override
  A unsafeRun();

  /**
   * Runs the computation on the calling thread, holding its failure in a {@code Try}.
   *
   * <p>The failure is the exception the computation threw, a checked one included, as {@code
   * run().runSafe()} holds it. An {@link InterruptedException} sets the interrupt status again. An
   * {@link Error} propagates, as {@link Effectful#runSafe()} lets it. A {@code Success} always
   * holds a value, so a computation that returns null gives a {@code Failure} holding a {@link
   * NullPointerException}.
   *
   * @return a {@code Try} holding the result or the exception
   */
  @Override
  Try<A> runSafe();

  /**
   * Executes this VTaskPath asynchronously on a virtual thread.
   *
   * <p>The computation starts immediately on a virtual thread. The returned future can be used to
   * wait for the result or combine with other asynchronous operations. Cancelling it with {@code
   * cancel(true)} interrupts the task, and {@code cancel(false)} leaves it running, as {@link
   * VTask#runAsync()} describes.
   *
   * @return a CompletableFuture that will complete with the result
   */
  CompletableFuture<A> runAsync();

  // ===== Composable implementation =====

  @Override
  <B> VTaskPath<B> map(Function<? super A, ? extends B> mapper);

  @Override
  VTaskPath<A> peek(Consumer<? super A> consumer);

  /**
   * Converts the result of this VTaskPath to Unit, discarding any value.
   *
   * <p>Useful when you only care about the side effect, not the result.
   *
   * @return a VTaskPath that produces Unit
   */
  VTaskPath<Unit> asUnit();

  // ===== Combinable implementation =====

  @Override
  <B, C> VTaskPath<C> zipWith(
      Combinable<? extends VTaskPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner);

  /**
   * Combines this path with two others using a ternary function.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine the values; must not be null, and must not return null
   * @param <B> the type of the second path's value
   * @param <C> the type of the third path's value
   * @param <D> the type of the combined result
   * @return a new path containing the combined result
   */
  <B, C, D> VTaskPath<D> zipWith3(
      VTaskPath<B> second,
      VTaskPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner);

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code VTaskPath}; a step of another kind does not compile, so
   * convert it first.
   */
  @Override
  <B> VTaskPath<B> via(Function<? super A, ? extends Chainable<? extends VTaskPath<?>, B>> mapper);

  @Override
  <B> VTaskPath<B> then(Supplier<? extends Chainable<? extends VTaskPath<?>, B>> supplier);

  /**
   * Alias for {@link #via(Function)} for those who prefer "flatMap" naming.
   *
   * @param mapper the function to apply; must not be null
   * @param <B> the result type
   * @return the result of applying the function
   */
  @Override
  <B> VTaskPath<B> flatMap(
      Function<? super A, ? extends Chainable<? extends VTaskPath<?>, B>> mapper);

  // ===== Error handling =====

  /**
   * Handles exceptions that occur during execution.
   *
   * <p>If an exception is thrown during execution, the recovery function is applied to produce an
   * alternative value. An interrupt, an {@link InterruptedException} bare or as {@link
   * org.higherkindedj.hkt.vtask.VTask#run()} wraps it, is a stop, not a failure: it passes through
   * unchanged, with the interrupt status set again, and the function does not see it. A {@code
   * TimeoutException} is a failure, and is recovered. So is any other exception, even one a
   * cancellation caused, such as the {@code RetryExhaustedException} of a retry an interrupt
   * stopped.
   *
   * @param recovery the function to apply if an exception occurs; must not be null, and must not
   *     return null
   * @return a VTaskPath that will recover from exceptions
   * @throws NullPointerException if recovery is null
   */
  @Override
  VTaskPath<A> handleError(Function<? super Throwable, ? extends A> recovery);

  /**
   * Handles exceptions that occur during execution with a recovery effect.
   *
   * <p>If an exception is thrown during execution, the recovery function is applied to produce an
   * alternative {@link Effectful} computation whose result is used instead. The recovery function
   * may return any {@code Effectful<?, A>} (for example an {@code IOPath<A>} or another {@code
   * VTaskPath<A>}); the returned value is always a {@code VTaskPath<A>}. An interrupt passes
   * through unchanged, as {@link #handleError(Function)} describes.
   *
   * @param recovery the function to apply if an exception occurs; must not be null and must not
   *     return null
   * @return a VTaskPath that will recover from exceptions using the provided effectful fallback
   * @throws NullPointerException if recovery is null
   */
  @Override
  VTaskPath<A> handleErrorWith(Function<? super Throwable, ? extends Effectful<?, A>> recovery);

  // ===== Timeout =====

  /**
   * Creates a new VTaskPath that fails if this task does not complete within the specified
   * duration.
   *
   * <p>Alias of {@link #withTimeout(Duration)}, which is the {@code with*} family form shared with
   * the other path types; both delegate to the same {@code VTask.timeout} lowering. When the time
   * runs out, the computation is interrupted, and the path fails once it has stopped, as {@link
   * #withTimeout(Duration)} describes.
   *
   * @param duration the time after which the computation is cancelled; must not be null
   * @return a VTaskPath with timeout behaviour
   * @throws NullPointerException if duration is null
   */
  VTaskPath<A> timeout(Duration duration);

  /**
   * Returns a VTaskPath that gives up on this computation when cancelled, rather than wait for it
   * to stop, as {@link VTask#detachOnCancel()} describes. The computation runs on a fresh virtual
   * thread, which does not see the caller's {@code ScopedValue} bindings, nor hold its registered
   * thread-locals; when the wait is cancelled, it is interrupted, and the cancellation takes effect
   * at once. Apply it inside the timeout or breaker: {@code detachOnCancel().withTimeout(duration)}
   * fails when the budget runs out, even over a call that blocks where an interrupt cannot reach
   * it, while {@code withTimeout(duration).detachOnCancel()} changes nothing for that timeout.
   *
   * @return a new VTaskPath that stops waiting for this computation when cancelled
   */
  VTaskPath<A> detachOnCancel();

  // ===== Memoisation =====

  /**
   * Returns a VTaskPath that gives a memoised form of this one, whose runs share a single result,
   * as {@link VTask#memoize()} describes. Making the cache is itself an effect, so each run of the
   * path this method returns makes a new memoised path, with an empty cache of its own.
   *
   * <pre>{@code
   * VTaskPath<Report> report =
   *     fetchToken.memoize().via(token ->
   *         token.via(orders::recent).zipWith(token.via(orders::pending), Report::new));
   * }</pre>
   *
   * <p>Share the memoised path, {@code token} here, between the branches: flattening it at once
   * makes a new cache on every run and caches nothing. For a cache that lasts as long as a service,
   * keep {@code loadConfig.memoize().unsafeRun()} in a {@code final} field, which makes the cache,
   * not the value.
   *
   * <p>A failure is not cached: the runs waiting on a failed run fail with the same exception, and
   * the next run tries again, so {@code withRetry} around a memoised path runs it again on each
   * attempt.
   *
   * @return a VTaskPath that gives a memoised form of this one
   */
  VTaskPath<VTaskPath<A>> memoize();

  // ===== Focus Bridge Methods =====

  /**
   * Applies a {@link FocusPath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain, allowing structural navigation
   * inside a VTask context. The lens operation is deferred along with the VTask computation.
   *
   * <p>A VTask always gives a value, so this form takes a focus that is never null and fails on a
   * null one. For a focus that may be null, pass {@code path.nullable()} to {@link
   * #focus(AffinePath, Supplier)}, which says what a null focus becomes.
   *
   * @param path the FocusPath to apply; must not be null
   * @param <B> the focused type
   * @return a new VTaskPath containing the focused value
   * @throws NullPointerException if path is null
   */
  <B> VTaskPath<B> focus(FocusPath<A, B> path);

  /**
   * Applies an {@link AffinePath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain. If the AffinePath does not match,
   * a runtime exception is thrown when the VTask is executed.
   *
   * <p>A null focus reads as absent, as a non-matching one does.
   *
   * @param path the AffinePath to apply; must not be null
   * @param exceptionIfAbsent supplies the exception if the path does not match; must not be null,
   *     and must not return null; a null result fails the path with a NullPointerException when it
   *     runs
   * @param <B> the focused type
   * @return a new VTaskPath containing the focused value
   * @throws NullPointerException if path or exceptionIfAbsent is null
   */
  <B extends @Nullable Object> VTaskPath<@NonNull B> focus(
      AffinePath<A, B> path, Supplier<? extends RuntimeException> exceptionIfAbsent);

  // ===== Conversion Methods =====

  // ===== Retry Operations =====

  /**
   * Returns a VTaskPath that retries this computation according to the given policy.
   *
   * <p>A {@link CircuitOpenException} that a breaker inside this retry throws, as in {@code
   * .withCircuitBreaker(cb).withRetry(policy)}, stops the retry at once and is rethrown, as every
   * retry does, unless the policy's predicate selects it and the policy reads a wait from it, as
   * {@code delayFrom(RetryAfterHint::read)} does: the retry then waits as long as the rejection
   * says, up to the policy's {@code maxDelay}.
   *
   * @param policy the retry policy; must not be null
   * @return a new VTaskPath with retry behaviour
   */
  VTaskPath<A> withRetry(RetryPolicy policy);

  /**
   * Returns a VTaskPath that retries with exponential backoff and jitter.
   *
   * @param maxAttempts the maximum number of attempts
   * @param initialDelay the initial delay between retries
   * @return a new VTaskPath with retry behaviour
   */
  VTaskPath<A> retry(int maxAttempts, Duration initialDelay);

  // ===== Resilience Operations =====

  /**
   * Returns a VTaskPath that fails with a {@link java.util.concurrent.TimeoutException} if this
   * computation does not complete within the given duration.
   *
   * <p>This is the {@code with*} family form of {@link #timeout(Duration)} - the two are aliases
   * sharing one {@code VTask.timeout} lowering.
   *
   * <p>As {@link VTask#timeout} describes, the computation is interrupted when the budget runs out,
   * and the {@code TimeoutException} arrives once it has stopped, so a computation that ignores
   * interruption holds the failure back until it finishes. A {@code TimeoutException} thrown inside
   * the computation is reported as the budget running out too, with that exception as its cause,
   * where the budget's own has none. {@code runSafe()} and {@code run().runSafe()} hold the checked
   * {@code TimeoutException} itself, while {@code unsafeRun()} wraps it per {@code VTask.run()}
   * conventions. An interrupt of the caller reaches the computation, and the {@code
   * InterruptedException} {@link VTask#timeout} reports surfaces once it stops: as thrown from
   * {@code run()}, held by {@code runSafe()} and {@code run().runSafe()}, and wrapped by {@code
   * unsafeRun()}. Each of the last three sets the interrupt status. To fail when the budget runs
   * out instead, whether or not the computation can stop at once, time out {@link
   * #detachOnCancel()}.
   *
   * @param duration the time budget; must not be null
   * @return a new VTaskPath bounded by the time budget
   * @throws NullPointerException if duration is null
   */
  VTaskPath<A> withTimeout(Duration duration);

  /**
   * Returns a VTaskPath protected by the given circuit breaker.
   *
   * <p>A computation slower than the breaker's {@code callTimeout} is interrupted, and counts as a
   * failure once it has stopped. To count one that cannot stop at once when the time runs out,
   * chain {@code detachOnCancel().withCircuitBreaker(breaker)}.
   *
   * @param circuitBreaker the circuit breaker; must not be null
   * @return a new VTaskPath with circuit breaker protection
   */
  VTaskPath<A> withCircuitBreaker(CircuitBreaker circuitBreaker);

  /**
   * Returns a VTaskPath protected by the given bulkhead.
   *
   * @param bulkhead the bulkhead; must not be null
   * @return a new VTaskPath with bulkhead protection
   */
  VTaskPath<A> withBulkhead(Bulkhead bulkhead);

  // ===== Effect Wrapping Methods =====

  /**
   * Wraps the result in an Either, catching exceptions.
   *
   * <p>Success produces {@code Either.right(value)}; failure produces {@code Either.left(mapped)}.
   * The mapper sees the exception the task threw, a checked one included. An interrupt passes
   * through unchanged, as {@link #handleError(Function)} describes, so it never becomes a {@code
   * Left}. To hold one as a value, use {@link #asTry()}. A Right always holds a value, so a task
   * that returns null is treated as a failure: the mapper sees a {@link NullPointerException}.
   *
   * @param exceptionMapper function to map exceptions to the left type; must not be null, and must
   *     not return null; a null result fails the path with a NullPointerException when it runs
   * @param <E> the left (error) type
   * @return a new VTaskPath that succeeds with an Either, unless exceptionMapper throws or returns
   *     null
   */
  <E> VTaskPath<Either<E, A>> catching(Function<? super Throwable, ? extends E> exceptionMapper);

  /**
   * Converts exceptions to Nothing, success to Just. An interrupt passes through unchanged, as
   * {@link #handleError(Function)} describes, so it never becomes Nothing.
   *
   * @return a new VTaskPath that succeeds with a Maybe, unless it is interrupted
   */
  VTaskPath<Maybe<A>> asMaybe();

  /**
   * Wraps the result in a Try. A Success always holds a value, so a task that returns null gives a
   * Failure holding a {@link NullPointerException}.
   *
   * @return a new VTaskPath that succeeds with a Try, unless an {@link Error} propagates, as {@link
   *     #runSafe()} lets it
   */
  VTaskPath<Try<A>> asTry();

  // ===== Error Transformation =====

  /**
   * Transforms the exception without affecting success values. An interrupt passes through
   * unchanged, as {@link #handleError(Function)} describes, so it is never turned into another
   * exception.
   *
   * @param f the exception mapping function; must not be null
   * @return a new VTaskPath with mapped errors
   */
  VTaskPath<A> mapError(Function<? super Throwable, ? extends Throwable> f);

  // ===== Resource Safety =====

  /**
   * Ensures a finaliser runs whether this task succeeds or fails.
   *
   * <p>If this task fails and the finaliser throws too, the task's exception is the one thrown,
   * with the finaliser's suppressed onto it; if only the finaliser throws, its exception is thrown.
   * {@link #unsafeRun()} wraps a checked exception, so there the finaliser's is suppressed onto the
   * wrapper's cause. The finaliser runs with the thread's interrupt status cleared, whether the
   * task failed or succeeded, and the status is restored afterwards.
   *
   * @param finalizer the finaliser to run; must not be null
   * @return a new VTaskPath with guaranteed finalisation
   */
  @Override
  VTaskPath<A> guarantee(Runnable finalizer);

  // ===== Parallel Combinators =====

  /**
   * Combines this path with another in parallel on virtual threads.
   *
   * @param other the other VTaskPath; must not be null
   * @param combiner function to combine results; must not be null, and must not return null
   * @param <B> the other result type
   * @param <C> the combined result type
   * @return a new VTaskPath combining both results
   */
  <B, C> VTaskPath<C> parZipWith(
      VTaskPath<B> other, BiFunction<? super A, ? super B, ? extends C> combiner);

  /**
   * Races this path against another, returning the first to succeed.
   *
   * <p>Once one succeeds, the other is cancelled. If both fail, the first failure is propagated.
   *
   * @param other the other VTaskPath; must not be null
   * @return a new VTaskPath that returns the first successful result
   */
  VTaskPath<A> race(VTaskPath<A> other);

  /**
   * Converts this VTaskPath to a TryPath by executing it safely.
   *
   * <p><b>Note:</b> This executes the VTask immediately to capture success or failure. A Success
   * always holds a value, so a task that returns null gives a Failure holding a {@link
   * NullPointerException}.
   *
   * @return a TryPath containing the result or exception
   */
  TryPath<A> toTryPath();

  /**
   * Converts this VTaskPath to an IOPath.
   *
   * <p>The returned IOPath wraps this VTask's execution. When the IOPath is run, it will execute
   * the underlying VTask on the calling thread (blocking until completion).
   *
   * <p>This conversion is useful when you need to:
   *
   * <ul>
   *   <li>Integrate VTask-based code with existing IOPath pipelines
   *   <li>Use IOPath-specific features like {@code bracket} or {@code withResource}
   * </ul>
   *
   * <p>The task's checked exceptions reach the IOPath as thrown. An {@link InterruptedException}
   * also sets the calling thread's interrupt status. A throwable outside {@link Exception} and
   * {@link Error} is wrapped in a {@link VTaskExecutionException}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * VTaskPath<String> vtask = Path.vtask(() -> fetchData());
   * IOPath<String> io = vtask.toIOPath();
   *
   * // Now can use IOPath-specific features
   * IOPath<String> withCleanup = io.guarantee(() -> cleanup());
   * }</pre>
   *
   * @return an IOPath that executes this VTask when run
   */
  IOPath<A> toIOPath();
}
