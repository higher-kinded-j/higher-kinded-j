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
   * @throws Exception what the work throws, or what setting a value throws. A failure to put a
   *     value back is added to it as suppressed, and is thrown itself when the work succeeded, or
   *     when the work's failure keeps no suppressed exception, with that failure suppressed in it.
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
      Throwable restoring = restore(restores);
      // A failure made with suppression off, such as one that carries a typed error through a
      // scope, would drop a failure to put back, so that one is thrown in its place, as on success
      Throwable replacing = null;
      if (restoring != null && !suppressed(failure, restoring)) {
        suppress(restoring, failure);
        replacing = restoring;
      }
      throwIfAny(replacing);
      throw failure;
    }
    Throwable restoring = restore(restores);
    throwIfAny(restoring);
    return result;
  }

  // Puts back each value, the last one set first, and gives the first failure with the rest
  // suppressed in it. Each is put back whatever the one before threw, an Error included, since a
  // value left behind would reach the next work this thread runs
  private static @Nullable Throwable restore(Deque<Runnable> restores) {
    Throwable first = null;
    for (Runnable restoring : restores) {
      try {
        restoring.run();
      } catch (Throwable e) {
        if (first == null) {
          first = e;
        } else {
          suppress(first, e);
        }
      }
    }
    return first;
  }

  // Keeps secondary among primary's suppressed exceptions, unless it is primary itself, thrown
  // twice, which addSuppressed refuses with an exception that would hide both. This package keeps
  // its own rule rather than the util package's, which depends on it
  private static void suppress(Throwable primary, Throwable secondary) {
    if (secondary != primary) {
      primary.addSuppressed(secondary);
    }
  }

  // Suppresses secondary in primary, and gives whether primary holds one more now. It does not
  // when made with suppression off, which ignores addSuppressed, nor when secondary is primary,
  // which is then thrown as it is either way
  private static boolean suppressed(Throwable primary, Throwable secondary) {
    int held = primary.getSuppressed().length;
    suppress(primary, secondary);
    return primary.getSuppressed().length > held;
  }

  // Throws a restore's failure on as it is, whatever its type, with nothing for the caller to
  // declare, as Interrupts.throwIfInterrupt does. A restore runs as a Runnable, so its failure is
  // unchecked unless it was thrown sneakily
  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  private static <T extends Throwable> void throwIfAny(@Nullable Throwable failure) throws T {
    if (failure != null) {
      throw (T) failure;
    }
  }
}
