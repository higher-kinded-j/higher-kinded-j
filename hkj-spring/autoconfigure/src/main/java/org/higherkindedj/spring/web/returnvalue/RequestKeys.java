// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.lang.reflect.UndeclaredThrowableException;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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
 * starter's auto-configuration registers the logging MDC and Spring Security's {@code
 * SecurityContextHolder}.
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
   * registered thread-local fail to be set, the failure is logged and the step runs with the keys
   * alone, since the request must be answered either way. The step's own failure, and a failure to
   * put a value back, are handled as {@link #answering(Runnable, Consumer)} says. Call this on the
   * request's thread, and run what it gives once.
   *
   * @param step the step that answers the request
   * @return the step, to run later, on any thread
   */
  static Runnable answering(Runnable step) {
    return answering(
        step,
        failure -> {
          log.warn("Could not give the request's context to a step that answers it", failure);
          step.run();
        });
  }

  /**
   * Gives a step to run with the request's registered keys and thread-locals, and what to run in
   * its place, with the keys alone, should a registered thread-local fail to be set. Call this on
   * the request's thread, and run what it gives once.
   *
   * <p>The step runs at most once. A failure of its own, or of what runs in its place, is thrown
   * on. A failure to put a value back once the step has run is logged, since the request has been
   * answered by then.
   *
   * @param step the step that answers the request
   * @param withKeysAlone what to run, given the failure, when the thread-locals cannot be set
   * @return the step, to run later, on any thread
   */
  static Runnable answering(Runnable step, Consumer<? super Throwable> withKeysAlone) {
    AtomicBoolean began = new AtomicBoolean();
    AtomicBoolean ran = new AtomicBoolean();
    Callable<@Nullable Void> carried =
        ContextPropagation.carrying(
            () -> {
              began.set(true);
              step.run();
              ran.set(true);
              return null;
            });
    // What runs in the step's place keeps the keys, since binding a key cannot fail as setting a
    // thread-local can. It is given the failure set here just before it runs
    AtomicReference<@Nullable Throwable> notSet = new AtomicReference<>();
    Callable<@Nullable Void> keysAlone =
        ContextPropagation.carryingKeys(
            () -> {
              withKeysAlone.accept(Objects.requireNonNull(notSet.get()));
              return null;
            });
    return () -> {
      try {
        carried.call();
      } catch (Throwable failure) {
        if (!began.get()) {
          notSet.set(failure);
          try {
            keysAlone.call();
          } catch (Throwable fallbackFailure) {
            throwOn(fallbackFailure);
          }
        } else if (ran.get()) {
          log.warn(
              "Could not put back the request's context after a step that answers it", failure);
        } else {
          throwOn(failure);
        }
      }
    };
  }

  // Throws a failure from a Runnable on as it is, or wrapped when it is checked, which a Runnable
  // throws only sneakily
  private static void throwOn(Throwable failure) {
    if (failure instanceof Error error) {
      throw error;
    }
    if (failure instanceof RuntimeException runtime) {
      throw runtime;
    }
    throw new UndeclaredThrowableException(failure);
  }
}
