// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.lazy.Lazy;
import org.higherkindedj.hkt.lazy.ThrowableSupplier;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Lazy} computations.
 *
 * <p>{@code LazyPath} represents deferred computations, worked out on first access. Once evaluated,
 * the result is cached and reused on subsequent accesses.
 *
 * <h2>Use Cases</h2>
 *
 * <ul>
 *   <li>Expensive computations that may not be needed
 *   <li>Breaking circular dependencies
 *   <li>Infinite data structures
 *   <li>Memoisation
 * </ul>
 *
 * <h2>Creating LazyPath instances</h2>
 *
 * <pre>{@code
 * // Deferred computation
 * LazyPath<BigInteger> expensiveCalc = LazyPath.defer(() -> computeFibonacci(1000));
 *
 * // Already-evaluated value
 * LazyPath<String> eager = LazyPath.now("hello");
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * LazyPath<BigInteger> fibonacci1000 = LazyPath.defer(() -> computeFib(1000));
 *
 * // Transformations are also lazy
 * LazyPath<String> asString = fibonacci1000.map(BigInteger::toString);
 *
 * // Not computed yet
 * System.out.println("About to force...");
 *
 * // Now it's computed (and cached)
 * String result = asString.get();
 *
 * // Second call returns cached value (no recomputation)
 * String result2 = asString.get();
 * }</pre>
 *
 * <h2>Exception Handling</h2>
 *
 * <p>Unlike most path types, {@code LazyPath} can throw exceptions when evaluated. The {@link
 * #get()} method wraps checked exceptions in {@link RuntimeException}, while {@link #force()}
 * throws them directly.
 *
 * @param <A> the type of the computed value
 */
public final class LazyPath<A> implements Chainable<LazyPath<?>, A>, Deferred<A> {

  private final Lazy<A> lazy;

  /**
   * Creates a new LazyPath wrapping the given Lazy.
   *
   * @param lazy the Lazy to wrap; must not be null
   */
  LazyPath(Lazy<A> lazy) {
    this.lazy = Objects.requireNonNull(lazy, "lazy must not be null");
  }

  // ===== Factory Methods =====

  /**
   * Creates a LazyPath from a Lazy.
   *
   * @param lazy the Lazy to wrap; must not be null
   * @param <A> the value type
   * @return a LazyPath wrapping the given Lazy
   * @throws NullPointerException if lazy is null
   */
  public static <A> LazyPath<A> of(Lazy<A> lazy) {
    return new LazyPath<>(lazy);
  }

  /**
   * Creates an already-evaluated LazyPath.
   *
   * <p>The value is immediately available without any computation.
   *
   * @param value the already-computed value; must not be null
   * @param <A> the value type
   * @return a LazyPath holding the pre-computed value
   * @throws NullPointerException if value is null
   */
  public static <A> LazyPath<A> now(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new LazyPath<>(Lazy.now(value));
  }

  /**
   * Creates a LazyPath that defers computation until first access.
   *
   * <p>The supplier is called when the value is first requested, and not again unless that call
   * runs out of memory or stack, or is cancelled, which is not kept. A supplier that returns null
   * fails the path with a {@link NullPointerException} when it is forced.
   *
   * @param supplier the supplier for the value; must not be null, and must not return null
   * @param <A> the value type
   * @return a LazyPath that defers computation
   * @throws NullPointerException if supplier is null
   */
  public static <A> LazyPath<A> defer(Supplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new LazyPath<>(
        Lazy.defer(() -> Objects.requireNonNull(supplier.get(), "supplier must not return null")));
  }

  /**
   * Creates a LazyPath that defers computation which may throw.
   *
   * <p>The supplier is called when the value is first requested, and not again unless that call
   * runs out of memory or stack, or is cancelled, which is not kept. A supplier that returns null
   * fails the path with a {@link NullPointerException} when it is forced.
   *
   * @param supplier the supplier for the value; must not be null, and must not return null
   * @param <A> the value type
   * @return a LazyPath that defers computation
   * @throws NullPointerException if supplier is null
   */
  public static <A> LazyPath<A> deferThrowable(ThrowableSupplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new LazyPath<>(
        Lazy.defer(() -> Objects.requireNonNull(supplier.get(), "supplier must not return null")));
  }

  // ===== Terminal Operations =====

  /**
   * Forces evaluation and returns the result.
   *
   * <p>Subsequent calls return the cached value without recomputation. If the computation throws an
   * exception, it will be cached and re-thrown on subsequent calls, except an {@link
   * OutOfMemoryError}, a {@link StackOverflowError} or a cancellation, which is thrown but not
   * cached. A cancellation is an {@link InterruptedException}, as the failure or one of its causes,
   * or any failure while the thread is interrupted.
   *
   * @return the computed value
   * @throws RuntimeException wrapping a checked exception the computation throws; an unchecked
   *     exception or an {@link Error} is thrown as it is, and an {@link InterruptedException} as
   *     {@code VTask.run()} reports one, in a {@code VTaskExecutionException} with the interrupt
   *     status set, so a recovery further along lets it through
   */
  public A get() {
    try {
      return lazy.force();
    } catch (RuntimeException | Error e) {
      throw e;
    } catch (InterruptedException interrupt) {
      Thread.currentThread().interrupt();
      throw new VTaskExecutionException(interrupt);
    } catch (Throwable t) {
      throw new RuntimeException("LazyPath computation failed", t);
    }
  }

  /**
   * Forces evaluation and returns the result, allowing checked exceptions.
   *
   * <p>This method provides direct access to exceptions thrown by the computation.
   *
   * @return the computed value
   * @throws Throwable if the computation throws
   */
  public A force() throws Throwable {
    return lazy.force();
  }

  /**
   * Returns whether this lazy value has been evaluated.
   *
   * @return true if already evaluated, false if still deferred
   */
  public boolean isEvaluated() {
    return lazy.isEvaluated();
  }

  /**
   * Returns the underlying Lazy.
   *
   * @return the wrapped Lazy
   */
  public Lazy<A> toLazy() {
    return lazy;
  }

  // ===== Composable implementation =====

  @Override
  public <B> LazyPath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new LazyPath<>(
        lazy.map(a -> Objects.requireNonNull(mapper.apply(a), "mapper must not return null")));
  }

  @Override
  public LazyPath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    return new LazyPath<>(
        lazy.map(
            a -> {
              consumer.accept(a);
              return a;
            }));
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> LazyPath<C> zipWith(
      Combinable<? extends LazyPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof LazyPath<?> otherLazy)) {
      throw PathTypeMismatch.ZIP_WITH.exception(LazyPath.class, other);
    }

    @SuppressWarnings("unchecked")
    LazyPath<B> typedOther = (LazyPath<B>) otherLazy;

    return new LazyPath<>(
        lazy.flatMap(
            a ->
                typedOther.lazy.map(
                    b ->
                        Objects.requireNonNull(
                            combiner.apply(a, b), "combiner must not return null"))));
  }

  /**
   * Combines this path with two others using a ternary function.
   *
   * <p>All three lazy values are evaluated when the result is forced.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine the values; must not be null, and must not return null
   * @param <B> the type of the second path's value
   * @param <C> the type of the third path's value
   * @param <D> the type of the combined result
   * @return a new lazy path containing the combined result
   */
  public <B, C, D> LazyPath<D> zipWith3(
      LazyPath<B> second,
      LazyPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    return new LazyPath<>(
        lazy.flatMap(
            a ->
                second.lazy.flatMap(
                    b ->
                        third.lazy.map(
                            c ->
                                Objects.requireNonNull(
                                    combiner.apply(a, b, c), "combiner must not return null")))));
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code LazyPath}; a step of another kind does not compile, so
   * convert it first.
   */
  @Override
  public <B> LazyPath<B> via(
      Function<? super A, ? extends Chainable<? extends LazyPath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    return new LazyPath<>(
        lazy.flatMap(
            a -> {
              Chainable<? extends LazyPath<?>, B> result = mapper.apply(a);
              Objects.requireNonNull(result, "mapper must not return null");

              if (!(result instanceof LazyPath<?> lazyPath)) {
                throw PathTypeMismatch.VIA.exception(LazyPath.class, result);
              }

              @SuppressWarnings("unchecked")
              LazyPath<B> typedResult = (LazyPath<B>) lazyPath;
              return typedResult.lazy;
            }));
  }

  @Override
  public <B> LazyPath<B> then(Supplier<? extends Chainable<? extends LazyPath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    return new LazyPath<>(
        lazy.flatMap(
            _ -> {
              Chainable<? extends LazyPath<?>, B> result = supplier.get();
              Objects.requireNonNull(result, "supplier must not return null");

              if (!(result instanceof LazyPath<?> lazyPath)) {
                throw PathTypeMismatch.THEN.exception(LazyPath.class, result);
              }

              @SuppressWarnings("unchecked")
              LazyPath<B> typedResult = (LazyPath<B>) lazyPath;
              return typedResult.lazy;
            }));
  }

  // ===== Conversions =====

  /**
   * Converts to an IOPath.
   *
   * <p>The IO forces evaluation when run. Checked exceptions reach the IOPath as thrown. An {@link
   * InterruptedException} also sets the calling thread's interrupt status. A throwable outside
   * {@link Exception} and {@link Error} is wrapped in a {@link RuntimeException}.
   *
   * @return an IOPath that produces the same value
   */
  public IOPath<A> toIOPath() {
    return new IOPath<>(
        IO.fromCallable(
            () -> {
              try {
                return lazy.force();
              } catch (Exception | Error failure) {
                throw failure;
              } catch (Throwable failure) {
                throw new RuntimeException("LazyPath computation failed", failure);
              }
            }));
  }

  /**
   * Converts to a MaybePath.
   *
   * <p>Forces evaluation. A lazy value is never null, so the MaybePath always holds it.
   *
   * @return a MaybePath containing the value
   */
  public MaybePath<A> toMaybePath() {
    return new MaybePath<>(Maybe.just(get()));
  }

  /**
   * Converts to a TryPath.
   *
   * <p>Forces evaluation. If the computation throws, the exception is captured in the TryPath.
   *
   * @return a TryPath containing Success if computation succeeds, Failure otherwise
   */
  public TryPath<A> toTryPath() {
    try {
      return new TryPath<>(Try.success(lazy.force()));
    } catch (Throwable t) {
      return new TryPath<>(Try.failure(t));
    }
  }

  /**
   * Converts to an IdPath.
   *
   * <p>Forces evaluation.
   *
   * @return an IdPath containing the value
   */
  public IdPath<A> toIdPath() {
    return new IdPath<>(Id.of(get()));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof LazyPath<?> other)) return false;
    return lazy.equals(other.lazy);
  }

  @Override
  public int hashCode() {
    return lazy.hashCode();
  }

  @Override
  public String toString() {
    if (!lazy.isEvaluated()) {
      return "LazyPath(" + PathToString.DEFERRED + ")";
    }
    try {
      // Already evaluated: force() returns the memoised value (or rethrows the cached failure)
      // without re-running the computation.
      return "LazyPath(" + lazy.force() + ")";
    } catch (Throwable t) {
      return "LazyPath(" + PathToString.FAILED + ")";
    }
  }
}
