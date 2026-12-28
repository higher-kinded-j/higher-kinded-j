// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.time.Duration;
import java.time.Instant;
import java.util.AbstractList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks that stream stages preserve one-element laziness and repeatable tails. */
@DisplayName("Stream stages preserve one-element laziness and repeatable tails")
class VStreamDirectStepLazinessTest {

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  static Stream<Arguments> operators() {
    return Stream.of(
        arguments("map", (Function<VStream<Integer>, VStream<Integer>>) s -> s.map(n -> n + 1)),
        arguments(
            "filter", (Function<VStream<Integer>, VStream<Integer>>) s -> s.filter(n -> true)),
        arguments(
            "mapTask",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.mapTask(VTask::succeed)),
        arguments(
            "flatMap", (Function<VStream<Integer>, VStream<Integer>>) s -> s.flatMap(VStream::of)),
        arguments("take", (Function<VStream<Integer>, VStream<Integer>>) s -> s.take(3)),
        arguments(
            "takeWhile",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.takeWhile(n -> true)),
        arguments(
            "dropWhile",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.dropWhile(n -> false)),
        arguments("peek", (Function<VStream<Integer>, VStream<Integer>>) s -> s.peek(n -> {})),
        arguments(
            "onComplete",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.onComplete(() -> {})),
        arguments(
            "recover", (Function<VStream<Integer>, VStream<Integer>>) s -> s.recover(e -> -1)),
        arguments(
            "recoverWith",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.recoverWith(e -> VStream.of(-1))),
        arguments(
            "mapError", (Function<VStream<Integer>, VStream<Integer>>) s -> s.mapError(e -> e)),
        arguments(
            "onError", (Function<VStream<Integer>, VStream<Integer>>) s -> s.onError(e -> {})),
        arguments("distinct", (Function<VStream<Integer>, VStream<Integer>>) s -> s.distinct()),
        arguments(
            "concat",
            (Function<VStream<Integer>, VStream<Integer>>) s -> s.concat(VStream.of(99))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("operators")
  @DisplayName("constructing an operator and its pull reads nothing; one output reads one input")
  void operatorComputesOnlyWhenPulled(
      String name, Function<VStream<Integer>, VStream<Integer>> operator) throws Throwable {
    AtomicInteger read = new AtomicInteger();
    VStream<Integer> pipeline = operator.apply(VStream.fromList(countedList(read)));
    VTask<VStream.Step<Integer>> firstPull = pipeline.pull();

    assertThat(read).hasValue(0);
    VStream.Step<Integer> step = firstPull.execute();
    assertThat(read).hasValue(1);
    // flatMap hands the inner stream on as a Skip, rather than reading it ahead.
    while (step instanceof VStream.Step.Skip<Integer> skip) {
      step = skip.tail().pull().execute();
      assertThat(read).hasValue(1);
    }
    assertThat(step).isInstanceOf(VStream.Step.Emit.class);
  }

  @Test
  @DisplayName("drop defers its pull and reads one element for each skip")
  void dropReadsOneElementPerPull() throws Throwable {
    AtomicInteger read = new AtomicInteger();
    var pull = VStream.fromList(countedList(read)).drop(2).pull();
    assertThat(read).hasValue(0);
    var step = pull.execute();
    assertThat(step).isInstanceOf(VStream.Step.Skip.class);
    assertThat(read).hasValue(1);
  }

  @Test
  @DisplayName("windowByTime defers its pull and reads one element for each skip")
  void windowByTimeReadsOneElementPerPull() throws Throwable {
    AtomicInteger read = new AtomicInteger();
    var pull =
        VStream.fromList(countedList(read))
            .windowByTime(
                Duration.ofDays(1),
                Instant::ofEpochSecond,
                Watermark.boundedLateness(Duration.ZERO))
            .pull();
    assertThat(read).hasValue(0);
    var step = pull.execute();
    assertThat(step).isInstanceOf(VStream.Step.Skip.class);
    assertThat(read).hasValue(1);
  }

  @Test
  @DisplayName("mapTask neither builds nor runs an element task before its pull executes")
  void mapTaskDefersBothParts() {
    AtomicInteger built = new AtomicInteger();
    AtomicInteger ran = new AtomicInteger();
    VTask<VStream.Step<Integer>> pull =
        VStream.of(1, 2)
            .mapTask(
                n -> {
                  built.incrementAndGet();
                  return VTask.of(
                      () -> {
                        ran.incrementAndGet();
                        return n;
                      });
                })
            .pull();

    assertThat(built).hasValue(0);
    assertThat(ran).hasValue(0);
    pull.run();
    assertThat(built).hasValue(1);
    assertThat(ran).hasValue(1);
  }

  @Test
  @DisplayName("list, single and range sources give repeatable values and tails")
  void sourcesAndTailsAreRepeatable() throws Throwable {
    for (VStream<Integer> source :
        List.of(VStream.fromList(List.of(1, 2)), VStream.of(1), VStream.range(1, 3))) {
      VStream.Step.Emit<Integer> first = (VStream.Step.Emit<Integer>) source.pull().execute();
      List<Integer> rest = first.tail().toList().run();
      assertThat(first.value()).isEqualTo(1);
      assertThat(first.tail().toList().run()).isEqualTo(rest);
      assertThat(source.toList().run()).startsWith(1);
      assertThat(source.toList().run()).isEqualTo(source.toList().run());
    }
  }

  @Test
  @DisplayName("an unfold fetches only the page containing the requested element")
  void unfoldsOnePageAtATime() {
    AtomicInteger fetched = new AtomicInteger();
    VStream<Integer> pipeline =
        VStream.unfold(
                0,
                page ->
                    VTask.of(
                        () -> {
                          fetched.incrementAndGet();
                          return Optional.of(
                              new VStream.Seed<>(List.of(page * 2, page * 2 + 1), page + 1));
                        }))
            .flatMap(VStream::fromList)
            .map(n -> n + 1)
            .filter(n -> true);

    assertThat(fetched).hasValue(0);
    assertThat(pipeline.take(1).toList().run()).containsExactly(1);
    assertThat(fetched).hasValue(1);
    assertThat(pipeline.take(3).toList().run()).containsExactly(1, 2, 3);
    assertThat(fetched).hasValue(3);
  }

  @Test
  @DisplayName("concat does not pull or close the second stream before reaching it")
  void concatLeavesTheSecondUnreached() {
    AtomicInteger read = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    VStream<Integer> second =
        VStream.fromList(countedList(read)).onFinalize(VTask.exec(closed::incrementAndGet));
    VStream<Integer> pipeline = VStream.of(1).concat(second).map(n -> n + 1);

    assertThat(pipeline.take(1).toList().run()).containsExactly(2);
    assertThat(read).hasValue(0);
    assertThat(closed).hasValue(0);
    assertThat(pipeline.toList().run()).containsExactly(2, 2, 3, 4);
    assertThat(closed).hasValue(1);
  }

  @Test
  @DisplayName("an interrupted element task closes its tail instead of becoming a failed element")
  void mapTaskInterruptClosesTail() {
    AtomicInteger closed = new AtomicInteger();
    AtomicInteger recovered = new AtomicInteger();
    VStream<Integer> pipeline =
        VStream.of(1, 2)
            .onFinalize(VTask.exec(closed::incrementAndGet))
            .mapTask(n -> VTask.<Integer>fail(new InterruptedException("cancelled")))
            .recover(
                e -> {
                  recovered.incrementAndGet();
                  return -1;
                });

    assertThatThrownBy(() -> pipeline.toList().run())
        .isInstanceOf(VTaskExecutionException.class)
        .hasCauseInstanceOf(InterruptedException.class);
    assertThat(closed).hasValue(1);
    assertThat(recovered).hasValue(0);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  private static List<Integer> countedList(AtomicInteger read) {
    return new AbstractList<>() {
      @Override
      public Integer get(int index) {
        read.incrementAndGet();
        return index + 1;
      }

      @Override
      public int size() {
        return 3;
      }
    };
  }
}
