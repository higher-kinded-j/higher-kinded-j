// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.util.InterruptedWaitReports;
import org.jspecify.annotations.Nullable;

/**
 * Runs a task under a time limit on its caller's own thread, as {@link VTask#timeout(Duration)}
 * does. A shared timer interrupts that thread when the time runs out, so no thread is started for
 * the task, and the task sees the caller's {@code ScopedValue} bindings, {@code ThreadLocal}s and
 * bulkhead permits.
 *
 * <p>Two rules keep the timer's interrupt where it belongs. The timer and the end of the task take
 * one lock, so the timer interrupts only a task still running, and a task that ended after the
 * timer fired clears the interrupt it sent: none reaches the caller once the timeout has returned.
 * And each thread keeps the timeouts it is inside in a chain. An inner timeout that clears its own
 * interrupt sets the interrupt again if an enclosing one ran out meanwhile, and arms no timer when
 * an enclosing one runs out no later.
 *
 * <p>An interrupt from anywhere else reaches the task directly, as it would without the timeout.
 * The timeout reports it as an {@link InterruptedException} when it can tell the caller was
 * interrupted: the thread was interrupted already, or still was when the timer fired, which then
 * gives way to it; the task ends with the interrupt status set or throws an {@code
 * InterruptedException}; or an enclosing timeout ran out while the task ran.
 */
final class CallerTimeout {

  /**
   * One timer for every timeout. It hands each expiry to a thread of its own, since sending an
   * interrupt can block: it closes a channel the task is blocked in, which may wait for that I/O.
   */
  static final ScheduledThreadPoolExecutor TIMER = timer();

  /** Starts the thread that sends one expiry's interrupt. */
  private static final ThreadFactory EXPIRY =
      Thread.ofVirtual()
          .name("hkj-vtask-timeout-expiry")
          .inheritInheritableThreadLocals(false)
          .factory();

  /** The timeouts the current thread is inside, innermost first, or null. */
  private static final ThreadLocal<@Nullable Deadline> ENCLOSING = new ThreadLocal<>();

  /** The longest wait counted, about 73 years, so that any two deadlines compare. */
  private static final long LONGEST_WAIT = Long.MAX_VALUE >> 2;

  private CallerTimeout() {}

  private static ScheduledThreadPoolExecutor timer() {
    // Whichever caller times out first starts the thread: it takes none of that caller's
    // inheritable values, class loader or priority
    ThreadFactory platform =
        Thread.ofPlatform()
            .daemon()
            .name("hkj-vtask-timeout")
            .priority(Thread.NORM_PRIORITY)
            .inheritInheritableThreadLocals(false)
            .factory();
    ClassLoader library = CallerTimeout.class.getClassLoader();
    ScheduledThreadPoolExecutor timer =
        new ScheduledThreadPoolExecutor(
            1,
            runnable -> {
              Thread thread = platform.newThread(runnable);
              thread.setContextClassLoader(library);
              return thread;
            });
    // A task that ends in time takes its alarm out of the queue, rather than leave it to fire
    timer.setRemoveOnCancelPolicy(true);
    return timer;
  }

  /**
   * Runs {@code task} on the current thread, interrupting it once {@code duration} has passed.
   *
   * @param task the task to run
   * @param duration the time after which the task is interrupted
   * @param <A> the type of the task's result
   * @return the task's result, if it ended in time
   * @throws Throwable a {@link TimeoutException} once the time has run out and the task has
   *     stopped, an {@link InterruptedException} if the caller was interrupted, or the task's own
   *     failure
   */
  static <A> A run(VTask<A> task, Duration duration) throws Throwable {
    Deadline deadline = Deadline.start(duration);
    ENCLOSING.set(deadline);
    A value;
    try {
      value = deadline.reports.within(task::execute);
    } catch (Throwable failure) {
      throw deadline.ended(failure);
    } finally {
      restore(deadline.enclosing);
    }
    @Nullable Throwable refused = deadline.ended(null);
    if (refused != null) {
      throw refused;
    }
    return value;
  }

  private static void restore(@Nullable Deadline enclosing) {
    if (enclosing == null) {
      ENCLOSING.remove();
    } else {
      ENCLOSING.set(enclosing);
    }
  }

  /** How many timeouts in {@code chain} have run out, their interrupts sent. */
  private static int ranOut(@Nullable Deadline chain) {
    int count = 0;
    for (Deadline timeout = chain; timeout != null; timeout = timeout.enclosing) {
      if (timeout.hasRunOut()) {
        count++;
      }
    }
    return count;
  }

  /** Whether a timeout in {@code chain} has a timer still to fire, at {@code due} or earlier. */
  private static boolean runsOutBy(@Nullable Deadline chain, long due) {
    for (Deadline timeout = chain; timeout != null; timeout = timeout.enclosing) {
      if (timeout.alarm != null && timeout.state == Deadline.RUNNING && timeout.due - due <= 0) {
        return true;
      }
    }
    return false;
  }

  /** One run of a timed task: its timer, and what the caller's thread was doing when it began. */
  private static final class Deadline implements Runnable {
    static final int RUNNING = 0;
    static final int FIRED = 1;
    static final int DONE = 2;

    final Thread caller = Thread.currentThread();
    final InterruptedWaitReports reports = InterruptedWaitReports.forTimedTask();
    final @Nullable Deadline enclosing = ENCLOSING.get();
    final Duration duration;
    final long due;
    // Counted before the interrupt status is read, so an enclosing timeout that runs out between
    // the two shows in one or the other
    final int ranOutOnEntry = ranOut(enclosing);
    // A caller interrupted already cancels at once: the task stops on that interrupt alone
    final boolean interruptedOnEntry = caller.isInterrupted();

    /** Written under this object's lock; a nested timeout reads it without, to choose a timer. */
    volatile int state = RUNNING;

    /** The armed timer, or null when this run arms none. Touched only on the caller's thread. */
    @Nullable ScheduledFuture<?> alarm;

    /** Whether an interrupt from elsewhere was pending when the timer fired; set under the lock. */
    boolean interruptPendingAtExpiry;

    private Deadline(Duration duration, long wait) {
      this.duration = duration;
      this.due = System.nanoTime() + wait;
    }

    static Deadline start(Duration duration) {
      long wait = Math.min(TimeUnit.NANOSECONDS.convert(duration), LONGEST_WAIT);
      Deadline deadline = new Deadline(duration, wait);
      if (!deadline.interruptedOnEntry) {
        if (wait <= 0) {
          // The time has run out already: the task runs interrupted
          deadline.expire();
        } else if (!runsOutBy(deadline.enclosing, deadline.due)) {
          deadline.alarm = TIMER.schedule(deadline, wait, TimeUnit.NANOSECONDS);
        }
      }
      return deadline;
    }

    /**
     * The timer fires: a thread of its own sends the interrupt, so a slow one holds up no other.
     */
    @Override
    public void run() {
      EXPIRY.newThread(this::expire).start();
    }

    /** The time has run out: interrupts the task, unless it has ended. */
    private void expire() {
      settle(true);
    }

    /** Ends the run: true if the task ended in time, false if the timer fired first. */
    private boolean finish() {
      if (!settle(false)) {
        return false;
      }
      if (alarm != null) {
        alarm.cancel(false);
      }
      return true;
    }

    /**
     * Whether the timer has fired. Read under the lock, so a timer still sending its interrupt is
     * waited for: a nested timeout that has just cleared the interrupt status then sees it.
     */
    private synchronized boolean hasRunOut() {
      return state == FIRED;
    }

    /**
     * Settles a running deadline, as run out or as ended in time, and returns false if it was
     * settled already. The timer and the task's end take this lock, so the timer interrupts only a
     * task still running, and the task that ends after it sees the interrupt delivered.
     */
    private synchronized boolean settle(boolean ranOut) {
      if (state != RUNNING) {
        return false;
      }
      if (ranOut) {
        interruptPendingAtExpiry = caller.isInterrupted();
        reports.beginCancellation();
        caller.interrupt();
        state = FIRED;
      } else {
        state = DONE;
      }
      return true;
    }

    /**
     * What the timeout throws once the task has ended, with {@code failure} or with a value when it
     * is null; null to return the value.
     */
    @Nullable Throwable ended(@Nullable Throwable failure) {
      boolean inTime = finish();
      boolean statusSet = Thread.interrupted();
      boolean enclosingRanOut = ranOut(enclosing) > ranOutOnEntry;
      if (!inTime) {
        if (interruptPendingAtExpiry) {
          // The caller was interrupted first, and the task had not yet taken the interrupt
          return kept(new InterruptedException(), failure);
        }
        if (enclosingRanOut) {
          // That timeout's interrupt was cleared with this one's, or used up by the task
          caller.interrupt();
        }
        return kept(new TimeoutException("VTask timed out after " + duration), failure);
      }
      if (interruptedOnEntry || statusSet || enclosingRanOut || isCancellation(failure)) {
        // The caller was interrupted, and the task with it, since it runs on the caller's thread
        return failure instanceof InterruptedException interrupted
            ? interrupted
            : kept(new InterruptedException(), failure);
      }
      if (failure instanceof TimeoutException own) {
        TimeoutException expired = new TimeoutException("VTask timed out after " + duration);
        expired.initCause(own);
        return expired;
      }
      return failure;
    }

    /** {@code primary}, with what {@code failure} holds that is not an echo of the cancellation. */
    private <X extends Throwable> X kept(X primary, @Nullable Throwable failure) {
      if (failure != null) {
        keptFrom(failure, reports).forEach(late -> Cleanup.suppress(primary, late));
      }
      return primary;
    }
  }

  /** Whether {@code failure} is an {@link InterruptedException}, under any task wrappers. */
  private static boolean isCancellation(@Nullable Throwable failure) {
    if (!(failure instanceof VTaskExecutionException)) {
      return failure instanceof InterruptedException;
    }
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>(1));
    @Nullable Throwable cause = failure;
    while (cause instanceof VTaskExecutionException wrapper && seen.add(wrapper)) {
      cause = wrapper.getCause();
    }
    return cause instanceof InterruptedException;
  }

  /** Keeps actual failures from a task as it stops, including those on a cancellation report. */
  private static Stream<Throwable> keptFrom(Throwable late, InterruptedWaitReports reports) {
    Stream.Builder<Throwable> failures = Stream.builder();
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>(1));
    @Nullable Throwable cause = late;
    while (cause instanceof VTaskExecutionException wrapper) {
      if (!seen.add(wrapper)) {
        return Stream.of(late);
      }
      Arrays.stream(wrapper.getSuppressed()).forEach(failures);
      cause = wrapper.getCause();
    }
    return switch (cause) {
      case InterruptedException echo -> {
        Arrays.stream(echo.getSuppressed()).forEach(failures);
        yield failures.build();
      }
      case Throwable report when reports.contains(report) -> {
        Stream.ofNullable(report.getCause()).forEach(failures);
        Arrays.stream(report.getSuppressed()).forEach(failures);
        yield failures.build();
      }
      case null, default -> Stream.of(late);
    };
  }
}
