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
import java.util.concurrent.locks.LockSupport;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Group;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Status;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * What every {@link ScopeEngine} guarantees, run against the engine in use: the default one, or the
 * one a build puts on the test class path.
 */
@DisplayName("ScopeEngine: what every engine guarantees")
class ScopeEngineContractTest {

  private static final ScopeEngine ENGINE = ScopeEngine.current();

  private static <T> Subtask<T> failed(Throwable failure) {
    return new Subtask<>() {
      @Override
      public Status status() {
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

  @Nested
  @DisplayName("a group's life")
  class Life {

    @Test
    @DisplayName("a joined group takes no fork and no second join")
    void joinedGroupIsSpent() throws Throwable {
      try (Group<String, @Nullable Void> group = ENGINE.open()) {
        group.join();

        assertThatThrownBy(() -> group.fork(() -> "late"))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(group::join).isInstanceOf(IllegalStateException.class);
      }
    }

    @Test
    @DisplayName("a closed group takes no fork and no join, and closing again does nothing")
    void closedGroupIsSpent() {
      Group<String, @Nullable Void> group = ENGINE.open();
      group.close();
      group.close();

      assertThatThrownBy(() -> group.fork(() -> "late")).isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(group::join).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("a subtask gives its value only on success, and its failure only on failure")
    void subtaskReadsMatchItsStatus() throws Throwable {
      try (Group<String, @Nullable Void> group = ENGINE.open(Joiner.<String>awaitAll())) {
        Subtask<String> succeeded = group.fork(() -> "a");
        Subtask<String> failing =
            group.fork(
                () -> {
                  throw new IOException("down");
                });
        group.join();

        assertThat(succeeded.status()).isEqualTo(Status.SUCCESS);
        assertThat(succeeded.get()).isEqualTo("a");
        assertThat(failing.status()).isEqualTo(Status.FAILED);
        assertThat(failing.exception()).isInstanceOf(IOException.class);
        assertThatThrownBy(succeeded::exception).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(failing::get).isInstanceOf(IllegalStateException.class);
      }
    }

    @Test
    @DisplayName("the join throws the joiner's failure as it is")
    void joinThrowsUnwrapped() {
      IOException down = new IOException("down");

      try (Group<String, @Nullable Void> group = ENGINE.open()) {
        group.fork(
            () -> {
              throw down;
            });

        assertThatThrownBy(group::join).isSameAs(down);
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
        assertThat(forked.status()).isEqualTo(Status.UNAVAILABLE);
      }
      assertThat(ran).isFalse();
    }

    @Test
    @DisplayName(
        "a timeout of zero or less expires at once, with or without forks, and starts none")
    void zeroTimeoutExpiresAtOnce() {
      AtomicBoolean ran = new AtomicBoolean();

      for (Duration timeout : new Duration[] {Duration.ZERO, Duration.ofMillis(-1)}) {
        try (Group<String, @Nullable Void> group =
            ENGINE.open(Joiner.<String>awaitAll(), timeout, null)) {
          Subtask<String> forked =
              group.fork(
                  () -> {
                    ran.set(true);
                    return "a";
                  });

          assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
          assertThat(forked.status()).isEqualTo(Status.UNAVAILABLE);
        }
        try (Group<String, @Nullable Void> unforked =
            ENGINE.open(Joiner.<String>awaitAll(), timeout, null)) {
          assertThatThrownBy(unforked::join).isInstanceOf(ScopeEngine.Expired.class);
        }
      }
      assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("a null task is refused, and the group stays usable")
    void nullTaskIsRefused() throws Throwable {
      try (Group<String, @Nullable Void> group = ENGINE.open()) {
        assertThatThrownBy(() -> group.fork(null)).isInstanceOf(NullPointerException.class);

        assertThat(group.join()).isNull();
      }
    }

    @Test
    @DisplayName("a timeout expires a group, and interrupts a subtask it had started")
    void timeoutExpires() {
      AtomicBoolean started = new AtomicBoolean();
      AtomicBoolean interrupted = new AtomicBoolean();

      try (Group<String, @Nullable Void> group =
          ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMillis(20), "timed")) {
        group.fork(
            () -> {
              started.set(true);
              try {
                TimeUnit.SECONDS.sleep(30);
              } catch (InterruptedException e) {
                interrupted.set(true);
              }
              return "stopped";
            });

        assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
      }
      // A group that expired before the subtask's thread began has started nothing to interrupt
      assertThat(interrupted.get()).isEqualTo(started.get());
    }

    @Test
    @DisplayName("a timeout longer than a long of nanoseconds can hold is no timeout")
    void longestTimeoutNeverExpires() throws Throwable {
      try (Group<String, String> group =
          ENGINE.open(
              Joiner.<String>anySuccessfulResultOrThrow(),
              Duration.ofSeconds(Long.MAX_VALUE),
              null)) {
        group.fork(() -> "won");

        assertThat(group.join()).isEqualTo("won");
      }
    }

    @Test
    @DisplayName("an interrupt of the owner in join cancels the group, before it is closed")
    void interruptedJoinCancels() throws InterruptedException {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch interrupted = new CountDownLatch(1);

      try (Group<String, @Nullable Void> group = ENGINE.open(Joiner.<String>awaitAll())) {
        group.fork(
            () -> {
              started.countDown();
              try {
                TimeUnit.SECONDS.sleep(30);
              } catch (InterruptedException e) {
                interrupted.countDown();
              }
              return "stopped";
            });
        started.await();
        Thread.currentThread().interrupt();

        assertThatThrownBy(group::join).isInstanceOf(InterruptedException.class);
        assertThat(interrupted.await(30, TimeUnit.SECONDS)).isTrue();
      }
      assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    @DisplayName("closing interrupts the subtasks still running, and waits for them")
    void closeInterruptsTheRunning() throws Throwable {
      CountDownLatch started = new CountDownLatch(1);
      AtomicBoolean stopped = new AtomicBoolean();

      try (Group<String, @Nullable Void> group = ENGINE.open(Joiner.<String>awaitAll())) {
        group.fork(
            () -> {
              started.countDown();
              try {
                TimeUnit.SECONDS.sleep(30);
              } catch (InterruptedException e) {
                stopped.set(true);
              }
              return "stopped";
            });
        started.await();
      }

      assertThat(stopped).isTrue();
    }

    @Test
    @DisplayName("an interrupt of the owner while closing waits for the subtasks, then is restored")
    void closeKeepsTheOwnersInterrupt() {
      Thread owner = Thread.currentThread();
      CountDownLatch closing = new CountDownLatch(1);
      AtomicBoolean ranToItsEnd = new AtomicBoolean();
      Group<@Nullable Void, @Nullable Void> group = ENGINE.open(Joiner.<@Nullable Void>awaitAll());
      // Runs on until the owner, waiting in close, has taken its own interrupt
      group.fork(
          () -> {
            boolean interrupted = false;
            while (closing.getCount() > 0 || owner.isInterrupted()) {
              LockSupport.parkNanos(100_000);
              interrupted |= Thread.interrupted();
            }
            if (interrupted) {
              Thread.currentThread().interrupt();
            }
            ranToItsEnd.set(true);
            return null;
          });

      owner.interrupt();
      closing.countDown();
      group.close();

      assertThat(Thread.interrupted()).isTrue();
      assertThat(ranToItsEnd).isTrue();
    }
  }

  @Nested
  @DisplayName("what a fork carries")
  class WhatAForkCarries {

    @Test
    @DisplayName("a fork sees every registered key the forking thread has bound")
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

    @Test
    @DisplayName("a fork holds the forking thread's value of every registered thread-local")
    void carriesEveryRegisteredThreadLocal() throws Throwable {
      ThreadLocal<String> region = new ThreadLocal<>();
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(region)) {
        region.set("eu-west");
        try (Group<String, @Nullable Void> group = ENGINE.open()) {
          Subtask<String> forked = group.fork(() -> "" + region.get());
          group.join();

          assertThat(forked.get()).isEqualTo("eu-west");
        } finally {
          region.remove();
        }
      }
    }
  }

  @Nested
  @DisplayName("the joiners an engine is given")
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

    @Test
    @DisplayName("anySuccessfulResultOrThrow gives the first success and cancels the rest")
    void anySuccessfulCancelsTheRest() throws Throwable {
      AtomicBoolean interrupted = new AtomicBoolean();
      CountDownLatch sleeping = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);

      try (Group<String, String> group = ENGINE.open(Joiner.<String>anySuccessfulResultOrThrow())) {
        group.fork(
            () -> {
              sleeping.countDown();
              try {
                TimeUnit.SECONDS.sleep(30);
              } catch (InterruptedException e) {
                interrupted.set(true);
              }
              return "slow";
            });
        sleeping.await();
        group.fork(
            () -> {
              release.await();
              return "won";
            });
        release.countDown();

        assertThat(group.join()).isEqualTo("won");
      }
      assertThat(interrupted).isTrue();
    }
  }
}
