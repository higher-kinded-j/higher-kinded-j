// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.function.Function;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Interrupts: telling an interrupt from a failure")
class InterruptsTest {

  @Nested
  @DisplayName("isInterrupt()")
  class IsInterruptTests {

    @Test
    @DisplayName("is true for a bare InterruptedException")
    void bareInterruptIsAnInterrupt() {
      assertThat(Interrupts.isInterrupt(new InterruptedException("stopped"))).isTrue();
    }

    @Test
    @DisplayName("is true for an InterruptedException as VTask.run() wraps it")
    void wrappedInterruptIsAnInterrupt() {
      assertThat(
              Interrupts.isInterrupt(
                  new VTaskExecutionException(new InterruptedException("stopped"))))
          .isTrue();
    }

    @Test
    @DisplayName("is false for a VTaskExecutionException wrapping another exception")
    void wrappedFailureIsNotAnInterrupt() {
      assertThat(Interrupts.isInterrupt(new VTaskExecutionException(new IOException("down"))))
          .isFalse();
    }

    @Test
    @DisplayName("is false for an InterruptedException in any other wrapper")
    void otherWrapperIsNotAnInterrupt() {
      assertThat(
              Interrupts.isInterrupt(
                  new RuntimeException("retry stopped", new InterruptedException("stopped"))))
          .isFalse();
    }

    @Test
    @DisplayName("is false for an ordinary failure")
    void ordinaryFailureIsNotAnInterrupt() {
      assertThat(Interrupts.isInterrupt(new IllegalStateException("broken"))).isFalse();
    }
  }

  @Nested
  @DisplayName("throwIfInterrupt()")
  class ThrowIfInterruptTests {

    @Test
    @DisplayName("throws a bare InterruptedException as it is, unchecked")
    void throwsBareInterrupt() {
      InterruptedException interrupt = new InterruptedException("stopped");

      assertThatThrownBy(() -> Interrupts.throwIfInterrupt(interrupt)).isSameAs(interrupt);
    }

    @Test
    @DisplayName("throws a wrapped interrupt as it is")
    void throwsWrappedInterrupt() {
      VTaskExecutionException wrapped =
          new VTaskExecutionException(new InterruptedException("stopped"));

      assertThatThrownBy(() -> Interrupts.throwIfInterrupt(wrapped)).isSameAs(wrapped);
    }

    @Test
    @DisplayName("returns for a failure, so the recovery goes on")
    void returnsForFailure() {
      assertThatCode(() -> Interrupts.throwIfInterrupt(new IOException("down")))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("recoverWithAnyFailure()")
  class RecoverWithAnyFailureTests {

    @Test
    @DisplayName("hands an interrupt to the recovery, which a plain recoverWith lets through")
    void handsOnAnInterrupt() throws Throwable {
      InterruptedException interrupt = new InterruptedException("stopped");

      VTask<String> recovered =
          Interrupts.recoverWithAnyFailure(
              VTask.fail(interrupt),
              failure -> VTask.succeed(failure == interrupt ? "closed" : "other"));

      assertThat(recovered.execute()).isEqualTo("closed");
    }

    @Test
    @DisplayName("hands on an interrupt from a task whose class wraps the functions it is given")
    void handsOnAnInterruptFromAnOverridingTask() throws Throwable {
      VTask<String> recovered =
          Interrupts.recoverWithAnyFailure(
              new Traced<>(VTask.fail(new InterruptedException("stopped"))),
              failure -> VTask.succeed("closed"));

      assertThat(recovered.execute()).isEqualTo("closed");
    }

    /** A user's decorator, whose own recoverWith hands on a function of its own. */
    private record Traced<A>(VTask<A> inner) implements VTask<A> {

      @Override
      public A execute() throws Throwable {
        return inner.execute();
      }

      @Override
      public VTask<A> recoverWith(Function<? super Throwable, ? extends VTask<A>> recovery) {
        return new Traced<>(inner.recoverWith(failure -> recovery.apply(failure)));
      }
    }

    @Test
    @DisplayName("gives the task's own value when it succeeds")
    void keepsSuccess() throws Throwable {
      VTask<String> recovered =
          Interrupts.recoverWithAnyFailure(
              VTask.succeed("value"), failure -> VTask.succeed("fallback"));

      assertThat(recovered.execute()).isEqualTo("value");
    }

    @Test
    @DisplayName("refuses a recovery that returns null")
    void refusesNullRecovery() {
      VTask<String> recovered =
          Interrupts.recoverWithAnyFailure(VTask.fail(new IOException("down")), failure -> null);

      assertThatThrownBy(recovered::execute)
          .isInstanceOf(NullPointerException.class)
          .hasMessage("recovery must not return null");
    }
  }
}
