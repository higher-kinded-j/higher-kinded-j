// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Who answers one asynchronous request: the work's completion, or the request's timeout.
 *
 * <p>Exactly one of them may write the response. After a timeout the container completes the
 * request, and may recycle it, so a late completion must not touch the response; and a timeout must
 * not settle a request whose response the completion is still writing.
 *
 * <p>A timeout that finds the completion already answering waits for it to finish. Were it to
 * return with the request unsettled, Spring's own timeout handling would answer 503 over the
 * response being written.
 */
final class ResponseClaim {

  private final AtomicBoolean claimed = new AtomicBoolean();

  /** Opens once nobody need wait: the completion has settled the request, or the timeout has it. */
  private final CountDownLatch completionSettled = new CountDownLatch(1);

  /**
   * Runs {@code answering} if the completion is the one to answer, and tells a waiting timeout once
   * it has returned or thrown. Does nothing where the timeout has answered already.
   *
   * @param answering writes the response and settles the request
   */
  void byCompletion(Runnable answering) {
    if (!claimed.compareAndSet(false, true)) {
      return;
    }
    try {
      answering.run();
    } finally {
      completionSettled.countDown();
    }
  }

  /**
   * Returns whether the timeout is the one to answer. Where the completion is, waits until it has
   * settled the request, even when its write runs past the timeout: a result being serialised, or a
   * body a slow client is still reading. A handler that records metrics first has the wait cover
   * them too. The wait has no limit of its own, and holds the container's thread for that long. An
   * interrupt ends it and is kept for the caller, which then leaves the request to Spring's timeout
   * handling.
   *
   * @return {@code true} if the caller answers the request, {@code false} if the completion has
   */
  boolean byTimeout() {
    if (claimed.compareAndSet(false, true)) {
      completionSettled.countDown();
      return true;
    }
    try {
      completionSettled.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return false;
  }
}
