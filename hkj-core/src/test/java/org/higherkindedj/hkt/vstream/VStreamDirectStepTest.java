// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks the shared public-pull/direct-step contract and sources used by direct stages. */
@DisplayName("Direct stream steps")
class VStreamDirectStepTest {

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  @Test
  @DisplayName("an iterator is untouched until the pull task runs")
  void iteratorIsDeferred() throws Throwable {
    AtomicInteger asked = new AtomicInteger();
    AtomicInteger read = new AtomicInteger();
    Iterator<Integer> iterator =
        new Iterator<>() {
          @Override
          public boolean hasNext() {
            asked.incrementAndGet();
            return read.get() < 2;
          }

          @Override
          public Integer next() {
            return read.incrementAndGet();
          }
        };
    VStream<Integer> source = VStream.fromIterator(iterator);
    var pull = source.pull();
    assertThat(asked).hasValue(0);
    assertThat(read).hasValue(0);

    var first = (VStream.Step.Emit<Integer>) pull.execute();
    assertThat(first.value()).isEqualTo(1);
    assertThat(asked).hasValue(1);
    assertThat(read).hasValue(1);
    assertThat(first.tail().toList().run()).containsExactly(2);
    assertThat(source.toList().run()).isEmpty();
  }

  @Test
  @DisplayName("the public pull and direct entry reject the same null step")
  void refusesNullSteps() {
    SteppedStream<Integer> invalid =
        new SteppedStream<>() {
          @Override
          Step<Integer> step() {
            return null;
          }
        };
    assertThatNullPointerException()
        .isThrownBy(() -> invalid.pull().execute())
        .withMessage("the task returned null, and a VTask always gives a value");
    assertThatNullPointerException()
        .isThrownBy(() -> Executing.pulled(invalid))
        .withMessage("the task returned null, and a VTask always gives a value");
  }

  @Test
  @DisplayName("a bare interrupt from a direct step sets the interrupt status")
  void interruptSetsStatus() {
    InterruptedException interrupted = new InterruptedException("stop");
    SteppedStream<Integer> source =
        new SteppedStream<>() {
          @Override
          Step<Integer> step() throws Throwable {
            throw interrupted;
          }
        };
    assertThatThrownBy(() -> source.pull().execute()).isSameAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
    Thread.interrupted();
    assertThatThrownBy(() -> Executing.pulled(source)).isSameAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  @Test
  @DisplayName("filter and concat chains built in a loop keep their result")
  void longChains() {
    VStream<Integer> filtered = VStream.of(1);
    VStream<Integer> concatenated = VStream.of(1);
    for (int n = 0; n < 15_000; n++) {
      filtered = filtered.filter(x -> true);
    }
    for (int n = 0; n < 1_000; n++) {
      concatenated = concatenated.concat(VStream.empty());
    }
    assertThat(filtered.toList().run()).isEqualTo(List.of(1));
    assertThat(concatenated.toList().run()).isEqualTo(List.of(1));
  }

  @Test
  @DisplayName("an unreached nested concat hands on the inner step without losing either stream")
  void handsOnNestedConcat() {
    assertThat(VStream.<Integer>empty().concat(VStream.of(1).concat(VStream.of(2))).toList().run())
        .containsExactly(1, 2);
  }

  @Test
  @DisplayName("a failing nested concat closes what its unreached wrapper has now pulled")
  void closesNestedConcatAfterFailure() {
    AtomicInteger closed = new AtomicInteger();
    AtomicInteger unreached = new AtomicInteger();
    IllegalStateException failure = new IllegalStateException("failed");
    VStream<Integer> failing =
        new VStream<>() {
          @Override
          public VTask<Step<Integer>> pull() {
            return VTask.fail(failure);
          }

          @Override
          public VTask<Unit> close() {
            return VTask.exec(closed::incrementAndGet);
          }
        };
    VStream<Integer> nested =
        failing.concat(VStream.of(2).onFinalize(VTask.exec(unreached::incrementAndGet)));
    assertThatThrownBy(() -> DerivedStream.unreached(nested).toList().run()).isSameAs(failure);
    assertThat(closed).hasValue(1);
    assertThat(unreached).hasValue(0);
  }

  static Stream<Arguments> recoveries() {
    return Stream.of(
        arguments("recover", (UnaryOperator<VStream<Integer>>) s -> s.recover(_ -> -1)),
        arguments(
            "recoverWith",
            (UnaryOperator<VStream<Integer>>) s -> s.recoverWith(_ -> VStream.of(-1))),
        arguments(
            "mapError",
            (UnaryOperator<VStream<Integer>>)
                s -> s.mapError(_ -> new IllegalArgumentException("seen")).recover(_ -> -1)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("recoveries")
  @DisplayName("a recovery straight after a hand-written stream sees its pull throw")
  void recoveriesSeeAPullThatThrows(String name, UnaryOperator<VStream<Integer>> recovery) {
    VStream<Integer> broken =
        () -> {
          throw new IllegalStateException("build");
        };

    assertThat(recovery.apply(broken).toList().run()).containsExactly(-1);
  }

  @Test
  @DisplayName("mapError and onError see a hand-written stream's pull throw")
  void mapErrorAndOnErrorSeeAPullThatThrows() {
    List<String> seen = new ArrayList<>();
    VStream<Integer> broken =
        () -> {
          throw new IllegalStateException("build");
        };

    assertThatThrownBy(
            () ->
                broken
                    .mapError(e -> new IllegalArgumentException("mapped " + e.getMessage()))
                    .toList()
                    .run())
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("mapped build");
    assertThatThrownBy(() -> broken.onError(e -> seen.add(e.getMessage())).toList().run())
        .hasMessage("build");
    assertThat(seen).containsExactly("build");
  }

  @Test
  @DisplayName("recover sees a hand-written stream's pull throw through a converted stage")
  void recoverSeesHandWrittenPullThrowThroughConvertedStage() {
    IllegalStateException failure = new IllegalStateException("hand-written pull fails");
    VStream<Integer> handWritten =
        new VStream<>() {
          @Override
          public VTask<Step<Integer>> pull() {
            throw failure;
          }

          @Override
          public VTask<Unit> close() {
            return VTask.succeed(Unit.INSTANCE);
          }
        };
    // The map stage pulls the hand-written stream only as its own step runs, so recover sees the
    // throw as a failed pull.
    VStream<Integer> pipeline = handWritten.map(n -> n * 10).recover(e -> -1);
    assertThat(pipeline.toList().run()).containsExactly(-1);
  }

  @Test
  @DisplayName("mapError sees a hand-written stream's pull throw through a converted stage")
  void mapErrorSeesHandWrittenPullThrowThroughConvertedStage() {
    IllegalStateException failure = new IllegalStateException("hand-written pull fails");
    VStream<Integer> handWritten =
        new VStream<>() {
          @Override
          public VTask<Step<Integer>> pull() {
            throw failure;
          }

          @Override
          public VTask<Unit> close() {
            return VTask.succeed(Unit.INSTANCE);
          }
        };
    VStream<Integer> pipeline =
        handWritten.map(n -> n * 10).mapError(e -> new IllegalStateException("mapped: " + e));
    assertThatThrownBy(() -> pipeline.toList().run())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("mapped: java.lang.IllegalStateException: hand-written pull fails");
  }
}
