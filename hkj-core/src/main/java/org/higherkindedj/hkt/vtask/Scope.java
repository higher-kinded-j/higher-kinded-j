// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * A fluent builder for structured concurrent computations.
 *
 * <p>Scope provides a functional interface for structured concurrency with HKJ's effect types. It
 * enables forking multiple subtasks, joining their results, and handling errors functionally.
 *
 * <h2>Basic Usage</h2>
 *
 * <pre>{@code
 * // Fork multiple tasks and wait for all to succeed
 * VTask<List<String>> result = Scope.<String>allSucceed()
 *     .fork(VTask.of(() -> fetchUser(id)))
 *     .fork(VTask.of(() -> fetchProfile(id)))
 *     .join();
 *
 * // Race tasks - first to succeed wins
 * VTask<String> fastest = Scope.<String>anySucceed()
 *     .fork(fetchFromServerA())
 *     .fork(fetchFromServerB())
 *     .join();
 *
 * // Accumulate all errors (doesn't fail-fast)
 * VTask<Validated<List<Error>, List<User>>> validated = Scope.<Error, User>accumulating(Error::from)
 *     .fork(validateUser(user1))
 *     .fork(validateUser(user2))
 *     .fork(validateUser(user3))
 *     .join();
 * }</pre>
 *
 * <h2>Timeout Support</h2>
 *
 * <pre>{@code
 * VTask<List<String>> withTimeout = Scope.<String>allSucceed()
 *     .timeout(Duration.ofSeconds(5))
 *     .fork(slowTask1())
 *     .fork(slowTask2())
 *     .join();
 * }</pre>
 *
 * <h2>Cancelled-task cleanup failures</h2>
 *
 * <p>When a task is cancelled and its cleanup throws, that cleanup failure is carried as a
 * suppressed exception on the failure the run throws. A run that succeeds still returns its value;
 * a loser's cleanup failure is dropped when the run has a decided result (as in {@code race} or
 * {@code Scope.anySucceed()}).
 *
 * <h2>Running a Scope Again</h2>
 *
 * <p>A {@code Scope} is a description. Each run of the {@link VTask} that {@link #join()} returns
 * opens a scope of its own, with a new joiner from the {@link ScopeJoiner}. So a {@code Scope} can
 * be run again, retried, or run from several threads at once, and each run joins only the subtasks
 * it forked.
 *
 * <h2>Engines</h2>
 *
 * <p>A scope runs on the {@link ScopeEngine} in use: by default one virtual thread for each
 * subtask, on final Java API. {@link ScopeJoiner} says how to run it on JDK 25's preview {@code
 * StructuredTaskScope}.
 *
 * @param <T> the type of values produced by subtasks
 * @param <R> the type of the final result after joining
 * @see ScopeEngine
 * @see ScopeJoiner
 * @see VTask
 */
public final class Scope<T, R> {

  private final ScopeJoiner<T, R> joiner;
  private final List<VTask<? extends T>> tasks;
  private final @Nullable Duration timeout;
  private final @Nullable String name;

  private Scope(
      ScopeJoiner<T, R> joiner,
      List<VTask<? extends T>> tasks,
      @Nullable Duration timeout,
      @Nullable String name) {
    this.joiner = joiner;
    this.tasks = tasks;
    this.timeout = timeout;
    this.name = name;
  }

  // ==================== Factory Methods ====================

  /**
   * Creates a scope that waits for all subtasks to succeed.
   *
   * <p>If any subtask fails, the entire operation fails with that exception and remaining tasks are
   * cancelled.
   *
   * @param <T> the type of values produced by subtasks
   * @return a new Scope builder configured for all-succeed semantics
   */
  public static <T> Scope<T, List<T>> allSucceed() {
    return new Scope<>(ScopeJoiner.allSucceed(), new ArrayList<>(), null, null);
  }

  /**
   * Creates a scope that returns the first successful result.
   *
   * <p>As soon as any subtask succeeds, its result is returned and other tasks are cancelled. If
   * all fail, the join fails with the first failure.
   *
   * @param <T> the type of values produced by subtasks
   * @return a new Scope builder configured for any-succeed semantics
   */
  public static <T> Scope<T, T> anySucceed() {
    return new Scope<>(ScopeJoiner.anySucceed(), new ArrayList<>(), null, null);
  }

  /**
   * Creates a scope that returns the first completed result (success or failure).
   *
   * <p>As soon as one subtask completes, the others are cancelled: those running are interrupted,
   * and those not yet started never start. The run returns once they have stopped.
   *
   * @param <T> the type of values produced by subtasks
   * @return a new Scope builder configured for first-complete semantics
   */
  public static <T> Scope<T, T> firstComplete() {
    return new Scope<>(ScopeJoiner.firstComplete(), new ArrayList<>(), null, null);
  }

  /**
   * Creates a scope that accumulates errors using {@link Validated}.
   *
   * <p>Unlike fail-fast scopes, this waits for all tasks to complete and collects both successes
   * and failures.
   *
   * @param <E> the error type after mapping
   * @param <T> the type of values produced by subtasks
   * @param errorMapper function to convert exceptions to error type E; must not be null, and must
   *     not return null
   * @return a new Scope builder configured for error accumulation
   * @throws NullPointerException if errorMapper is null
   */
  public static <E, T> Scope<T, Validated<List<E>, List<T>>> accumulating(
      Function<Throwable, E> errorMapper) {
    Objects.requireNonNull(errorMapper, "errorMapper must not be null");
    return new Scope<>(ScopeJoiner.accumulating(errorMapper), new ArrayList<>(), null, null);
  }

  /**
   * Creates a scope with a custom joiner.
   *
   * @param <T> the type of values produced by subtasks
   * @param <R> the type of the final result after joining
   * @param joiner the custom joiner to use; must not be null
   * @return a new Scope builder with the custom joiner
   * @throws NullPointerException if joiner is null
   */
  public static <T, R> Scope<T, R> withJoiner(ScopeJoiner<T, R> joiner) {
    Objects.requireNonNull(joiner, "joiner must not be null");
    return new Scope<>(joiner, new ArrayList<>(), null, null);
  }

  // ==================== Configuration Methods ====================

  /**
   * Sets a timeout for the scope.
   *
   * <p>Each run's timeout starts when it opens its scope. When it expires, unless the joiner has
   * decided the result first, the scope is cancelled: the subtasks still running are interrupted,
   * those not yet started never start, and the run fails with a {@link TimeoutException} once they
   * have stopped. A subtask that ignores interruption holds the run back until it finishes, whether
   * the timeout or the joiner cancelled the scope. A timeout of zero or less expires at once.
   *
   * <p>On the default engine a platform timer thread keeps the timeout, so it fires even while
   * every virtual-thread carrier is busy. The {@code hkj-structured-jdk25} engine keeps two: the
   * JDK's, and one more subtask of the run's scope, and the first to fire cancels the scope.
   *
   * @param timeout the maximum time to wait; must not be null
   * @return a new Scope with the timeout configured
   * @throws NullPointerException if timeout is null
   */
  public Scope<T, R> timeout(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    return new Scope<>(joiner, tasks, timeout, name);
  }

  /**
   * Sets a name for the scope, for monitoring and debugging. On the default engine each subtask's
   * thread is named {@code name/fork-N}. The threads are virtual, so {@code jcmd <pid>
   * Thread.dump_to_file <file>} lists them and {@code jstack} does not. On the {@code
   * hkj-structured-jdk25} engine the scope itself carries the name, which the same command shows
   * with {@code -format=json}.
   *
   * @param name the name for this scope; must not be null
   * @return a new Scope with the name configured
   * @throws NullPointerException if name is null
   */
  public Scope<T, R> named(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return new Scope<>(joiner, tasks, timeout, name);
  }

  // ==================== Fork Methods ====================

  /**
   * Forks a VTask to run as a subtask within this scope.
   *
   * @param task the task to fork; must not be null
   * @return a new Scope with the task added
   * @throws NullPointerException if task is null
   */
  public Scope<T, R> fork(VTask<? extends T> task) {
    Objects.requireNonNull(task, "task must not be null");
    List<VTask<? extends T>> newTasks = new ArrayList<>(tasks);
    newTasks.add(task);
    return new Scope<>(joiner, newTasks, timeout, name);
  }

  /**
   * Forks multiple VTasks to run as subtasks within this scope.
   *
   * @param tasksToFork the tasks to fork; must not be null or contain nulls
   * @return a new Scope with all tasks added
   * @throws NullPointerException if tasksToFork is null or contains null
   */
  public Scope<T, R> forkAll(List<? extends VTask<? extends T>> tasksToFork) {
    Objects.requireNonNull(tasksToFork, "tasksToFork must not be null");
    List<VTask<? extends T>> newTasks = new ArrayList<>(tasks);
    for (VTask<? extends T> task : tasksToFork) {
      newTasks.add(Objects.requireNonNull(task, "tasksToFork must not contain null"));
    }
    return new Scope<>(joiner, newTasks, timeout, name);
  }

  // ==================== Join Methods ====================

  /**
   * Joins all forked tasks and returns the result as a VTask.
   *
   * <p>Each run of the returned VTask will:
   *
   * <ol>
   *   <li>Open a scope with a new joiner from the configured ScopeJoiner, and the configured
   *       timeout and name
   *   <li>Fork all added tasks
   *   <li>Wait for completion according to the joiner's semantics
   *   <li>Return the joined result
   * </ol>
   *
   * <p>The scope is opened on the thread that runs the VTask, so its subtasks see that thread's
   * bindings of each {@link ScopedValue} key registered with {@link ContextPropagation#register};
   * on the {@code hkj-structured-jdk25} engine, every binding. They also hold that thread's value
   * of each thread-local registered with {@link ContextPropagation#registerThreadLocal}.
   *
   * @return a VTask that executes the scope and returns the result
   */
  public VTask<R> join() {
    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      Throwable toThrow = null;
      var scope = ScopeEngine.current().<T, R>open(new OwnExpiry<>(joiner.joiner()), timeout, name);
      try {
        for (VTask<? extends T> task : tasks) {
          scope.fork(recorded(task, failures).asCallable());
        }
        try {
          return scope.join();
        } catch (Throwable t) {
          toThrow = t;
          throw t;
        }
      } catch (SubtaskExpired carried) {
        toThrow = carried.expired;
        throw carried.expired;
      } catch (ScopeEngine.Expired e) {
        TimeoutException timedOut = new TimeoutException("Scope timed out after " + timeout);
        timedOut.initCause(e);
        toThrow = timedOut;
        throw timedOut;
      } finally {
        scope.close();
        if (toThrow != null) {
          carryCancelledFailures(failures, toThrow);
        }
      }
    };
  }

  /**
   * Joins all forked tasks and returns the result wrapped in a {@link Try}. A {@code Success}
   * always holds a value, so a null result gives a {@code Failure} holding a {@link
   * NullPointerException}. An {@link InterruptedException} is held too, with the interrupt status
   * set again, as {@link VTask#runSafe()} does.
   *
   * @return a VTask that executes the scope and returns a Try containing the result or exception
   */
  public VTask<Try<R>> joinSafe() {
    return Interrupts.recoverWithAnyFailure(
        join()
            .map(
                r ->
                    Try.success(
                        Objects.requireNonNull(
                            r, "the scope's result is null, and a Success always holds a value"))),
        failure -> VTask.succeed(Try.failure(held(failure))));
  }

  /**
   * Joins all forked tasks and returns the result wrapped in an {@link Either}. A {@code Right}
   * always holds a value, so a null result gives a {@code Left} holding a {@link
   * NullPointerException}. An {@link InterruptedException} is held too, with the interrupt status
   * set again, as {@link #joinSafe()} does.
   *
   * @return a VTask that executes the scope and returns Either.right(result) or
   *     Either.left(exception)
   */
  public VTask<Either<Throwable, R>> joinEither() {
    return Interrupts.recoverWithAnyFailure(
        join()
            .map(
                r ->
                    Either.<Throwable, R>right(
                        Objects.requireNonNull(
                            r, "the scope's result is null, and a Right always holds a value"))),
        failure -> VTask.succeed(Either.left(held(failure))));
  }

  /** A failure to hold as a value, setting the interrupt status again for an interrupt. */
  private static Throwable held(Throwable failure) {
    if (failure instanceof InterruptedException) {
      Thread.currentThread().interrupt();
    }
    return failure;
  }

  /**
   * Wraps {@code task} so that every failure is recorded in {@code failures}, allowing the run to
   * carry cancelled subtasks' cleanup failures as suppressed exceptions.
   */
  private static <A> VTask<A> recorded(VTask<A> task, List<Throwable> failures) {
    return () -> {
      try {
        return task.execute();
      } catch (Throwable t) {
        failures.add(t);
        throw t;
      }
    };
  }

  /**
   * Adds each recorded failure that is not a cancellation echo as suppressed onto {@code primary}.
   * A cancellation echo is an {@link InterruptedException}, bare or wrapped in a {@link
   * VTaskExecutionException}.
   */
  private static void carryCancelledFailures(List<Throwable> failures, Throwable primary) {
    for (Throwable failure : failures) {
      if (!Interrupts.isInterrupt(failure)) {
        Cleanup.suppress(primary, failure);
      }
    }
  }

  /**
   * Joins all forked tasks and returns the result wrapped in a {@link Maybe}.
   *
   * <p>Returns {@code Maybe.just(result)} on success, {@code Maybe.nothing()} on failure. An
   * interrupt is a stop, not a failure, so it passes through rather than becoming {@code Nothing},
   * as {@link VTask#recover} lets one through. {@link #joinSafe()} and {@link #joinEither()} hold
   * one as a value.
   *
   * @return a VTask that executes the scope and returns a Maybe
   */
  public VTask<Maybe<R>> joinMaybe() {
    return join().map(Maybe::just).recover(e -> Maybe.nothing());
  }

  // ==================== Utility Methods ====================

  /**
   * Returns the number of tasks currently forked in this scope.
   *
   * @return the number of forked tasks
   */
  public int taskCount() {
    return tasks.size();
  }

  /**
   * Returns whether this scope has a timeout configured.
   *
   * @return true if a timeout is set
   */
  public boolean hasTimeout() {
    return timeout != null;
  }

  /**
   * Returns the configured timeout, if any.
   *
   * @return Maybe containing the timeout, or nothing if not set
   */
  public Maybe<Duration> getTimeout() {
    return timeout != null ? Maybe.just(timeout) : Maybe.nothing();
  }

  /**
   * Keeps an {@code Expired} that the joiner throws, which is a subtask's own failure, apart from
   * the one the engine throws when this scope's timeout expires.
   *
   * @param joining the joiner that decides
   * @param <T> the type of values produced by subtasks
   * @param <R> the type of the final result after joining
   */
  private record OwnExpiry<T, R>(ScopeEngine.Joiner<T, R> joining)
      implements ScopeEngine.Joiner<T, R> {

    @Override
    public boolean onFork(ScopeEngine.Subtask<? extends T> subtask) {
      return joining.onFork(subtask);
    }

    @Override
    public boolean onComplete(ScopeEngine.Subtask<? extends T> subtask) {
      return joining.onComplete(subtask);
    }

    @Override
    public R result() throws Throwable {
      try {
        return joining.result();
      } catch (ScopeEngine.Expired expired) {
        throw new SubtaskExpired(expired);
      }
    }
  }

  /** Carries a subtask's own {@code Expired} out of the join, to be thrown as it is. */
  private static final class SubtaskExpired extends Exception {
    private static final long serialVersionUID = 1L;

    private final ScopeEngine.Expired expired;

    SubtaskExpired(ScopeEngine.Expired expired) {
      super(null, expired, false, false);
      this.expired = expired;
    }
  }
}
