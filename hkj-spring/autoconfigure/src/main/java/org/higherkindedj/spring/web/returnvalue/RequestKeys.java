// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.concurrent.Callable;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Carries the request's context onto the thread a return-value handler starts for a deferred path.
 *
 * <p>A servlet filter binds a {@link ScopedValue} round the rest of the chain, so the controller
 * method and its return-value handler see it on the request's thread. A thread the handler starts
 * sees none of it. The handler therefore takes the registered keys and thread-locals across, as
 * {@code Par} and {@code Scope} do for a task they fork. The path's steps see them, and so do the
 * tasks that {@code Par} and {@code Scope} fork for it. An operator that starts a thread of its
 * own, such as {@code detachOnCancel} or a stream's {@code parEvalMapUnordered}, loses them again.
 *
 * <p>A key crosses once it is registered with {@link ContextPropagation#register}, and a {@link
 * ThreadLocal} once it is registered with {@link ContextPropagation#registerThreadLocal}. The
 * logging MDC and Spring Security's context are thread-locals, so they cross only once registered.
 */
@NullMarked
final class RequestKeys {

  private static final Logger log = LoggerFactory.getLogger(RequestKeys.class);

  private RequestKeys() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Gives a task that runs {@code work} with every registered key bound, and every registered
   * thread-local set, as the calling thread has them now. Call this on the request's thread, and
   * start the task it gives.
   *
   * @param work the work to run on another thread
   * @param <A> the type of the work's result
   * @return the work, with the request's registered keys and thread-locals round all of it
   */
  static <A> VTask<A> carriedInto(VTask<A> work) {
    Callable<A> carried = ContextPropagation.carrying(work.asCallable());
    // Not VTask.of, whose own null check would describe this callable and not the task
    return carried::call;
  }

  /**
   * Gives a step that answers the request, such as writing the response or its timeout, to run with
   * the request's registered keys and thread-locals, as {@link #carriedInto} does. Should a
   * registered thread-local fail to be set or put back, the step runs again without them, since the
   * request must be answered either way. Call this on the request's thread.
   *
   * <p>The step may run twice, so it must answer the request once however often it runs, as a step
   * guarded by a compare-and-set on its response does.
   *
   * @param step the step that answers the request
   * @return the step, to run on another thread
   */
  static Runnable answering(Runnable step) {
    VTask<Unit> carried = carriedInto(VTask.exec(step));
    return () -> {
      if (carried.runSafe() instanceof Try.Failure<Unit>(Throwable failure)) {
        log.warn("Ran a step that answers the request without the request's context", failure);
        step.run();
      }
    };
  }
}
