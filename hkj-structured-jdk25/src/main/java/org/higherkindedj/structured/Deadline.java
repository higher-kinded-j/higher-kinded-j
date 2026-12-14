// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import java.time.Duration;
import java.util.concurrent.StructuredTaskScope;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * Keeps a run's timeout as one more subtask of its scope, on a virtual thread, so the timeout fires
 * even when every thread of the common {@code ForkJoinPool}, where the JDK's own timer fires, is
 * blocked. The joiner it wraps never sees the deadline subtask.
 *
 * @param <T> the type of values produced by subtasks
 * @param <R> the type of the final result after joining
 */
@SuppressWarnings("preview") // StructuredTaskScope is a preview API in JDK 25
final class Deadline<T extends @Nullable Object, R extends @Nullable Object>
    implements StructuredTaskScope.Joiner<T, R> {

  private final StructuredTaskScope.Joiner<T, R> joining;
  private final Duration timeout;
  // One for each subtask still running, and one held until the deadline is forked
  private final AtomicInteger outstanding = new AtomicInteger(1);
  // Set and read only on the thread that owns the scope
  private boolean forkingDeadline;
  private volatile StructuredTaskScope.@Nullable Subtask<? extends T> deadline;
  private volatile boolean expired;

  Deadline(StructuredTaskScope.Joiner<T, R> joining, Duration timeout) {
    this.joining = joining;
    this.timeout = timeout;
  }

  Duration timeout() {
    return timeout;
  }

  void fork(StructuredTaskScope<T, R> scope) {
    forkingDeadline = true;
    scope.fork(
        () -> {
          Thread.sleep(timeout);
          return null;
        });
  }

  @Override
  public boolean onFork(StructuredTaskScope.Subtask<? extends T> subtask) {
    if (forkingDeadline) {
      deadline = subtask;
      // When every subtask has already completed, cancel, so the deadline never starts
      return outstanding.decrementAndGet() == 0;
    }
    outstanding.incrementAndGet();
    return joining.onFork(subtask);
  }

  @Override
  public boolean onComplete(StructuredTaskScope.Subtask<? extends T> subtask) {
    if (subtask == deadline) {
      expired = true;
      return true;
    }
    boolean cancel = decide(subtask);
    // The last subtask to complete cancels the deadline
    return outstanding.decrementAndGet() == 0 || cancel;
  }

  // A joiner that throws is reported as the JDK reports it, and still counts the subtask, so
  // the run does not wait out its timeout
  private boolean decide(StructuredTaskScope.Subtask<? extends T> subtask) {
    try {
      return joining.onComplete(subtask);
    } catch (Throwable t) {
      Thread.currentThread()
          .getUncaughtExceptionHandler()
          .uncaughtException(Thread.currentThread(), t);
      return false;
    }
  }

  @Override
  public R result() throws Throwable {
    if (expired) {
      throw new ScopeEngine.Expired();
    }
    return joining.result();
  }
}
