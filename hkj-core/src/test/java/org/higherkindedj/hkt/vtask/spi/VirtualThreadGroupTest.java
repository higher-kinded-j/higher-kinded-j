// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Group;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * What is the default engine's own; {@link ScopeEngineContractTest} holds what every engine
 * guarantees.
 */
@DisplayName("The virtual-thread scope engine")
class VirtualThreadGroupTest {

  private static final ScopeEngine ENGINE = new VirtualThreadScopeEngine();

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
  @DisplayName(
      "a named group names each subtask's thread after itself, and an unnamed one does not")
  void namesItsThreads() throws Throwable {
    try (Group<String, @Nullable Void> named =
            ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMinutes(1), "quotes");
        Group<String, @Nullable Void> unnamed = ENGINE.open(Joiner.<String>awaitAll())) {
      Subtask<String> first = named.fork(() -> Thread.currentThread().getName());
      Subtask<String> second = named.fork(() -> Thread.currentThread().getName());
      Subtask<String> plain = unnamed.fork(() -> Thread.currentThread().getName());
      named.join();
      unnamed.join();

      assertThat(first.get()).isEqualTo("quotes/fork-1");
      assertThat(second.get()).isEqualTo("quotes/fork-2");
      assertThat(plain.get()).isEmpty();
    }
  }

  @Test
  @DisplayName("a fork does not see a binding of a key nobody registered")
  void unregisteredKeyIsUnbound() throws Throwable {
    ScopedValue<String> unregistered = ScopedValue.newInstance();

    Boolean bound =
        ScopedValue.where(unregistered, "left behind")
            .call(
                () -> {
                  try (Group<Boolean, @Nullable Void> group = ENGINE.open()) {
                    Subtask<Boolean> forked = group.fork(unregistered::isBound);
                    try {
                      group.join();
                    } catch (Throwable t) {
                      throw new AssertionError(t);
                    }
                    return forked.get();
                  }
                });

    assertThat(bound).isFalse();
  }

  @Test
  @Timeout(30)
  @DisplayName("a fork whose thread cannot start is taken back, so closing does not wait for it")
  void forkThatCannotStartIsTakenBack() throws Throwable {
    // A thread that has already run cannot be started again
    ThreadFactory spent =
        runnable -> {
          Thread thread = Thread.ofVirtual().start(() -> {});
          try {
            thread.join();
          } catch (InterruptedException e) {
            throw new AssertionError(e);
          }
          return thread;
        };

    try (VirtualThreadGroup<String, @Nullable Void> group =
        new VirtualThreadGroup<>(Joiner.<String>awaitAll(), null, spent)) {
      assertThatThrownBy(() -> group.fork(() -> "a"))
          .isInstanceOf(IllegalThreadStateException.class);

      assertThat(group.join()).isNull();
    }
  }

  // A thread that records each interrupt it is sent, and can refuse one
  private static final class Watched extends Thread {
    private final AtomicInteger interrupts = new AtomicInteger();
    private final boolean refuses;

    Watched(Runnable task, boolean refuses) {
      super(task);
      this.refuses = refuses;
      setDaemon(true);
    }

    @Override
    public void interrupt() {
      interrupts.incrementAndGet();
      if (refuses) {
        throw new IllegalStateException("the interrupt failed");
      }
      super.interrupt();
    }
  }

  @Test
  @Timeout(30)
  @DisplayName("a subtask that has ended is no longer kept, so closing sends it no interrupt")
  void endedSubtaskIsLetGo() throws Throwable {
    List<Watched> threads = new ArrayList<>();
    ThreadFactory watched =
        runnable -> {
          Watched thread = new Watched(runnable, false);
          threads.add(thread);
          return thread;
        };
    CountDownLatch release = new CountDownLatch(1);

    try (VirtualThreadGroup<String, @Nullable Void> group =
        new VirtualThreadGroup<>(Joiner.<String>awaitAll(), null, watched)) {
      group.fork(() -> "ended");
      group.fork(
          () -> {
            release.await();
            return "running";
          });
      threads.get(0).join();
    }

    assertThat(threads.get(0).interrupts).hasValue(0);
    assertThat(threads.get(1).interrupts).hasValue(1);
  }

  @Test
  @Timeout(30)
  @DisplayName("an interrupt that fails is reported, and the other subtasks are still interrupted")
  void failedInterruptDoesNotSpareTheRest() throws Throwable {
    List<Watched> threads = new ArrayList<>();
    ThreadFactory watched =
        runnable -> {
          Watched thread = new Watched(runnable, threads.isEmpty());
          threads.add(thread);
          return thread;
        };
    CountDownLatch never = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicReference<@Nullable Throwable> reported = new AtomicReference<>();
    Thread owner = Thread.currentThread();
    Thread.UncaughtExceptionHandler before = owner.getUncaughtExceptionHandler();
    owner.setUncaughtExceptionHandler((thread, failure) -> reported.set(failure));

    try {
      try (VirtualThreadGroup<String, @Nullable Void> group =
          new VirtualThreadGroup<>(Joiner.<String>awaitAll(), null, watched)) {
        // The first cannot be interrupted, so it is let go once the second has been
        group.fork(
            () -> {
              release.await();
              return "refused";
            });
        group.fork(
            () -> {
              try {
                never.await();
              } finally {
                release.countDown();
              }
              return "interrupted";
            });
      }
    } finally {
      owner.setUncaughtExceptionHandler(before);
    }

    assertThat(reported.get()).hasMessage("the interrupt failed");
    assertThat(threads.get(1).interrupts).hasValue(1);
  }

  @Test
  @DisplayName("the timer's thread takes nothing from the thread that starts it")
  void timerThreadIsItsOwn() throws Exception {
    ClassLoader callers = new ClassLoader() {};
    InheritableThreadLocal<String> inheritable = new InheritableThreadLocal<>();
    AtomicReference<@Nullable Thread> made = new AtomicReference<>();
    AtomicReference<@Nullable String> inherited = new AtomicReference<>("unset");
    Thread caller =
        Thread.ofPlatform()
            .priority(Thread.MAX_PRIORITY)
            .start(
                () -> {
                  Thread.currentThread().setContextClassLoader(callers);
                  inheritable.set("the caller's");
                  made.set(VirtualThreadGroup.timerThread(() -> inherited.set(inheritable.get())));
                });
    caller.join();

    Thread timer = made.get();
    assertThat(timer).isNotNull();
    timer.start();
    timer.join();
    assertThat(timer.getName()).isEqualTo("hkj-scope-timer");
    assertThat(timer.isDaemon()).isTrue();
    assertThat(timer.getPriority()).isEqualTo(Thread.NORM_PRIORITY);
    assertThat(timer.getContextClassLoader())
        .isSameAs(VirtualThreadGroup.class.getClassLoader())
        .isNotSameAs(callers);
    assertThat(inherited.get()).isNull();
  }
}
