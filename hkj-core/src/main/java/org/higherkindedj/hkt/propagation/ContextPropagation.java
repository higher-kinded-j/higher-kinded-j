// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The {@link ScopedValue} keys whose bindings a subtask carries from the thread that forks it, on
 * an engine that cannot inherit every binding.
 */
public final class ContextPropagation {

  private static final CopyOnWriteArrayList<ScopedValue<?>> KEYS = new CopyOnWriteArrayList<>();

  private ContextPropagation() {}

  /** Makes forks carry the bindings of these keys. */
  public static void register(ScopedValue<?>... keys) {
    KEYS.addAllAbsent(List.of(keys));
  }

  /** The registered keys, in the order they were registered. */
  public static List<ScopedValue<?>> keys() {
    return KEYS;
  }
}
