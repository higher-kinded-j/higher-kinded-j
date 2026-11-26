// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.lazy;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * Represents a lazy computation that evaluates a {@code ThrowableSupplier<A>} only once and caches
 * the result or exception.
 *
 * <p>Key characteristics:
 *
 * <ul>
 *   <li><b>Lazy Evaluation:</b> The computation is not executed until {@link #force()} is called.
 *   <li><b>Memoisation:</b> Once evaluated, the result (or exception) is cached for subsequent
 *       calls.
 *   <li><b>Thread-Safe:</b> The computation, and the function of each flatMap step, runs only once,
 *       even when several threads force it at once. A thread forcing a Lazy that another thread is
 *       working out waits for that thread's value, and this holds for a flatMap step that a chain
 *       reaches as well.
 *   <li><b>Exception Handling:</b> If the computation throws an exception, it is cached and
 *       re-thrown on each {@code force()} call.
 *   <li><b>Always a Value:</b> A Lazy never holds {@code null}. A computation or function that
 *       returns {@code null} fails with a {@link NullPointerException} naming it, cached like any
 *       other exception.
 * </ul>
 *
 * @param <A> The type of the value produced.
 */
public final class Lazy<A> {

  private static final Class<Lazy> LAZY_CLASS = Lazy.class;

  private final AtomicReference<Evaluation<A>> state;
  private final ThrowableSupplier<? extends A> computation;

  private Lazy(ThrowableSupplier<? extends A> computation, Evaluation<A> initial) {
    this.computation = Validation.coreType().requireValue(computation, LAZY_CLASS, CONSTRUCTION);
    this.state = new AtomicReference<>(initial);
  }

  /** Where a Lazy is in working out its value. */
  private sealed interface Evaluation<A> {

    /** Not yet started. */
    record Unevaluated<A>() implements Evaluation<A> {}

    /** Being worked out by {@code runner}; {@code outcome} completes when it is done. */
    record Running<A>(Thread runner, CompletableFuture<Try<A>> outcome) implements Evaluation<A> {}

    /** Worked out, as a value or a failure. */
    record Done<A>(Try<A> outcome) implements Evaluation<A> {}
  }

  /**
   * Creates a Lazy instance that will evaluate the given ThrowableSupplier when forced.
   *
   * @param computation The ThrowableSupplier to evaluate lazily. Must not be null, and must not
   *     return null; a null result fails the Lazy with a {@link NullPointerException} when forced.
   * @param <A> The value type.
   * @return A new Lazy instance. Never null.
   * @throws NullPointerException if computation is null.
   */
  public static <A> Lazy<A> defer(ThrowableSupplier<? extends A> computation) {
    Validation.function().require(computation, "computation", DEFER);
    return new Lazy<>(computation, new Evaluation.Unevaluated<>());
  }

  /**
   * Creates a Lazy instance already holding a computed value (strict evaluation).
   *
   * <p>Coverage note: The lambda {@code () -> value} is intentionally never invoked. The Lazy is
   * built already {@code Done} with the value, bypassing lazy evaluation. The lambda exists only to
   * satisfy the constructor's requirement for a ThrowableSupplier.
   *
   * @param value The already computed value. Must not be null.
   * @param <A> The value type.
   * @return A new Lazy instance holding the pre-computed value. Never null.
   * @throws NullPointerException if value is null.
   */
  public static <A> Lazy<A> now(A value) {
    Validation.coreType().requireValue(value, LAZY_CLASS, NOW);
    // The lambda is never invoked - the Lazy starts out Done
    return new Lazy<>(() -> value, new Evaluation.Done<>(Try.success(value)));
  }

  /**
   * Forces the evaluation of the computation if not already evaluated, and returns the result. This
   * evaluation happens only once. If the computation fails, the exception is cached and re-thrown
   * on subsequent calls.
   *
   * @return The computed value. Never null.
   * @throws Throwable if the lazy computation fails, including a {@link NullPointerException} when
   *     it returns null.
   */
  public A force() throws Throwable {
    return outcome().get();
  }

  /** The outcome of this Lazy, working it out, or waiting for the thread working it out. */
  private Try<A> outcome() {
    Evaluation<A> current = state.get();
    return switch (current) {
      case Evaluation.Done<A>(Try<A> outcome) -> outcome;
      case Evaluation.Running<A>(Thread runner, CompletableFuture<Try<A>> outcome) ->
          runner == Thread.currentThread()
              ? Try.failure(new IllegalStateException("A Lazy needs its own value to work it out"))
              : outcome.join();
      case Evaluation.Unevaluated<A> unevaluated -> {
        Evaluation.Running<A> running =
            new Evaluation.Running<>(Thread.currentThread(), new CompletableFuture<>());
        yield state.compareAndSet(unevaluated, running) ? workOut(running) : outcome();
      }
    };
  }

  /** Works out the value of this Lazy, which the calling thread has claimed. */
  @SuppressWarnings("unchecked") // a chain gives this Lazy the value of its own last step
  private Try<A> workOut(Evaluation.Running<A> running) {
    Try<?> outcome =
        computation instanceof FlatMapComputation<?, ?> chain
            ? settleChain(chain)
            : attempt(
                () ->
                    Objects.requireNonNull(computation.get(), "computation must not return null"));
    return complete(running, (Try<A>) outcome);
  }

  /** Stores the outcome the claiming thread worked out, and hands it to any thread waiting. */
  private Try<A> complete(Evaluation.Running<A> running, Try<A> outcome) {
    state.set(new Evaluation.Done<>(outcome));
    running.outcome().complete(outcome);
    return outcome;
  }

  @SuppressWarnings("unchecked") // the chain gives each Lazy the value of its own last step
  private static void settle(Lazy<?> owner, Evaluation.Running<?> running, Try<?> outcome) {
    ((Lazy<Object>) owner).complete((Evaluation.Running<Object>) running, (Try<Object>) outcome);
  }

  /** Runs {@code work}, turning anything it throws into a failure. */
  private static <T> Try<T> attempt(ThrowableSupplier<T> work) {
    try {
      return Try.success(work.get());
    } catch (Throwable t) {
      return Try.failure(t);
    }
  }

  /**
   * Works out a chain of flatMap steps iteratively, to avoid stack overflow. Each step the chain
   * claims is settled with the outcome that reaches it, a value or a failure alike.
   */
  private Try<?> settleChain(FlatMapComputation<?, ?> chain) {
    Deque<ChainStep> steps = new ArrayDeque<>();
    steps.push(new ChainStep.Apply(function(chain)));
    Try<?> outcome = unwind(chain.source(), steps).outcome();
    while (!steps.isEmpty()) {
      ChainStep step = steps.pop();
      try {
        outcome =
            switch (step) {
              case ChainStep.Apply(Function<Object, Lazy<?>> function) ->
                  switch (outcome.flatMap(value -> next(function, value))) {
                    case Try.Success<Lazy<?>>(Lazy<?> next) -> unwind(next, steps).outcome();
                    case Try.Failure<Lazy<?>>(Throwable cause) -> Try.failure(cause);
                  };
              case ChainStep.Settle(Lazy<?> owner, Evaluation.Running<?> running) -> {
                settle(owner, running, outcome);
                yield outcome;
              }
            };
      } catch (Throwable t) { // the chain's own work failing, such as running out of memory
        outcome = Try.failure(t);
      }
    }
    return outcome;
  }

  /**
   * Applies a step's function, turning anything it throws, or a null it returns, into a failure.
   */
  private static Try<Lazy<?>> next(Function<Object, Lazy<?>> function, Object value) {
    return attempt(
        () -> {
          Lazy<?> next = function.apply(value);
          Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
          return next;
        });
  }

  @SuppressWarnings("unchecked") // a flatMap's function takes the value of its source
  private static Function<Object, Lazy<?>> function(FlatMapComputation<?, ?> chain) {
    return (Function<Object, Lazy<?>>) (Function<?, ?>) chain.function();
  }

  /**
   * Claims each unevaluated flatMap Lazy from {@code lazy} down, pushing a step to settle it and
   * one to apply its function, and returns the first Lazy it cannot claim.
   */
  private static Lazy<?> unwind(Lazy<?> lazy, Deque<ChainStep> steps) {
    Lazy<?> current = lazy;
    while (current.computation instanceof FlatMapComputation<?, ?> chain && claim(current, steps)) {
      steps.push(new ChainStep.Apply(function(chain)));
      current = chain.source();
    }
    return current;
  }

  /**
   * Claims {@code lazy} for the calling thread if it is unevaluated, pushing the step to settle it.
   */
  private static <T> boolean claim(Lazy<T> lazy, Deque<ChainStep> steps) {
    if (lazy.state.get() instanceof Evaluation.Unevaluated<T> unevaluated) {
      Evaluation.Running<T> running =
          new Evaluation.Running<>(Thread.currentThread(), new CompletableFuture<>());
      if (lazy.state.compareAndSet(unevaluated, running)) {
        steps.push(new ChainStep.Settle(lazy, running));
        return true;
      }
    }
    return false;
  }

  /** A step of a flatMap chain that {@link #settleChain} has still to run. */
  private sealed interface ChainStep {

    /** Applies a flatMap function to the value of the Lazy before it. */
    record Apply(Function<Object, Lazy<?>> function) implements ChainStep {}

    /** Stores the outcome just worked out in a Lazy the chain claimed. */
    record Settle(Lazy<?> owner, Evaluation.Running<?> running) implements ChainStep {}
  }

  /**
   * Creates a new Lazy computation by applying a function to the result of this Lazy computation,
   * maintaining laziness. The mapping function itself should not throw checked exceptions unless
   * they are caught or wrapped. Exceptions from the original Lazy's force() are propagated.
   *
   * @param f The mapping function. Must not be null, and must not return null; a null result fails
   *     the Lazy with a {@link NullPointerException} when forced.
   * @param <B> The result type of the mapping function.
   * @return A new Lazy computation for the mapped value. Never null.
   * @throws NullPointerException if f is null.
   */
  public <B> Lazy<B> map(Function<? super A, ? extends B> f) {
    Validation.function().require(f, "f", MAP);
    return Lazy.defer(
        () -> Objects.requireNonNull(f.apply(this.force()), "f must not return null"));
  }

  /**
   * Creates a new Lazy computation by applying a Lazy-returning function to the result of this Lazy
   * computation, maintaining laziness. The mapping function itself should not throw checked
   * exceptions unless they are caught or wrapped. Exceptions from force() calls are propagated.
   *
   * @param f The function returning a new Lazy computation. Must not be null and must not return
   *     null.
   * @param <B> The value type of the returned Lazy computation.
   * @return A new Lazy computation representing the sequenced operation. Never null.
   * @throws NullPointerException if f is null or f returns null.
   */
  public <B> Lazy<B> flatMap(Function<? super A, ? extends Lazy<? extends B>> f) {
    Validation.function().require(f, "f", FLAT_MAP);
    return new Lazy<>(new FlatMapComputation<>(this, f), new Evaluation.Unevaluated<>());
  }

  /** Internal marker computation for flatMap chains, enabling iterative evaluation in force(). */
  private record FlatMapComputation<A, B>(
      Lazy<A> source, Function<? super A, ? extends Lazy<? extends B>> function)
      implements ThrowableSupplier<B> {
    @Override
    public B get() throws Throwable {
      // Direct evaluation fallback — not used when force() detects the chain
      Lazy<? extends B> nextLazy = function.apply(source.force());
      Validation.function().requireNonNullResult(nextLazy, "f", FLAT_MAP);
      return nextLazy.force();
    }
  }

  /**
   * Returns whether this Lazy computation has been evaluated.
   *
   * <p>A Lazy is considered evaluated after {@link #force()} has been called at least once,
   * regardless of whether the computation succeeded or threw an exception.
   *
   * @return {@code true} if the computation has been evaluated, {@code false} otherwise.
   */
  public boolean isEvaluated() {
    return state.get() instanceof Evaluation.Done<A>;
  }

  /**
   * Returns whether this Lazy computation has been evaluated and threw an exception.
   *
   * <p>A Lazy is considered failed only after evaluation has occurred and the underlying
   * computation produced a {@link Throwable}. An unevaluated Lazy is not considered failed.
   *
   * @return {@code true} if the computation has been evaluated and resulted in an exception; {@code
   *     false} otherwise (unevaluated, or evaluated successfully).
   */
  public boolean hasFailed() {
    return state.get() instanceof Evaluation.Done<A>(Try.Failure<A> _);
  }

  @Override
  public String toString() {
    return switch (state.get()) {
      case Evaluation.Done<A>(Try<A> outcome) ->
          switch (outcome) {
            case Try.Success<A>(A value) -> "Lazy[" + value + "]";
            case Try.Failure<A>(Throwable cause) ->
                "Lazy[failed: " + cause.getClass().getSimpleName() + "]";
          };
      case Evaluation.Unevaluated<A> _ -> "Lazy[unevaluated...]";
      case Evaluation.Running<A> _ -> "Lazy[unevaluated...]";
    };
  }
}
