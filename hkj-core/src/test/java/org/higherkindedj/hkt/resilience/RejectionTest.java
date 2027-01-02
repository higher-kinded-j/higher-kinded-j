// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("A rejection records no stack trace, and names its guard")
class RejectionTest {

  @Nested
  @DisplayName("CircuitBreaker")
  class Breaker {

    @Test
    @DisplayName("an open breaker's rejection records no stack trace")
    void openRejectionHasNoStackTrace() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();

      Throwable rejection = catchThrowable(breaker.protect(VTask.succeed("x"))::run);

      assertThat(rejection).isInstanceOf(CircuitOpenException.class);
      assertThat(rejection.getStackTrace()).isEmpty();
      assertThat(rejection).hasMessageStartingWith("Circuit breaker is OPEN, retry after ");
    }

    @Test
    @DisplayName("a half-open breaker with no probe place free names itself, with no stack trace")
    void halfOpenRejectionIsNamed() throws InterruptedException {
      CircuitBreaker breaker =
          CircuitBreaker.create(
              "payments", CircuitBreakerConfig.builder().openDuration(Duration.ZERO).build());
      breaker.tripOpen();
      CountDownLatch probing = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      Thread probe =
          Thread.ofVirtual()
              .start(
                  () ->
                      breaker
                          .protect(
                              VTask.of(
                                  () -> {
                                    probing.countDown();
                                    release.await();
                                    return "probe";
                                  }))
                          .runSafe());
      probing.await();

      Throwable rejection = catchThrowable(breaker.protect(VTask.succeed("x"))::run);

      release.countDown();
      probe.join();
      assertThat(rejection)
          .isInstanceOf(CircuitOpenException.class)
          .hasMessage("Circuit breaker 'payments' is HALF_OPEN, retry after PT10S");
      assertThat(rejection.getStackTrace()).isEmpty();
    }

    @Test
    @DisplayName("a rejection still takes suppressed failures, which a timeout adds")
    void rejectionTakesSuppressed() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();

      Throwable rejection = catchThrowable(breaker.protect(VTask.succeed("x"))::run);
      IllegalStateException alongside = new IllegalStateException("alongside");
      rejection.addSuppressed(alongside);

      assertThat(rejection.getSuppressed()).containsExactly(alongside);
    }

    @Test
    @DisplayName("one made with the public constructor records its stack trace")
    void publicConstructorKeepsTrace() {
      assertThat(
              new CircuitOpenException(CircuitBreaker.Status.OPEN, Duration.ZERO).getStackTrace())
          .isNotEmpty();
    }

    @Test
    @DisplayName("create refuses a null or blank name")
    void refusesNullOrBlankName() {
      CircuitBreakerConfig config = CircuitBreakerConfig.defaults();

      assertThatNullPointerException()
          .isThrownBy(() -> CircuitBreaker.create(null, config))
          .withMessage("name must not be null");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> CircuitBreaker.create(" ", config))
          .withMessage("name must not be blank");
    }
  }

  @Nested
  @DisplayName("Bulkhead")
  class Full {

    private final CountDownLatch release = new CountDownLatch(1);
    private Thread holder;

    /** Starts a thread that holds one of the bulkhead's permits until the test ends. */
    private void holdAPermit(Bulkhead bulkhead) throws InterruptedException {
      CountDownLatch holding = new CountDownLatch(1);
      holder =
          Thread.ofVirtual()
              .start(
                  () ->
                      bulkhead
                          .protect(
                              VTask.of(
                                  () -> {
                                    holding.countDown();
                                    release.await();
                                    return "holder";
                                  }))
                          .runSafe());
      holding.await();
    }

    @AfterEach
    void releaseThePermit() throws InterruptedException {
      release.countDown();
      if (holder != null) {
        holder.join();
      }
    }

    @Test
    @DisplayName("a wait that runs out rejects with no stack trace")
    void waitRunsOut() throws InterruptedException {
      Bulkhead bulkhead = Bulkhead.withMaxConcurrent(1);
      holdAPermit(bulkhead);

      Throwable rejection =
          catchThrowable(bulkhead.protectWithTimeout(VTask.succeed("x"), Duration.ZERO)::run);

      assertThat(rejection)
          .isInstanceOf(BulkheadFullException.class)
          .hasMessage("Bulkhead full: maxConcurrent=1, waiting=0");
      assertThat(rejection.getStackTrace()).isEmpty();
    }

    @Test
    @DisplayName("a full wait queue rejects with no stack trace, and the name")
    void waitQueueFull() throws InterruptedException {
      Bulkhead bulkhead =
          Bulkhead.create(
              "payments",
              BulkheadConfig.builder()
                  .maxConcurrent(1)
                  .maxWait(1)
                  .waitTimeout(Duration.ofMinutes(1))
                  .build());
      holdAPermit(bulkhead);
      Thread waiter =
          Thread.ofPlatform().start(() -> bulkhead.protect(VTask.succeed("w")).runSafe());
      await().until(() -> waiter.getState() == Thread.State.TIMED_WAITING);

      Throwable rejection = catchThrowable(bulkhead.protect(VTask.succeed("x"))::run);

      release.countDown();
      waiter.join();
      assertThat(rejection)
          .isInstanceOf(BulkheadFullException.class)
          .hasMessage("Bulkhead 'payments' full: maxConcurrent=1, waiting=1");
      assertThat(rejection.getStackTrace()).isEmpty();
    }

    @Test
    @DisplayName("an interrupted wait keeps its stack trace")
    void interruptedWaitKeepsTrace() throws InterruptedException {
      Bulkhead bulkhead = Bulkhead.withMaxConcurrent(1);
      holdAPermit(bulkhead);
      AtomicReference<Throwable> thrown = new AtomicReference<>();
      Thread waiter =
          Thread.ofPlatform()
              .start(() -> thrown.set(catchThrowable(bulkhead.protect(VTask.succeed("w"))::run)));
      await().until(() -> waiter.getState() == Thread.State.TIMED_WAITING);

      waiter.interrupt();
      waiter.join();

      assertThat(thrown.get()).isInstanceOf(BulkheadFullException.class);
      assertThat(thrown.get().getStackTrace()).isNotEmpty();
    }

    @Test
    @DisplayName("create refuses a null or blank name")
    void refusesNullOrBlankName() {
      BulkheadConfig config = BulkheadConfig.builder().build();

      assertThatNullPointerException()
          .isThrownBy(() -> Bulkhead.create(null, config))
          .withMessage("name must not be null");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> Bulkhead.create(" ", config))
          .withMessage("name must not be blank");
    }
  }
}
