// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.higherkindedj.hkt.vtask.VTaskKindHelper.VTASK;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.context.Context;
import org.higherkindedj.hkt.context.ContextException;
import org.higherkindedj.hkt.effect.context.ErrorContext;
import org.higherkindedj.hkt.effect.context.VTaskContext;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Resilience;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.VTaskMonad;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * An interrupt is a stop, not a failure, so every recovery that catches a failure lets it through:
 * an {@link InterruptedException}, bare or as {@code VTask.run()} wraps it, reaches the caller, and
 * the recovery's function never sees it. A task-side recovery passes the exception on as it was
 * thrown. A recovery inside a {@code Supplier}, as on an {@code IOPath}, passes it on as {@code
 * run()} reports one, in a {@code VTaskExecutionException} with the interrupt status set.
 */
@DisplayName("A recovery lets an interrupt through")
class RecoveryLetsInterruptsThroughTest {

  /** The two forms an interrupt takes: as a task throws it, and as {@code VTask.run()} wraps it. */
  enum Form {
    BARE,
    WRAPPED;

    Throwable make(InterruptedException interrupt) {
      return this == BARE ? interrupt : new VTaskExecutionException(interrupt);
    }
  }

  private final InterruptedException interrupt = new InterruptedException("stopped");
  private final AtomicBoolean functionRan = new AtomicBoolean();

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  private <T, R> Function<T, R> recording(R result) {
    return ignored -> {
      functionRan.set(true);
      return result;
    };
  }

  private static Throwable failureOf(Try<?> outcome) {
    assertThat(outcome.isFailure()).as("the run failed").isTrue();
    return catchThrowable(outcome::get);
  }

  /** A task-side recovery passes the interrupt on as it was thrown. */
  private void assertPassedOnAsThrown(Throwable thrown, Throwable sent) {
    assertThat(functionRan).as("the recovery's function ran").isFalse();
    assertThat(thrown).isSameAs(sent);
  }

  /**
   * A recovery inside a {@code Supplier} passes the interrupt on as {@code VTask.run()} reports it,
   * and sets the interrupt status for a bare one.
   */
  private void assertPassedOnAsRunReports(Throwable thrown, Throwable sent) {
    assertThat(functionRan).as("the recovery's function ran").isFalse();
    if (sent instanceof InterruptedException) {
      assertThat(thrown).isInstanceOf(VTaskExecutionException.class).hasCause(sent);
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    } else {
      // A wrapped interrupt may come from another thread, so the status is left alone
      assertThat(thrown).isSameAs(sent);
      assertThat(Thread.interrupted()).as("the interrupt status is set").isFalse();
    }
  }

  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  private static <T extends Throwable> RuntimeException sneakyThrow(Throwable failure) throws T {
    throw (T) failure;
  }

  private static <A> Supplier<A> throwing(Throwable failure) {
    return () -> {
      throw sneakyThrow(failure);
    };
  }

  @Nested
  @DisplayName("VTask")
  class VTaskTests {

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("recover")
    void recover(Form form) {
      Throwable sent = form.make(interrupt);
      VTask<String> task = VTask.<String>fail(sent).recover(recording("fallback"));

      assertPassedOnAsThrown(catchThrowable(task::execute), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("recoverWith")
    void recoverWith(Form form) {
      Throwable sent = form.make(interrupt);
      VTask<String> task =
          VTask.<String>fail(sent).recoverWith(recording(VTask.succeed("fallback")));

      assertPassedOnAsThrown(catchThrowable(task::execute), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("mapError")
    void mapError(Form form) {
      Throwable sent = form.make(interrupt);
      VTask<String> task =
          VTask.<String>fail(sent).mapError(recording(new IllegalStateException("mapped")));

      assertPassedOnAsThrown(catchThrowable(task::execute), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskMonad.handleErrorWith")
    void monadHandleErrorWith(Form form) {
      Throwable sent = form.make(interrupt);
      VTask<String> task =
          VTASK.narrow(
              VTaskMonad.INSTANCE.handleErrorWith(
                  VTASK.widen(VTask.<String>fail(sent)),
                  recording(VTASK.widen(VTask.succeed("fallback")))));

      assertPassedOnAsThrown(catchThrowable(task::execute), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("Resilience's fallback")
    void builderFallback(Form form) {
      Throwable sent = form.make(interrupt);
      VTask<String> task =
          Resilience.<String>builder(VTask.fail(sent)).withFallback(recording("fallback")).build();

      assertPassedOnAsThrown(catchThrowable(task::execute), sent);
    }

    @Test
    @DisplayName("recover still recovers a timeout, which is a failure")
    void recoverStillRecoversTimeout() {
      VTask<String> slow =
          VTask.of(
              () -> {
                Thread.sleep(10_000);
                return "late";
              });

      assertThat(slow.timeout(Duration.ofMillis(20)).recover(e -> "fallback").run())
          .isEqualTo("fallback");
    }
  }

  @Nested
  @DisplayName("VTaskPath")
  class VTaskPathTests {

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("handleError")
    void handleError(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          Path.<String>vtaskFail(sent).handleError(recording("fallback")).runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("handleErrorWith")
    void handleErrorWith(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          Path.<String>vtaskFail(sent)
              .handleErrorWith(recording(Path.vtaskPure("fallback")))
              .runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("mapError")
    void mapError(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          Path.<String>vtaskFail(sent)
              .mapError(recording(new IllegalStateException("mapped")))
              .runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("catching")
    void catching(Form form) {
      Throwable sent = form.make(interrupt);
      Try<?> outcome = Path.<String>vtaskFail(sent).catching(recording("typed error")).runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("asMaybe")
    void asMaybe(Form form) {
      Throwable sent = form.make(interrupt);
      Try<?> outcome = Path.<String>vtaskFail(sent).asMaybe().runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @Test
    @DisplayName("asTry holds an interrupt as a value")
    void asTryHoldsAnInterrupt() {
      assertThat(Path.<String>vtaskFail(interrupt).asTry().unsafeRun())
          .isEqualTo(Try.failure(interrupt));
    }

    @Test
    @DisplayName("handleError reaches its caller with the interrupt status set")
    void handleErrorKeepsTheStatus() {
      Throwable thrown =
          catchThrowable(
              () -> Path.<String>vtaskFail(interrupt).handleError(recording("x")).unsafeRun());

      assertThat(thrown).isInstanceOf(VTaskExecutionException.class).hasCause(interrupt);
      assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    @DisplayName("handleError still recovers a timeout, which is a failure")
    void handleErrorStillRecoversTimeout() {
      VTaskPath<String> slow =
          Path.vtask(
              () -> {
                Thread.sleep(10_000);
                return "late";
              });

      assertThat(slow.timeout(Duration.ofMillis(20)).handleError(e -> "fallback").unsafeRun())
          .isEqualTo("fallback");
    }

    @Test
    @DisplayName("handleError lets through the interrupt of a caller cancelled while it waits")
    void handleErrorLetsThroughACancelledCaller() throws InterruptedException {
      CountDownLatch waiting = new CountDownLatch(1);
      VTaskPath<String> request =
          Path.<String>vtask(
                  () -> {
                    waiting.countDown();
                    Thread.sleep(10_000);
                    return "late";
                  })
              .handleError(recording("fallback"));
      AtomicReference<Try<String>> outcome = new AtomicReference<>();

      Thread caller = Thread.ofVirtual().start(() -> outcome.set(request.runSafe()));
      assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
      caller.interrupt();
      assertThat(caller.join(Duration.ofSeconds(5))).isTrue();

      assertThat(failureOf(outcome.get())).isInstanceOf(InterruptedException.class);
      assertThat(functionRan).isFalse();
    }

    @Test
    @DisplayName("PathOps.firstVTaskSuccess stops at an interrupt, starting no further path")
    void firstSuccessStopsAtAnInterrupt() {
      AtomicBoolean secondRan = new AtomicBoolean();
      VTaskPath<String> first = Path.vtaskFail(interrupt);
      VTaskPath<String> second =
          Path.vtask(
              () -> {
                secondRan.set(true);
                return "second";
              });

      Throwable thrown =
          catchThrowable(() -> PathOps.firstVTaskSuccess(List.of(first, second)).unsafeRun());

      assertThat(secondRan).isFalse();
      assertThat(thrown).isInstanceOf(VTaskExecutionException.class).hasCause(interrupt);
      assertThat(Thread.interrupted()).isTrue();
    }
  }

  @Nested
  @DisplayName("IOPath")
  class IOPathTests {

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("handleError")
    void handleError(Form form) {
      Throwable sent = form.make(interrupt);
      IOPath<String> path =
          Path.io(RecoveryLetsInterruptsThroughTest.<String>throwing(sent))
              .handleError(recording("fallback"));

      assertPassedOnAsRunReports(catchThrowable(path::unsafeRun), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("handleErrorWith")
    void handleErrorWith(Form form) {
      Throwable sent = form.make(interrupt);
      IOPath<String> path =
          Path.io(RecoveryLetsInterruptsThroughTest.<String>throwing(sent))
              .handleErrorWith(recording(Path.ioPure("fallback")));

      assertPassedOnAsRunReports(catchThrowable(path::unsafeRun), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("catching")
    void catching(Form form) {
      Throwable sent = form.make(interrupt);
      IOPath<?> path =
          Path.io(RecoveryLetsInterruptsThroughTest.<String>throwing(sent))
              .catching(recording("typed error"));

      assertPassedOnAsRunReports(catchThrowable(path::unsafeRun), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("asMaybe")
    void asMaybe(Form form) {
      Throwable sent = form.make(interrupt);
      IOPath<?> path = Path.io(RecoveryLetsInterruptsThroughTest.<String>throwing(sent)).asMaybe();

      assertPassedOnAsRunReports(catchThrowable(path::unsafeRun), sent);
    }

    @Test
    @DisplayName("asTry holds an interrupt as a value")
    void asTryHoldsAnInterrupt() {
      IOPath<String> interrupted = Path.io(RecoveryLetsInterruptsThroughTest.throwing(interrupt));

      assertThat(interrupted.asTry().unsafeRun()).isEqualTo(Try.failure(interrupt));
    }

    @Test
    @DisplayName("withResource reports an interrupt from close() as VTask.run() does")
    void withResourceReportsAnInterruptedClose() {
      AutoCloseable resource =
          () -> {
            throw interrupt;
          };

      Throwable thrown =
          catchThrowable(() -> IOPath.withResource(() -> resource, r -> "used").unsafeRun());

      assertThat(thrown).isInstanceOf(VTaskExecutionException.class).hasCause(interrupt);
      assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    @DisplayName("handleError still recovers a timeout, which is a failure")
    void handleErrorStillRecoversTimeout() {
      IOPath<String> slow =
          Path.io(
              () -> {
                try {
                  Thread.sleep(10_000);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  throw new IllegalStateException("stopped by the timeout", e);
                }
                return "late";
              });

      assertThat(slow.withTimeout(Duration.ofMillis(20)).handleError(e -> "fallback").unsafeRun())
          .isEqualTo("fallback");
    }

    @Test
    @DisplayName("handleError lets through a caller's interrupt that withTimeout reports")
    void handleErrorLetsThroughATimedCallersInterrupt() throws InterruptedException {
      CountDownLatch waiting = new CountDownLatch(1);
      IOPath<String> request =
          Path.io(
                  () ->
                      VTask.of(
                              () -> {
                                waiting.countDown();
                                Thread.sleep(10_000);
                                return "late";
                              })
                          .run())
              .withTimeout(Duration.ofSeconds(10))
              .handleError(recording("fallback"));
      AtomicReference<Try<String>> outcome = new AtomicReference<>();

      Thread caller = Thread.ofVirtual().start(() -> outcome.set(request.runSafe()));
      assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
      caller.interrupt();
      assertThat(caller.join(Duration.ofSeconds(5))).isTrue();

      assertThat(failureOf(outcome.get()))
          .isInstanceOf(VTaskExecutionException.class)
          .hasCauseInstanceOf(InterruptedException.class);
      assertThat(functionRan).isFalse();
    }
  }

  @Nested
  @DisplayName("Effect contexts")
  class EffectContextTests {

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskContext.recover")
    void vtaskContextRecover(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          VTaskContext.<String>fail(sent).recover(recording("fallback")).runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskContext.recoverWith")
    void vtaskContextRecoverWith(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          VTaskContext.<String>fail(sent)
              .recoverWith(recording(VTaskContext.of(() -> "fallback")))
              .runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskContext.orElse")
    void vtaskContextOrElse(Form form) {
      Throwable sent = form.make(interrupt);
      Try<String> outcome =
          VTaskContext.<String>fail(sent)
              .orElse(
                  () -> {
                    functionRan.set(true);
                    return VTaskContext.of(() -> "fallback");
                  })
              .runSafe();

      assertPassedOnAsThrown(failureOf(outcome), sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskContext.runOrElse")
    void vtaskContextRunOrElse(Form form) {
      Throwable sent = form.make(interrupt);

      Throwable thrown = catchThrowable(() -> VTaskContext.<String>fail(sent).runOrElse("default"));

      assertPassedOnAsRunReports(thrown, sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("VTaskContext.runOrElseGet")
    void vtaskContextRunOrElseGet(Form form) {
      Throwable sent = form.make(interrupt);

      Throwable thrown =
          catchThrowable(() -> VTaskContext.<String>fail(sent).runOrElseGet(recording("default")));

      assertPassedOnAsRunReports(thrown, sent);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("ErrorContext.io")
    void errorContextIo(Form form) {
      Throwable sent = form.make(interrupt);

      Throwable thrown =
          catchThrowable(
              () ->
                  ErrorContext.<String, String>io(
                          () -> {
                            throw sent;
                          },
                          recording("typed error"))
                      .runIO()
                      .unsafeRun());

      assertPassedOnAsRunReports(thrown, sent);
    }
  }

  @Nested
  @DisplayName("Library wrappers")
  class LibraryWrapperTests {

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("a retry stops at an interrupt and a recovery after it lets the interrupt through")
    void retryStopsAtAnInterrupt(Form form) {
      Throwable sent = form.make(interrupt);
      AtomicInteger attempts = new AtomicInteger();
      VTaskPath<String> retried =
          Path.<String>vtask(
                  () -> {
                    attempts.incrementAndGet();
                    throw sneakyThrow(sent);
                  })
              .withRetry(RetryPolicy.fixed(3, Duration.ZERO))
              .handleError(recording("fallback"));

      assertPassedOnAsThrown(failureOf(retried.runSafe()), sent);
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("LazyPath.get reports an interrupt as VTask.run() does")
    void lazyPathGetReportsAnInterrupt() {
      LazyPath<String> lazy =
          LazyPath.deferThrowable(
              () -> {
                throw interrupt;
              });

      Throwable thrown = catchThrowable(lazy::get);

      assertThat(thrown).isInstanceOf(VTaskExecutionException.class).hasCause(interrupt);
      assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    @DisplayName("Context.toVTask fails with an interrupt the context reports, as itself")
    void contextToVTaskReportsAnInterrupt() {
      VTask<String> task =
          Context.<String, String>fail(interrupt).toVTask().recover(recording("fallback"));

      assertPassedOnAsThrown(catchThrowable(task::execute), interrupt);
    }

    @Test
    @DisplayName("Context.toVTask fails with any other checked failure as the context reports it")
    void contextToVTaskKeepsOtherFailures() {
      IOException down = new IOException("down");

      Throwable thrown = catchThrowable(Context.<String, String>fail(down).toVTask()::execute);

      assertThat(thrown).isInstanceOf(ContextException.class).hasCause(down);
    }
  }

  @Nested
  @DisplayName("Scope joins")
  class ScopeJoinTests {

    private Scope<String, List<String>> interrupted() {
      return Scope.<String>allSucceed().fork(VTask.fail(interrupt));
    }

    @Test
    @DisplayName("joinSafe holds an interrupt as a value")
    void joinSafeHoldsAnInterrupt() {
      Try<List<String>> outcome = interrupted().joinSafe().run();

      assertThat(Interrupts.isInterrupt(failureOf(outcome))).isTrue();
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("joinEither holds an interrupt as a Left")
    void joinEitherHoldsAnInterrupt() {
      Either<Throwable, List<String>> outcome = interrupted().joinEither().run();

      assertThat(outcome.isLeft()).isTrue();
      assertThat(Interrupts.isInterrupt(outcome.getLeft())).isTrue();
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("a timeout round joinSafe reports the interrupt of its caller")
    void joinSafeKeepsItsCallersInterruptForATimeout() throws InterruptedException {
      CountDownLatch waiting = new CountDownLatch(1);
      VTask<Try<List<String>>> joined =
          Scope.<String>allSucceed()
              .fork(
                  VTask.of(
                      () -> {
                        waiting.countDown();
                        Thread.sleep(10_000);
                        return "late";
                      }))
              .joinSafe()
              .timeout(Duration.ofSeconds(20));
      AtomicReference<Try<Try<List<String>>>> outcome = new AtomicReference<>();

      Thread caller = Thread.ofVirtual().start(() -> outcome.set(joined.runSafe()));
      assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
      caller.interrupt();
      assertThat(caller.join(Duration.ofSeconds(5))).isTrue();

      assertThat(failureOf(outcome.get())).isInstanceOf(InterruptedException.class);
    }

    @Test
    @DisplayName("joinMaybe lets an interrupt through rather than giving Nothing")
    void joinMaybeLetsAnInterruptThrough() {
      Throwable thrown = catchThrowable(() -> interrupted().joinMaybe().run());

      assertThat(Interrupts.isInterrupt(thrown)).isTrue();
    }
  }

  @Nested
  @DisplayName("Context")
  class ContextTests {

    private Context<String, String> interrupted(Form form) {
      return Context.fail(form.make(interrupt));
    }

    private void assertPassedOnByContext(Throwable thrown) {
      assertThat(functionRan).as("the recovery's function ran").isFalse();
      assertThat(Interrupts.isInterrupt(ContextException.unwrap(thrown))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("recover")
    void recover(Form form) {
      Context<String, String> context = interrupted(form).recover(recording("fallback"));

      assertPassedOnByContext(catchThrowable(context::run));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("recoverWith")
    void recoverWith(Form form) {
      Context<String, String> context =
          interrupted(form).recoverWith(recording(Context.succeed("fallback")));

      assertPassedOnByContext(catchThrowable(context::run));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("mapError")
    void mapError(Form form) {
      Context<String, String> context =
          interrupted(form).mapError(recording(new IllegalStateException("mapped")));

      assertPassedOnByContext(catchThrowable(context::run));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Form.class)
    @DisplayName("toMaybe")
    void toMaybe(Form form) {
      Context<String, String> context = interrupted(form);

      assertPassedOnByContext(catchThrowable(context::toMaybe));
    }
  }
}
