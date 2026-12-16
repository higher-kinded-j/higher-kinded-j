// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.ScopeJoiner;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Group;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Status;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("StructuredScopeEngine")
class StructuredScopeEngineTest {

  private static final ScopedValue<String> UNREGISTERED = ScopedValue.newInstance();

  private static final ScopeEngine ENGINE = new StructuredScopeEngine();

  private static @Nullable String sleepUntilInterrupted(AtomicBoolean interrupted) {
    try {
      TimeUnit.SECONDS.sleep(30);
    } catch (InterruptedException e) {
      interrupted.set(true);
    }
    return null;
  }

  @Nested
  @DisplayName("as the engine in use")
  class InUse {

    @Test
    @DisplayName("is found by ServiceLoader, and is the engine Par and Scope run on")
    void isTheEngineInUse() {
      assertThat(ServiceLoader.load(ScopeEngine.class).stream().map(ServiceLoader.Provider::type))
          .containsExactly(StructuredScopeEngine.class);
      assertThat(ScopeEngine.current()).isInstanceOf(StructuredScopeEngine.class);
    }

    @Test
    @DisplayName("a fork inherits a binding of a key nobody registered")
    void forkInheritsUnregisteredBinding() throws Throwable {
      VTask<String> seen = Par.map2(VTask.of(UNREGISTERED::get), VTask.succeed(1), (s, n) -> s);

      String result = ScopedValue.where(UNREGISTERED, "bound").call(seen::run);

      assertThat(result).isEqualTo("bound");
    }

    @Test
    @DisplayName("a fork holds a registered thread-local's value, which the JDK does not pass on")
    void forkHoldsARegisteredThreadLocal() {
      ThreadLocal<String> local = new ThreadLocal<>();
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        VTask<String> seen =
            Par.map2(VTask.of(() -> "" + local.get()), VTask.succeed(1), (s, n) -> s);
        local.set("held");
        try {
          assertThat(seen.run()).isEqualTo("held");
        } finally {
          local.remove();
        }
      }
    }

    @Test
    @DisplayName("a Scope's timeout fails its join with TimeoutException")
    void scopeTimesOut() {
      AtomicBoolean interrupted = new AtomicBoolean();

      Try<List<String>> outcome =
          Scope.<String>allSucceed()
              .named("quotes")
              .timeout(Duration.ofMillis(20))
              .fork(VTask.of(() -> sleepUntilInterrupted(interrupted)))
              .join()
              .runSafe();

      assertThat(((Try.Failure<List<String>>) outcome).cause())
          .isInstanceOf(TimeoutException.class)
          .hasMessage("Scope timed out after PT0.02S")
          .hasCauseInstanceOf(ScopeEngine.Expired.class);
    }

    @Test
    @DisplayName("a task's failure reaches the caller as it was thrown")
    void failureIsUnwrapped() {
      IOException down = new IOException("down");
      VTask<String> failing =
          VTask.of(
              () -> {
                throw down;
              });

      Try<String> outcome = Par.map2(failing, VTask.succeed(1), (s, n) -> s).runSafe();

      assertThat(((Try.Failure<String>) outcome).cause()).isSameAs(down);
    }
  }

  @Nested
  @DisplayName("a group")
  class AGroup {

    @Test
    @DisplayName("gives each subtask's status, value and failure")
    void subtaskReads() throws Throwable {
      try (Group<String, @Nullable Void> group =
          ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMinutes(1), "named")) {
        Subtask<String> succeeded = group.fork(() -> "a");
        Subtask<String> failing =
            group.fork(
                () -> {
                  throw new IOException("down");
                });
        assertThat(group.join()).isNull();

        assertThat(succeeded.status()).isEqualTo(Status.SUCCESS);
        assertThat(succeeded.get()).isEqualTo("a");
        assertThat(failing.status()).isEqualTo(Status.FAILED);
        assertThat(failing.exception()).isInstanceOf(IOException.class);
      }
    }

    @Test
    @DisplayName("a subtask forked into a cancelled group never starts")
    void cancelledGroupStartsNothing() throws Throwable {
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
        Subtask<String> forked = group.fork(() -> "a");

        assertThat(group.join()).isEqualTo("refused");
        assertThat(forked.status()).isEqualTo(Status.UNAVAILABLE);
      }
    }

    @Test
    @DisplayName("closes without a join, and still objects to a second join")
    void closesWithoutAJoin() throws Throwable {
      AtomicBoolean interrupted = new AtomicBoolean();
      Group<@Nullable String, @Nullable Void> unjoined =
          ENGINE.open(Joiner.<@Nullable String>awaitAll());
      unjoined.fork(() -> sleepUntilInterrupted(interrupted));

      unjoined.close();

      assertThat(interrupted).isTrue();
      try (Group<String, @Nullable Void> joined = ENGINE.open()) {
        joined.join();
        assertThatThrownBy(joined::join).isInstanceOf(IllegalStateException.class);
      }
    }

    @Test
    @DisplayName("a joiner that throws as a subtask completes does not hold a timed join back")
    void throwingJoinerStillCounts() throws Throwable {
      AtomicReference<@Nullable Throwable> uncaught = new AtomicReference<>();
      Joiner<String, String> throwing =
          new Joiner<>() {
            @Override
            public boolean onComplete(Subtask<? extends String> subtask) {
              throw new IllegalStateException("joiner failed");
            }

            @Override
            public String result() {
              return "joined";
            }
          };

      try (Group<String, String> group = ENGINE.open(throwing, Duration.ofSeconds(30), null)) {
        group.fork(
            () -> {
              Thread.currentThread().setUncaughtExceptionHandler((t, e) -> uncaught.set(e));
              return "a";
            });

        assertThat(group.join()).isEqualTo("joined");
      }
      assertThat(uncaught.get()).hasMessage("joiner failed");
    }

    @Test
    @DisplayName("a timed group's joiner cancels it while a subtask still runs, and one waits")
    void timedGroupJoins() throws Throwable {
      AtomicBoolean interrupted = new AtomicBoolean();

      try (Group<@Nullable String, @Nullable String> raced =
              ENGINE.open(
                  Joiner.<@Nullable String>anySuccessfulResultOrThrow(),
                  Duration.ofSeconds(30),
                  null);
          Group<String, @Nullable Void> waited =
              ENGINE.open(Joiner.<String>awaitAll(), Duration.ofSeconds(30), null)) {
        raced.fork(() -> sleepUntilInterrupted(interrupted));
        raced.fork(() -> "won");
        Subtask<String> first = waited.fork(() -> "a");
        Subtask<String> second = waited.fork(() -> "b");

        assertThat(raced.join()).isEqualTo("won");
        waited.join();
        assertThat(first.get() + second.get()).isEqualTo("ab");
      }
      assertThat(interrupted).isTrue();
    }

    @Test
    @DisplayName("the timeout fires while every thread of the common pool is blocked")
    void expiresWithTheCommonPoolBlocked() throws Exception {
      int threads = ForkJoinPool.getCommonPoolParallelism();
      CountDownLatch blocked = new CountDownLatch(threads);
      CountDownLatch release = new CountDownLatch(1);
      AtomicBoolean interrupted = new AtomicBoolean();

      try {
        // The JDK's own timer fires on the common pool, so only the group's deadline subtask can
        for (int i = 0; i < threads; i++) {
          ForkJoinPool.commonPool()
              .submit(
                  () -> {
                    blocked.countDown();
                    release.await();
                    return null;
                  });
        }
        blocked.await();
        try (Group<@Nullable String, @Nullable Void> group =
            ENGINE.open(Joiner.<@Nullable String>awaitAll(), Duration.ofMillis(20), null)) {
          group.fork(() -> sleepUntilInterrupted(interrupted));

          assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
        }
      } finally {
        release.countDown();
      }
      assertThat(interrupted).isTrue();
    }

    @Test
    @DisplayName("the last subtask to complete, once the owner is joining, ends a timed join")
    void lastSubtaskEndsATimedJoin() throws Exception {
      AtomicReference<@Nullable Thread> owner = new AtomicReference<>();
      FutureTask<@Nullable Void> run =
          new FutureTask<>(
              () -> {
                try (Group<String, @Nullable Void> group =
                    ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMinutes(1), null)) {
                  group.fork(
                      () -> {
                        // The owner waits in join only after it has forked the deadline too
                        while (owner.get().getState() != Thread.State.WAITING) {
                          Thread.sleep(1);
                        }
                        return "done";
                      });
                  try {
                    return group.join();
                  } catch (Throwable t) {
                    throw new AssertionError(t);
                  }
                }
              });
      Thread thread = Thread.ofPlatform().unstarted(run);
      owner.set(thread);
      thread.start();

      assertThat(run.get(30, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("the JDK's timer expires a group before its owner joins")
    void jdkTimerExpiresBeforeTheJoin() throws Exception {
      CountDownLatch ended = new CountDownLatch(1);

      try (Group<@Nullable String, @Nullable Void> group =
          ENGINE.open(Joiner.<@Nullable String>awaitAll(), Duration.ofMillis(5), null)) {
        group.fork(
            () -> {
              try {
                return sleepUntilInterrupted(new AtomicBoolean());
              } finally {
                ended.countDown();
              }
            });
        // Before the join the deadline subtask does not exist, so only the JDK's timer ends the
        // subtask. A group that expired before the subtask began never counts down, so the wait is
        // bounded: either way the group has expired when the join looks.
        ended.await(2, TimeUnit.SECONDS);

        assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
      }
    }

    @Test
    @DisplayName("an interrupt of the owner in join cancels the group, before it is closed")
    void interruptedJoinCancels() throws InterruptedException {
      CountDownLatch started = new CountDownLatch(1);
      AtomicBoolean interrupted = new AtomicBoolean();

      try (Group<@Nullable String, @Nullable Void> group =
          ENGINE.open(Joiner.<@Nullable String>awaitAll())) {
        group.fork(
            () -> {
              started.countDown();
              return sleepUntilInterrupted(interrupted);
            });
        started.await();
        Thread.currentThread().interrupt();

        assertThatThrownBy(group::join).isInstanceOf(InterruptedException.class);
        // The join waits for the subtasks it cancels, so this one has stopped by now
        assertThat(interrupted).isTrue();
      }
    }

    @Test
    @DisplayName("a timed group whose subtasks ended before the join gives its result at once")
    void timedGroupJoinsFinishedSubtasks() throws Throwable {
      AtomicReference<@Nullable Thread> forked = new AtomicReference<>();
      CountDownLatch running = new CountDownLatch(1);

      try (Group<String, @Nullable Void> group =
          ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMinutes(1), null)) {
        Subtask<String> done =
            group.fork(
                () -> {
                  forked.set(Thread.currentThread());
                  running.countDown();
                  return "a";
                });
        running.await();
        // The thread ends only after the joiner has been told the subtask completed
        forked.get().join();

        assertThat(group.join()).isNull();
        assertThat(done.get()).isEqualTo("a");
      }
    }

    @Test
    @DisplayName(
        "a timeout of zero or less tells the joiner of each fork, starts none, and expires")
    void zeroTimeoutIsSpent() {
      AtomicBoolean ran = new AtomicBoolean();
      AtomicInteger forked = new AtomicInteger();
      Joiner<String, String> counting =
          new Joiner<>() {
            @Override
            public boolean onFork(Subtask<? extends String> subtask) {
              forked.incrementAndGet();
              return false;
            }

            @Override
            public String result() {
              return "joined";
            }
          };

      for (Duration timeout : new Duration[] {Duration.ZERO, Duration.ofMillis(-1)}) {
        try (Group<String, String> group = ENGINE.open(counting, timeout, "spent")) {
          Subtask<String> subtask =
              group.fork(
                  () -> {
                    ran.set(true);
                    return "a";
                  });

          assertThatThrownBy(group::join).isInstanceOf(ScopeEngine.Expired.class);
          assertThat(subtask.status()).isEqualTo(Status.UNAVAILABLE);
        }
      }
      assertThat(forked).hasValue(2);
      assertThat(ran).isFalse();
    }
  }

  @Nested
  @DisplayName("StructuredJoiners")
  class Joiners {

    @Test
    @DisplayName("of gives a ScopeJoiner to a scope the caller opens, a new joiner each call")
    void joinerInterop() throws Exception {
      ScopeJoiner<BigDecimal, List<BigDecimal>> everyQuote = ScopeJoiner.allSucceed();

      assertThat(StructuredBook.twoQuotesByHand(everyQuote))
          .containsExactly(new BigDecimal("7.99"), new BigDecimal("6.50"));
      // The policy holds no scope's state, so a second scope joins the same way
      assertThat(StructuredBook.twoQuotesByHand(everyQuote)).hasSize(2);
      assertThat(StructuredJoiners.of(everyQuote)).isNotSameAs(StructuredJoiners.of(everyQuote));
    }
  }
}
