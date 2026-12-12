// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Runs the groups of subtasks behind {@code Par}, {@code Scope} and the parallel stream operations.
 * The default engine gives each subtask a virtual thread; a module on the path may provide another
 * through {@link java.util.ServiceLoader}.
 */
public interface ScopeEngine {

  /** What a subtask came to. */
  enum Status {
    UNAVAILABLE,
    SUCCESS,
    FAILED
  }

  /**
   * A forked subtask.
   *
   * @param <T> the type of its value
   */
  interface Subtask<T> {
    Status state();

    T get();

    Throwable exception();
  }

  /**
   * Decides when a group is cancelled, and its result.
   *
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   */
  interface Joiner<T, R> {
    default boolean onFork(Subtask<? extends T> subtask) {
      return false;
    }

    default boolean onComplete(Subtask<? extends T> subtask) {
      return false;
    }

    R result() throws Throwable;

    /** Waits for every subtask, cancelling on the first failure, which the join then throws. */
    static <T> Joiner<T, @Nullable Void> allSuccessfulOrThrow() {
      AtomicReference<@Nullable Throwable> first = new AtomicReference<>();
      return new Joiner<>() {
        @Override
        public boolean onComplete(Subtask<? extends T> subtask) {
          return subtask.state() == Status.FAILED && first.compareAndSet(null, subtask.exception());
        }

        @Override
        public @Nullable Void result() throws Throwable {
          Throwable failure = first.get();
          if (failure != null) {
            throw failure;
          }
          return null;
        }
      };
    }

    /** Waits for every subtask, whatever each comes to. */
    static <T> Joiner<T, @Nullable Void> awaitAll() {
      return () -> null;
    }

    /** The first success cancels the rest; with none, the join throws the first failure. */
    static <T> Joiner<T, T> anySuccessfulResultOrThrow() {
      AtomicReference<@Nullable Subtask<? extends T>> success = new AtomicReference<>();
      AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
      return new Joiner<>() {
        @Override
        public boolean onComplete(Subtask<? extends T> subtask) {
          if (subtask.state() == Status.SUCCESS) {
            return success.compareAndSet(null, subtask);
          }
          failure.compareAndSet(null, subtask.exception());
          return false;
        }

        @Override
        public T result() throws Throwable {
          Subtask<? extends T> won = success.get();
          if (won != null) {
            return won.get();
          }
          Throwable failed = failure.get();
          if (failed != null) {
            throw failed;
          }
          throw new NoSuchElementException("No subtasks completed");
        }
      };
    }
  }

  /** The group's own timeout expired. */
  final class Expired extends TimeoutException {
    private static final long serialVersionUID = 1L;
  }

  /**
   * A group of subtasks that its owner forks, joins and closes. Closing waits for every subtask to
   * stop, so none outlives the group.
   *
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   */
  interface Group<T, R> extends AutoCloseable {

    /** Forks a subtask, which starts unless the group is cancelled. */
    <U extends T> Subtask<U> fork(Callable<? extends U> task);

    /** Forks a subtask that gives no value. */
    @SuppressWarnings({"unchecked", "NullAway"}) // a null result is a value of every type
    default Subtask<@Nullable Void> fork(Runnable task) {
      Callable<T> call =
          () -> {
            task.run();
            return null;
          };
      return (Subtask<@Nullable Void>) (Subtask<?>) this.<T>fork(call);
    }

    /**
     * Waits until every subtask has completed or the group is cancelled, then gives the joiner's
     * result, throwing what the joiner throws, or {@link Expired} when the timeout came first.
     */
    R join() throws Throwable;

    /** Cancels the group and waits for every subtask to stop. */
    @Override
    void close();
  }

  /** Opens a group with a joiner, and a timeout and a name when given. */
  <T, R> Group<T, R> open(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name);

  /** Opens a group with a joiner. */
  default <T, R> Group<T, R> open(Joiner<? super T, ? extends R> joiner) {
    return open(joiner, null, null);
  }

  /** Opens a group that fails, and cancels the rest, on the first failure. */
  default <T> Group<T, @Nullable Void> open() {
    return open(Joiner.<T>allSuccessfulOrThrow(), null, null);
  }

  /** The engine in use: a provided one when there is one, or the virtual-thread engine. */
  static ScopeEngine current() {
    return Engines.current();
  }
}
