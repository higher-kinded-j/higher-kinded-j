// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;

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

  /**
   * Fires the container's timeout while this body is being written, and checks that the timeout
   * waits for the write and that the client gets the body whole.
   *
   * @param timeout sends the container's async timeout event
   * @param webRequest the request being answered
   * @param response the response being written
   */
  void assertTimeoutWaitsForTheWrite(
      ThrowingRunnable timeout, ServletWebRequest webRequest, MockHttpServletResponse response)
      throws Exception {
    assertThat(awaitWriting()).isTrue();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    // A thread of its own, so its state shows whether it waits
    Thread timingOut =
        Thread.ofPlatform()
            .name("container-timeout")
            .start(
                () -> {
                  try {
                    timeout.run();
                  } catch (Throwable e) {
                    failure.set(e);
                  }
                });
    try {
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(5))
          .until(() -> timingOut.getState() == Thread.State.WAITING);
    } finally {
      release();
    }
    timingOut.join(5000);

    assertThat(failure).hasValue(null);
    assertThat(WebAsyncUtils.getAsyncManager(webRequest).getConcurrentResult()).isNull();
    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(response.getContentAsString()).contains("written whole");
  }

  /** The container's timeout event, which may fail as the servlet API allows. */
  interface ThrowingRunnable {
    void run() throws Exception;
  }
}
