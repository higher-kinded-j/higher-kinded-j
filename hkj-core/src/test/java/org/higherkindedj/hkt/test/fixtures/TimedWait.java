// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.test.fixtures;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;

/** Synchronises a cancellation test with a thread's timed wait. */
public final class TimedWait {
  private TimedWait() {}

  /** Waits for the thread to park in its timed wait. */
  public static void awaitTimedWait(Thread worker) {
    await()
        .pollDelay(Duration.ZERO)
        .pollInterval(Duration.ofMillis(1))
        .atMost(Duration.ofSeconds(5))
        .until(() -> worker.getState() == Thread.State.TIMED_WAITING);
  }

  /** Runs a task under a zero timeout and interrupts its timed wait. */
  public static TimeoutException expire(VTask<?> task) throws Exception {
    return expire(task, armed -> armed.timeout(Duration.ZERO));
  }

  /** Times out the outer task once both it and the inner worker are in their timed waits. */
  public static TimeoutException expireAfterInnerWait(
      VTask<?> task, CompletableFuture<Thread> innerWorker) throws Exception {
    return expire(task, armed -> armed.timeout(Duration.ZERO), innerWorker);
  }

  /** Runs the task behind a wrapper that applies a zero timeout. */
  public static <A> TimeoutException expire(VTask<A> task, UnaryOperator<VTask<A>> withZeroTimeout)
      throws Exception {
    return expire(task, withZeroTimeout, null);
  }

  private static <A> TimeoutException expire(
      VTask<A> task,
      UnaryOperator<VTask<A>> withZeroTimeout,
      @Nullable CompletableFuture<Thread> innerWorker)
      throws Exception {
    CompletableFuture<Thread> timedWorker = new CompletableFuture<>();
    FutureTask<Void> relay =
        new FutureTask<>(
            () -> {
              Thread worker = timedWorker.get();
              try {
                if (innerWorker != null) {
                  awaitTimedWait(innerWorker.get(5, TimeUnit.SECONDS));
                }
                awaitTimedWait(worker);
              } finally {
                worker.interrupt();
              }
              return null;
            });
    Thread relayer = Thread.ofVirtual().start(relay);
    VTask<A> armed =
        () -> {
          // The real timeout delivers the signal. Relay it once the guarded wait is parked.
          try {
            Thread.sleep(Duration.ofSeconds(5));
          } catch (InterruptedException signal) {
            timedWorker.complete(Thread.currentThread());
            return task.execute();
          }
          AssertionError failure = new AssertionError("The timeout did not interrupt its worker");
          timedWorker.completeExceptionally(failure);
          throw failure;
        };
    try {
      Throwable failure = catchThrowable(withZeroTimeout.apply(armed)::execute);
      relay.get(5, TimeUnit.SECONDS);
      assertThat(failure).isExactlyInstanceOf(TimeoutException.class);
      return (TimeoutException) failure;
    } finally {
      if (relayer.isAlive()) {
        relayer.interrupt();
      }
    }
  }
}
