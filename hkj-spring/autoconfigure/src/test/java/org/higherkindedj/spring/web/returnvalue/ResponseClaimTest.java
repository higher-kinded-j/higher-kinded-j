// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("ResponseClaim")
@Timeout(5)
class ResponseClaimTest {

  @Test
  @DisplayName("the timeout answers when it comes first, and the completion then does nothing")
  void timeoutFirst() {
    ResponseClaim claim = new ResponseClaim();
    AtomicInteger answered = new AtomicInteger();

    assertThat(claim.byTimeout()).isTrue();
    claim.byCompletion(answered::incrementAndGet);

    assertThat(answered).hasValue(0);
    // A second timeout finds the request answered, and has nothing to wait for
    assertThat(claim.byTimeout()).isFalse();
  }

  @Test
  @DisplayName("the completion answers when it comes first, and the timeout then does not")
  void completionFirst() {
    ResponseClaim claim = new ResponseClaim();
    AtomicInteger answered = new AtomicInteger();

    claim.byCompletion(answered::incrementAndGet);

    assertThat(answered).hasValue(1);
    assertThat(claim.byTimeout()).isFalse();
  }

  @Test
  @DisplayName("a completion that throws still lets a later timeout through, unanswered")
  void completionThatThrows() {
    ResponseClaim claim = new ResponseClaim();
    IllegalStateException failed = new IllegalStateException("the write failed");

    assertThatThrownBy(
            () ->
                claim.byCompletion(
                    () -> {
                      throw failed;
                    }))
        .isSameAs(failed);

    assertThat(claim.byTimeout()).isFalse();
  }

  @Test
  @DisplayName("a timeout waits for a completion still answering, and an interrupt ends the wait")
  void interruptedWait() throws InterruptedException {
    ResponseClaim claim = new ResponseClaim();
    CountDownLatch answering = new CountDownLatch(1);
    CountDownLatch released = new CountDownLatch(1);
    Thread completion =
        Thread.ofVirtual()
            .start(
                () ->
                    claim.byCompletion(
                        () -> {
                          answering.countDown();
                          try {
                            released.await(5, TimeUnit.SECONDS);
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                        }));
    assertThat(answering.await(5, TimeUnit.SECONDS)).isTrue();
    AtomicBoolean answeredByTimeout = new AtomicBoolean(true);
    AtomicBoolean interruptKept = new AtomicBoolean();
    Thread timeout =
        Thread.ofPlatform()
            .start(
                () -> {
                  answeredByTimeout.set(claim.byTimeout());
                  interruptKept.set(Thread.currentThread().isInterrupted());
                });
    try {
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(5))
          .until(() -> timeout.getState() == Thread.State.WAITING);

      timeout.interrupt();
      timeout.join(5000);

      assertThat(timeout.isAlive()).isFalse();

      assertThat(answeredByTimeout).isFalse();
      assertThat(interruptKept).isTrue();
    } finally {
      released.countDown();
      completion.join(5000);
    }
  }
}
