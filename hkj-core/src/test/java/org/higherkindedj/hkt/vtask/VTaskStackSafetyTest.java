// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.vtask.VTaskKindHelper.VTASK;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.exception.KindUnwrapException;
import org.higherkindedj.hkt.free.Free;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("VTask chains")
class VTaskStackSafetyTest {
  private static final int DEPTH = 100_000;
  private static final ScopedValue<String> REQUEST = ScopedValue.newInstance();

  @Nested
  @DisplayName("Deep chains")
  class DeepChains {
    @Test
    @DisplayName("A hundred thousand maps can run on a platform thread")
    void deepMaps() throws Exception {
      VTask<Integer> task = VTask.succeed(0);
      for (int i = 0; i < DEPTH; i++) {
        task = task.map(value -> value + 1);
      }

      assertThat(onPlatformThread(task::run)).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("A hundred thousand flatMaps can run on a platform thread")
    void deepFlatMaps() throws Exception {
      VTask<Integer> task = VTask.succeed(0);
      for (int i = 0; i < DEPTH; i++) {
        task = task.flatMap(value -> VTask.succeed(value + 1));
      }

      assertThat(onPlatformThread(task::run)).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("A continuation can build the next task a hundred thousand times")
    void recursiveFlatMaps() throws Exception {
      assertThat(onPlatformThread(countdown(DEPTH)::run)).isZero();
    }

    @Test
    @DisplayName("ListTraverse into VTask runs a hundred thousand effects in order")
    void deepListTraverse() throws Exception {
      List<Integer> numbers = IntStream.range(0, DEPTH).boxed().toList();
      var traversed =
          ListTraverse.INSTANCE.traverse(
              VTaskMonad.INSTANCE, value -> VTask.succeed(value + 1), LIST.widen(numbers));
      var result = onPlatformThread(VTASK.narrow(traversed)::run);

      assertThat(LIST.narrow(result)).hasSize(DEPTH).startsWith(1, 2).endsWith(DEPTH - 1, DEPTH);
    }

    @Test
    @DisplayName("Free.foldMap into VTask runs a hundred thousand instructions")
    @SuppressWarnings("migration-nudge") // Exercises the core Free interpreter directly.
    void deepFreeInterpretation() throws Exception {
      Free<IdKind.Witness, Integer> program = Free.pure(0);
      Free<IdKind.Witness, Integer> increment = Free.liftF(Id.of(1), IdMonad.instance());
      for (int i = 0; i < DEPTH; i++) {
        program = program.flatMap(total -> increment.map(value -> total + value));
      }
      Natural<IdKind.Witness, VTaskKind.Witness> toVTask =
          new Natural<>() {
            @Override
            public <A> Kind<VTaskKind.Witness, A> apply(Kind<IdKind.Witness, A> value) {
              return VTask.succeed(ID.narrow(value).value());
            }
          };

      assertThat(onPlatformThread(VTASK.narrow(program.foldMap(toVTask, VTaskMonad.INSTANCE))::run))
          .isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("A hundred thousand handlers let one interrupt through, as it was thrown")
    void deepHandlersPassAnInterruptOn() throws Exception {
      InterruptedException interrupt = new InterruptedException("cancelled");
      VTask<Integer> task = VTask.fail(interrupt);
      for (int i = 0; i < DEPTH; i++) {
        task = task.recover(_ -> 0).recoverWith(_ -> VTask.succeed(0)).mapError(_ -> new Error());
      }

      assertThatTry(onPlatformThread(task::runSafe))
          .isFailure()
          .hasExceptionSatisfying(failure -> assertThat(failure).isSameAs(interrupt));
    }

    @Test
    @DisplayName("Brackets can nest a hundred thousand deep, each releasing its resource")
    void deepBrackets() throws Exception {
      AtomicInteger released = new AtomicInteger();

      assertThatEither(onPlatformThread(nestedBrackets(DEPTH, released).run()::run)).hasRight(0);

      assertThat(released).hasValue(DEPTH + 1);
    }

    @Test
    @DisplayName("Recover sees a successful deep chain and leaves its value alone")
    void deepRecoveryKeepsTheSuccess() throws Exception {
      VTask<Integer> task = VTask.succeed(0);
      for (int i = 0; i < DEPTH; i++) {
        task = task.map(Function.identity()).recover(_ -> -1);
      }

      assertThatTry(onPlatformThread(task::runSafe)).isSuccess().hasValue(0);
    }

    @Test
    @DisplayName("Then and peek run a deep chain in order")
    void deepSequencingAndObservation() throws Exception {
      AtomicInteger next = new AtomicInteger();
      VTask<Integer> task = VTask.succeed(0);
      for (int i = 0; i < DEPTH; i++) {
        task =
            task.peek(value -> assertThat(value).isEqualTo(next.get()))
                .then(() -> VTask.succeed(next.incrementAndGet()));
      }

      assertThat(onPlatformThread(task::run)).isEqualTo(DEPTH);
    }
  }

  @Nested
  @DisplayName("Execution contracts")
  class ExecutionContracts {
    @Test
    @DisplayName("Execute passes a checked failure through the chain by identity")
    void executeKeepsTheCheckedThrowable() {
      IOException failure = new IOException("disk");
      VTask<Integer> task =
          VTask.succeed(1)
              .flatMap(_ -> VTask.<Integer>fail(failure))
              .map(value -> value + 1)
              .peek(_ -> {});

      assertThatThrownBy(task::execute).isSameAs(failure);
    }

    @Test
    @DisplayName("A handler does not catch failures from downstream steps")
    void handlersOnlyCoverTheirSource() {
      IOException failure = new IOException("downstream");
      VTask<Integer> task =
          VTask.succeed(1)
              .recover(
                  error -> {
                    throw new AssertionError("Downstream error reached the handler", error);
                  })
              .flatMap(_ -> VTask.fail(failure));

      assertThatThrownBy(task::execute).isSameAs(failure);
    }

    @Test
    @DisplayName("A recovery task's failure reaches only the outer handler")
    void failureOfRecoveryTaskReachesOuterHandler() throws Throwable {
      IOException source = new IOException("source");
      IOException fallback = new IOException("fallback");
      IOException mapped = new IOException("mapped");
      VTask<Integer> task =
          VTask.<Integer>fail(source)
              .recoverWith(
                  error -> {
                    assertThat(error).isSameAs(source);
                    return VTask.succeed(1).flatMap(_ -> VTask.fail(fallback));
                  })
              .mapError(
                  error -> {
                    assertThat(error).isSameAs(fallback);
                    return mapped;
                  })
              .recover(
                  error -> {
                    assertThat(error).isSameAs(mapped);
                    return 42;
                  });

      assertThat(task.execute()).isEqualTo(42);
    }

    @Test
    @DisplayName("A handler runs on the interrupted caller, which keeps its interrupt flag")
    void retainsInterruptStatusAcrossSteps() throws Throwable {
      IOException cutShort = new IOException("cut short");
      Thread caller = Thread.currentThread();
      VTask<Integer> task =
          VTask.<Integer>fail(cutShort)
              .recoverWith(
                  error -> {
                    assertThat(error).isSameAs(cutShort);
                    assertThat(caller.isInterrupted()).isTrue();
                    return VTask.succeed(1);
                  })
              .flatMap(
                  value -> {
                    assertThat(Thread.currentThread()).isSameAs(caller);
                    assertThat(caller.isInterrupted()).isTrue();
                    return VTask.succeed(value + 1);
                  });

      caller.interrupt();
      try {
        assertThat(task.execute()).isEqualTo(2);
        assertThat(caller.isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("Both static and dynamic steps see the caller's scope and held permit")
    void staysInTheCallersScopeAndBulkhead() {
      Bulkhead bulkhead = Bulkhead.withMaxConcurrent(1);
      Thread caller = Thread.currentThread();
      VTask<String> task =
          VTask.succeed("order")
              .map(
                  order -> {
                    assertThat(Thread.currentThread()).isSameAs(caller);
                    return REQUEST.get() + " " + order;
                  })
              .flatMap(
                  order ->
                      bulkhead.protectWithTimeout(
                          VTask.succeed(order).map(value -> value + " " + REQUEST.get()),
                          Duration.ZERO));

      assertThat(ScopedValue.where(REQUEST, "request").call(bulkhead.protect(task)::run))
          .isEqualTo("request order request");
    }

    @Test
    @DisplayName("Task-returning steps keep their null-result messages")
    @SuppressWarnings("DataFlowIssue") // The null results exercise each step's validation.
    void retainsNullMessages() {
      VTask<Integer> success = VTask.succeed(1);
      VTask<Integer> failure = VTask.fail(new IOException("disk"));

      assertThatThrownBy(success.flatMap(_ -> null)::execute)
          .isInstanceOf(KindUnwrapException.class)
          .hasMessage("Function f in flatMap returned null, which is not allowed");
      assertThatThrownBy(success.then(() -> null)::execute)
          .isInstanceOf(NullPointerException.class)
          .hasMessage("next supplier returned null");
      assertThatThrownBy(failure.recoverWith(_ -> null)::execute)
          .isInstanceOf(KindUnwrapException.class)
          .hasMessage(
              "Function recoveryFunction in recoverWith returned null, which is not allowed");
      assertThatThrownBy(failure.mapError(_ -> null)::execute)
          .isInstanceOf(NullPointerException.class)
          .hasMessage(
              "Cannot throw exception because the return value of \"java.util.function.Function.apply(Object)\" is null");
    }

    @Test
    @DisplayName("Peek passes a hand-written null through execute and to the observer")
    @SuppressWarnings("DataFlowIssue") // A raw task can violate its result contract.
    void peekCanObserveRawNull() throws Throwable {
      VTask<String> raw = () -> null;
      AtomicInteger calls = new AtomicInteger();
      VTask<String> observed =
          raw.peek(
              value -> {
                assertThat(value).isNull();
                calls.incrementAndGet();
              });

      assertThat(observed.execute()).isNull();
      assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("Deep tasks compare by identity and can be printed without walking the chain")
    void identityEqualityAndPrinting() {
      VTask<Integer> left = VTask.succeed(0);
      VTask<Integer> right = left;
      Function<Integer, Integer> identity = Function.identity();
      for (int i = 0; i < DEPTH; i++) {
        left = left.map(identity);
        right = right.map(identity);
      }

      assertThat(left.equals(left)).isTrue();
      assertThat(left.equals(right)).isFalse();
      assertThat(left.toString()).isNotBlank();
    }

    @Test
    @DisplayName("Concurrent Par runs of one chain keep their continuations to themselves")
    void concurrentRunsKeepSeparateState() {
      CyclicBarrier bothInTheSource = new CyclicBarrier(2);
      AtomicInteger input = new AtomicInteger();
      VTask<Integer> task =
          VTask.of(
              () -> {
                int seed = input.incrementAndGet();
                bothInTheSource.await(10, TimeUnit.SECONDS);
                return seed;
              });
      for (int i = 0; i < 16; i++) {
        task = task.map(value -> value + 1).flatMap(value -> VTask.succeed(value + 1));
      }

      assertThat(Par.all(List.of(task, task)).run()).containsExactlyInAnyOrder(33, 34);
    }
  }

  private static VResultPath<String, Integer> nestedBrackets(int n, AtomicInteger released) {
    return VResultPath.bracketOutcome(
        Path.vresultRight(n),
        held -> held == 0 ? Path.vresultRight(0) : nestedBrackets(held - 1, released),
        (held, outcome) -> VTask.exec(released::incrementAndGet),
        Throwable::toString);
  }

  private static VTask<Integer> countdown(int n) {
    return VTask.succeed(n).flatMap(value -> value == 0 ? VTask.succeed(0) : countdown(value - 1));
  }

  private static <A> A onPlatformThread(Callable<A> action)
      throws InterruptedException, ExecutionException {
    FutureTask<A> result = new FutureTask<>(action);
    Thread.ofPlatform().start(result).join();
    return result.get();
  }
}
