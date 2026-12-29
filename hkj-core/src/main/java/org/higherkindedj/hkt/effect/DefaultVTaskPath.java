// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Effectful;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Default implementation of {@link VTaskPath}.
 *
 * <p>This class wraps a {@link VTask} and delegates all operations to it, providing the fluent
 * Effect Path API.
 *
 * @param <A> the type of the value produced by the computation
 */
final class DefaultVTaskPath<A> implements VTaskPath<A> {

  private static final String NULL_RESULT =
      "the task returned null, and a VTask always gives a value";

  private final VTask<A> value;

  /**
   * Creates a new DefaultVTaskPath wrapping the given VTask.
   *
   * @param value the VTask to wrap; must not be null
   */
  DefaultVTaskPath(VTask<A> value) {
    this.value = Objects.requireNonNull(value, "value must not be null");
  }

  @Override
  public VTask<A> run() {
    return value;
  }

  @Override
  public A unsafeRun() {
    // VTask.run() already wraps checked exceptions in VTaskExecutionException,
    // so it can only throw RuntimeException or Error — no additional wrapping needed.
    return value.run();
  }

  @Override
  public Try<A> runSafe() {
    try {
      return Try.success(execute(value));
    } catch (Error error) {
      // Effectful's runSafe lets an Error propagate, so this one does too
      throw error;
    } catch (Throwable t) {
      return Try.failure(t);
    }
  }

  /**
   * Runs a task as a step of a path, throwing the task's own failure, a checked one included, where
   * {@link VTask#run()} would wrap a checked one in a {@code VTaskExecutionException}. As {@code
   * run()} does, it sets the interrupt status again for an {@link InterruptedException}, so the
   * cancellation is not lost on its way out, past every recovery.
   */
  private static <T> T execute(VTask<T> task) throws Throwable {
    try {
      return Objects.requireNonNull(task.execute(), NULL_RESULT);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw e;
    }
  }

  @Override
  public CompletableFuture<A> runAsync() {
    return value.runAsync();
  }

  // ===== Composable implementation =====

  @Override
  public <B> VTaskPath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new DefaultVTaskPath<>(
        value.map(a -> Objects.requireNonNull(mapper.apply(a), "mapper must not return null")));
  }

  @Override
  public VTaskPath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    return new DefaultVTaskPath<>(value.peek(consumer));
  }

  @Override
  public VTaskPath<Unit> asUnit() {
    return new DefaultVTaskPath<>(value.asUnit());
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> VTaskPath<C> zipWith(
      Combinable<? extends VTaskPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof VTaskPath<?> otherVTask)) {
      throw PathTypeMismatch.ZIP_WITH.exception(VTaskPath.class, other);
    }

    @SuppressWarnings("unchecked")
    VTaskPath<B> typedOther = (VTaskPath<B>) otherVTask;

    return new DefaultVTaskPath<>(Par.map2(this.run(), typedOther.run(), combiner));
  }

  @Override
  public <B, C, D> VTaskPath<D> zipWith3(
      VTaskPath<B> second,
      VTaskPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    return new DefaultVTaskPath<>(Par.map3(this.run(), second.run(), third.run(), combiner));
  }

  // ===== Chainable implementation =====

  @Override
  public <B> VTaskPath<B> via(
      Function<? super A, ? extends Chainable<? extends VTaskPath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    // Use VTask's run loop for a long chain of via steps.
    return new DefaultVTaskPath<>(
        value.flatMap(
            a -> {
              Objects.requireNonNull(a, NULL_RESULT);
              Chainable<? extends VTaskPath<?>, B> result = mapper.apply(a);
              Objects.requireNonNull(result, "mapper must not return null");

              if (!(result instanceof VTaskPath<?> vtaskPath)) {
                throw PathTypeMismatch.VIA.exception(VTaskPath.class, result);
              }

              @SuppressWarnings("unchecked")
              VTaskPath<B> typedResult = (VTaskPath<B>) vtaskPath;
              return typedResult.run();
            }));
  }

  @Override
  public <B> VTaskPath<B> flatMap(
      Function<? super A, ? extends Chainable<? extends VTaskPath<?>, B>> mapper) {
    return via(mapper);
  }

  @Override
  public <B> VTaskPath<B> then(Supplier<? extends Chainable<? extends VTaskPath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    // Use VTask's run loop for a long chain of then steps.
    return new DefaultVTaskPath<>(
        value.flatMap(
            a -> {
              // Validate the preceding result before discarding it.
              Objects.requireNonNull(a, NULL_RESULT);
              Chainable<? extends VTaskPath<?>, B> result = supplier.get();
              Objects.requireNonNull(result, "supplier must not return null");

              if (!(result instanceof VTaskPath<?> vtaskPath)) {
                throw PathTypeMismatch.THEN.exception(VTaskPath.class, result);
              }

              @SuppressWarnings("unchecked")
              VTaskPath<B> typedResult = (VTaskPath<B>) vtaskPath;
              return typedResult.run();
            }));
  }

  // ===== Error handling =====

  @Override
  public VTaskPath<A> handleError(Function<? super Throwable, ? extends A> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    return new DefaultVTaskPath<>(
        value.recover(
            t -> Objects.requireNonNull(recovery.apply(t), "recovery must not return null")));
  }

  @Override
  public VTaskPath<A> handleErrorWith(
      Function<? super Throwable, ? extends Effectful<?, A>> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    return new DefaultVTaskPath<>(
        value.recoverWith(
            t -> {
              Effectful<?, A> fallback = recovery.apply(t);
              Objects.requireNonNull(fallback, "recovery must not return null");
              // If the fallback is itself a VTaskPath, use its VTask directly so its own
              // failure passes on as thrown; otherwise adapt the arbitrary Effectful<?, A>
              // by delegating to unsafeRun inside a VTask.
              if (fallback instanceof VTaskPath<?> vtaskFallback) {
                @SuppressWarnings("unchecked") // its value type is A
                VTaskPath<A> same = (VTaskPath<A>) vtaskFallback;
                return same.run();
              }
              return VTask.of(fallback::unsafeRun);
            }));
  }

  // ===== Timeout =====

  @Override
  public VTaskPath<A> timeout(Duration duration) {
    Objects.requireNonNull(duration, "duration must not be null");
    return new DefaultVTaskPath<>(value.timeout(duration));
  }

  @Override
  public VTaskPath<A> detachOnCancel() {
    return new DefaultVTaskPath<>(value.detachOnCancel());
  }

  // ===== Memoisation =====

  @Override
  public VTaskPath<VTaskPath<A>> memoize() {
    return new DefaultVTaskPath<>(value.memoize().map(DefaultVTaskPath::new));
  }

  // ===== Focus Bridge Methods =====

  @Override
  public <B> VTaskPath<B> focus(FocusPath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return map(
        a ->
            Objects.requireNonNull(
                path.get(a),
                "the focus is null: use focus(path.nullable(), exceptionIfAbsent) to fail with an"
                    + " exception of your own"));
  }

  @Override
  public <B extends @Nullable Object> VTaskPath<@NonNull B> focus(
      AffinePath<A, B> path, Supplier<? extends RuntimeException> exceptionIfAbsent) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(exceptionIfAbsent, "exceptionIfAbsent must not be null");
    return via(
        a ->
            Maybe.fromOptional(path.getOptional(a))
                .fold(
                    () ->
                        Path.vtask(
                            () -> {
                              throw Objects.requireNonNull(
                                  exceptionIfAbsent.get(),
                                  "exceptionIfAbsent must not return null");
                            }),
                    Path::vtaskPure));
  }

  // ===== Retry Operations =====

  @Override
  public VTaskPath<A> withRetry(RetryPolicy policy) {
    Objects.requireNonNull(policy, "policy must not be null");
    return new DefaultVTaskPath<>(Retry.retryTask(value, policy));
  }

  @Override
  public VTaskPath<A> retry(int maxAttempts, Duration initialDelay) {
    return withRetry(RetryPolicy.exponentialBackoffWithJitter(maxAttempts, initialDelay));
  }

  // ===== Resilience Operations =====

  @Override
  public VTaskPath<A> withTimeout(Duration duration) {
    return timeout(duration); // alias: the with* family form of timeout(Duration)
  }

  @Override
  public VTaskPath<A> withCircuitBreaker(CircuitBreaker circuitBreaker) {
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    return new DefaultVTaskPath<>(circuitBreaker.protect(value));
  }

  @Override
  public VTaskPath<A> withBulkhead(Bulkhead bulkhead) {
    Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    return new DefaultVTaskPath<>(bulkhead.protect(value));
  }

  // ===== Effect Wrapping Methods =====

  @Override
  public <E> VTaskPath<Either<E, A>> catching(
      Function<? super Throwable, ? extends E> exceptionMapper) {
    Objects.requireNonNull(exceptionMapper, "exceptionMapper must not be null");
    VTask<Either<E, A>> caught =
        () -> {
          try {
            return Either.right(execute(value));
          } catch (Throwable t) {
            Interrupts.throwIfInterrupt(t);
            return Either.left(ErrorResults.fromException(exceptionMapper, t, "exceptionMapper"));
          }
        };
    return new DefaultVTaskPath<>(caught);
  }

  @Override
  public VTaskPath<Maybe<A>> asMaybe() {
    VTask<Maybe<A>> maybe =
        () -> {
          try {
            return Maybe.just(execute(value));
          } catch (Throwable t) {
            Interrupts.throwIfInterrupt(t);
            return Maybe.nothing();
          }
        };
    return new DefaultVTaskPath<>(maybe);
  }

  @Override
  public VTaskPath<Try<A>> asTry() {
    return new DefaultVTaskPath<>(VTask.delay(() -> this.runSafe()));
  }

  // ===== Error Transformation =====

  @Override
  public VTaskPath<A> mapError(Function<? super Throwable, ? extends Throwable> f) {
    Objects.requireNonNull(f, "f must not be null");
    return new DefaultVTaskPath<>(value.mapError(f));
  }

  // ===== Resource Safety =====

  @Override
  public VTaskPath<A> guarantee(Runnable finalizer) {
    Objects.requireNonNull(finalizer, "finalizer must not be null");
    VTask<A> guarded = () -> Cleanup.guarantee(() -> execute(value), finalizer);
    return new DefaultVTaskPath<>(guarded);
  }

  // ===== Parallel Combinators =====

  @Override
  public <B, C> VTaskPath<C> parZipWith(
      VTaskPath<B> other, BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");
    // VTaskPath.zipWith already uses Par.map2 for parallel execution.
    return zipWith(other, combiner);
  }

  @Override
  public VTaskPath<A> race(VTaskPath<A> other) {
    Objects.requireNonNull(other, "other must not be null");
    return new DefaultVTaskPath<>(Par.race(List.of(this.run(), other.run())));
  }

  // ===== Conversion Methods =====

  @Override
  public TryPath<A> toTryPath() {
    return new TryPath<>(runSafe());
  }

  @Override
  public IOPath<A> toIOPath() {
    return new IOPath<>(
        IO.fromCallable(
            () -> {
              try {
                return execute(value);
              } catch (Exception | Error failure) {
                throw failure;
              } catch (Throwable failure) {
                throw new VTaskExecutionException(failure);
              }
            }));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    // VTask equality is based on reference since VTask represents a computation
    return this == obj;
  }

  @Override
  public int hashCode() {
    return System.identityHashCode(this);
  }

  @Override
  public String toString() {
    return "VTaskPath(" + PathToString.DEFERRED + ")";
  }
}
