// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Expired;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Status;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;

/**
 * A group whose subtasks each run on a virtual thread of their own.
 *
 * @param <T> the type of values the subtasks produce
 * @param <R> the type of the joined result
 */
final class VirtualThreadGroup<T extends @Nullable Object, R extends @Nullable Object>
    implements ScopeEngine.Group<T, R> {

  // Subtasks that do little finish within a few microseconds of being forked. Spinning that long
  // before parking spares the owner a park and a wake-up, which cost more than the subtasks do.
  private static final int JOIN_SPINS = 200;

  // A group is open until its joiner or its owner cancels it, or its timeout expires it
  private static final int OPEN = 0;
  private static final int CANCELLED = 1;
  private static final int EXPIRED = 2;

  // Starts a subtask's thread, when its group has no name
  private static final ThreadFactory UNNAMED = Thread.ofVirtual().factory();

  // Whichever caller's timeout starts the timer's thread, the thread takes none of that caller's
  // inheritable values, class loader or priority
  private static final ThreadFactory TIMER_PLATFORM =
      Thread.ofPlatform()
          .daemon()
          .name("hkj-scope-timer")
          .priority(Thread.NORM_PRIORITY)
          .inheritInheritableThreadLocals(false)
          .factory();

  // Package-private for testing
  static Thread timerThread(Runnable runnable) {
    Thread thread = Objects.requireNonNull(TIMER_PLATFORM.newThread(runnable));
    thread.setContextClassLoader(VirtualThreadGroup.class.getClassLoader());
    return thread;
  }

  private static ScheduledThreadPoolExecutor timer() {
    ScheduledThreadPoolExecutor executor =
        new ScheduledThreadPoolExecutor(1, VirtualThreadGroup::timerThread);
    executor.setRemoveOnCancelPolicy(true);
    // With no timeout pending the thread ends, so it does not outlive a library that is unloaded
    executor.setKeepAliveTime(10, TimeUnit.SECONDS);
    executor.allowCoreThreadTimeOut(true);
    return executor;
  }

  // A platform thread keeps the timeouts, so one fires even while every carrier is busy
  private static final ScheduledThreadPoolExecutor TIMER = timer();

  private final Joiner<? super T, ? extends R> joiner;
  private final Thread owner = Thread.currentThread();
  private final ThreadFactory threads;
  // The subtasks still running: added by the owner, removed by each as it ends, and read by
  // whoever stops the group, all holding its monitor
  private final List<Fork<? extends T>> forks = new ArrayList<>();
  private final AtomicInteger running = new AtomicInteger();
  private final AtomicInteger state = new AtomicInteger(OPEN);
  // Owner only
  private boolean joined;
  private boolean closed;
  private @Nullable ScheduledFuture<?> timer;

  VirtualThreadGroup(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
    this(
        joiner,
        timeout,
        name == null ? UNNAMED : Thread.ofVirtual().name(name + "/fork-", 1).factory());
  }

  // Package-private for testing with threads of the test's own
  VirtualThreadGroup(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, ThreadFactory threads) {
    this.joiner = joiner;
    this.threads = threads;
    if (timeout != null) {
      if (timeout.isZero() || timeout.isNegative()) {
        state.set(EXPIRED);
      } else {
        // convert saturates, where toNanos overflows past about 292 years
        timer =
            TIMER.schedule(
                () -> stop(EXPIRED), TimeUnit.NANOSECONDS.convert(timeout), TimeUnit.NANOSECONDS);
      }
    }
  }

  @Override
  public <U extends T> Subtask<U> fork(Callable<? extends U> task) {
    ensureOwner();
    if (joined || closed) {
      throw new IllegalStateException("the group is already joined or closed");
    }
    Fork<U> fork = new Fork<>(ContextPropagation.carrying(task));
    if (joiner.onFork(fork)) {
      stop(CANCELLED);
    }
    boolean starting = false;
    synchronized (forks) {
      if (state.get() == OPEN) {
        fork.thread = Objects.requireNonNull(threads.newThread(fork), "the factory gave no thread");
        running.incrementAndGet();
        forks.add(fork);
        starting = true;
      }
    }
    if (starting) {
      try {
        fork.thread.start();
      } catch (Throwable notStarted) {
        // No thread will ever report this fork ended, so it is taken back before the failure goes
        // on
        synchronized (forks) {
          forks.remove(fork);
        }
        running.decrementAndGet();
        throw notStarted;
      }
    }
    return fork;
  }

  @Override
  public R join() throws Throwable {
    ensureOwner();
    if (joined || closed) {
      throw new IllegalStateException("the group is already joined or closed");
    }
    joined = true;
    for (int spins = 0; spins < JOIN_SPINS && running.get() > 0; spins++) {
      Thread.onSpinWait();
    }
    while (running.get() > 0 && state.get() == OPEN) {
      LockSupport.park(this);
      if (Thread.interrupted()) {
        stop(CANCELLED);
        throw new InterruptedException();
      }
    }
    if (state.get() == EXPIRED) {
      throw new Expired();
    }
    return joiner.result();
  }

  @Override
  public void close() {
    ensureOwner();
    if (closed) {
      return;
    }
    closed = true;
    stop(CANCELLED);
    ScheduledFuture<?> timing = timer;
    if (timing != null) {
      timing.cancel(false);
    }
    boolean interrupted = false;
    while (running.get() > 0) {
      LockSupport.park(this);
      if (Thread.interrupted()) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  // Moves an open group to the given state, once: whoever gets there first decides whether the
  // group was cancelled or expired, and interrupts the subtasks still running
  private void stop(int to) {
    if (!state.compareAndSet(OPEN, to)) {
      return;
    }
    List<Fork<? extends T>> interrupting;
    synchronized (forks) {
      interrupting = List.copyOf(forks);
    }
    Thread current = Thread.currentThread();
    for (Fork<? extends T> fork : interrupting) {
      // Interrupting a thread that has ended does nothing
      if (fork.thread != current) {
        try {
          fork.thread.interrupt();
        } catch (Throwable t) {
          // An interrupt closes a channel the thread is blocked in, and that close may throw. The
          // other subtasks are still interrupted, and the failure is reported as uncaught.
          // Only a thread that has ended has no handler
          Objects.requireNonNull(current.getUncaughtExceptionHandler())
              .uncaughtException(current, t);
        }
      }
    }
    LockSupport.unpark(owner);
  }

  private void completed(Fork<? extends T> fork) {
    try {
      if (state.get() == OPEN && joiner.onComplete(fork)) {
        stop(CANCELLED);
      }
    } finally {
      // Only the subtasks still running are kept, so a long-lived group does not hold each one
      // it has ever forked
      synchronized (forks) {
        forks.remove(fork);
      }
      if (running.decrementAndGet() == 0) {
        LockSupport.unpark(owner);
      }
    }
  }

  private void ensureOwner() {
    if (Thread.currentThread() != owner) {
      throw new IllegalStateException("only the thread that opened the group may use it");
    }
  }

  private final class Fork<U extends T> implements Subtask<U>, Runnable {
    private final Callable<? extends U> task;

    // Set by the owner, holding the forks' monitor, before the fork joins the list. A fork that
    // never starts has none, and nothing reads it.
    @SuppressWarnings("NullAway.Init") // set after construction, before any read
    private Thread thread;

    private volatile Status status = Status.UNAVAILABLE;
    private volatile @Nullable U value;
    private volatile @Nullable Throwable failure;

    Fork(Callable<? extends U> task) {
      this.task = task;
    }

    @Override
    public void run() {
      try {
        value = task.call();
        status = Status.SUCCESS;
      } catch (Throwable t) {
        failure = t;
        status = Status.FAILED;
      }
      completed(this);
    }

    @Override
    public Status status() {
      return status;
    }

    @Override
    @SuppressWarnings("NullableProblems") // null is a value when U admits it
    public U get() {
      if (status != Status.SUCCESS) {
        throw new IllegalStateException("the subtask has no result: " + status);
      }
      return value;
    }

    @Override
    public Throwable exception() {
      Throwable failed = failure;
      // A fork holds a failure exactly when it failed
      if (failed == null) {
        throw new IllegalStateException("the subtask did not fail: " + status);
      }
      return failed;
    }
  }
}
