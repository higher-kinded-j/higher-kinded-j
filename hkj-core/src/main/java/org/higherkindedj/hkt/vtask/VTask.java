// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.util.HeldPermits;
import org.higherkindedj.hkt.util.InterruptedWaitReports;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * Represents a lazy computation that, when executed, produces a value of type {@code A}, and may
 * block or throw a checked exception. {@code VTask} is the primary effect type for virtual
 * thread-based concurrency in Higher-Kinded-J: {@link #run()} executes it on the calling thread,
 * {@link #runAsync()} on a new virtual thread, and {@link Par} and {@link Scope} run several at the
 * same time, each on a virtual thread of its own.
 *
 * <p>A {@code VTask<A>} instance does not perform any action when it's created. Instead, it acts as
 * a description or "recipe" for a computation that will be executed only when explicitly run via
 * {@link #run()}, {@link #runSafe()}, or {@link #runAsync()}. This deferred execution allows for
 * referential transparency and enables building complex concurrent programs that remain testable
 * and composable.
 *
 * <p><b>Key Characteristics:</b>
 *
 * <ul>
 *   <li><b>Laziness:</b> Effects are not executed upon creation of a {@code VTask} value, but only
 *       when explicitly run.
 *   <li><b>Virtual Threads:</b> {@link #runAsync()}, {@link Par} and {@link Scope} execute tasks on
 *       virtual threads, enabling millions of concurrent tasks with minimal memory overhead.
 *   <li><b>Structured Concurrency:</b> {@link Par} and {@link Scope} use Java 25's {@code
 *       StructuredTaskScope} for proper cancellation and error propagation.
 *   <li><b>Composability:</b> {@code VTask} operations can be easily chained using {@link
 *       #map(Function)}, {@link #flatMap(Function)}, and other combinators.
 *   <li><b>HKT Integration:</b> {@code VTask<A>} directly extends {@link VTaskKind VTaskKind<A>},
 *       making it a first-class participant in the Higher-Kinded-J HKT simulation.
 *   <li><b>Always a value:</b> a task that succeeds gives a value, never {@code null}. A step that
 *       produces {@code null} fails the task with a {@link NullPointerException} naming that step.
 *       A task with nothing to return gives {@link Unit#INSTANCE}, as {@link #exec(Runnable)} does.
 * </ul>
 *
 * <p><b>Example:</b>
 *
 * <pre>{@code
 * // Describe a computation that fetches data
 * VTask<String> fetchData = VTask.of(() -> {
 *     // This runs when the task is run, and may block
 *     return httpClient.get("https://api.example.com/data");
 * });
 *
 * // Chain computations
 * VTask<Integer> processData = fetchData
 *     .map(String::length)
 *     .flatMap(len -> VTask.of(() -> processLength(len)));
 *
 * // Nothing has executed yet. To run:
 * Try<Integer> result = processData.runSafe();
 * }</pre>
 *
 * @param <A> The type of the value produced by the computation when executed.
 * @see VTaskKind
 * @see Par
 */
@FunctionalInterface
public interface VTask<A> extends VTaskKind<A> {

  /**
   * The core operation representing the computation. This method is invoked internally when the
   * task is executed. Implementations should not call this directly; use {@link #run()}, {@link
   * #runSafe()}, or {@link #runAsync()} instead.
   *
   * <p><b>Note:</b> This method declares {@code throws Throwable} to allow lambda implementations
   * to throw checked exceptions. The public execution methods ({@link #run()}, {@link #runSafe()},
   * {@link #runAsync()}) handle exception translation at the boundary.
   *
   * @return The result of the computation of type {@code A}. Never null.
   * @throws Throwable If the computation fails.
   */
  A execute() throws Throwable;

  /**
   * Returns this VTask as a {@link Callable} for use with {@code StructuredTaskScope.fork()}.
   *
   * <p>The callable throws whatever {@link #execute()} throws, unchanged. That includes a {@link
   * Throwable} that is neither an {@link Exception} nor an {@link Error}, which {@code
   * Callable.call()} does not declare. So a forked task fails with its own failure, as it does when
   * run on its own with {@link #runSafe()}.
   *
   * @return A {@link Callable} that invokes this task's execute method. Never null.
   */
  default Callable<A> asCallable() {
    return () -> executeUnchecked(this);
  }

  /** Runs the task, throwing what it throws without declaring it, which a callable cannot do. */
  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  private static <A, T extends Throwable> A executeUnchecked(VTask<A> task) throws T {
    try {
      return task.execute();
    } catch (Throwable t) {
      throw (T) t;
    }
  }

  // ===== FACTORY METHODS =====

  /**
   * Creates a {@code VTask<A>} from a {@link Callable}. The callable will be executed when the task
   * is run, on the thread that runs it.
   *
   * @param callable The computation to execute. Must not be null, and must not return null: a null
   *     result fails the task with a {@link NullPointerException}.
   * @param <A> The type of the value produced by the callable.
   * @return A new {@code VTask<A>} representing the deferred computation. Never null.
   * @throws NullPointerException if {@code callable} is null.
   */
  static <A> VTask<A> of(Callable<A> callable) {
    Objects.requireNonNull(callable, "callable cannot be null");
    return () -> Objects.requireNonNull(callable.call(), "callable must not return null");
  }

  /**
   * Creates a {@code VTask<A>} that defers a computation described by the given {@link Supplier}.
   * This is the primary way to lift an arbitrary block of code into a {@code VTask} context.
   *
   * @param thunk A {@link Supplier} that produces a value of type {@code A}. Must not be null, and
   *     must not return null: a null result fails the task with a {@link NullPointerException}.
   * @param <A> The type of the value produced.
   * @return A new {@code VTask<A>} representing the deferred computation. Never null.
   * @throws NullPointerException if {@code thunk} is null.
   */
  static <A> VTask<A> delay(Supplier<A> thunk) {
    Validation.function().require(thunk, "thunk", DELAY);
    return () -> Objects.requireNonNull(thunk.get(), "thunk must not return null");
  }

  /**
   * Creates a {@code VTask<A>} that immediately succeeds with the given value when executed. This
   * is the "pure" or "return" operation for the VTask monad.
   *
   * @param value The value to wrap. Must not be null; a task with nothing to return gives {@link
   *     Unit#INSTANCE}.
   * @param <A> The type of the value.
   * @return A new {@code VTask<A>} that succeeds with the given value. Never null.
   * @throws NullPointerException if {@code value} is null.
   */
  static <A> VTask<A> succeed(A value) {
    Validation.coreType().requireValue(value, VTask.class, SUCCEED);
    return () -> value;
  }

  /**
   * Creates a {@code VTask<A>} that immediately fails with the given throwable when executed.
   *
   * @param error The throwable representing the failure. Must not be null.
   * @param <A> The phantom type parameter of the value.
   * @return A new {@code VTask<A>} that fails with the given error. Never null.
   * @throws NullPointerException if {@code error} is null.
   */
  static <A> VTask<A> fail(Throwable error) {
    Validation.coreType().requireError(error, VTask.class, RAISE_ERROR);
    return () -> {
      throw error;
    };
  }

  /**
   * Creates a {@code VTask<Unit>} from a {@link Runnable}. The task will execute the runnable and
   * return {@link Unit#INSTANCE}.
   *
   * @param runnable The side effect to execute. Must not be null.
   * @return A new {@code VTask<Unit>} that executes the runnable. Never null.
   * @throws NullPointerException if {@code runnable} is null.
   */
  static VTask<Unit> exec(Runnable runnable) {
    Objects.requireNonNull(runnable, "runnable cannot be null");
    return () -> {
      runnable.run();
      return Unit.INSTANCE;
    };
  }

  /**
   * Creates a {@code VTask<A>} that explicitly marks the computation as blocking. This is a hint
   * that the operation may block for I/O or other external resources.
   *
   * <p>In virtual thread contexts, blocking operations automatically unmount from the carrier
   * thread, so this marker is primarily for documentation and potential future optimisations.
   *
   * @param callable The blocking computation. Must not be null, and must not return null: a null
   *     result fails the task with a {@link NullPointerException}.
   * @param <A> The type of the value produced.
   * @return A new {@code VTask<A>} representing the blocking computation. Never null.
   * @throws NullPointerException if {@code callable} is null.
   */
  static <A> VTask<A> blocking(Callable<A> callable) {
    Objects.requireNonNull(callable, "callable cannot be null");
    // Virtual threads handle blocking automatically, but we mark it for clarity
    return () -> Objects.requireNonNull(callable.call(), "callable must not return null");
  }

  // ===== EXECUTION METHODS =====

  /**
   * Executes this {@code VTask} synchronously, blocking until completion.
   *
   * <p>This method executes the computation on the current thread. For asynchronous execution on a
   * virtual thread, use {@link #runAsync()}. For parallel execution of multiple tasks, use the
   * combinators in {@link Par}.
   *
   * <p><b>Exception handling:</b> Unchecked exceptions ({@link RuntimeException} and {@link Error})
   * are thrown directly. Checked exceptions are wrapped in {@link VTaskExecutionException}. For
   * functional error handling that preserves the original exception type, use {@link #runSafe()}
   * instead. An {@link InterruptedException} the computation throws is wrapped too, with the
   * thread's interrupt status set again, so the cancellation it reports is not lost.
   *
   * @return The result of the computation of type {@code A}. Never null.
   * @throws VTaskExecutionException if the computation throws a checked exception
   * @throws RuntimeException if the computation throws an unchecked exception, including a {@link
   *     NullPointerException} if a hand-written task returns null
   */
  default A run() {
    try {
      return Objects.requireNonNull(
          execute(), "the task returned null, and a VTask always gives a value");
    } catch (RuntimeException | Error e) {
      throw e;
    } catch (Throwable t) {
      if (t instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      throw new VTaskExecutionException(t);
    }
  }

  /**
   * Executes this {@code VTask}, returning the result as a {@link Try}.
   *
   * <p>This is the preferred method for error handling. Unlike {@link #run()}, which wraps checked
   * exceptions in {@link VTaskExecutionException}, this method preserves the original exception
   * type in the {@code Try.Failure}. A {@code Try.Success} always holds a value, so a task that
   * returns {@code null} gives a {@code Try.Failure} holding a {@link NullPointerException}. An
   * {@link InterruptedException} comes back as the failure itself, with the thread's interrupt
   * status set again, as {@link #run()} sets it, so the cancellation it reports is not lost.
   *
   * @return A {@link Try} containing either the successful result or the failure. Never null.
   */
  default Try<A> runSafe() {
    try {
      return Try.success(
          Objects.requireNonNull(
              execute(), "the task returned null, and a Success always holds a value"));
    } catch (Throwable t) {
      if (t instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      return Try.failure(t);
    }
  }

  /**
   * Executes this {@code VTask} asynchronously on a virtual thread, returning a {@link
   * CompletableFuture}.
   *
   * <p>The computation starts immediately on a virtual thread. The returned future can be used to
   * wait for the result or combine with other asynchronous operations.
   *
   * <p>Cancelling the returned future with {@code cancel(true)} interrupts the thread running the
   * task, as cancelling a future from an {@link ExecutorService} does. A sleep, a wait or a
   * blocking socket read in the task then fails, though a task that catches the interrupt and
   * carries on keeps running, and {@code cancel} does not wait for it. {@code cancel(false)} leaves
   * the task running. Cancelling a stage built on the future, such as the one {@code thenApply}
   * returns, does not reach the task: {@link CompletableFuture}'s rules apply to it. Completing the
   * future with {@code orTimeout}, {@code completeOnTimeout} or {@code complete} also leaves the
   * task running, and a later {@code cancel} then no longer reaches it. For a time limit that stops
   * the task, use {@link #timeout(Duration)}.
   *
   * @return A {@link CompletableFuture} that will complete with the result. Never null. A
   *     hand-written task that returns null completes it exceptionally with a {@link
   *     NullPointerException}.
   */
  default CompletableFuture<A> runAsync() {
    return InterruptibleFuture.start(
        () -> {
          try {
            return Objects.requireNonNull(
                execute(), "the task returned null, and a VTask always gives a value");
          } catch (Throwable t) {
            throw new CompletionException(t);
          }
        });
  }

  // ===== COMPOSITION METHODS =====

  /**
   * Transforms the result of this {@code VTask} using the provided mapping function, without
   * altering its effectful nature. This is the Functor {@code map} operation for {@code VTask}.
   *
   * @param f A function to apply to the result. Must not be null, and must not return null: a null
   *     result fails the task with a {@link NullPointerException}.
   * @param <B> The type of the transformed value.
   * @return A new {@code VTask<B>} that applies the function to the result. Never null.
   * @throws NullPointerException if {@code f} is null.
   */
  default <B> VTask<B> map(Function<? super A, ? extends B> f) {
    Validation.function().require(f, "f", MAP);
    return () -> Objects.requireNonNull(f.apply(this.execute()), "f must not return null");
  }

  /**
   * Composes this {@code VTask} with another {@code VTask}-producing function. This is the Monad
   * {@code flatMap} (or {@code bind}) operation for {@code VTask}.
   *
   * <p>First, this task is executed to get a value. Then, the function {@code f} is applied to that
   * value to get a new {@code VTask}, which is then executed to get the final result.
   *
   * @param f A function that produces a new {@code VTask} from the result. Must not be null.
   * @param <B> The type of the value produced by the resulting task.
   * @return A new {@code VTask<B>} representing the composed computation. Never null.
   * @throws NullPointerException if {@code f} is null.
   */
  default <B> VTask<B> flatMap(Function<? super A, ? extends VTask<B>> f) {
    Validation.function().require(f, "f", FLAT_MAP);
    return () -> {
      A a = this.execute();
      VTask<B> next = f.apply(a);
      Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
      return next.execute();
    };
  }

  /**
   * Alias for {@link #flatMap(Function)}. Chains this task with another task-producing function.
   *
   * @param f A function that produces a new {@code VTask} from the result. Must not be null.
   * @param <B> The type of the value produced by the resulting task.
   * @return A new {@code VTask<B>} representing the composed computation. Never null.
   * @throws NullPointerException if {@code f} is null.
   */
  default <B> VTask<B> via(Function<? super A, ? extends VTask<B>> f) {
    return flatMap(f);
  }

  /**
   * Sequences this task with another task, discarding the result of this task.
   *
   * @param next A supplier that produces the next task. Must not be null.
   * @param <B> The type of the value produced by the next task.
   * @return A new {@code VTask<B>} that executes both tasks in sequence. Never null.
   * @throws NullPointerException if {@code next} is null.
   */
  default <B> VTask<B> then(Supplier<? extends VTask<B>> next) {
    Objects.requireNonNull(next, "next cannot be null");
    return () -> {
      this.execute(); // Execute and discard result
      VTask<B> nextTask = next.get();
      Objects.requireNonNull(nextTask, "next supplier returned null");
      return nextTask.execute();
    };
  }

  /**
   * Performs a side-effect action on the successful result without modifying it.
   *
   * @param action The action to perform on the result. Must not be null.
   * @return A new {@code VTask<A>} that performs the action and returns the original value. Never
   *     null.
   * @throws NullPointerException if {@code action} is null.
   */
  default VTask<A> peek(Consumer<? super A> action) {
    Objects.requireNonNull(action, "action cannot be null");
    return () -> {
      A result = this.execute();
      action.accept(result);
      return result;
    };
  }

  // ===== TIMEOUT AND CANCELLATION =====

  /**
   * Creates a new task that fails if this task does not complete within the specified duration.
   *
   * <p>This task runs on a new virtual thread, started as the fork of a structured scope, so it
   * sees the caller's {@code ScopedValue} bindings, as a {@link Scope}'s subtasks do: a request's
   * trace id or principal reaches it. The scope is a Java 25 preview API, so a timeout needs {@code
   * --enable-preview} at run time. This task also runs on the caller's bulkhead permits, so a
   * {@code Bulkhead} guard in it that the caller is already inside takes no second permit. When the
   * time runs out, this task is interrupted, and the new task fails with a {@link TimeoutException}
   * once it has stopped, so its cleanup has run and it is not left running. A duration of zero or
   * less runs out at once, so the new task fails unless this task has already finished. A task that
   * finishes after the time runs out still fails with the {@code TimeoutException}. A {@code
   * TimeoutException} this task throws itself is reported as the time running out too, with that
   * exception as its cause, so what a nested timeout kept is not lost. Any other failure passes
   * through as thrown.
   *
   * <p>The duration says when this task is cancelled, not when the caller gets control back, as in
   * a {@link Scope} that times out. A task that ignores interruption, or blocks where an interrupt
   * cannot reach it, such as in {@code CompletableFuture.join()}, {@code Lock.lock()} or entering a
   * {@code synchronized} block, holds the failure back until it finishes. So never wait on a
   * timeout while holding a lock or monitor its task needs: the task cannot finish, and the timeout
   * waits for it. To fail at the time limit instead, and leave the interrupted task to stop on its
   * own, time out {@link #detachOnCancel()}: {@code task.detachOnCancel().timeout(duration)}. A
   * detached task does not see the caller's {@code ScopedValue} bindings, so bind again inside it
   * what it reads.
   *
   * <p>An interrupt of the thread waiting for the result is passed on to this task in the same way:
   * the new task waits for it to stop, then throws the {@link InterruptedException} whatever this
   * task returns.
   *
   * <p>Either way, a failure this task throws while it stops, such as a failed rollback, is added
   * to the new task's exception as suppressed. An {@code InterruptedException} that echoes the
   * cancellation contributes its own suppressed failures, including those a nested timeout kept.
   * This also applies through nested {@link VTaskExecutionException} wrappers.
   *
   * <p>If cancellation stops a retry between attempts, the last attempt's failure is kept as
   * suppressed. The timeout drops the {@code RetryExhaustedException} report, including its attempt
   * count and interruption message. An interrupted wait for a bulkhead permit counts as part of the
   * cancellation. Any failures suppressed on the reports from those waits are kept as well.
   *
   * <p>A {@link Resource} clears the interrupt status before a release that follows a use that
   * returned, so the interrupt reaches that release only if it lands while the release runs. A
   * further interrupt while the new task waits sets the interrupt status again and the wait
   * continues.
   *
   * @param duration The time after which this task is cancelled. Must not be null.
   * @return A new {@code VTask<A>} with timeout behaviour. Never null.
   * @throws NullPointerException if {@code duration} is null.
   */
  default VTask<A> timeout(Duration duration) {
    Objects.requireNonNull(duration, "duration cannot be null");
    return () -> {
      CompletableFuture<A> outcome = new CompletableFuture<>();
      // The caller waits until this task has stopped, so it runs on the caller's bulkhead permits
      HeldPermits.HandOff handOff = HeldPermits.handOff();
      InterruptedWaitReports reports = new InterruptedWaitReports();
      // A fork of a structured scope sees the caller's ScopedValue bindings; the scope only starts
      // the thread and waits for it to end, while this task times and cancels it
      try (BoundThread forked =
          BoundThread.start(
              completing(() -> reports.within(() -> handOff.run(this::execute)), outcome))) {
        Thread running = forked.thread();
        try {
          return outcome.get(TimeUnit.NANOSECONDS.convert(duration), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
          throw afterCancelling(
              running, outcome, reports, new TimeoutException("VTask timed out after " + duration));
        } catch (ExecutionException e) {
          if (e.getCause() instanceof TimeoutException own) {
            TimeoutException expired = new TimeoutException("VTask timed out after " + duration);
            expired.initCause(own);
            throw expired;
          }
          throw e.getCause();
        } catch (InterruptedException e) {
          throw afterCancelling(running, outcome, reports, e);
        }
      }
    };
  }

  /**
   * Creates a new task that runs this one and gives up on it when cancelled, rather than wait for
   * it to stop.
   *
   * <p>This task runs on a new virtual thread, which does not see the caller's {@code ScopedValue}
   * bindings, since it may run on after the caller has left them. The new task waits for its result
   * or failure, which passes through as thrown. When the thread waiting is interrupted, by a {@link
   * #timeout}, a {@link Scope} or anything else, this task is interrupted too, and the new task
   * throws the {@link InterruptedException} at once. This task then stops on its own, and anything
   * it returns or throws after that goes unreported.
   *
   * <p>Use it where a cancellation must take effect on time even if this task cannot stop at once,
   * such as a call that blocks where an interrupt cannot reach it. Apply it inside what cancels:
   * under {@code task.detachOnCancel().timeout(duration)} the failure arrives when the time runs
   * out, and under {@code breaker.protect(task.detachOnCancel())} a call slower than the breaker's
   * {@code callTimeout} counts as a failure then, so the breaker can open. The other order, {@code
   * task.timeout(duration).detachOnCancel()}, changes nothing for that timeout.
   *
   * <p>The task may still be running once the caller has moved on, so detach only work whose
   * leftovers are harmless: a task that holds a resource, or whose effect someone must see, should
   * stop when interrupted instead. A bulkhead around a detached task gives its permit back when the
   * task is cancelled, so the leftover no longer counts against the bulkhead's limit, and each
   * retry after a timeout can leave one more running. Where the limit must hold, detach the
   * protected task instead: {@code bulkhead.protect(task).detachOnCancel()}. Since this task may
   * run on beside the caller, its guard takes a permit of its own, even where the caller holds one
   * of the same bulkhead, unlike a guard under {@link #timeout}. So under a caller that holds that
   * bulkhead's last permit, it waits the bulkhead's {@code waitTimeout} and fails with {@code
   * BulkheadFullException}: guard the detached task, not the caller as well.
   *
   * @return A new {@code VTask<A>} that stops waiting for this task when cancelled. Never null.
   */
  default VTask<A> detachOnCancel() {
    return () -> {
      CompletableFuture<A> outcome = new CompletableFuture<>();
      Thread running = startCompleting(this, outcome);
      try {
        return outcome.get();
      } catch (ExecutionException e) {
        throw e.getCause();
      } catch (InterruptedException e) {
        running.interrupt();
        throw e;
      }
    };
  }

  /** Starts {@code task} on a new virtual thread that completes {@code outcome} with its result. */
  private static <A> Thread startCompleting(VTask<A> task, CompletableFuture<A> outcome) {
    return Thread.ofVirtual().start(completing(task, outcome));
  }

  /** Runs {@code task} and completes {@code outcome} with its result or its failure. */
  private static <A> Runnable completing(VTask<A> task, CompletableFuture<A> outcome) {
    return () -> {
      try {
        outcome.complete(task.execute());
      } catch (Throwable t) {
        // get() removes exactly this layer, so the task's own exception arrives as is
        outcome.completeExceptionally(new CompletionException(t));
      }
    };
  }

  /**
   * Interrupts the thread running a task, waits for the task to stop, and returns {@code failure}
   * with what the task threw meanwhile, such as a failed rollback, added as suppressed. The wait
   * ignores further interrupts, and sets the interrupt status again for one that arrives.
   */
  private static <X extends Throwable> X afterCancelling(
      Thread running, CompletableFuture<?> outcome, InterruptedWaitReports reports, X failure) {
    reports.beginCancellation();
    running.interrupt();
    outcome
        .handle((value, thrown) -> Optional.ofNullable(thrown).map(Throwable::getCause))
        .join()
        .stream()
        .flatMap(late -> keptFrom(late, reports))
        .forEach(late -> Cleanup.suppress(failure, late));
    return failure;
  }

  /** Keeps actual failures from a task as it stops, including those on a cancellation report. */
  private static Stream<Throwable> keptFrom(Throwable late, InterruptedWaitReports reports) {
    Stream.Builder<Throwable> failures = Stream.builder();
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>(1));
    @Nullable Throwable cause = late;
    while (cause instanceof VTaskExecutionException wrapper) {
      if (!seen.add(wrapper)) {
        return Stream.of(late);
      }
      Arrays.stream(wrapper.getSuppressed()).forEach(failures);
      cause = wrapper.getCause();
    }
    return switch (cause) {
      case InterruptedException echo -> {
        Arrays.stream(echo.getSuppressed()).forEach(failures);
        yield failures.build();
      }
      case Throwable report when reports.contains(report) -> {
        Stream.ofNullable(report.getCause()).forEach(failures);
        Arrays.stream(report.getSuppressed()).forEach(failures);
        yield failures.build();
      }
      case null, default -> Stream.of(late);
    };
  }

  // ===== MEMOISATION =====

  /**
   * Returns a task that gives a memoised form of this task: one whose runs share a single result,
   * so this task runs once, and every run after that gives the value it gave.
   *
   * <p>Making the cache is itself an effect, as creating a {@link Ref} is. The outer task makes the
   * cache, and the inner one, the memoised task, reads it. Each run of the outer task makes a new
   * cache, so a program built once and run many times, such as once for each request, computes the
   * value afresh on each run, and never gives one run a value that another computed.
   *
   * <pre>{@code
   * VTask<Report> report =
   *     fetchToken.memoize().flatMap(token ->
   *         Par.map2(
   *             token.flatMap(orders::recent),
   *             token.flatMap(orders::pending),
   *             Report::new));
   * }</pre>
   *
   * <p>The token is fetched once, however many branches read it. Share the memoised task, {@code
   * token} here, between the branches: flattening it at once, as {@code memoize().flatMap(t -> t)},
   * makes a new cache on every run and caches nothing.
   *
   * <p>For a value that lasts as long as a service does, make the cache at the boundary, in a
   * {@code final} field: {@code final VTask<Config> config = loadConfig.memoize().run();}. That
   * {@code run()} makes the cache, not the value: the first run of {@code config} loads it. A
   * memoised value never expires, so keep one that does, such as a token, in a {@link Ref} beside
   * its expiry instead.
   *
   * <p>The first run of the memoised task runs this task. Runs that start while it is running wait
   * for it, parking their threads, and each run after it gives the cached value. Every run gives
   * the same object, so make it an immutable one. A task that runs its own memoised form, on its
   * own thread or another, waits for itself, and waits until it is interrupted.
   *
   * <p><b>A failure is not cached.</b> If the run fails, the runs waiting on it fail with the same
   * exception, and the next run tries again. An effect may fail only for a moment, as on a network
   * error, and a cached failure would outlast it, so a retry around a memoised task would never
   * succeed. To keep a failure as well, as for a lookup that fails the same way every time, memoise
   * a task that gives it as a value, and let a cancellation through, so that a cancelled run is
   * still handed over: an {@code InterruptedException}, one the task wrapped in an exception of its
   * own, or any failure while the thread is interrupted. A task that wraps its interrupt more than
   * once needs its causes followed further.
   *
   * <pre>{@code
   * VTask<VTask<Try<Product>>> product =
   *     lookUpProduct
   *         .map(Try::success)
   *         .recoverWith(e -> e instanceof InterruptedException
   *                 || e.getCause() instanceof InterruptedException
   *                 || Thread.currentThread().isInterrupted()
   *             ? VTask.fail(e)
   *             : VTask.succeed(Try.failure(e)))
   *         .memoize();
   * }</pre>
   *
   * <p>A {@link org.higherkindedj.hkt.lazy.Lazy} does cache a failure, as its computation is pure,
   * so running it again would fail again. It does not cache running out of memory or stack, or a
   * run that counts as cancelled by the rule below.
   *
   * <p><b>Cancellation.</b> A run that is waiting and is interrupted stops waiting and fails with
   * an {@link InterruptedException}, and the run it waited on carries on. If the run computing the
   * value is cancelled, a run waiting on it takes the work over, so no run fails with an interrupt
   * that was not its own. A run that fails counts as cancelled when its thread is interrupted, or
   * when the failure is an {@code InterruptedException} or is caused by one. A failure caused by
   * one counts even when nothing interrupted the run, so then each waiting run tries in turn.
   *
   * @return a task that gives a memoised form of this task. Never null.
   * @see Ref
   * @see Promise
   */
  default VTask<VTask<A>> memoize() {
    return Memo.of(this);
  }

  // ===== ERROR HANDLING =====

  /**
   * Recovers from a failure by applying the given function to the exception.
   *
   * @param recoveryFunction A function that produces a recovery value from the exception. Must not
   *     be null, and must not return null: a null result fails the task with a {@link
   *     NullPointerException}.
   * @return A new {@code VTask<A>} that recovers from failures. Never null.
   * @throws NullPointerException if {@code recoveryFunction} is null.
   */
  default VTask<A> recover(Function<? super Throwable, ? extends A> recoveryFunction) {
    Validation.function().require(recoveryFunction, "recoveryFunction", RECOVER);
    return () -> {
      try {
        return this.execute();
      } catch (Throwable t) {
        return Objects.requireNonNull(
            recoveryFunction.apply(t), "recoveryFunction must not return null");
      }
    };
  }

  /**
   * Recovers from a failure by applying the given function to produce a new task.
   *
   * @param recoveryFunction A function that produces a recovery task from the exception. Must not
   *     be null.
   * @return A new {@code VTask<A>} that recovers from failures. Never null.
   * @throws NullPointerException if {@code recoveryFunction} is null.
   */
  default VTask<A> recoverWith(Function<? super Throwable, ? extends VTask<A>> recoveryFunction) {
    Validation.function().require(recoveryFunction, "recoveryFunction", RECOVER_WITH);
    return () -> {
      try {
        return this.execute();
      } catch (Throwable t) {
        VTask<A> recovery = recoveryFunction.apply(t);
        Validation.function().requireNonNullResult(recovery, "recoveryFunction", RECOVER_WITH);
        return recovery.execute();
      }
    };
  }

  /**
   * Transforms the error of a failed task using the given function.
   *
   * @param f A function that transforms the exception. Must not be null.
   * @return A new {@code VTask<A>} with the transformed error. Never null.
   * @throws NullPointerException if {@code f} is null.
   */
  default VTask<A> mapError(Function<? super Throwable, ? extends Throwable> f) {
    Validation.function().require(f, "f", MAP_ERROR);
    return () -> {
      try {
        return this.execute();
      } catch (Throwable t) {
        throw f.apply(t);
      }
    };
  }

  /**
   * Discards the result of this task, replacing it with {@link Unit}.
   *
   * @return A new {@code VTask<Unit>} that performs the same effect but returns {@link
   *     Unit#INSTANCE}. Never null.
   */
  default VTask<Unit> asUnit() {
    return this.map(_ -> Unit.INSTANCE);
  }
}
