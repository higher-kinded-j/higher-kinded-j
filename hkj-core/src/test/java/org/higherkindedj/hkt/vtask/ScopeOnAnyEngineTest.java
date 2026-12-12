// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What {@code Par} and {@code Scope} do alike on the default engine and on a provided one. */
@DisplayName("Par and Scope: the same on every engine")
class ScopeOnAnyEngineTest {

  private static <T> ScopeEngine.Subtask<T> failed(Throwable failure) {
    return new ScopeEngine.Subtask<>() {
      @Override
      public ScopeEngine.Status state() {
        return ScopeEngine.Status.FAILED;
      }

      @Override
      public T get() {
        throw new IllegalStateException();
      }

      @Override
      public Throwable exception() {
        return failure;
      }
    };
  }

  @Test
  @DisplayName("a scope with no timeout fails with a subtask's own expiry as it is")
  void subtasksOwnExpiryIsItsFailure() {
    ScopeEngine.Expired expired = new ScopeEngine.Expired();

    Try<List<String>> outcome =
        Scope.<String>allSucceed()
            .fork(
                VTask.of(
                    () -> {
                      throw expired;
                    }))
            .join()
            .runSafe();

    assertThat(((Try.Failure<List<String>>) outcome).cause()).isSameAs(expired);
  }

  @Test
  @DisplayName("a timeout too long for a long of nanoseconds lets the scope run")
  void longestTimeout() {
    List<String> joined =
        Scope.<String>allSucceed()
            .timeout(Duration.ofSeconds(Long.MAX_VALUE))
            .fork(VTask.succeed("a"))
            .join()
            .run();

    assertThat(joined).containsExactly("a");
  }

  @Test
  @DisplayName("allSucceed keeps the first failure when a second arrives")
  void allSucceedKeepsTheFirstFailure() {
    IOException first = new IOException("first");
    ScopeEngine.Joiner<String, List<String>> joiner = ScopeJoiner.<String>allSucceed().joiner();

    assertThat(joiner.onComplete(failed(first))).isTrue();
    assertThat(joiner.onComplete(failed(new IOException("second")))).isFalse();
    assertThatThrownBy(joiner::result).isSameAs(first);
  }

  @Test
  @DisplayName(
      "a fork's resilience wait, cut short by the caller's timeout, reports nothing of its own")
  void forkRecordsIntoTheCallersTimeout() throws Exception {
    Bulkhead bulkhead = Bulkhead.withMaxConcurrent(1);
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        Thread.ofVirtual()
            .start(
                () ->
                    bulkhead
                        .protect(
                            VTask.of(
                                () -> {
                                  held.countDown();
                                  release.await();
                                  return "held";
                                }))
                        .runSafe());
    held.await();
    AtomicReference<@Nullable Throwable> seenInFork = new AtomicReference<>();
    VTask<String> waiting =
        bulkhead.protectWithTimeout(VTask.succeed("in"), Duration.ofSeconds(30));
    VTask<String> fork =
        () -> {
          try {
            return waiting.timeout(Duration.ofSeconds(30)).execute();
          } catch (Throwable t) {
            seenInFork.set(t);
            throw t;
          }
        };

    Try<List<String>> outcome = Par.all(List.of(fork)).timeout(Duration.ofMillis(50)).runSafe();
    release.countDown();
    holder.join();

    assertThat(outcome.isFailure()).isTrue();
    // The fork's wait was interrupted by the caller's timeout, whose collector the fork is inside,
    // so the timeout inside the fork knows the interrupt for an echo and adds no report to it
    Throwable seen = seenInFork.get();
    assertThat(seen).isInstanceOf(InterruptedException.class);
    assertThat(seen.getSuppressed()).isEmpty();
  }
}
