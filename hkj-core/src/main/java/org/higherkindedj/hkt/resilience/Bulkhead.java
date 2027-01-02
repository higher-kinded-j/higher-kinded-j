// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.util.HeldPermits;
import org.higherkindedj.hkt.util.InterruptedWaitReports;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * A bulkhead that limits the number of concurrent executions of {@link VTask} operations.
 *
 * <p>The bulkhead uses a {@link Semaphore} to enforce a maximum number of concurrent callers to a
 * shared resource. When the limit is reached, additional callers either wait (up to the configured
 * timeout) or are immediately rejected with {@link BulkheadFullException}.
 *
 * <p><b>Relationship to VStreamPar:</b> {@code VStreamPar} handles bounded concurrency for stream
 * pipelines (e.g., "process this stream with at most 4 in-flight elements"). {@code Bulkhead}
 * protects a shared service or resource at the VTask level (e.g., "this database allows at most 10
 * concurrent connections"). A Bulkhead can be used inside VStreamPar processing to share a
 * concurrency limit across multiple streams accessing the same service.
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * Bulkhead dbBulkhead = Bulkhead.withMaxConcurrent(10);
 *
 * VTask<Result> protectedQuery = dbBulkhead.protect(
 *     VTask.of(() -> database.query(sql)));
 * }</pre>
 *
 * @see BulkheadConfig
 * @see BulkheadFullException
 */
public final class Bulkhead {

  private final String name;
  private final BulkheadConfig config;
  private final Semaphore semaphore;
  private final AtomicInteger waitingCount = new AtomicInteger();

  private Bulkhead(String name, BulkheadConfig config) {
    this.name = name;
    this.config = config;
    this.semaphore = new Semaphore(config.maxConcurrent(), config.fairness());
  }

  // ===== Factory Methods =====

  /**
   * Creates a bulkhead with the given configuration.
   *
   * @param config the configuration; must not be null
   * @return a new Bulkhead
   * @throws NullPointerException if config is null
   */
  public static Bulkhead create(BulkheadConfig config) {
    Objects.requireNonNull(config, "config must not be null");
    return new Bulkhead("", config);
  }

  /**
   * Creates a bulkhead with the given name and configuration. The name goes in the message of each
   * {@link BulkheadFullException} it throws, which records no stack trace, so that a rejection in
   * a log says which bulkhead made it.
   *
   * @param name the bulkhead's name; must not be null or blank
   * @param config the configuration; must not be null
   * @return a new Bulkhead
   * @throws NullPointerException if name or config is null
   * @throws IllegalArgumentException if name is blank
   */
  public static Bulkhead create(String name, BulkheadConfig config) {
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(config, "config must not be null");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    return new Bulkhead(name, config);
  }

  /**
   * Creates a bulkhead with the given maximum concurrent executions and default settings for
   * everything else.
   *
   * @param maxConcurrent the maximum number of concurrent executions
   * @return a new Bulkhead
   * @throws IllegalArgumentException if maxConcurrent is less than 1
   */
  public static Bulkhead withMaxConcurrent(int maxConcurrent) {
    return new Bulkhead("", BulkheadConfig.builder().maxConcurrent(maxConcurrent).build());
  }

  // ===== Protection =====

  /**
   * Returns a new {@link VTask} protected by this bulkhead.
   *
   * <p>When the task is executed, it will first acquire a permit from the semaphore. If no permit
   * is available, it waits up to the configured timeout. If the timeout expires or the maximum
   * number of waiters is exceeded, a {@link BulkheadFullException} is thrown. The permit is always
   * released after the task completes (success or failure). A failure of the task passes through as
   * thrown, so a checked exception, such as an {@code IOException} or the {@code
   * InterruptedException} of a cancelled task, is not wrapped.
   *
   * <p>A guard of this bulkhead that a call reaches again while it holds a permit runs on that
   * permit, without waiting. A repository and the service that calls it may each guard one
   * dependency with this bulkhead, as in {@code io.withBulkhead(b).map(f).withBulkhead(b)}, and the
   * call takes one permit. That holds on the call's own thread, which is where a {@link
   * VTask#timeout} runs its task, a {@link CircuitBreaker}'s call timeout included. A thread that
   * runs beside the call takes a permit of its own, so the bulkhead still bounds how many run at
   * once. That covers a thread the call starts, as {@code Par}, {@code Scope}, {@code parEvalMap}
   * and {@link VTask#runAsync} do, and one that runs a task detached with {@link
   * VTask#detachOnCancel}, which a circuit breaker asks for around a call that can hang. The call
   * keeps its own permit while it waits for such a thread. So once calls hold every permit, each of
   * their guarded forks waits {@code waitTimeout} and is turned away, whatever {@code
   * maxConcurrent} is. Guard the forks, not the call that starts them.
   *
   * @param task the task to protect; must not be null
   * @param <A> the result type
   * @return a new VTask protected by this bulkhead
   * @throws NullPointerException if task is null
   */
  public <A> VTask<A> protect(VTask<A> task) {
    Objects.requireNonNull(task, "task must not be null");
    return protectWithTimeout(task, config.waitTimeout());
  }

  /**
   * Returns a new {@link VTask} protected by this bulkhead with a custom wait timeout. It behaves
   * as {@link #protect} describes, waiting up to {@code waitTimeout} for a permit.
   *
   * @param task the task to protect; must not be null
   * @param waitTimeout how long to wait for a permit; must not be null
   * @param <A> the result type
   * @return a new VTask protected by this bulkhead
   * @throws NullPointerException if task or waitTimeout is null
   */
  public <A> VTask<A> protectWithTimeout(VTask<A> task, Duration waitTimeout) {
    Objects.requireNonNull(task, "task must not be null");
    Objects.requireNonNull(waitTimeout, "waitTimeout must not be null");
    return () -> HeldPermits.onPermit(semaphore, () -> acquire(waitTimeout), task::execute);
  }

  /**
   * Takes a permit, waiting up to {@code waitTimeout} for one, or throws {@link
   * BulkheadFullException} when the wait queue is full, the time runs out or the caller is
   * interrupted. A caller that gets a permit at once never joins the queue, so {@code maxWait} does
   * not limit it. With {@code fairness} a free permit goes to the callers in the queue first.
   */
  private void acquire(Duration waitTimeout) {
    try {
      // tryAcquire() would go ahead of the callers a fair semaphore has queued, and would hand a
      // permit to an interrupted caller. The timed form does neither, even with no time to wait.
      if (semaphore.tryAcquire(0, TimeUnit.NANOSECONDS)) {
        return;
      }
      joinQueue();
      try {
        boolean acquired =
            semaphore.tryAcquire(TimeUnit.NANOSECONDS.convert(waitTimeout), TimeUnit.NANOSECONDS);
        if (!acquired) {
          throw new BulkheadFullException(
              config.maxConcurrent(), waitingCount.get() - 1, name, false);
        }
      } finally {
        waitingCount.decrementAndGet();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      // A cancellation rather than a rejection under load: rare, and with no cause to say where
      // it came from, so this one keeps its stack trace
      throw InterruptedWaitReports.record(
          new BulkheadFullException(config.maxConcurrent(), waitingCount.get(), name, true));
    }
  }

  /**
   * Counts the caller as waiting, or throws {@link BulkheadFullException} when {@code maxWait}
   * callers already are.
   */
  private void joinQueue() {
    // Atomically check-and-increment to prevent TOCTOU race on waitingCount.
    // Multiple threads could otherwise pass the check simultaneously and all increment,
    // exceeding the maxWait limit.
    if (config.maxWait() > 0) {
      int observed =
          waitingCount.getAndUpdate(
              cur -> {
                if (cur >= config.maxWait()) {
                  return cur; // Don't increment — will be rejected
                }
                return cur + 1;
              });
      if (observed >= config.maxWait()) {
        throw new BulkheadFullException(config.maxConcurrent(), observed, name, false);
      }
    } else {
      waitingCount.incrementAndGet();
    }
  }

  // ===== Metrics =====

  /**
   * Returns the number of permits currently available.
   *
   * @return the available permits
   */
  public int availablePermits() {
    return semaphore.availablePermits();
  }

  /**
   * Returns the number of callers currently executing within the bulkhead.
   *
   * @return the number of active callers
   */
  public int activeCount() {
    return config.maxConcurrent() - semaphore.availablePermits();
  }
}
