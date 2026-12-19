// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The causes of a failure an exchange threw, as the client's retry and VTask translators read them.
 */
final class Causes {

  private Causes() {
    throw new UnsupportedOperationException("Utility class");
  }

  /** The failure and each cause under it, in order, each once, so a chain that loops ends. */
  static List<Throwable> of(Throwable failure) {
    List<Throwable> chain = new ArrayList<>();
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    for (@Nullable Throwable cause = failure;
        cause != null && seen.add(cause);
        cause = cause.getCause()) {
      chain.add(cause);
    }
    return chain;
  }

  /** Whether a failure reports an interrupt, as {@link #reportsInterrupt(List)} reads its chain. */
  static boolean reportsInterrupt(Throwable failure) {
    return reportsInterrupt(of(failure));
  }

  /**
   * Whether a chain reports an interrupt: an {@code InterruptedException}, or a bare {@code
   * InterruptedIOException}, which is how a client that clears the interrupt status, such as
   * Jetty's, reports one. A subclass of it reports a timeout, such as a {@code
   * SocketTimeoutException}, or HttpClient 5's wait for a pooled connection.
   */
  static boolean reportsInterrupt(List<Throwable> chain) {
    return chain.stream()
        .anyMatch(
            cause ->
                cause instanceof InterruptedException
                    || cause.getClass() == InterruptedIOException.class);
  }
}
