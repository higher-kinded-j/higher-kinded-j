// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Pipelines containing a user-written pull-only stage")
class VStreamCustomStageTest {

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  @Test
  @DisplayName("building a pipeline and its pull task computes no element")
  void computesOnlyWhenPullRuns() {
    AtomicInteger computed = new AtomicInteger();
    VStream<Integer> source =
        VStream.of(1, 2, 3)
            .map(
                n -> {
                  computed.incrementAndGet();
                  return n + 1;
                });
    VStream<Integer> pipeline = new PullOnlyStage<>(source).filter(n -> n % 2 == 0).map(n -> n * 3);
    VTask<VStream.Step<Integer>> task = pipeline.pull();

    assertThat(computed).hasValue(0);
    VStream.Step.Emit<Integer> first = (VStream.Step.Emit<Integer>) task.run();
    assertThat(first.value()).isEqualTo(6);
    assertThat(computed).hasValue(1);
    assertThat(first.tail().toList().run()).containsExactly(12);
    assertThat(first.tail().toList().run()).containsExactly(12);
    assertThat(pipeline.toList().run()).containsExactly(6, 12);
  }

  @Test
  @DisplayName("successive runs through a custom stage share their iterator")
  void sharesIteratorAcrossRuns() {
    VStream<Integer> pipeline =
        new PullOnlyStage<>(VStream.fromIterator(List.of(1, 2, 3).iterator())).map(n -> n * 10);

    assertThat(pipeline.take(1).toList().run()).containsExactly(10);
    assertThat(pipeline.take(1).toList().run()).containsExactly(20);
    assertThat(pipeline.toList().run()).containsExactly(30);
  }

  @Test
  @DisplayName("early termination closes through the custom stage once per run")
  void closesOnEarlyTermination() {
    AtomicInteger closed = new AtomicInteger();
    VStream<Integer> pipeline =
        new PullOnlyStage<>(VStream.of(1, 2, 3).onFinalize(VTask.exec(closed::incrementAndGet)))
            .map(n -> n * 10);

    assertThat(pipeline.take(1).toList().run()).containsExactly(10);
    assertThat(closed).hasValue(1);
    assertThat(pipeline.take(1).toList().run()).containsExactly(10);
    assertThat(closed).hasValue(2);
    assertThat(pipeline.toList().run()).containsExactly(10, 20, 30);
    assertThat(closed).hasValue(3);
  }

  @Test
  @DisplayName("a skipped element passes through the custom stage without running the next map")
  void preservesSkippedElements() {
    AtomicInteger mapped = new AtomicInteger();
    VStream<Integer> pipeline =
        new PullOnlyStage<>(VStream.of(1, 2, 3).filter(n -> n % 2 == 0))
            .map(
                n -> {
                  mapped.incrementAndGet();
                  return n * 10;
                });

    assertThat(pipeline.toList().run()).containsExactly(20);
    assertThat(mapped).hasValue(1);
  }

  @Test
  @DisplayName("a failed element can be recovered after the custom stage")
  void recoversAndContinuesAfterFailedElement() {
    VStream<Integer> source =
        VStream.of(1, 2, 3)
            .mapTask(
                n ->
                    n == 2
                        ? VTask.fail(new IllegalStateException("element failed"))
                        : VTask.succeed(n));

    assertThat(new PullOnlyStage<>(source).map(n -> n * 10).recover(_ -> -1).toList().run())
        .containsExactly(10, -1, 30);
  }

  @Test
  @DisplayName("a function failure after the custom stage closes its upstream")
  void closesOnFunctionFailure() {
    AtomicInteger closed = new AtomicInteger();
    VStream<Integer> pipeline =
        new PullOnlyStage<>(VStream.of(1, 2).onFinalize(VTask.exec(closed::incrementAndGet)))
            .map(
                n -> {
                  throw new IllegalStateException("map failed");
                });

    assertThatThrownBy(() -> pipeline.toList().run())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("map failed");
    assertThat(closed).hasValue(1);
  }

  @Test
  @DisplayName("an interrupt between pulls stops a custom-stage pipeline and closes it")
  void checksInterruptBetweenPulls() {
    AtomicInteger computed = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    VStream<Integer> source =
        VStream.of(1, 2, 3)
            .onFinalize(VTask.exec(closed::incrementAndGet))
            .map(
                n -> {
                  computed.incrementAndGet();
                  Thread.currentThread().interrupt();
                  return n;
                });

    assertThatThrownBy(() -> new PullOnlyStage<>(source).toList().run())
        .isInstanceOf(VTaskExecutionException.class)
        .hasCauseInstanceOf(InterruptedException.class);
    assertThat(computed).hasValue(1);
    assertThat(closed).hasValue(1);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  private record PullOnlyStage<A>(VStream<A> upstream) implements VStream<A> {
    @Override
    public VTask<Step<A>> pull() {
      return () ->
          switch (upstream.pull().execute()) {
            case Step.Emit<A> e -> new Step.Emit<>(e.value(), new PullOnlyStage<>(e.tail()));
            case Step.Skip<A> s -> new Step.Skip<>(new PullOnlyStage<>(s.tail()));
            case Step.Fail<A> f -> new Step.Fail<>(f.error(), new PullOnlyStage<>(f.tail()));
            case Step.Done<A> _ -> new Step.Done<>();
          };
    }

    @Override
    public VTask<Unit> close() {
      return upstream.close();
    }
  }
}
