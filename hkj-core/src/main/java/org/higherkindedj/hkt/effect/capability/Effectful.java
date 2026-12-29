// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect.capability;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * A capability interface representing types that support deferred side effect execution.
 *
 * <p>This capability is specific to effect types like {@code IOPath} and {@code VTaskPath} that
 * encapsulate side effects. Types implementing this interface provide methods to execute the
 * deferred computation, to recover from exceptions, and to run a finaliser regardless of outcome.
 *
 * <h2>Operations</h2>
 *
 * <ul>
 *   <li>{@link #unsafeRun()} - Execute the effect synchronously (may throw)
 *   <li>{@link #runSafe()} - Execute the effect and wrap the result in a {@code Try}
 *   <li>{@link #handleError(Function)} - Recover from an exception with a pure value
 *   <li>{@link #handleErrorWith(Function)} - Recover from an exception with an alternative effect
 *   <li>{@link #guarantee(Runnable)} - Run a finaliser whether the effect succeeds or fails
 * </ul>
 *
 * <h2>Safety Considerations</h2>
 *
 * <p>The {@code unsafe} prefix on {@link #unsafeRun()} highlights that:
 *
 * <ul>
 *   <li>Side effects will be performed when called
 *   <li>Exceptions from the underlying computation will propagate
 *   <li>The operation may block the current thread
 * </ul>
 *
 * <p>Prefer {@link #runSafe()} when exception handling is needed, or when composing with other
 * effect types.
 *
 * @param <P> the family of the implementing Path: its own class with the value type left open, such
 *     as {@code IOPath<?>}; see {@link Chainable}
 * @param <A> the type of the value produced by the effect
 */
public sealed interface Effectful<P, A> extends Chainable<P, A> permits IOPath, VTaskPath {

  /**
   * Executes the deferred effect synchronously and returns the result.
   *
   * <p><b>Warning:</b> This method is "unsafe" because:
   *
   * <ul>
   *   <li>It will perform side effects (I/O, mutations, etc.)
   *   <li>It may throw exceptions from the underlying computation
   *   <li>It may block the current thread for long-running operations
   * </ul>
   *
   * <p>This should typically be called at the "edge" of your program, after building up a pure
   * description of the computation.
   *
   * <p>Example:
   *
   * <pre>{@code
   * String content = Path.ioCallable(() -> Files.readString(path))
   *     .map(String::trim)
   *     .unsafeRun();
   * }</pre>
   *
   * @return the result of executing the effect
   * @throws RuntimeException if the underlying computation throws
   */
  A unsafeRun();

  /**
   * Executes the deferred effect and wraps the result in a {@code Try}.
   *
   * <p>This is the safe alternative to {@link #unsafeRun()}. Any exceptions thrown during execution
   * are captured in a {@code Try.Failure} rather than propagating.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Try<String> result = Path.ioCallable(() -> Files.readString(path))
   *     .runSafe();
   *
   * String summary = result.fold(
   *     error -> "Failed to read file: " + error.getMessage(),
   *     content -> "Read " + content.length() + " characters");
   * }</pre>
   *
   * <p>A {@code Success} always holds a value, so a hand-written computation that returns {@code
   * null} gives a {@code Failure} holding a {@link NullPointerException}.
   *
   * @return a {@code Try} containing either the result or the exception
   */
  default Try<A> runSafe() {
    return Try.of(
        () ->
            Objects.requireNonNull(
                unsafeRun(), "the computation returned null, and a Success always holds a value"));
  }

  /**
   * Recovers from any exception thrown while running this effect by supplying a pure fallback
   * value. The returned effect has the same concrete type as this one.
   *
   * <p>An interrupt, an {@link InterruptedException} bare or as {@code VTask.run()} wraps it, is a
   * stop, not a failure: it passes through unchanged, and {@code recovery} does not see it. So a
   * cancelled request stays cancelled, rather than becoming the fallback value.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<String> greeting = Path.io(() -> riskyGreet())
   *     .handleError(t -> "hello, stranger");
   * }</pre>
   *
   * @param recovery function applied to any thrown {@link Throwable} to produce a fallback value;
   *     must not be {@code null}, and must not return {@code null}
   * @return an effect that yields either the original result or the recovery value
   * @throws NullPointerException if {@code recovery} is {@code null}
   */
  Effectful<P, A> handleError(Function<? super Throwable, ? extends A> recovery);

  /**
   * Recovers from any exception thrown while running this effect by substituting another effect.
   * Unlike {@link #handleError(Function)}, the recovery function returns another effect, allowing
   * the fallback to itself perform side effects.
   *
   * <p>Unlike {@link #via(Function)}, the recovery is not held to this path's family: it can return
   * either effect type, so an {@link IOPath} can recover into a {@link VTaskPath} and the other way
   * round. The returned effect has the same concrete type as this one. An interrupt passes through
   * unchanged, as {@link #handleError(Function)} describes.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Config> config = Path.io(() -> loadFromFile())
   *     .handleErrorWith(t -> Path.io(() -> loadFromEnv()));
   * }</pre>
   *
   * @param recovery function applied to any thrown {@link Throwable} to produce a fallback effect;
   *     must not be {@code null} and must not return {@code null}
   * @return an effect that yields either the original result or the recovery effect's result
   * @throws NullPointerException if {@code recovery} is {@code null}
   */
  Effectful<P, A> handleErrorWith(Function<? super Throwable, ? extends Effectful<?, A>> recovery);

  /**
   * Runs a finaliser after this effect completes, regardless of whether it succeeded or threw. A
   * failure is reported as try-with-resources reports it. If the effect throws and the finaliser
   * throws too, the effect's exception is the one thrown, with the finaliser's suppressed onto it.
   * If only the finaliser throws, its exception is thrown. The finaliser runs with the thread's
   * interrupt status cleared, whether the effect failed or succeeded, and the status is restored
   * afterwards. The returned effect has the same concrete type as this one.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Data> withCleanup = Path.io(() -> process(resource))
   *     .guarantee(() -> resource.close());
   * }</pre>
   *
   * @param finalizer action to run on completion; must not be {@code null}
   * @return an effect that runs the finaliser after this effect
   * @throws NullPointerException if {@code finalizer} is {@code null}
   */
  Effectful<P, A> guarantee(Runnable finalizer);
}
