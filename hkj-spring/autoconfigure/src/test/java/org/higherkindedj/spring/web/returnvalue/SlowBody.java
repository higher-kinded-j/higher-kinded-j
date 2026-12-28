// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A response body whose serialisation waits until the test lets it go on, as a slow serialiser or a
 * slow client holds a write open.
 */
public final class SlowBody { // public, so that Jackson reads its getter

  private final CountDownLatch writing = new CountDownLatch(1);
  private final CountDownLatch released = new CountDownLatch(1);

  /** Read by the serialiser, which it holds until {@link #release()}. */
  public String getName() throws InterruptedException {
    writing.countDown();
    if (!released.await(5, TimeUnit.SECONDS)) {
      throw new IllegalStateException("the test did not release this body");
    }
    return "written whole";
  }

  /** Waits until the serialiser is inside this body, and says whether it got there. */
  boolean awaitWriting() throws InterruptedException {
    return writing.await(5, TimeUnit.SECONDS);
  }

  /** Lets the write finish. */
  void release() {
    released.countDown();
  }
}
