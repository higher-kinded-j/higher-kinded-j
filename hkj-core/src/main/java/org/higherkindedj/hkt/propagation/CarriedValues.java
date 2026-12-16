// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The values of the registered thread-locals as one thread held them, to be set on another thread
 * around the work it runs, and put back afterwards.
 */
final class CarriedValues {

  // Each sets one value on the running thread, and gives what puts back the value it replaced.
  // Built by read and never changed after, so it is not copied on this path, which every fork takes
  private final List<Supplier<Runnable>> settings;

  private CarriedValues(List<Supplier<Runnable>> settings) {
    this.settings = settings;
  }

  /**
   * Reads each registered value on the running thread.
   *
   * @param registered the registered thread-locals
   * @return the values read, or null when the running thread holds none of them
   */
  static @Nullable CarriedValues read(List<ContextPropagation.Registration> registered) {
    // Most forks carry no thread-local: they take this path, which allocates nothing
    if (registered.isEmpty()) {
      return null;
    }
    List<Supplier<Runnable>> settings = null;
    for (ContextPropagation.Registration registration : registered) {
      Supplier<Runnable> setting = registration.accessor().capture();
      if (setting != null) {
        if (settings == null) {
          settings = new ArrayList<>(registered.size());
        }
        settings.add(setting);
      }
    }
    return settings == null ? null : new CarriedValues(settings);
  }

  /**
   * Runs {@code work} with these values set on the running thread, then puts back what the thread
   * held before, in the reverse order, also when the work fails or a value cannot be set.
   *
   * @param work the work to run
   * @param <U> the type of the work's result
   * @return what the work gives
   * @throws Exception what the work throws, or what setting a value throws; a failure to put a
   *     value back is added to it as suppressed, and is thrown itself when the work succeeded
   */
  <U extends @Nullable Object> U around(Callable<U> work) throws Exception {
    Deque<Runnable> restores = new ArrayDeque<>(settings.size());
    U result;
    try {
      for (Supplier<Runnable> setting : settings) {
        restores.push(setting.get());
      }
      result = work.call();
    } catch (Throwable failure) {
      RuntimeException restoring = restore(restores);
      if (restoring != null) {
        failure.addSuppressed(restoring);
      }
      throw failure;
    }
    RuntimeException restoring = restore(restores);
    if (restoring != null) {
      throw restoring;
    }
    return result;
  }

  // Puts back each value, the last one set first, and gives the first failure with the rest
  // suppressed in it, so one value that cannot be put back still lets the others be
  private static @Nullable RuntimeException restore(Deque<Runnable> restores) {
    RuntimeException first = null;
    for (Runnable restoring : restores) {
      try {
        restoring.run();
      } catch (RuntimeException e) {
        if (first == null) {
          first = e;
        } else {
          first.addSuppressed(e);
        }
      }
    }
    return first;
  }
}
