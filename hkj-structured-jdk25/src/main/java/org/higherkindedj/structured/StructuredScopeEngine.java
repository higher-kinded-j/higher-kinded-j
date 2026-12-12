// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.StructuredTaskScope;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * Runs each group in a {@link StructuredTaskScope}, so a subtask inherits every {@link ScopedValue}
 * binding of the thread that forks it, registered or not.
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

  private static final class StructuredGroup<T, R> implements Group<T, R> {

    private final StructuredTaskScope<T, R> scope;
    private final @Nullable Deadline<T, R> deadline;

    StructuredGroup(
        Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
      StructuredTaskScope.Joiner<T, R> joining = new StructuredJoiners.Adapted<>(joiner);
      this.deadline = timeout == null ? null : new Deadline<>(joining, timeout);
      this.scope =
          StructuredTaskScope.open(
              deadline == null ? joining : deadline,
              config -> {
                StructuredTaskScope.Configuration configured = config;
                if (timeout != null) {
                  configured = configured.withTimeout(timeout);
                }
                if (name != null) {
                  configured = configured.withName(name);
                }
                return configured;
              });
    }

    @Override
    public <U extends T> Subtask<U> fork(Callable<? extends U> task) {
      return new StructuredJoiners.Forked<>(scope.fork(task));
    }

    @Override
    public R join() throws Throwable {
      if (deadline != null) {
        deadline.fork(scope);
      }
      try {
        return scope.join();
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
}
