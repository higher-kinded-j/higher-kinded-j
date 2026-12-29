// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * How to read, write and clear one value that a thread holds outside a {@link ScopedValue}, such as
 * in a {@link ThreadLocal}.
 *
 * @param read gives the running thread's value, or null when it holds none
 * @param write sets the running thread's value
 * @param clear leaves the running thread holding no value
 * @param <V> the type of the value
 */
record ThreadLocalAccessor<V>(
    Supplier<? extends @Nullable V> read, Consumer<? super V> write, Runnable clear) {

  /**
   * Reads the value on the running thread, the one that forks.
   *
   * @return what sets that value on another thread, or null when the running thread holds none
   */
  @Nullable Supplier<Runnable> capture() {
    V value = read.get();
    return value == null ? null : () -> set(value);
  }

  // Sets the value on the running thread, and gives what puts back the value it held before
  private Runnable set(V value) {
    V previous = read.get();
    write.accept(value);
    return previous == null ? clear : () -> write.accept(previous);
  }
}
