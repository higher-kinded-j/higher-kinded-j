// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.Objects;
import java.util.concurrent.StructuredTaskScope;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * A virtual thread started as the one fork of a structured scope, so that it sees the caller's
 * {@link ScopedValue} bindings, as a {@link Scope}'s subtasks do.
 *
 * <p>The scope does nothing but start the thread and, when closed, wait for it to end: the code
 * that starts it keeps its own handle on the thread, and times, interrupts and waits for it as it
 * would a thread it started itself. Open and close it on the same thread, as a structured scope
 * requires.
 */
@SuppressWarnings("preview")
final class BoundThread implements AutoCloseable {

  private final StructuredTaskScope<Object, Void> scope;
  private final Thread thread;

  private BoundThread(StructuredTaskScope<Object, Void> scope, Thread thread) {
    this.scope = scope;
    this.thread = thread;
  }

  /** Starts {@code body} on a new virtual thread that sees this thread's scoped value bindings. */
  static BoundThread start(Runnable body) {
    AtomicReference<@Nullable Thread> made = new AtomicReference<>();
    StructuredTaskScope<Object, Void> scope =
        StructuredTaskScope.open(
            StructuredTaskScope.Joiner.awaitAll(),
            config ->
                config.withThreadFactory(
                    task -> {
                      Thread thread = Thread.ofVirtual().unstarted(task);
                      made.set(thread);
                      return thread;
                    }));
    scope.fork(body);
    return new BoundThread(scope, Objects.requireNonNull(made.get(), "the scope made no thread"));
  }

  /** The thread running the body. */
  Thread thread() {
    return thread;
  }

  /**
   * Joins and closes the scope, which waits for the thread to end. The wait ignores interrupts, and
   * sets the interrupt status again for one that arrives or was already set.
   */
  @Override
  public void close() {
    boolean interrupted = false;
    try {
      scope.join();
    } catch (InterruptedException _) {
      // Join was attempted, so close may follow; wait for the thread first, or close would
      // interrupt it
      interrupted = true;
      while (true) {
        try {
          thread.join();
          break;
        } catch (InterruptedException _) {
          // Keep waiting; the status is set again once the thread has ended
        }
      }
    } finally {
      scope.close();
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
