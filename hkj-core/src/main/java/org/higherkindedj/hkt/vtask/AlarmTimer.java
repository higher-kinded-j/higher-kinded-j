// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.lang.invoke.VarHandle;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Runs actions when they come due, on one thread that never waits for a thread that arms or cancels
 * one.
 *
 * <p>A {@link java.util.concurrent.ScheduledThreadPoolExecutor} guards its queue with a lock, which
 * goes to the thread that has waited for it longest. A virtual thread whose turn it is needs a
 * carrier to take it, so while every carrier is busy the timer's own thread waits behind that one,
 * and nothing fires. Here the alarms are in sets that no thread locks.
 *
 * <p>An action holds up those after it, so one that can block should hand its work to another
 * thread.
 */
final class AlarmTimer {

  /** The longest wait counted, about 73 years, so that any two times due compare. */
  static final long LONGEST_WAIT = Long.MAX_VALUE >> 2;

  /** How many sets the alarms are spread over, so that threads arming at once seldom meet. */
  private static final int SETS = 16;

  /** An action, and the {@link System#nanoTime()} it is due at. */
  static final class Alarm {
    // By the difference between the two times, since the clock's values may wrap round
    private static final Comparator<Alarm> SOONEST_FIRST =
        (one, other) ->
            one.due == other.due
                ? Long.compare(one.order, other.order)
                : Long.signum(one.due - other.due);

    private final long due;
    // Tells apart two alarms due at the same time
    private final long order;
    private final Runnable action;
    private final ConcurrentSkipListSet<Alarm> set;

    private Alarm(long due, long order, Runnable action, ConcurrentSkipListSet<Alarm> set) {
      this.due = due;
      this.order = order;
      this.action = action;
      this.set = set;
    }

    /** Forgets this alarm. Its action may still run, if it is coming due as this is called. */
    void cancel() {
      set.remove(this);
    }

    private void run() {
      try {
        action.run();
      } catch (Throwable lost) {
        // The timer's thread has the other alarms to run
      }
    }
  }

  private final List<ConcurrentSkipListSet<Alarm>> sets =
      Stream.generate(() -> new ConcurrentSkipListSet<>(Alarm.SOONEST_FIRST)).limit(SETS).toList();
  private final AtomicLong armed = new AtomicLong();
  private final ThreadFactory threads;

  /** The timer's thread, once an alarm has needed it. */
  private volatile @Nullable Thread thread;

  /** When the thread next wakes by itself, or last did. */
  private volatile long wakesAt;

  /** A timer whose thread {@code threads} makes, when the first alarm is armed. */
  AlarmTimer(ThreadFactory threads) {
    this.threads = threads;
    // Each set has one alarm that is never cancelled, so there is always a first to wait for
    long never = System.nanoTime() + LONGEST_WAIT;
    sets.forEach(set -> add(never, () -> {}, set));
  }

  /**
   * Runs {@code action} on the timer's thread at {@code due}, or as soon after as it is free.
   *
   * @param due the {@link System#nanoTime()} to run it at, at most {@link #LONGEST_WAIT} away
   * @param action what to run
   * @return the alarm, to cancel it by
   */
  Alarm arm(long due, Runnable action) {
    // Before the alarm, so that none is left armed where the thread cannot be started
    Thread timer = started();
    Alarm alarm = add(due, action, sets.get((int) Thread.currentThread().threadId() & (SETS - 1)));
    // This adds an alarm and then reads wakesAt; the timer writes wakesAt and then looks for an
    // alarm. With a fence between the two on each side, one of them sees what the other wrote.
    VarHandle.fullFence();
    if (due - wakesAt < 0) {
      LockSupport.unpark(timer);
    }
    return alarm;
  }

  /** How many alarms are waiting to come due. */
  int waiting() {
    return sets.stream().mapToInt(ConcurrentSkipListSet::size).sum() - SETS;
  }

  private Alarm add(long due, Runnable action, ConcurrentSkipListSet<Alarm> set) {
    Alarm alarm = new Alarm(due, armed.getAndIncrement(), action, set);
    set.add(alarm);
    return alarm;
  }

  private Thread started() {
    Thread running = thread;
    return running == null ? start() : running;
  }

  /** Starts the thread. Only a thread that arms an alarm takes this lock, never the timer's own. */
  private synchronized Thread start() {
    Thread running = thread;
    if (running == null) {
      running = Objects.requireNonNull(threads.newThread(this::keepTime));
      running.start();
      thread = running;
    }
    return running;
  }

  private void keepTime() {
    while (true) {
      Alarm next = soonest();
      long wait = next.due - System.nanoTime();
      if (wait <= 0) {
        next.cancel();
        next.run();
      } else if (wakesAt != next.due) {
        // Then looks again, for an alarm whose caller read wakesAt before this
        wakesAt = next.due;
        VarHandle.fullFence();
      } else {
        // An interrupt left pending would end every wait at once
        Thread.interrupted();
        LockSupport.parkNanos(this, wait);
      }
    }
  }

  private Alarm soonest() {
    Alarm soonest = sets.getFirst().first();
    for (ConcurrentSkipListSet<Alarm> set : sets) {
      Alarm first = set.first();
      if (Alarm.SOONEST_FIRST.compare(first, soonest) < 0) {
        soonest = first;
      }
    }
    return soonest;
  }
}
