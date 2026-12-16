// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.concurrent.Callable;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.NullMarked;

/**
 * Carries the request's context onto the thread a return-value handler starts for a deferred path.
 *
 * <p>A servlet filter binds a {@link ScopedValue} round the rest of the chain, so the controller
 * method and its return-value handler see it on the request's thread. A thread the handler starts
 * sees none of it. The handler therefore takes the registered keys across, as {@code Par} and
 * {@code Scope} do for a task they fork. The path's steps see them, and so do the tasks that {@code
 * Par} and {@code Scope} fork for it. An operator that starts a thread of its own, such as {@code
 * detachOnCancel} or a stream's {@code parEvalMapUnordered}, loses them again.
 *
 * <p>Only a key registered with {@link ContextPropagation#register} crosses. The logging MDC and
 * Spring Security's context are {@link ThreadLocal}s, so this does not carry them.
 */
@NullMarked
final class RequestKeys {

  private RequestKeys() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Gives a task that runs {@code work} with every registered key bound as the calling thread has
   * it bound now. Call this on the request's thread, and start the task it gives.
   *
   * @param work the work to run on another thread
   * @param <A> the type of the work's result
   * @return the work, with the request's registered keys bound round all of it
   */
  static <A> VTask<A> carriedInto(VTask<A> work) {
    Callable<A> carried = ContextPropagation.carrying(work.asCallable());
    // Not VTask.of, whose own null check would describe this callable and not the task
    return carried::call;
  }
}
