// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.StructuredTaskScope;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * Runs each group in a {@link StructuredTaskScope}, so a subtask inherits every {@link ScopedValue}
 * binding of the thread that forks it, registered or not. A subtask also holds the forking thread's
 * value of each thread-local registered with {@link ContextPropagation#registerThreadLocal}, as on
 * the default engine.
 *
 * <p>With this module on the class path or module path, {@code Par}, {@code Scope} and the parallel
 * stream operations use this engine, with no change to the code that calls them. It needs JDK 25
 * and {@code --enable-preview}, at compile time for code that names this module's classes and at
 * run time always: on another JDK, or without the flag, each parallel operation fails with an
 * {@code IllegalStateException} that says so. The system property {@code hkj.scope.engine=virtual}
 * runs the default engine with this module still on the path.
 */
@SuppressWarnings("preview") // StructuredTaskScope is a preview API in JDK 25
public final class StructuredScopeEngine implements ScopeEngine {

  /** Creates the engine; {@link java.util.ServiceLoader} calls this. */
  public StructuredScopeEngine() {}

  @Override
  public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
    return new StructuredGroup<>(joiner, timeout, name);
  }

  private static final class StructuredGroup<T extends @Nullable Object, R extends @Nullable Object>
      implements Group<T, R> {

    private final StructuredTaskScope<T, R> scope;
    private final @Nullable Deadline<T, R> deadline;

    StructuredGroup(
        Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
      StructuredTaskScope.Joiner<T, R> joining = new StructuredJoiners.Adapted<>(joiner);
      // The JDK's timer fires some time after a timeout of zero, so a group given one is opened
      // already spent: it starts no subtask, and its join throws Expired
      boolean spent = timeout != null && (timeout.isZero() || timeout.isNegative());
      this.deadline = timeout == null || spent ? null : new Deadline<>(joining, timeout);
      StructuredTaskScope.Joiner<T, R> deciding =
          spent ? new Spent<>(joining) : deadline == null ? joining : deadline;
      this.scope =
          StructuredTaskScope.open(
              deciding,
              config -> {
                StructuredTaskScope.Configuration configured = config;
                if (deadline != null) {
                  configured = configured.withTimeout(deadline.timeout());
                }
                if (name != null) {
                  configured = configured.withName(name);
                }
                return configured;
              });
    }

    @Override
    public <U extends T> Subtask<U> fork(Callable<? extends U> task) {
      // The JDK passes on every ScopedValue binding but not a plain ThreadLocal, so this forks
      // what carrying gives, as the default engine does. Binding the registered keys again, to
      // the values they already have, measured as a little allocation and no time
      return new StructuredJoiners.Forked<>(scope.fork(ContextPropagation.carrying(task)));
    }

    @Override
    public R join() throws Throwable {
      if (deadline != null) {
        deadline.fork(scope);
      }
      try {
        return scope.join();
      } catch (InterruptedException e) {
        // The JDK's join leaves its subtasks running when the owner is interrupted. A group is
        // cancelled then, and closing is how this scope is cancelled from outside its joiner.
        close();
        throw e;
      } catch (StructuredTaskScope.FailedException e) {
        throw e.getCause();
      } catch (StructuredTaskScope.TimeoutException e) {
        Expired expired = new Expired();
        expired.initCause(e);
        throw expired;
      }
    }

    @Override
    public void close() {
      try {
        scope.close();
      } catch (IllegalStateException neverJoined) {
        // The JDK's scope closes, then objects that its owner forked and did not join. A group
        // may be closed without a join, as when a fork fails to start, so that is not an error
      }
    }
  }

  /**
   * The joiner of a group that had expired when it opened: it tells the joiner it stands for of
   * each fork, cancels the scope so the fork never starts, and fails the join with {@code Expired}.
   *
   * @param joining the joiner the group was opened with
   * @param <T> the type of values produced by subtasks
   * @param <R> the type of the final result after joining
   */
  private record Spent<T extends @Nullable Object, R extends @Nullable Object>(
      StructuredTaskScope.Joiner<T, R> joining) implements StructuredTaskScope.Joiner<T, R> {

    @Override
    public boolean onFork(StructuredTaskScope.Subtask<? extends T> subtask) {
      joining.onFork(subtask);
      return true;
    }

    @Override
    public R result() throws Throwable {
      throw new Expired();
    }
  }
}
