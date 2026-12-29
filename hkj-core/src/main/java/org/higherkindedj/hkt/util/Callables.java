// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.util;

import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

/**
 * Runs checked calls for IO, leaving each caller to check the result.
 *
 * <p>Used internally: the package is not exported.
 */
public final class Callables {

  private Callables() {}

  /**
   * Runs the call and rethrows its original failure without declaring it. An {@link
   * InterruptedException} also sets the thread's interrupt status.
   *
   * @param callable the call to run
   * @param <A> the result type
   * @param <X> inferred as {@link RuntimeException} at a call that names no exception type
   * @return the result of the call
   * @throws X the original failure of the call
   */
  @SuppressWarnings("unchecked") // X is erased, so the original exception reaches the caller.
  public static <A extends @Nullable Object, X extends Throwable> A callUnchecked(
      Callable<? extends A> callable) throws X {
    try {
      return callable.call();
    } catch (InterruptedException interrupt) {
      Thread.currentThread().interrupt();
      throw (X) interrupt;
    } catch (Exception failure) {
      throw (X) failure;
    }
  }
}
