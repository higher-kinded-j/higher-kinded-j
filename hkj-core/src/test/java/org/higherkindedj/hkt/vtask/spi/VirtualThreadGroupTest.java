// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Group;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Joiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine.Subtask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
  @DisplayName("a group that has expired starts no subtask")
  void expiredGroupStartsNothing() {
    AtomicBoolean ran = new AtomicBoolean();

    try (Group<String, @Nullable Void> group =
        ENGINE.open(Joiner.<String>awaitAll(), Duration.ZERO, null)) {
      Subtask<String> forked =
          group.fork(
              () -> {
                ran.set(true);
                return "a";
              });

      assertThat(forked.state()).isEqualTo(ScopeEngine.Status.UNAVAILABLE);
    }
    assertThat(ran).isFalse();
  }

  @Test
  @DisplayName("the timer thread takes nothing from the caller that first times a group")
  void timerThreadIsItsOwn() throws Throwable {
    ClassLoader callers = new ClassLoader() {};
    AtomicReference<@Nullable Thread> timer = new AtomicReference<>();
    Thread caller =
        Thread.ofPlatform()
            .start(
                () -> {
                  Thread.currentThread().setContextClassLoader(callers);
                  try (Group<String, @Nullable Void> group =
                      ENGINE.open(Joiner.<String>awaitAll(), Duration.ofMillis(1), null)) {
                    group.fork(
                        () -> {
                          Thread.sleep(Duration.ofSeconds(30));
                          return "late";
                        });
                    try {
                      group.join();
                    } catch (Throwable expired) {
                      // The timer thread now exists
                    }
                  }
                });
    caller.join();
    Thread.getAllStackTraces().keySet().stream()
        .filter(thread -> thread.getName().equals("hkj-scope-timer"))
        .forEach(timer::set);

    Thread started = timer.get();
    assertThat(started).isNotNull();
    assertThat(started.isDaemon()).isTrue();
    assertThat(started.getContextClassLoader()).isNotSameAs(callers);
  }
}
