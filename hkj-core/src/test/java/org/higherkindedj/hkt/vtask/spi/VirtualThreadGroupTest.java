// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.vtask.ScopeJoiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Group;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Status;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("The virtual-thread scope engine")
class VirtualThreadGroupTest {

  private static final ScopeEngine ENGINE = new VirtualThreadScopeEngine();

  private static <T> Subtask<T> failed(Throwable failure) {
    return new Subtask<>() {
      @Override
      public Status state() {
        return Status.FAILED;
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

  // Blocks until released, whatever interrupts it, so a test decides when the fork stops
  private static @Nullable Void holdUntil(CountDownLatch release) {
    boolean interrupted = false;
    while (true) {
      try {
        release.await();
        break;
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
    return null;
  }

  @Nested
  @DisplayName("misuse")
  class Misuse {

    @Test
    @DisplayName("a joined group takes no fork and no second join")
    void joinedGroupIsSpent() throws Throwable {
      try (Group<String, @Nullable Void> group = ENGINE.open()) {
        group.join();

        assertThatThrownBy(() -> group.fork(() -> "late"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("already joined or closed");
        assertThatThrownBy(group::join)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("already joined or closed");
      }
    }

    @Test
    @DisplayName("closing twice does nothing the second time")
    void closesOnce() {
      Group<String, @Nullable Void> group = ENGINE.open();
      group.close();
      group.close();

      assertThatThrownBy(() -> group.fork(() -> "late")).isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(group::join).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("only the thread that opened a group may use it")
    void ownerOnly() throws Exception {
      try (Group<String, @Nullable Void> group = ENGINE.open()) {
        AtomicReference<@Nullable Throwable> thrown = new AtomicReference<>();
        Thread other =
            Thread.ofVirtual()
                .start(
                    () -> {
                      try {
                        group.fork(() -> "stolen");
                      } catch (Throwable t) {
                        thrown.set(t);
                      }
                    });
        other.join();

        assertThat(thrown.get())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("only the thread that opened the group");
      }
    }

    @Test
    @DisplayName("a subtask gives its value only on success, and its failure only on failure")
    void subtaskReadsMatchItsState() throws Throwable {
      try (Group<String, @Nullable Void> group = ENGINE.open(Joiner.<String>awaitAll())) {
        Subtask<String> succeeded = group.fork(() -> "a");
        Subtask<String> failing =
            group.fork(
                () -> {
                  throw new IOException("down");
                });
        group.join();

        assertThat(succeeded.get()).isEqualTo("a");
        assertThat(failing.exception()).isInstanceOf(IOException.class);
        assertThatThrownBy(succeeded::exception)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("did not fail");
        assertThatThrownBy(failing::get)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("has no result");
      }
    }
  }

  @Nested
  @DisplayName("cancellation")
  class Cancellation {

    @Test
    @DisplayName("a joiner that cancels on a fork stops that fork from starting")
    void onForkCancels() throws Throwable {
      AtomicBoolean ran = new AtomicBoolean();
      Joiner<String, String> refuses =
          new Joiner<>() {
            @Override
            public boolean onFork(Subtask<? extends String> subtask) {
              return true;
            }

            @Override
            public String result() {
              return "refused";
            }
          };

      try (Group<String, String> group = ENGINE.open(refuses)) {
        Subtask<String> forked =
            group.fork(
                () -> {
                  ran.set(true);
                  return "a";
                });

        assertThat(group.join()).isEqualTo("refused");
        assertThat(forked.state()).isEqualTo(Status.UNAVAILABLE);
      }
      assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("a timeout of zero expires at once, and starts no fork")
    void zeroTimeoutExpiresAtOnce() {
      AtomicBoolean ran = new AtomicBoolean();

      for (Duration timeout : new Duration[] {Duration.ZERO, Duration.ofMillis(-1)}) {
        try (Group<String, @Nullable Void> group =
            ENGINE.open(Joiner.<String>awaitAll(), timeout, null)) {
          group.fork(
              () -> {
                ran.set(true);
                return "a";
              });

          assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
        }
      }
      assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("a timer that fires after the group is cancelled changes nothing")
    void lateTimerIsIgnored() throws Throwable {
      try (Group<String, String> group =
          ENGINE.open(Joiner.<String>anySuccessfulResultOrThrow(), Duration.ofMillis(20), "late")) {
        group.fork(() -> "won");

        assertThat(group.join()).isEqualTo("won");
        // Stay open past the timeout, so the timer fires on a group its joiner cancelled
        TimeUnit.MILLISECONDS.sleep(60);
      }
    }

    @Test
    @DisplayName("closing interrupts the forks still running, and leaves the finished ones alone")
    void closeInterruptsOnlyTheRunning() throws Throwable {
      CountDownLatch started = new CountDownLatch(1);
      AtomicBoolean interrupted = new AtomicBoolean();
      Subtask<String> finished;

      try (Group<String, @Nullable Void> group = ENGINE.open(Joiner.<String>awaitAll())) {
        finished = group.fork(() -> "done");
        group.fork(
            () -> {
              started.countDown();
              try {
                TimeUnit.SECONDS.sleep(30);
              } catch (InterruptedException e) {
                interrupted.set(true);
              }
              return "stopped";
            });
        started.await();
        while (finished.state() == Status.UNAVAILABLE) {
          Thread.onSpinWait();
        }
      }

      assertThat(interrupted).isTrue();
      assertThat(finished.get()).isEqualTo("done");
    }

    @Test
    @DisplayName("an interrupt while closing waits for the forks, then is restored")
    void closeKeepsTheOwnersInterrupt() {
      CountDownLatch release = new CountDownLatch(1);
      Group<@Nullable Void, @Nullable Void> group = ENGINE.open(Joiner.<@Nullable Void>awaitAll());
      Subtask<@Nullable Void> held = group.fork(() -> holdUntil(release));
      Thread.ofVirtual()
          .start(
              () -> {
                try {
                  TimeUnit.MILLISECONDS.sleep(30);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                release.countDown();
              });

      Thread.currentThread().interrupt();
      group.close();

      assertThat(Thread.interrupted()).isTrue();
      assertThat(held.state()).isEqualTo(Status.SUCCESS);
    }
  }

  @Nested
  @DisplayName("bindings")
  class Bindings {

    @Test
    @DisplayName("a fork carries every registered key the forking thread has bound")
    void carriesEveryBoundKey() throws Exception {
      String seen =
          ScopedValue.where(RequestContext.TRACE_ID, "req-7")
              .where(RequestContext.TENANT_ID, "acme")
              .call(
                  () -> {
                    try (Group<String, @Nullable Void> group = ENGINE.open()) {
                      Subtask<String> forked =
                          group.fork(
                              () ->
                                  RequestContext.TRACE_ID.get()
                                      + "/"
                                      + RequestContext.TENANT_ID.get()
                                      + "/"
                                      + RequestContext.LOCALE.isBound());
                      try {
                        group.join();
                      } catch (Throwable t) {
                        throw new AssertionError(t);
                      }
                      return forked.get();
                    }
                  });

      assertThat(seen).isEqualTo("req-7/acme/false");
    }
  }

  @Nested
  @DisplayName("joiners")
  class Joiners {

    @Test
    @DisplayName("allSuccessfulOrThrow keeps the first failure when a second arrives")
    void allSuccessfulKeepsTheFirstFailure() {
      IOException first = new IOException("first");
      Joiner<String, @Nullable Void> joiner = Joiner.allSuccessfulOrThrow();

      assertThat(joiner.onComplete(failed(first))).isTrue();
      assertThat(joiner.onComplete(failed(new IOException("second")))).isFalse();
      assertThatThrownBy(joiner::result).isSameAs(first);
    }

    @Test
    @DisplayName("ScopeJoiner.allSucceed keeps the first failure when a second arrives")
    void allSucceedKeepsTheFirstFailure() {
      IOException first = new IOException("first");
      Joiner<String, java.util.List<String>> joiner = ScopeJoiner.<String>allSucceed().joiner();

      assertThat(joiner.onComplete(failed(first))).isTrue();
      assertThat(joiner.onComplete(failed(new IOException("second")))).isFalse();
      assertThatThrownBy(joiner::result).isSameAs(first);
    }

    @Test
    @DisplayName("anySuccessfulResultOrThrow throws the first failure when nothing succeeds")
    void anySuccessfulThrowsTheFirstFailure() {
      IOException first = new IOException("first");
      Joiner<String, String> joiner = Joiner.anySuccessfulResultOrThrow();

      assertThat(joiner.onComplete(failed(first))).isFalse();
      assertThat(joiner.onComplete(failed(new IOException("second")))).isFalse();
      assertThatThrownBy(joiner::result).isSameAs(first);
    }

    @Test
    @DisplayName("anySuccessfulResultOrThrow has no result when nothing was forked")
    void anySuccessfulNeedsASubtask() {
      try (Group<String, String> group = ENGINE.open(Joiner.<String>anySuccessfulResultOrThrow())) {
        assertThatThrownBy(group::join)
            .isInstanceOf(NoSuchElementException.class)
            .hasMessage("No subtasks completed");
      }
    }
  }
}
