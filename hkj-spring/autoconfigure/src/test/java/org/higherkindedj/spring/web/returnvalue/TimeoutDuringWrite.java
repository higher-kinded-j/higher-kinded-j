// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;

/** What an asynchronous handler owes a request whose timeout fires while its body is written. */
final class TimeoutDuringWrite {

  private TimeoutDuringWrite() {}

  /**
   * Fires the container's timeout while {@code body} is being written, and checks that the timeout
   * waits for the write and that the client gets the body whole.
   *
   * @param body the body a handler has begun to answer with
   * @param timeout sends the container's async timeout event
   * @param webRequest the request being answered
   * @param response the response being written
   */
  static void assertWaits(
      SlowBody body,
      ThrowingCallable timeout,
      ServletWebRequest webRequest,
      MockHttpServletResponse response)
      throws Exception {
    assertThat(body.awaitWriting()).isTrue();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    // A thread of its own, so its state shows whether it waits
    Thread timingOut =
        Thread.ofPlatform()
            .name("container-timeout")
            .start(
                () -> {
                  try {
                    timeout.call();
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
      body.release();
    }
    timingOut.join(5000);

    assertThat(timingOut.isAlive()).as("the timeout still waiting after the write").isFalse();

    assertThat(failure).hasNullValue();
    assertThat(WebAsyncUtils.getAsyncManager(webRequest).getConcurrentResult()).isNull();
    assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    assertThat(response.getContentAsString()).contains("written whole");
  }
}
