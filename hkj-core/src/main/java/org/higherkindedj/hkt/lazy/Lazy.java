// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.lazy;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Cancellation;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * Represents a lazy computation that evaluates a {@code ThrowableSupplier<A>} the first time it is
 * forced, and caches the result or exception.
 *
 * <p>Key characteristics:
 *
 * <ul>
 *   <li><b>Lazy Evaluation:</b> The computation is not executed until {@link #force()} is called.
 *   <li><b>Memoisation:</b> Once evaluated, the result (or exception) is cached for subsequent
 *       calls.
 *   <li><b>Thread-Safe:</b> The computation, and the function of each flatMap step, runs only once,
 *       even when several threads force it at once, unless running out of memory or stack, or a
 *       cancellation, stops it, as below. A thread forcing a Lazy that another thread is working
 *       out waits for that thread's value, and this holds for a flatMap step that a chain reaches
 *       as well. A thread interrupted while it waits keeps waiting, and is interrupted again once
 *       it has the value it waited for, so a later step of its own chain runs interrupted. Work it
 *       takes over from a thread that ran out of memory or stack, or was cancelled, runs without
 *       the interrupt.
 *   <li><b>Exception Handling:</b> If the computation throws an exception, it is cached and
 *       re-thrown on each {@code force()} call. Two kinds of failure are thrown but not cached, as
 *       neither is a lasting failure of the work. One is running out of memory or stack, an {@link
 *       OutOfMemoryError} or a {@link StackOverflowError}. The other is a cancellation: an {@link
 *       InterruptedException}, as the failure or one of its causes at any depth, or any failure
 *       while the thread is interrupted, the rule {@code VTask.memoize} follows too. Each Lazy the
 *       thread was working out is left unevaluated, and the next {@code force()} runs its work
 *       again. A thread already waiting for one runs the work itself rather than getting the
 *       failure, though after running out of memory or stack it may take up to ten seconds to
 *       notice.
 *   <li><b>Always a Value:</b> A Lazy never holds {@code null}. A computation or function that
 *       returns {@code null} fails with a {@link NullPointerException} naming it, cached like any
 *       other exception.
 * </ul>
 *
 * @param <A> The type of the value produced.
 */
public final class Lazy<A> {

  private static final Class<Lazy> LAZY_CLASS = Lazy.class;

  /** Taken when Lazy is initialised, so that letting go never initialises a class it needs. */
  private static final Unit DONE = Unit.INSTANCE;

  /** How often a thread waiting for a Lazy checks whether the run working it out has stopped. */
  private static final long CHECK_NANOS = TimeUnit.SECONDS.toNanos(10);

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

    /**
     * Being worked out by {@code run}, or let go if that run has stopped. {@code settled} completes
     * when it is done, or once a thread finds its run stopped.
     */
    record Running<A>(Run run, CompletableFuture<Unit> settled) implements Evaluation<A> {
      Running(Run run) {
        this(run, new CompletableFuture<>());
      }
    }

    /** Worked out, as a value or a failure. */
    record Done<A>(Try<A> outcome) implements Evaluation<A> {}
  }

  /** The state of every Lazy not yet worked out, which holds nothing, so one serves them all. */
  private static final Evaluation.Unevaluated<?> UNEVALUATED = new Evaluation.Unevaluated<>();

  @SuppressWarnings("unchecked") // Unevaluated holds nothing of type A, so one serves every Lazy
  private static <A> Evaluation<A> unevaluated() {
    return (Evaluation<A>) UNEVALUATED;
  }

  /**
   * One thread's work on a Lazy, and on each step of its map or flatMap chain that the thread
   * claims. Each claim is made inside the {@code try} in {@link #outcome()} whose {@code catch}
   * stops the run.
   */
  private static final class Run {
    /** An id, so that a Lazy let go does not keep the thread it was worked out on. */
    private final long threadId = Thread.currentThread().threadId();

    /** Set when an error cuts the run short, which lets go of every Lazy it has not settled. */
    private volatile boolean stopped;

    /** Completed after {@code stopped} is set, if it can be, to wake every thread waiting. */
    private final CompletableFuture<Unit> stopping = new CompletableFuture<>();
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
    return new Lazy<>(computation, unevaluated());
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
   * Forces the evaluation of the computation if not already evaluated, and returns the result. Once
   * evaluated, it is not evaluated again. If the computation fails, the exception is cached and
   * re-thrown on subsequent calls, except an {@link OutOfMemoryError}, a {@link StackOverflowError}
   * or a cancellation, which is thrown but leaves the Lazy unevaluated. A cancellation is an {@link
   * InterruptedException}, as the failure or one of its causes, or any failure while the thread is
   * interrupted.
   *
   * @return The computed value. Never null.
   * @throws Throwable if the lazy computation fails, including a {@link NullPointerException} when
   *     it returns null.
   */
  public A force() throws Throwable {
    return outcome().get();
  }

  /**
   * The outcome of this Lazy, working it out, or waiting for the thread working it out. If an error
   * cuts the run short, such as running out of memory or stack, or a cancellation, the run lets go
   * of every Lazy it has not settled, so that no thread waits for one for ever. Letting go is one
   * write to a field, as a call could need the memory or stack that has run out.
   */
  private Try<A> outcome() throws Throwable {
    boolean interrupted = false;
    try {
      while (true) {
        Evaluation<A> current = state.get();
        if (current instanceof Evaluation.Done<A> done) {
          return done.outcome();
        }
        if (current instanceof Evaluation.Running<A> running && !running.run().stopped) {
          if (running.run().threadId == Thread.currentThread().threadId()) {
            return Try.failure(
                new IllegalStateException("A Lazy needs its own value to work it out"));
          }
          interrupted |= await(running); // then look again: done, or let go to work out here
        } else {
          Run run = new Run();
          try {
            Evaluation.Running<A> own = new Evaluation.Running<>(run);
            if (claim(own)) {
              return settle(own, compute(run));
            }
          } catch (Throwable t) { // out of memory or stack, cancelled, or the run's own failure
            run.stopped = true;
            run.stopping.complete(DONE); // wakes the threads waiting now, if it can
            throw t;
          }
        }
      }
    } finally {
      if (interrupted) {
        // Only now, so that work this call takes over does not fail with, and keep, an interrupt
        Thread.currentThread().interrupt();
      }
    }
  }

  /**
   * Waits until {@code running} is settled or its run stops, and returns whether the thread was
   * interrupted meanwhile. What the wait leaves on the two futures is kept until each completes,
   * which for the run's {@code stopping} may be the end of the run, but holds no thread.
   */
  private static boolean await(Evaluation.Running<?> running) {
    Waiter waiter = new Waiter(running);
    running.settled().thenRun(waiter::wake);
    running.run().stopping.thenRun(waiter::wake);
    try {
      ForkJoinPool.managedBlock(waiter);
    } catch (InterruptedException | RejectedExecutionException _) {
      waiter.block(); // the pool has stopped, or has no thread to spare: wait without one
    }
    return waiter.end();
  }

  /**
   * A thread waiting for a Lazy that another thread is working out. It waits as a pool thread waits
   * for a future, so that its pool can run other work meanwhile. A run that stops may have no
   * memory or stack left to wake it with, so it also checks now and then.
   */
  private static final class Waiter implements ForkJoinPool.ManagedBlocker {
    private final Evaluation.Running<?> running;
    private boolean interrupted;

    /** The waiting thread, until the wait ends, so that a wake after that unparks nothing. */
    private volatile @Nullable Thread thread = Thread.currentThread();

    private Waiter(Evaluation.Running<?> running) {
      this.running = running;
    }

    private void wake() {
      Thread waiting = thread;
      if (waiting != null) {
        LockSupport.unpark(waiting);
      }
    }

    /**
     * Ends the wait, noting an interrupt that came after the last check, so that work the thread
     * takes over runs without it, and returns whether the thread was interrupted.
     */
    private boolean end() {
      interrupted |= Thread.interrupted();
      thread = null;
      return interrupted;
    }

    @Override
    public boolean isReleasable() {
      return running.settled().isDone() || running.run().stopped;
    }

    /**
     * Parks until releasable, noting an interrupt rather than throwing it, as a pool that stops
     * would otherwise fail each wait at once.
     */
    @Override
    public boolean block() {
      while (!isReleasable()) {
        LockSupport.parkNanos(this, CHECK_NANOS);
        interrupted |= Thread.interrupted();
      }
      return true;
    }
  }

  /**
   * Claims this Lazy with {@code running}, unless it is done or another run is working it out. A
   * Lazy let go by a run that stopped is claimed again, and any thread still waiting for it woken.
   */
  private boolean claim(Evaluation.Running<A> running) {
    return switch (state.get()) {
      case Evaluation.Unevaluated<A> current -> state.compareAndSet(current, running);
      case Evaluation.Running<A> current when current.run().stopped -> {
        current.settled().complete(DONE); // wakes the threads still waiting for it
        yield state.compareAndSet(current, running);
      }
      case Evaluation.Running<A> _ -> false;
      case Evaluation.Done<A> _ -> false;
    };
  }

  /** Works out the value of this Lazy, which {@code run} has claimed. */
  private Try<?> compute(Run run) throws Throwable {
    return computation instanceof Chained<?> chain
        ? settleChain(chain, run)
        : attempt(
            () -> Objects.requireNonNull(computation.get(), "computation must not return null"));
  }

  /** Stores the outcome the run worked out, and wakes any thread waiting for it. */
  private Try<A> settle(Evaluation.Running<?> running, Try<?> outcome) {
    @SuppressWarnings("unchecked") // a run gives each Lazy the outcome of its own last step
    Try<A> own = (Try<A>) outcome;
    state.set(new Evaluation.Done<>(own));
    running.settled().complete(DONE);
    return own;
  }

  /**
   * Runs {@code work}, turning anything it throws into a failure, except running out of memory or
   * stack, or a cancellation, which would not be a lasting failure of the work, and so is not kept.
   */
  private static <T> Try<T> attempt(ThrowableSupplier<T> work) throws Throwable {
    try {
      return Try.success(work.get());
    } catch (OutOfMemoryError | StackOverflowError e) {
      throw e;
    } catch (Throwable t) {
      if (Cancellation.cancelled(t)) {
        throw t;
      }
      return Try.failure(t);
    }
  }

  /**
   * Works out a chain of map and flatMap steps iteratively, to avoid stack overflow. Each step
   * {@code run} claims is settled with the outcome that reaches it, a value or a failure alike.
   */
  private static Try<?> settleChain(Chained<?> chain, Run run) throws Throwable {
    Deque<ChainStep> steps = new ArrayDeque<>();
    steps.push(chain.step());
    Try<?> outcome = unwind(chain.source(), steps, run).outcome();
    while (!steps.isEmpty()) {
      outcome =
          switch (steps.pop()) {
            case ChainStep.Apply(Function<Object, Lazy<?>> function) ->
                switch (next(function, outcome)) {
                  case Try.Success<Lazy<?>>(Lazy<?> next) -> unwind(next, steps, run).outcome();
                  case Try.Failure<Lazy<?>>(Throwable cause) -> Try.failure(cause);
                };
            case ChainStep.Map(Function<Object, ?> function) -> mapped(function, outcome);
            case ChainStep.Settle(Lazy<?> owner, Evaluation.Running<?> running) ->
                owner.settle(running, outcome);
          };
    }
    return outcome;
  }

  /**
   * Applies a map step's function to the outcome so far, turning anything it throws, or a null it
   * returns, into a failure, as {@link #attempt} does. A failure so far is passed on.
   */
  private static Try<?> mapped(Function<Object, ?> function, Try<?> outcome) throws Throwable {
    return switch (outcome) {
      case Try.Success<?>(Object value) ->
          attempt(() -> Objects.requireNonNull(function.apply(value), "f must not return null"));
      case Try.Failure<?> failure -> failure;
    };
  }

  /**
   * Applies a step's function to the outcome so far, turning anything it throws, or a null it
   * returns, into a failure, as {@link #attempt} does. A failure so far is passed on. It does not
   * use {@link Try#flatMap}, which would keep a cancellation the function throws.
   */
  private static Try<Lazy<?>> next(Function<Object, Lazy<?>> function, Try<?> outcome)
      throws Throwable {
    return switch (outcome) {
      case Try.Success<?>(Object value) ->
          attempt(
              () -> {
                Lazy<?> next = function.apply(value);
                Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
                return next;
              });
      case Try.Failure<?>(Throwable cause) -> Try.failure(cause);
    };
  }

  /**
   * Claims each map or flatMap Lazy from {@code lazy} down for {@code run}, pushing a step to
   * settle it and one to apply its function, and returns the first Lazy it cannot claim.
   */
  private static Lazy<?> unwind(Lazy<?> lazy, Deque<ChainStep> steps, Run run) {
    Lazy<?> current = lazy;
    while (current.computation instanceof Chained<?> chain && claimStep(current, steps, run)) {
      steps.push(chain.step());
      current = chain.source();
    }
    return current;
  }

  /** Claims {@code lazy} for {@code run} if it is open to claim, pushing the step to settle it. */
  private static <T> boolean claimStep(Lazy<T> lazy, Deque<ChainStep> steps, Run run) {
    Evaluation.Running<T> running = new Evaluation.Running<>(run);
    boolean claimed = lazy.claim(running);
    if (claimed) {
      steps.push(new ChainStep.Settle(lazy, running));
    }
    return claimed;
  }

  /** A step of a map or flatMap chain that {@link #settleChain} has still to run. */
  private sealed interface ChainStep {

    /** Applies a flatMap function to the value of the Lazy before it. */
    record Apply(Function<Object, Lazy<?>> function) implements ChainStep {}

    /** Applies a map function to the value of the Lazy before it. */
    record Map(Function<Object, ?> function) implements ChainStep {}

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
    return new Lazy<>(new MapComputation<>(this, f), unevaluated());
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
    return new Lazy<>(new FlatMapComputation<>(this, f), unevaluated());
  }

  /** A computation worked out from the value of another Lazy, in the loop of settleChain. */
  private sealed interface Chained<B> extends ThrowableSupplier<B> {

    /** The Lazy whose value this computation needs. */
    Lazy<?> source();

    /** The step that works this computation out from its source's outcome. */
    ChainStep step();
  }

  /** Internal marker computation for flatMap chains, enabling iterative evaluation in force(). */
  private record FlatMapComputation<A, B>(
      Lazy<A> source, Function<? super A, ? extends Lazy<? extends B>> function)
      implements Chained<B> {
    @Override
    public B get() throws Throwable {
      // Direct evaluation fallback — not used when force() detects the chain
      Lazy<? extends B> nextLazy = function.apply(source.force());
      Validation.function().requireNonNullResult(nextLazy, "f", FLAT_MAP);
      return nextLazy.force();
    }

    @Override
    public ChainStep step() {
      @SuppressWarnings("unchecked") // a flatMap's function takes the value of its source
      Function<Object, Lazy<?>> applied = (Function<Object, Lazy<?>>) (Function<?, ?>) function;
      return new ChainStep.Apply(applied);
    }
  }

  /** Internal marker computation for map chains, enabling iterative evaluation in force(). */
  private record MapComputation<A, B>(Lazy<A> source, Function<? super A, ? extends B> function)
      implements Chained<B> {
    @Override
    public B get() throws Throwable {
      // Direct evaluation fallback, not used when force() detects the chain
      return Objects.requireNonNull(function.apply(source.force()), "f must not return null");
    }

    @Override
    public ChainStep step() {
      @SuppressWarnings("unchecked") // a map's function takes the value of its source
      Function<Object, ?> applied = (Function<Object, ?>) (Function<?, ?>) function;
      return new ChainStep.Map(applied);
    }
  }

  /**
   * Returns whether this Lazy computation has been evaluated.
   *
   * <p>A Lazy is considered evaluated once it holds a value or an exception. An {@link
   * OutOfMemoryError}, a {@link StackOverflowError} or a cancellation is not cached, so it leaves
   * the Lazy unevaluated.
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
   * computation produced a {@link Throwable} other than an {@link OutOfMemoryError}, a {@link
   * StackOverflowError} or a cancellation, which is not cached. An unevaluated Lazy is not
   * considered failed.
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
