// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Holds the timer every {@link VTask#timeout} shares, so that no timeout runs out until a test lets
 * it go. An alarm that comes due meanwhile fires once the timer is let go.
 */
public final class HeldTimer implements AutoCloseable {
  private final CountDownLatch release = new CountDownLatch(1);

  private HeldTimer() {}

  /** Occupies the timer's thread, and returns once it is held. */
  public static HeldTimer hold() throws InterruptedException {
    HeldTimer held = new HeldTimer();
    CountDownLatch holding = new CountDownLatch(1);
    CallerTimeout.TIMER.arm(
        System.nanoTime(),
        () -> {
          holding.countDown();
          try {
            // Bounded, so a test that fails before it lets go holds up no later one for long
            held.release.await(10, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    assertThat(holding.await(5, TimeUnit.SECONDS)).as("the timer is held").isTrue();
    return held;
  }

  /** Lets the timer go. */
  @Override
  public void close() {
    release.countDown();
  }
}
