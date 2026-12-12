// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
final class VirtualThreadGroup<T, R> implements ScopeEngine.Group<T, R> {

  // A platform thread keeps the timeouts, so one fires even while every carrier is busy
  private static final ScheduledThreadPoolExecutor TIMER = timer();

  private static ScheduledThreadPoolExecutor timer() {
    ScheduledThreadPoolExecutor executor =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("hkj-scope-timer").factory());
    executor.setRemoveOnCancelPolicy(true);
    return executor;
  }

  private static <U> Callable<? extends U> carrying(Callable<? extends U> task) {
    ScopedValue.Carrier carrier = null;
    for (ScopedValue<?> key : ContextPropagation.keys()) {
      if (key.isBound()) {
        carrier = bound(carrier, key);
      }
    }
    if (carrier == null) {
      return task;
    }
    ScopedValue.Carrier carried = carrier;
    return () -> carried.call(task::call);
  }

  private static <V> ScopedValue.Carrier bound(
      ScopedValue.@Nullable Carrier carrier, ScopedValue<V> key) {
    return carrier == null ? ScopedValue.where(key, key.get()) : carrier.where(key, key.get());
  }

  // Subtasks that do little finish within a few microseconds of being forked. Spinning that long
  // before parking spares the owner a park and a wake-up, which cost more than the subtasks do.
  private static final int JOIN_SPINS = 200;

  private final Joiner<? super T, ? extends R> joiner;
  private final Thread owner = Thread.currentThread();
  private final @Nullable String name;
  // Added to by the owner, and read by whoever cancels, both holding its monitor
  private final List<Started> forks = new ArrayList<>();
  private final AtomicInteger running = new AtomicInteger();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private volatile boolean timedOut;
  // Owner only
  private boolean joined;
  private boolean closed;
  private @Nullable ScheduledFuture<?> timer;

  VirtualThreadGroup(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
    this.joiner = joiner;
    this.name = name;
    if (timeout != null) {
      if (timeout.isZero() || timeout.isNegative()) {
        timedOut = true;
        cancelled.set(true);
      } else {
        timer = TIMER.schedule(this::expire, timeout.toNanos(), TimeUnit.NANOSECONDS);
      }
    }
  }

  /** Forks a subtask, which starts unless the group is cancelled. */
  @Override
  public <U extends T> Subtask<U> fork(Callable<? extends U> task) {
    ensureOwner();
    if (joined || closed) {
      throw new IllegalStateException("the group is already joined or closed");
    }
    Fork<U> fork = new Fork<>(carrying(task));
    if (joiner.onFork(fork)) {
      cancel();
    }
    Thread thread = null;
    synchronized (forks) {
      if (!cancelled.get()) {
        running.incrementAndGet();
        thread =
            name == null
                ? Thread.ofVirtual().unstarted(fork)
                : Thread.ofVirtual().name(name + "/fork-" + (forks.size() + 1)).unstarted(fork);
        forks.add(new Started(fork, thread));
      }
    }
    if (thread != null) {
      thread.start();
    }
    return fork;
  }

  /**
   * Waits until every subtask has completed or the group is cancelled, then gives the joiner's
   * result, throwing what the joiner throws.
   */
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
    while (running.get() > 0 && !cancelled.get()) {
      LockSupport.park(this);
      if (Thread.interrupted()) {
        cancel();
        throw new InterruptedException();
      }
    }
    if (timedOut) {
      throw new Expired();
    }
    return joiner.result();
  }

  /** Cancels the group and waits for every subtask to stop. */
  @Override
  public void close() {
    ensureOwner();
    if (closed) {
      return;
    }
    closed = true;
    cancel();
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

  private void cancel() {
    if (!cancelled.compareAndSet(false, true)) {
      return;
    }
    List<Started> interrupting;
    synchronized (forks) {
      interrupting = List.copyOf(forks);
    }
    Thread current = Thread.currentThread();
    for (Started started : interrupting) {
      if (started.thread != current && !started.fork.done) {
        started.thread.interrupt();
      }
    }
    LockSupport.unpark(owner);
  }

  private void expire() {
    if (!cancelled.get()) {
      timedOut = true;
      cancel();
    }
  }

  private void completed(Fork<?> fork) {
    try {
      @SuppressWarnings("unchecked") // the fork produces a U, which is a T
      Subtask<? extends T> subtask = (Subtask<? extends T>) fork;
      if (!cancelled.get() && joiner.onComplete(subtask)) {
        cancel();
      }
    } finally {
      fork.done = true;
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

  // A fork and the thread that runs it
  private final class Started {
    final Fork<?> fork;
    final Thread thread;

    Started(Fork<?> fork, Thread thread) {
      this.fork = fork;
      this.thread = thread;
    }
  }

  private final class Fork<U> implements Subtask<U>, Runnable {
    private final Callable<? extends U> task;
    private volatile boolean done;
    private volatile Status state = Status.UNAVAILABLE;
    private volatile @Nullable U value;
    private volatile @Nullable Throwable failure;

    Fork(Callable<? extends U> task) {
      this.task = task;
    }

    @Override
    public void run() {
      try {
        value = task.call();
        state = Status.SUCCESS;
      } catch (Throwable t) {
        failure = t;
        state = Status.FAILED;
      }
      completed(this);
    }

    @Override
    public Status state() {
      return state;
    }

    @Override
    @SuppressWarnings("NullAway") // a task may return null, which its callers check
    public U get() {
      if (state != Status.SUCCESS) {
        throw new IllegalStateException("the subtask has no result: " + state);
      }
      return value;
    }

    @Override
    public Throwable exception() {
      Throwable failed = failure;
      // A fork holds a failure exactly when it failed
      if (failed == null) {
        throw new IllegalStateException("the subtask did not fail: " + state);
      }
      return failed;
    }
  }
}
