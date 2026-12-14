// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/** The default engine: one virtual thread for each subtask, on final Java 25 API alone. */
final class VirtualThreadScopeEngine implements ScopeEngine {

  @Override
  public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
      Joiner<? super T, ? extends R> joiner, @Nullable Duration timeout, @Nullable String name) {
    return new VirtualThreadGroup<>(joiner, timeout, name);
  }
}
