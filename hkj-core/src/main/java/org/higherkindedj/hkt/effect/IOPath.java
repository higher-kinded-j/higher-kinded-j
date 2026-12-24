// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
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
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.io.internal.IOStep;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadFullException;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Callables;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link IO} values.
 *
 * <p>{@code IOPath} provides a chainable API for composing deferred side-effecting computations. It
 * implements {@link Effectful} to provide methods for executing the deferred computation.
 *
 * <h2>Creating IOPath instances</h2>
 *
 * <p>Use the {@link Path} factory class to create instances:
 *
 * <pre>{@code
 * IOPath<String> path = Path.ioCallable(() -> Files.readString(file));
 * IOPath<Unit> action = Path.ioRunnable(() -> System.out.println("Hello"));
 * IOPath<Integer> pure = Path.ioPure(42);
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <p>IOPath operations are lazy - they describe a computation but don't execute it until {@link
 * #unsafeRun()} or {@link #runSafe()} is called.
 *
 * <pre>{@code
 * IOPath<Config> config = Path.io(() -> readConfigFile())
 *     .map(Config::parse)
 *     .via(c -> Path.io(() -> validate(c)));
 *
 * // Nothing has happened yet!
 * Config result = config.unsafeRun();  // Now the computation runs
 * }</pre>
 *
 * <h2>Executing the computation</h2>
 *
 * <pre>{@code
 * // Unsafe - exceptions propagate
 * String content = Path.ioCallable(() -> Files.readString(path)).unsafeRun();
 *
 * // Safe - exceptions are captured
 * Try<String> result = Path.ioCallable(() -> Files.readString(path)).runSafe();
 * }</pre>
 *
 * @param <A> the type of the value produced by the computation
 */
public final class IOPath<A> implements Effectful<IOPath<?>, A>, Deferred<A> {

  private static final String NULL_RESULT =
      "the IO returned null, and an IOPath always gives a value";

  private final IO<A> value;

  /**
   * Creates a new IOPath wrapping the given IO.
   *
   * @param value the IO to wrap; must not be null
   */
  IOPath(IO<A> value) {
    this.value = Objects.requireNonNull(value, "value must not be null");
  }

  /**
   * Returns the underlying IO value.
   *
   * @return the wrapped IO
   */
  public IO<A> run() {
    return value;
  }

  /**
   * {@inheritDoc}
   *
   * <p>An IOPath always gives a value, so an IO written by hand as a lambda that returns null fails
   * with a {@link NullPointerException}: here, or at the first step, such as {@code map} or {@code
   * via}, that receives the null.
   */
  @Override
  public A unsafeRun() {
    return Objects.requireNonNull(value.unsafeRunSync(), NULL_RESULT);
  }

  // runSafe() uses the default implementation from Effectful interface

  /**
   * Converts the result of this IOPath to Unit, discarding any value.
   *
   * <p>Useful when you only care about the side effect, not the result.
   *
   * @return an IOPath that produces Unit
   */
  public IOPath<Unit> asUnit() {
    return new IOPath<>(value.asUnit());
  }

  /**
   * Converts this IOPath to a TryPath by executing it safely.
   *
   * <p><b>Note:</b> This executes the IO immediately to capture success or failure. A Success
   * always holds a value, so an IO that returns null gives a Failure holding a {@link
   * NullPointerException}.
   *
   * @return a TryPath containing the result or exception
   */
  public TryPath<A> toTryPath() {
    return new TryPath<>(runSafe());
  }

  // ===== Composable implementation =====

  @Override
  public <B> IOPath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new IOPath<>(
        value.map(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              return Objects.requireNonNull(mapper.apply(a), "mapper must not return null");
            }));
  }

  @Override
  public IOPath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    return new IOPath<>(
        value.map(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              consumer.accept(a);
              return a;
            }));
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> IOPath<C> zipWith(
      Combinable<? extends IOPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof IOPath<?> otherIO)) {
      throw PathTypeMismatch.ZIP_WITH.exception(IOPath.class, other);
    }

    @SuppressWarnings("unchecked")
    IOPath<B> typedOther = (IOPath<B>) otherIO;

    // Through IO's flatMap and map, so a long chain of zipWiths runs in its loop
    return new IOPath<>(
        value.flatMap(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              return typedOther.value.map(
                  b -> {
                    Objects.requireNonNull(b, NULL_RESULT);
                    return Objects.requireNonNull(
                        combiner.apply(a, b), "combiner must not return null");
                  });
            }));
  }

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
  public <B, C, D> IOPath<D> zipWith3(
      IOPath<B> second,
      IOPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    // Through IO's flatMap and map, so a long chain of zipWith3s runs in its loop
    return new IOPath<>(
        value.flatMap(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              return second.value.flatMap(
                  b -> {
                    Objects.requireNonNull(b, NULL_RESULT);
                    return third.value.map(
                        c -> {
                          Objects.requireNonNull(c, NULL_RESULT);
                          return Objects.requireNonNull(
                              combiner.apply(a, b, c), "combiner must not return null");
                        });
                  });
            }));
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return an {@code IOPath}; a step of another kind does not compile, so
   * convert it first.
   */
  @Override
  public <B> IOPath<B> via(
      Function<? super A, ? extends Chainable<? extends IOPath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    // Through IO's flatMap, so a long chain of vias runs in its loop
    return new IOPath<>(
        value.flatMap(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              Chainable<? extends IOPath<?>, B> result = mapper.apply(a);
              Objects.requireNonNull(result, "mapper must not return null");

              if (!(result instanceof IOPath<?> ioPath)) {
                throw PathTypeMismatch.VIA.exception(IOPath.class, result);
              }

              @SuppressWarnings("unchecked")
              IOPath<B> typedResult = (IOPath<B>) ioPath;
              return typedResult.value;
            }));
  }

  @Override
  public <B> IOPath<B> flatMap(
      Function<? super A, ? extends Chainable<? extends IOPath<?>, B>> mapper) {
    return via(mapper);
  }

  @Override
  public <B> IOPath<B> then(Supplier<? extends Chainable<? extends IOPath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    // Through IO's flatMap, so a long chain of thens runs in its loop
    return new IOPath<>(
        value.flatMap(
            a -> {
              // This IO ran for its side effects; its value is not used
              Objects.requireNonNull(a, NULL_RESULT);
              Chainable<? extends IOPath<?>, B> result = supplier.get();
              Objects.requireNonNull(result, "supplier must not return null");

              if (!(result instanceof IOPath<?> ioPath)) {
                throw PathTypeMismatch.THEN.exception(IOPath.class, result);
              }

              @SuppressWarnings("unchecked")
              IOPath<B> typedResult = (IOPath<B>) ioPath;
              return typedResult.value;
            }));
  }

  /**
   * Handles exceptions that occur during execution.
   *
   * <p>If an exception is thrown during execution, the recovery function is applied to produce an
   * alternative value. An interrupt, an {@link InterruptedException} bare or as {@link
   * org.higherkindedj.hkt.vtask.VTask#run()} wraps it, is a stop, not a failure: the function does
   * not see it, and it passes on as {@code run()} reports it, in a {@link VTaskExecutionException},
   * setting the interrupt status for a bare one. {@link #withTimeout(java.time.Duration)} reports
   * an interrupt of the caller that way. Any other exception is a failure, even one a cancellation
   * caused, and is recovered.
   *
   * @param recovery the function to apply if an exception occurs; must not be null, and must not
   *     return null
   * @return an IOPath that will recover from exceptions
   * @throws NullPointerException if recovery is null
   */
  @Override
  public IOPath<A> handleError(Function<? super Throwable, ? extends A> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    // A step the run loop reads, so a long chain of handlers runs in it
    return new IOPath<>(
        IOStep.recover(
            value,
            t -> {
              Interrupts.throwIfInterruptUnchecked(t);
              return Objects.requireNonNull(recovery.apply(t), "recovery must not return null");
            }));
  }

  /**
   * Handles exceptions that occur during execution with a recovery effect.
   *
   * <p>If an exception is thrown during execution, the recovery function is applied to produce an
   * alternative {@link Effectful} computation whose result is used instead. The recovery function
   * may return any {@code Effectful<?, A>} (for example an {@code IOPath<A>} or a {@code
   * VTaskPath<A>}); the returned value is always an {@code IOPath<A>}. An interrupt passes through
   * unchanged, as {@link #handleError(Function)} describes.
   *
   * @param recovery the function to apply if an exception occurs; must not be null and must not
   *     return null
   * @return an IOPath that will recover from exceptions using the provided effectful fallback
   * @throws NullPointerException if recovery is null
   */
  @Override
  public IOPath<A> handleErrorWith(
      Function<? super Throwable, ? extends Effectful<?, A>> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    // A step the run loop reads, so a long chain of handlers runs in it
    return new IOPath<>(
        IOStep.recoverWith(
            value,
            t -> {
              Interrupts.throwIfInterruptUnchecked(t);
              Effectful<?, A> fallback = recovery.apply(t);
              Objects.requireNonNull(fallback, "recovery must not return null");
              // An IOPath's own IO joins the loop; any other effect runs as one step of it
              if (fallback instanceof IOPath<?> ioFallback) {
                @SuppressWarnings("unchecked") // its value type is A
                IOPath<A> same = (IOPath<A>) ioFallback;
                return same.value;
              }
              return IO.delay(fallback::unsafeRun);
            }));
  }

  // ===== Resource Management =====

  /**
   * Bracket pattern: acquire a resource, use it, and guarantee cleanup.
   *
   * <p>This is the fundamental pattern for safe resource management. The release function is
   * guaranteed to be called even if the use function throws an exception.
   *
   * <p>The acquire may throw a checked exception. Its original failure reaches the path without
   * running the use or release. An {@link InterruptedException} also sets the thread's interrupt
   * status.
   *
   * <p>A failure is reported as try-with-resources reports it. If the use throws and the release
   * throws too, the use's exception is the one thrown, with the release's suppressed onto it; if
   * only the release throws, its exception is thrown. The release runs with the thread's interrupt
   * status cleared, whether the use failed or succeeded, so a blocking release is not cut short,
   * and the status is restored afterwards.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<String> content = IOPath.bracket(
   *     () -> openStream(path),                // acquire
   *     in -> readAll(in),                     // use
   *     in -> {                                // release
   *       try {
   *         in.close();
   *       } catch (IOException e) {
   *         throw new UncheckedIOException(e);
   *       }
   *     }
   * );
   * }</pre>
   *
   * @param acquire the call that opens the resource; must not be null
   * @param use function that uses the resource; must not be null, and must not return null
   * @param release function that releases the resource; must not be null
   * @param <R> the resource type
   * @param <A> the result type
   * @return an IOPath that acquires, uses, and releases the resource
   * @throws NullPointerException if any argument is null
   */
  public static <R, A> IOPath<A> bracket(
      Callable<? extends R> acquire,
      Function<? super R, ? extends A> use,
      Consumer<? super R> release) {
    Objects.requireNonNull(acquire, "acquire must not be null");
    Objects.requireNonNull(use, "use must not be null");
    Objects.requireNonNull(release, "release must not be null");

    return new IOPath<>(
        IO.delay(
            () -> {
              R resource = Callables.callUnchecked(acquire);
              return Cleanup.guarantee(
                  () -> Objects.requireNonNull(use.apply(resource), "use must not return null"),
                  () -> release.accept(resource));
            }));
  }

  /**
   * Bracket pattern where the use function returns an IOPath.
   *
   * <p>Similar to {@link #bracket} but the use function returns an IOPath instead of a plain value.
   * This is useful when the use operation itself is effectful. A failure is reported as {@link
   * #bracket} reports it.
   *
   * <p>The acquire may throw a checked exception. Its original failure reaches the path, with the
   * interrupt status set for an {@link InterruptedException}.
   *
   * @param acquire the call that opens the resource; must not be null
   * @param useIO function that uses the resource and returns an IOPath; must not be null
   * @param release function that releases the resource; must not be null
   * @param <R> the resource type
   * @param <A> the result type
   * @return an IOPath that acquires, uses, and releases the resource
   * @throws NullPointerException if any argument is null
   */
  public static <R, A> IOPath<A> bracketIO(
      Callable<? extends R> acquire,
      Function<? super R, ? extends IOPath<A>> useIO,
      Consumer<? super R> release) {
    Objects.requireNonNull(acquire, "acquire must not be null");
    Objects.requireNonNull(useIO, "useIO must not be null");
    Objects.requireNonNull(release, "release must not be null");

    return new IOPath<>(
        IO.delay(
            () -> {
              R resource = Callables.callUnchecked(acquire);
              return Cleanup.guarantee(
                  () -> runUseIO(useIO, resource), () -> release.accept(resource));
            }));
  }

  /**
   * Convenience method for AutoCloseable resources.
   *
   * <p>The acquire may throw a checked exception. Its original failure reaches the path, with the
   * interrupt status set for an {@link InterruptedException}.
   *
   * <p>The resource is closed after use, even if the use throws, and an exception from {@code
   * close()} is reported as try-with-resources reports it. When the use succeeds, the exception
   * from {@code close()} fails the path: an {@link IOException} as an {@link UncheckedIOException},
   * another checked exception as a {@link RuntimeException} whose cause it is, and an unchecked one
   * as it is. When the use fails, its exception is the one thrown, with the exception from {@code
   * close()} suppressed onto it as {@code close()} threw it. Either way, {@code close()} runs with
   * the thread's interrupt status cleared, which is restored afterwards, and an {@link
   * InterruptedException} from {@code close()} sets the status.
   *
   * <p>An acquire that returns null fails the path with a {@link NullPointerException} before the
   * use runs.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<String> content = IOPath.withResource(
   *     () -> openReader(path),
   *     reader -> reader.lines().collect(Collectors.joining("\n"))
   * );
   * }</pre>
   *
   * @param resourceSupplier the call that opens the AutoCloseable resource; must not be null or
   *     return null
   * @param use function that uses the resource; must not be null, and must not return null
   * @param <R> the resource type (must be AutoCloseable)
   * @param <A> the result type
   * @return an IOPath that manages the resource lifecycle
   * @throws NullPointerException if any argument is null
   */
  public static <R extends AutoCloseable, A> IOPath<A> withResource(
      Callable<? extends R> resourceSupplier, Function<? super R, ? extends A> use) {
    Objects.requireNonNull(resourceSupplier, "resourceSupplier must not be null");
    Objects.requireNonNull(use, "use must not be null");

    return new IOPath<>(
        IO.delay(
            () ->
                useThenClose(
                    resourceSupplier,
                    resource ->
                        Objects.requireNonNull(use.apply(resource), "use must not return null"))));
  }

  /**
   * Convenience method for AutoCloseable resources where the use function returns an IOPath.
   *
   * <p>The acquire may throw a checked exception. Its original failure reaches the path, with the
   * interrupt status set for an {@link InterruptedException}.
   *
   * <p>An exception from {@code close()}, and an acquire that returns null, are reported as {@link
   * #withResource} reports them.
   *
   * @param resourceSupplier the call that opens the AutoCloseable resource; must not be null or
   *     return null
   * @param useIO function that uses the resource and returns an IOPath; must not be null
   * @param <R> the resource type (must be AutoCloseable)
   * @param <A> the result type
   * @return an IOPath that manages the resource lifecycle
   * @throws NullPointerException if any argument is null
   */
  public static <R extends AutoCloseable, A> IOPath<A> withResourceIO(
      Callable<? extends R> resourceSupplier, Function<? super R, ? extends IOPath<A>> useIO) {
    Objects.requireNonNull(resourceSupplier, "resourceSupplier must not be null");
    Objects.requireNonNull(useIO, "useIO must not be null");

    return new IOPath<>(
        IO.delay(() -> useThenClose(resourceSupplier, resource -> runUseIO(useIO, resource))));
  }

  /** Runs the IOPath that {@code useIO} builds for the resource. */
  private static <R, A> A runUseIO(Function<? super R, ? extends IOPath<A>> useIO, R resource) {
    IOPath<A> result = useIO.apply(resource);
    Objects.requireNonNull(result, "useIO must not return null");
    return result.unsafeRun();
  }

  /**
   * Acquires a resource, which must not be null, uses it, then closes it. A failure of the use is
   * rethrown with an exception from {@code close()} suppressed onto it; after a successful use,
   * {@link #closeAfterUse} reports it.
   */
  private static <R extends AutoCloseable, A> A useThenClose(
      Callable<? extends R> resourceSupplier, Function<? super R, ? extends A> use) {
    R resource =
        Objects.requireNonNull(
            Callables.callUnchecked(resourceSupplier), "resourceSupplier must not return null");
    A result;
    try {
      result = use.apply(resource);
    } catch (Throwable failure) {
      Cleanup.afterFailure(failure, resource::close);
      throw failure;
    }
    closeAfterUse(resource);
    return result;
  }

  /**
   * Closes a resource after a successful use, with the interrupt status cleared, failing with an
   * exception from {@code close()}: an {@link IOException} as an {@link UncheckedIOException}, an
   * {@link InterruptedException} as {@code VTask.run()} reports one, setting the interrupt status,
   * and another checked exception as a {@link RuntimeException} whose cause it is.
   */
  private static void closeAfterUse(AutoCloseable resource) {
    try {
      Cleanup.withInterruptCleared(resource::close);
    } catch (RuntimeException e) {
      throw e;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      // As VTask.run() reports it, so a recovery further along lets it through
      Thread.currentThread().interrupt();
      throw new VTaskExecutionException(e);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  /**
   * Ensures a finaliser runs regardless of success or failure.
   *
   * <p>The finaliser is guaranteed to run even if this IOPath throws an exception. If this IOPath
   * throws and the finaliser throws too, this IOPath's exception is the one thrown, with the
   * finaliser's suppressed onto it; if only the finaliser throws, its exception is thrown. The
   * finaliser runs with the thread's interrupt status cleared, whether this IOPath failed or
   * succeeded, and the status is restored afterwards.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<String> operation = Path.io(() -> doSomething())
   *     .guarantee(() -> cleanup());
   * }</pre>
   *
   * @param finalizer the action to run; must not be null
   * @return an IOPath that runs the finaliser after this computation
   * @throws NullPointerException if finaliser is null
   */
  @Override
  public IOPath<A> guarantee(Runnable finalizer) {
    Objects.requireNonNull(finalizer, "finalizer must not be null");
    return new IOPath<>(IO.delay(() -> Cleanup.guarantee(this::unsafeRun, finalizer)));
  }

  /**
   * Ensures an IOPath finaliser runs regardless of success or failure.
   *
   * <p>Similar to {@link #guarantee} but the finaliser is itself an IOPath. A failure is reported
   * as {@link #guarantee} reports it.
   *
   * @param finalizerIO the IOPath to run as finaliser; must not be null
   * @return an IOPath that runs the finaliser after this computation
   * @throws NullPointerException if finalizerIO is null
   */
  public IOPath<A> guaranteeIO(IOPath<?> finalizerIO) {
    Objects.requireNonNull(finalizerIO, "finalizerIO must not be null");
    return new IOPath<>(IO.delay(() -> Cleanup.guarantee(this::unsafeRun, finalizerIO::unsafeRun)));
  }

  // ===== Parallel Execution =====

  /**
   * Combines this IOPath with another, running both at once.
   *
   * <p>Each runs on a virtual thread of its own, through {@link Par#map2}, and their results are
   * combined using the provided function. The first failure cancels the other path, which never
   * starts if it has not started yet, and the combined path fails with it once the other has
   * stopped: an unchecked failure as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>A forked path sees the caller's bindings of registered {@code ScopedValue} keys, holds its
   * values of registered thread-locals, and inherits its {@code InheritableThreadLocal} values, but
   * no other plain {@code ThreadLocal}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<UserProfile> profile = fetchUser.parZipWith(
   *     fetchOrders,
   *     UserProfile::new
   * );
   * }</pre>
   *
   * <p>If the calling thread is interrupted while it waits for the result, both paths are
   * cancelled, and the path fails, once they have stopped, with a {@link VTaskExecutionException}
   * whose cause is the {@link InterruptedException}, with the interrupt status set. An interrupt
   * that comes later, while the other path stops after a failure, leaves that failure as the
   * result, and sets the interrupt status. A path that ignores interrupts holds the result back
   * until it ends; {@link #detachOnCancel()} lets the caller go on without it, though the paths
   * then see none of the caller's bindings, nor hold its registered thread-locals.
   *
   * @param other the other IOPath to execute in parallel; must not be null
   * @param combiner the function to combine results; must not be null, and must not return null
   * @param <B> the type of the other value
   * @param <C> the type of the combined result
   * @return an IOPath that runs both computations in parallel and combines results
   * @throws NullPointerException if other or combiner is null
   */
  public <B, C> IOPath<C> parZipWith(
      IOPath<B> other, BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    VTask<C> both = Par.map2(asTask(), other.asTask(), combiner);
    return new IOPath<>(IO.delay(both::run));
  }

  /**
   * Races this IOPath against another, returning the first to succeed.
   *
   * <p>Each runs on a virtual thread of its own, through {@link Par#race}. The first to succeed
   * wins, and the other is cancelled: it is interrupted, and the race ends once it has stopped. A
   * path that fails, even with an {@link Error}, does not end the race. If both fail, the first
   * failure is thrown: an unchecked one as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>So a timer path that throws sets no time limit: use {@link #withTimeout(Duration)}. To take
   * the first to finish, even a failure, fork each path into {@link Scope#firstComplete()}:
   *
   * <pre>{@code
   * VTask<Config> first =
   *     Scope.<Config>firstComplete()
   *         .fork(VTask.delay(loadFromCache::unsafeRun))
   *         .fork(VTask.delay(loadFromDisk::unsafeRun))
   *         .join();
   * IOPath<Config> config = Path.io(first::run);
   * }</pre>
   *
   * <p>{@link PathOps#raceIO(List)} races more than two paths.
   *
   * <p>A forked path sees the caller's bindings of registered {@code ScopedValue} keys, holds its
   * values of registered thread-locals, and inherits its {@code InheritableThreadLocal} values, but
   * no other plain {@code ThreadLocal}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Config> config = loadFromCache.race(loadFromDisk);
   * }</pre>
   *
   * <p>If the calling thread is interrupted while it waits for the result, both paths are
   * cancelled, and the path fails, once they have stopped, with a {@link VTaskExecutionException}
   * whose cause is the {@link InterruptedException}, with the interrupt status set. An interrupt
   * that comes later, while the losing path stops, leaves the winner's result, and sets the
   * interrupt status. A path that ignores interrupts holds the result back until it ends; {@link
   * #detachOnCancel()} lets the caller go on without it, though the paths then see none of the
   * caller's bindings, nor hold its registered thread-locals.
   *
   * @param other the other IOPath to race against; must not be null
   * @return an IOPath that returns the first successful result
   * @throws NullPointerException if other is null
   */
  public IOPath<A> race(IOPath<A> other) {
    Objects.requireNonNull(other, "other must not be null");

    VTask<A> first = Par.race(List.of(asTask(), other.asTask()));
    return new IOPath<>(IO.delay(first::run));
  }

  /**
   * This path as a task, which runs it each time the task runs: for {@code Par}, a timeout, a
   * breaker or a bulkhead, which run a task rather than a path.
   *
   * @return a task that runs this path
   */
  VTask<A> asTask() {
    return VTask.delay(this::unsafeRun);
  }

  // ===== Retry Operations =====

  /**
   * Returns an IOPath that retries this computation according to the given policy.
   *
   * <p>If the computation fails, it will be retried according to the policy's configuration (number
   * of attempts, delays, retry predicate).
   *
   * <p>Example:
   *
   * <pre>{@code
   * RetryPolicy policy = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofMillis(100))
   *     .retryOn(IOException.class);
   *
   * IOPath<String> resilient = Path.io(() -> httpClient.get(url))
   *     .withRetry(policy);
   * }</pre>
   *
   * <p>A {@link CircuitOpenException} that a breaker inside this retry throws, as in {@code
   * .withCircuitBreaker(cb).withRetry(policy)}, stops the retry at once and is rethrown, as every
   * retry does, unless the policy's predicate selects it and the policy reads a wait from it, as
   * {@code delayFrom(RetryAfterHint::read)} does: the retry then waits as long as the rejection
   * says, up to the policy's {@code maxDelay}.
   *
   * @param policy the retry policy; must not be null
   * @return an IOPath that retries on failure
   * @throws NullPointerException if policy is null
   */
  public IOPath<A> withRetry(RetryPolicy policy) {
    Objects.requireNonNull(policy, "policy must not be null");
    return new IOPath<>(IO.delay(() -> Retry.execute(policy, this::unsafeRun)));
  }

  /**
   * Returns an IOPath that retries this computation with exponential backoff.
   *
   * <p>This is a convenience method that uses exponential backoff with jitter.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<String> resilient = Path.io(() -> httpClient.get(url))
   *     .retry(3, Duration.ofMillis(100));
   * }</pre>
   *
   * @param maxAttempts maximum number of attempts (must be at least 1)
   * @param initialDelay initial delay between attempts; must not be null
   * @return an IOPath that retries on failure
   * @throws NullPointerException if initialDelay is null
   * @throws IllegalArgumentException if maxAttempts is less than 1
   */
  public IOPath<A> retry(int maxAttempts, Duration initialDelay) {
    return withRetry(RetryPolicy.exponentialBackoffWithJitter(maxAttempts, initialDelay));
  }

  // ===== Resilience Operations =====

  /**
   * Returns an IOPath that fails if this computation does not complete within the given duration.
   *
   * <p>On timeout the computation fails with a {@link CompletionException} wrapping a {@link
   * TimeoutException} - the same surfacing as {@link CompletableFuturePath#withTimeout}. As {@link
   * VTask#timeout} describes, the computation is interrupted when the budget runs out, and this
   * path fails once it has stopped, so a computation that ignores interruption holds the failure
   * back until it finishes. A {@code TimeoutException} thrown inside the computation is reported as
   * the budget running out too, with that exception as its cause, where the budget's own has none.
   * The computation runs on the caller's thread, so the caller's {@code ThreadLocal}s and {@code
   * ScopedValue} bindings are visible inside it. An interrupt of the caller reaches the
   * computation: once it stops, this path fails with a {@code VTaskExecutionException} wrapping the
   * {@code InterruptedException} that {@code VTask.timeout} reports, with the interrupt status set.
   * To fail when the budget runs out instead, whether or not the computation can stop at once, time
   * out {@link #detachOnCancel()}. To land a timeout on the typed channel instead, use {@link
   * EitherPath#withTimeout(Supplier, Duration, Supplier)}.
   *
   * <p>When combining with {@link #withRetry(RetryPolicy)}, note the wrapping: a retry predicate
   * must match the {@code CompletionException} (e.g. {@code policy.retryIf(t -> t.getCause()
   * instanceof TimeoutException)}).
   *
   * @param duration the time budget; must not be null
   * @return an IOPath bounded by the time budget
   * @throws NullPointerException if duration is null
   */
  public IOPath<A> withTimeout(Duration duration) {
    Objects.requireNonNull(duration, "duration must not be null");
    return new IOPath<>(
        IO.delay(
            () ->
                asTask()
                    .timeout(duration)
                    .recoverWith(
                        failure ->
                            failure instanceof TimeoutException timeout
                                ? VTask.fail(new CompletionException(timeout))
                                : VTask.fail(failure))
                    .run()));
  }

  /**
   * Returns an IOPath that gives up on this computation when cancelled, rather than wait for it to
   * stop, as {@link VTask#detachOnCancel()} describes. The computation runs on a fresh virtual
   * thread; when the wait is cancelled, it is interrupted, and the cancellation takes effect at
   * once, as a {@code VTaskExecutionException} wrapping the {@code InterruptedException}, with the
   * interrupt status set. Apply it inside the timeout or breaker: {@code
   * detachOnCancel().withTimeout(duration)} fails when the budget runs out, even over a call that
   * blocks where an interrupt cannot reach it, while {@code withTimeout(duration).detachOnCancel()}
   * changes nothing for that timeout.
   *
   * <p>The fresh thread sees none of the caller's {@code ScopedValue} bindings, nor holds its
   * registered thread-locals, so neither does a path that a parallel operator in this computation
   * forks. Read a value the computation needs before it runs, and bind or set it again inside.
   *
   * @return an IOPath that stops waiting for this computation when cancelled
   */
  public IOPath<A> detachOnCancel() {
    return new IOPath<>(IO.delay(() -> asTask().detachOnCancel().run()));
  }

  /**
   * Returns an IOPath that executes through the circuit breaker: failures trip the circuit, and
   * while it is open, or half-open with every probe place taken, the computation is rejected
   * immediately with {@link CircuitOpenException}.
   *
   * <p>The breaker is shareable - protect several paths with one breaker to give them a common
   * failure budget. The breaker also applies its configured per-call budget ({@code
   * CircuitBreakerConfig.callTimeout()}, 10 seconds by default): a computation slower than that
   * counts as a breaker failure and surfaces as a {@code VTaskExecutionException} wrapping the
   * checked {@code TimeoutException}, once the interrupted computation has stopped; to count one
   * that cannot stop at once when the time runs out, chain {@code
   * detachOnCancel().withCircuitBreaker(breaker)}. The computation runs on the caller's thread (see
   * the {@link #withTimeout(Duration)} caveats).
   *
   * @param circuitBreaker the (shareable) breaker; must not be null
   * @return an IOPath protected by the breaker
   * @throws NullPointerException if circuitBreaker is null
   */
  public IOPath<A> withCircuitBreaker(CircuitBreaker circuitBreaker) {
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    return new IOPath<>(IO.delay(() -> circuitBreaker.protect(asTask()).run()));
  }

  /**
   * Returns an IOPath that executes through the bulkhead, bounding how many callers run this
   * computation concurrently. A caller that finds no permit free <em>waits</em> up to the
   * bulkhead's configured {@code waitTimeout} (5 seconds by default) before {@link
   * BulkheadFullException} is thrown. The computation runs on the caller's thread.
   *
   * @param bulkhead the (shareable) bulkhead; must not be null
   * @return an IOPath protected by the bulkhead
   * @throws NullPointerException if bulkhead is null
   */
  public IOPath<A> withBulkhead(Bulkhead bulkhead) {
    Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    return new IOPath<>(IO.delay(() -> bulkhead.protect(asTask()).run()));
  }

  // ===== Effect Wrapping Methods =====

  /**
   * Wraps the IO result in an Either, catching any exceptions.
   *
   * <p>Exceptions thrown during execution are caught and converted to the error type via the
   * provided mapper. Successful results are wrapped in {@link Either#right}. A Right always holds a
   * value, so an IO that returns null is treated as a failure: the mapper sees a {@link
   * NullPointerException}.
   *
   * <p>This method is useful for converting exception-throwing computations into typed error
   * handling, enabling composition with other Either-based operations. An interrupt passes on, as
   * {@link #handleError(Function)} describes, so it never becomes a {@code Left}; {@link #asTry()}
   * holds one as a value.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Either<ApiError, Response>> safe =
   *     Path.io(() -> httpClient.get(url))
   *         .catching(ApiError::fromException);
   *
   * // Later, run and handle the Either
   * Either<ApiError, Response> result = safe.unsafeRun();
   * }</pre>
   *
   * @param exceptionMapper converts exceptions to error type E; must not be null, and must not
   *     return null; a null result fails the path with a NullPointerException when it runs
   * @param <E> the error type
   * @return an IOPath producing Either instead of throwing, unless exceptionMapper throws or
   *     returns null
   * @throws NullPointerException if exceptionMapper is null
   */
  public <E> IOPath<Either<E, A>> catching(
      Function<? super Throwable, ? extends E> exceptionMapper) {
    Objects.requireNonNull(exceptionMapper, "exceptionMapper must not be null");
    return new IOPath<>(
        IO.delay(
            () -> {
              try {
                return Either.right(this.unsafeRun());
              } catch (Throwable t) {
                Interrupts.throwIfInterruptUnchecked(t);
                return Either.left(
                    ErrorResults.fromException(exceptionMapper, t, "exceptionMapper"));
              }
            }));
  }

  /**
   * Wraps the IO result in a Maybe, treating exceptions as Nothing.
   *
   * <p>If the computation succeeds, the result is wrapped in {@link Maybe#just}. If it throws an
   * exception, the result is {@link Maybe#nothing()}. An interrupt passes through unchanged, as
   * {@link #handleError(Function)} describes, so it never becomes Nothing.
   *
   * <p>This method is useful when you want to convert a potentially failing computation into an
   * optional result without preserving error information.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Maybe<Config>> config =
   *     Path.io(() -> loadConfig())
   *         .asMaybe();
   *
   * // Later, run and handle the Maybe
   * Maybe<Config> result = config.unsafeRun();
   * Config cfg = result.orElse(Config.defaults());
   * }</pre>
   *
   * @return an IOPath producing Maybe, with Nothing on failure
   */
  public IOPath<Maybe<A>> asMaybe() {
    return new IOPath<>(
        IO.delay(
            () -> {
              try {
                return Maybe.just(this.unsafeRun());
              } catch (Throwable t) {
                Interrupts.throwIfInterruptUnchecked(t);
                return Maybe.nothing();
              }
            }));
  }

  /**
   * Wraps the IO result in a Try, capturing success or failure.
   *
   * <p>Unlike {@link #toTryPath()} which executes immediately, this method returns a deferred
   * computation that produces a Try when run. The exception is captured in the Try rather than
   * propagating. A Success always holds a value, so an IO that returns null gives a Failure holding
   * a {@link NullPointerException}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Try<Data>> safeParse =
   *     Path.io(() -> parseData(input))
   *         .asTry();
   *
   * // Later, run and handle the Try
   * Try<Data> result = safeParse.unsafeRun();
   * Data data = result.getOrElse(Data.empty());
   * }</pre>
   *
   * @return an IOPath producing Try, capturing any failure
   */
  public IOPath<Try<A>> asTry() {
    return new IOPath<>(
        IO.delay(
            () -> {
              try {
                return Try.success(this.unsafeRun());
              } catch (Throwable t) {
                return Try.failure(t);
              }
            }));
  }

  // ===== Focus Bridge Methods =====

  /**
   * Applies a {@link FocusPath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain, allowing structural navigation
   * inside an IO context. The lens operation is deferred along with the IO computation.
   *
   * <p>An IO always gives a value, so this form takes a focus that is never null and fails on a
   * null one. For a focus that may be null, pass {@code path.nullable()} to {@link
   * #focus(AffinePath, Supplier)}, which says what a null focus becomes.
   *
   * @param path the FocusPath to apply; must not be null
   * @param <B> the focused type
   * @return a new IOPath containing the focused value
   * @throws NullPointerException if path is null
   */
  public <B> IOPath<B> focus(FocusPath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return map(
        a ->
            Objects.requireNonNull(
                path.get(a),
                "the focus is null: use focus(path.nullable(), exceptionIfAbsent) to fail with an"
                    + " exception of your own"));
  }

  /**
   * Applies an {@link AffinePath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain. If the AffinePath doesn't match, a
   * runtime exception is thrown when the IO is executed. For safer handling, consider using {@code
   * toTryPath()} first.
   *
   * <p>A null focus reads as absent, as a non-matching one does.
   *
   * @param path the AffinePath to apply; must not be null
   * @param exceptionIfAbsent supplies the exception if the path doesn't match; must not be null,
   *     and must not return null; a null result fails the path with a NullPointerException when it
   *     runs
   * @param <B> the focused type
   * @return a new IOPath containing the focused value
   * @throws NullPointerException if path or exceptionIfAbsent is null
   */
  public <B extends @Nullable Object> IOPath<@NonNull B> focus(
      AffinePath<A, B> path, Supplier<? extends RuntimeException> exceptionIfAbsent) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(exceptionIfAbsent, "exceptionIfAbsent must not be null");
    return via(
        a ->
            path.getOptional(a)
                .<IOPath<@NonNull B>>map(Path::ioPure)
                .orElseGet(
                    () ->
                        Path.io(
                            () -> {
                              throw Objects.requireNonNull(
                                  exceptionIfAbsent.get(),
                                  "exceptionIfAbsent must not return null");
                            })));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    // IO equality is based on reference since IO represents a computation
    return this == obj;
  }

  @Override
  public int hashCode() {
    return System.identityHashCode(this);
  }

  @Override
  public String toString() {
    return "IOPath(" + PathToString.DEFERRED + ")";
  }
}
