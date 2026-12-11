// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("BoundThread")
class BoundThreadTest {

  private static final ScopedValue<String> KEY = ScopedValue.newInstance();

  @Test
  @DisplayName("runs its body on a new virtual thread that sees the caller's bindings")
  void seesTheCallersBindings() {
    AtomicReference<String> seen = new AtomicReference<>();
    AtomicReference<Thread> ran = new AtomicReference<>();
    AtomicReference<Thread> handed = new AtomicReference<>();

    ScopedValue.where(KEY, "bound")
        .run(
            () -> {
              try (BoundThread forked =
                  BoundThread.start(
                      () -> {
                        seen.set(KEY.orElse("unbound"));
                        ran.set(Thread.currentThread());
                      })) {
                handed.set(forked.thread());
              }
            });

    assertThat(seen).hasValue("bound");
    assertThat(ran).hasValueMatching(Thread::isVirtual);
    assertThat(ran.get()).isSameAs(handed.get()).isNotSameAs(Thread.currentThread());
  }

  @Test
  @DisplayName("close waits for the body through interrupts, then sets the status again")
  void closeWaitsThroughInterrupts() {
    CountDownLatch release = new CountDownLatch(1);
    BoundThread forked =
        BoundThread.start(
            () -> {
              try {
                release.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
    Thread caller = Thread.currentThread();
    Thread.ofVirtual()
        .start(
            () -> {
              // Once close waits for the body, interrupt it again; once it waits again, release
              awaitWaiting(caller);
              caller.interrupt();
              awaitWaiting(caller);
              release.countDown();
            });

    Thread.currentThread().interrupt();
    forked.close();

    assertThat(Thread.interrupted()).isTrue();
    assertThat(forked.thread().isAlive()).isFalse();
    assertThat(release.getCount()).isZero();
  }

  /** Spins until {@code thread} is blocked waiting, with no interrupt pending. */
  private static void awaitWaiting(Thread thread) {
    while (thread.getState() != Thread.State.WAITING || thread.isInterrupted()) {
      Thread.onSpinWait();
    }
  }
}
