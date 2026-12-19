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
 *
 * <p>Application code has no need to call an engine: it forks through {@code Par} and {@code
 * Scope}. This interface is for a module that provides another way to run a group.
 *
 * <h2>Which engine runs</h2>
 *
 * <p>The engine is chosen once, when the first group opens. A provider found through {@link
 * java.util.ServiceLoader} is used, the first when there are several; with none, the default engine
 * gives each subtask a virtual thread, on final Java API. The system property {@code
 * hkj.scope.engine=virtual} keeps the default engine even when another is provided; any other value
 * is ignored.
 *
 * <h2>Providing an engine</h2>
 *
 * <p>Name the implementation in {@code
 * META-INF/services/org.higherkindedj.hkt.vtask.spi.ScopeEngine} for the class path, and in {@code
 * provides ... with} in {@code module-info.java} for the module path. It needs a public constructor
 * with no parameters. The {@code hkj-structured-jdk25} module provides one that runs each group in
 * JDK 25's preview {@code StructuredTaskScope}.
 *
 * <h2>What an engine guarantees</h2>
 *
 * <ul>
 *   <li>Only the thread that opened a group forks into it, joins it and closes it. A call from
 *       another thread is refused with an unchecked exception.
 *   <li>A subtask runs on a thread of its own, and none outlives its group: {@link Group#close()}
 *       returns only when every subtask has stopped.
 *   <li>A group is cancelled when its joiner asks, when its owner is interrupted in {@link
 *       Group#join()}, when its timeout expires, and when it is closed. Cancelling interrupts the
 *       subtasks still running, and no subtask starts afterwards.
 *   <li>A subtask sees the forking thread's binding, at the moment of the fork, of every key
 *       registered with {@link org.higherkindedj.hkt.propagation.ContextPropagation}, and holds the
 *       forking thread's value of every thread-local registered there. An engine forks what {@link
 *       org.higherkindedj.hkt.propagation.ContextPropagation#carrying} gives, which binds those
 *       keys and sets those values, even where its subtasks inherit bindings; an engine may let a
 *       subtask see more.
 * </ul>
 */
public interface ScopeEngine {

  /** What a subtask has come to. */
  enum Status {
    /**
     * The subtask is still running, or was forked into a cancelled group and never started. An
     * engine may also leave here a subtask that ends after its group is cancelled.
     */
    UNAVAILABLE,
    /** The subtask returned a value. */
    SUCCESS,
    /** The subtask threw. */
    FAILED
  }

  /**
   * A forked subtask.
   *
   * @param <T> the type of its value
   */
  interface Subtask<T extends @Nullable Object> {

    /**
     * What the subtask has come to. It can change from {@link Status#UNAVAILABLE} once, when the
     * subtask ends.
     *
     * @return the subtask's status
     */
    Status status();

    /**
     * The value the subtask returned. A joiner may read it in {@link Joiner#onComplete}, and the
     * group's owner once it has joined; an engine may refuse an owner that reads it sooner.
     *
     * @return the value
     * @throws IllegalStateException unless the status is {@link Status#SUCCESS}, or when the owner
     *     reads before it has joined, on an engine that refuses that
     */
    T get();

    /**
     * What the subtask threw. A joiner may read it in {@link Joiner#onComplete}, and the group's
     * owner once it has joined; an engine may refuse an owner that reads it sooner.
     *
     * @return the failure
     * @throws IllegalStateException unless the status is {@link Status#FAILED}, or when the owner
     *     reads before it has joined, on an engine that refuses that
     */
    Throwable exception();
  }

  /**
   * Decides when a group is cancelled, and its result. A joiner holds one group's state, so each
   * group is opened with a joiner of its own. An engine may hand a joiner a different object for
   * one subtask on each call, so compare subtasks with {@code equals}.
   *
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   */
  interface Joiner<T extends @Nullable Object, R extends @Nullable Object> {

    /**
     * Called on the owner's thread for each subtask forked, before it starts, and also when the
     * group is already cancelled, in which case the subtask never starts.
     *
     * @param subtask the subtask, whose status is {@link Status#UNAVAILABLE}
     * @return true to cancel the group
     */
    default boolean onFork(Subtask<? extends T> subtask) {
      return false;
    }

    /**
     * Called on the subtask's own thread when it ends, so calls for different subtasks may overlap.
     * It is not called for a subtask that ends after the group is cancelled.
     *
     * @param subtask the subtask, whose status is {@link Status#SUCCESS} or {@link Status#FAILED}
     * @return true to cancel the group
     */
    default boolean onComplete(Subtask<? extends T> subtask) {
      return false;
    }

    /**
     * The group's result, called once on the owner's thread when {@link Group#join()} stops
     * waiting, unless the join was interrupted or the timeout expired first.
     *
     * @return the result
     * @throws Throwable the failure the join is to throw, as it is
     */
    R result() throws Throwable;

    /**
     * Waits for every subtask, cancelling on the first failure, which the join then throws.
     *
     * @param <T> the type of values the subtasks produce
     * @return a new joiner
     */
    static <T extends @Nullable Object> Joiner<T, @Nullable Void> allSuccessfulOrThrow() {
      AtomicReference<@Nullable Throwable> first = new AtomicReference<>();
      return new Joiner<>() {
        @Override
        public boolean onComplete(Subtask<? extends T> subtask) {
          return subtask.status() == Status.FAILED
              && first.compareAndSet(null, subtask.exception());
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

    /**
     * Waits for every subtask, whatever each comes to.
     *
     * @param <T> the type of values the subtasks produce
     * @return a joiner, which holds no state
     */
    static <T extends @Nullable Object> Joiner<T, @Nullable Void> awaitAll() {
      return () -> null;
    }

    /**
     * The first success cancels the rest; with none, the join throws the first failure, or {@link
     * NoSuchElementException} when no subtask was forked.
     *
     * @param <T> the type of values the subtasks produce
     * @return a new joiner
     */
    static <T extends @Nullable Object> Joiner<T, T> anySuccessfulResultOrThrow() {
      AtomicReference<@Nullable Subtask<? extends T>> success = new AtomicReference<>();
      AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
      return new Joiner<>() {
        @Override
        public boolean onComplete(Subtask<? extends T> subtask) {
          if (subtask.status() == Status.SUCCESS) {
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

  /**
   * Thrown by {@link Group#join()} when the group's own timeout expired before the join returned.
   */
  final class Expired extends TimeoutException {
    private static final long serialVersionUID = 1L;

    /** Creates the exception. */
    public Expired() {
      super("the group's timeout expired");
    }
  }

  /**
   * A group of subtasks that its owner forks, joins and closes. Open one in a try-with-resources
   * statement, so it is closed however the block ends.
   *
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   */
  interface Group<T extends @Nullable Object, R extends @Nullable Object> extends AutoCloseable {

    /**
     * Forks a subtask, which starts on a thread of its own unless the group is cancelled. Fork with
     * the bindings the group was opened in: an engine may refuse a fork made inside a binding added
     * since.
     *
     * @param task what the subtask runs; must not be null
     * @param <U> the type of the subtask's value
     * @return the subtask
     * @throws NullPointerException if {@code task} is null
     * @throws IllegalStateException if the group is joined or closed
     */
    <U extends T> Subtask<U> fork(Callable<? extends U> task);

    /**
     * Waits until every subtask has ended or the group is cancelled, then gives the joiner's
     * result. Call it once.
     *
     * @return the joiner's result
     * @throws Expired if the group's timeout expired before the join gave its result
     * @throws InterruptedException if the owner is interrupted while it waits, which cancels the
     *     group
     * @throws IllegalStateException if the group is joined or closed
     * @throws Throwable what the joiner's {@link Joiner#result()} throws, as it is
     */
    R join() throws Throwable;

    /**
     * Cancels the group and waits for every subtask to stop. An interrupt of the owner does not cut
     * the wait short; it is kept and restored. Closing again does nothing.
     */
    @Override
    void close();
  }

  /**
   * Opens a group, owned by the calling thread.
   *
   * @param joiner the joiner, which no other group has used
   * @param timeout how long the group may run before it is cancelled and its join throws {@link
   *     Expired}, or null for no limit; zero or less expires at once, and starts no subtask
   * @param name a name for the group, which a thread dump shows, or null
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   * @return the group
   */
  <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name);

  /**
   * Opens a group with no timeout and no name.
   *
   * @param joiner the joiner, which no other group has used
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   * @return the group
   */
  default <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
      Joiner<? super T, ? extends R> joiner) {
    return open(joiner, null, null);
  }

  /**
   * Opens a group that fails, and cancels the rest, on the first failure.
   *
   * @param <T> the type of values the subtasks produce
   * @return the group
   */
  default <T extends @Nullable Object> Group<T, @Nullable Void> open() {
    return open(Joiner.<T>allSuccessfulOrThrow(), null, null);
  }

  /**
   * The engine in use: a provided one when there is one, or the virtual-thread engine.
   *
   * @return the engine
   * @throws IllegalStateException on every call, when an engine is provided and cannot be loaded,
   *     as a module built with another JDK's preview features cannot
   */
  static ScopeEngine current() {
    return Engines.current();
  }
}
