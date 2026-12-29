// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("AlarmTimer")
class AlarmTimerTest {

  private final Queue<Thread> made = new ConcurrentLinkedQueue<>();
  private final ThreadFactory daemons =
      runnable -> {
        Thread thread = Thread.ofPlatform().daemon().name("alarm-timer-test").unstarted(runnable);
        made.add(thread);
        return thread;
      };
  private final AlarmTimer timer = new AlarmTimer(daemons);

  private static long in(Duration wait) {
    return System.nanoTime() + wait.toNanos();
  }

  /** Arms an alarm for ten minutes away, and returns the timer's thread once it waits for it. */
  private Thread waitingForAFarAlarm() {
    timer.arm(in(Duration.ofMinutes(10)), () -> {});
    Thread thread = made.element();
    await().until(() -> thread.getState() == Thread.State.TIMED_WAITING);
    return thread;
  }

  @Test
  @DisplayName("runs alarms soonest first, and those due together in the order they were armed")
  void runsAlarmsInOrder() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch ran = new CountDownLatch(4);
    Queue<String> order = new ConcurrentLinkedQueue<>();
    timer.arm(System.nanoTime(), () -> awaitQuietly(release));
    long due = System.nanoTime();

    // Each from a thread of its own, so that they are spread over the timer's sets
    for (String name : List.of("last", "together 1", "together 2", "first")) {
      long at = name.equals("last") ? due + 2 : name.equals("first") ? due : due + 1;
      Thread.ofPlatform()
          .start(
              () ->
                  timer.arm(
                      at,
                      () -> {
                        order.add(name);
                        ran.countDown();
                      }))
          .join();
    }
    release.countDown();

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(order).containsExactly("first", "together 1", "together 2", "last");
  }

  @Test
  @DisplayName("runs both of two alarms that one thread arms for the same time")
  void runsAlarmsDueAtTheSameTime() throws Exception {
    CountDownLatch ran = new CountDownLatch(2);
    long due = in(Duration.ofMillis(5));

    timer.arm(due, ran::countDown);
    timer.arm(due, ran::countDown);

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  @DisplayName("wakes for an alarm due before the one it is waiting for")
  void wakesForASoonerAlarm() throws Exception {
    waitingForAFarAlarm();
    CountDownLatch ran = new CountDownLatch(1);

    timer.arm(in(Duration.ofMillis(5)), ran::countDown);

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  @DisplayName("never runs an alarm before it is due")
  void runsNoAlarmEarly() throws Exception {
    CountDownLatch ran = new CountDownLatch(1);
    long due = in(Duration.ofMillis(5));
    long[] ranAt = new long[1];

    timer.arm(
        due,
        () -> {
          ranAt[0] = System.nanoTime();
          ran.countDown();
        });

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(ranAt[0] - due).isNotNegative();
  }

  @Test
  @DisplayName("forgets a cancelled alarm")
  void forgetsACancelledAlarm() throws Exception {
    Queue<String> order = new ConcurrentLinkedQueue<>();
    CountDownLatch ran = new CountDownLatch(1);
    AlarmTimer.Alarm cancelled =
        timer.arm(in(Duration.ofMillis(200)), () -> order.add("cancelled"));
    assertThat(timer.waiting()).isEqualTo(1);

    cancelled.cancel();
    assertThat(timer.waiting()).isZero();
    timer.arm(in(Duration.ofMillis(210)), ran::countDown);

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(order).isEmpty();
  }

  @Test
  @DisplayName("runs the alarms after one whose action throws")
  void outlivesAnActionThatThrows() throws Exception {
    CountDownLatch ran = new CountDownLatch(1);
    timer.arm(
        System.nanoTime(),
        () -> {
          throw new OutOfMemoryError("unable to create native thread");
        });

    timer.arm(in(Duration.ofMillis(5)), ran::countDown);

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(made).hasSize(1);
  }

  @Test
  @DisplayName("clears an interrupt of its thread, which would otherwise end every wait at once")
  void clearsAnInterruptOfItsThread() {
    Thread thread = waitingForAFarAlarm();

    thread.interrupt();

    await().until(() -> !thread.isInterrupted());
    assertThat(timer.waiting()).isEqualTo(1);
  }

  @Test
  @DisplayName("arms nothing when its thread cannot be started, and starts one for the next alarm")
  void startsAThreadOnceOneCanBeHad() throws Exception {
    Queue<Error> refusals =
        new ConcurrentLinkedQueue<>(List.of(new OutOfMemoryError("no native thread")));
    AlarmTimer refusedOnce =
        new AlarmTimer(
            runnable -> {
              @Nullable Error refusal = refusals.poll();
              if (refusal != null) {
                throw refusal;
              }
              return daemons.newThread(runnable);
            });
    CountDownLatch ran = new CountDownLatch(1);

    assertThatThrownBy(() -> refusedOnce.arm(System.nanoTime(), () -> {}))
        .isInstanceOf(OutOfMemoryError.class);
    assertThat(refusedOnce.waiting()).isZero();
    refusedOnce.arm(System.nanoTime(), ran::countDown);

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  @DisplayName("starts one thread for two callers that arrive together")
  void startsOneThread() throws Exception {
    CountDownLatch starting = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch ran = new CountDownLatch(2);
    AlarmTimer slowToStart =
        new AlarmTimer(
            runnable -> {
              starting.countDown();
              awaitQuietly(release);
              return daemons.newThread(runnable);
            });

    Thread.ofPlatform().start(() -> slowToStart.arm(System.nanoTime(), ran::countDown));
    assertThat(starting.await(5, TimeUnit.SECONDS)).isTrue();
    Thread second =
        Thread.ofPlatform().start(() -> slowToStart.arm(System.nanoTime(), ran::countDown));
    await().until(() -> second.getState() == Thread.State.BLOCKED);
    release.countDown();

    assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(made).hasSize(1);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
