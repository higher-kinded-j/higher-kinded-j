// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("VStream: an engine that fails")
class ScopeEngineFailureTest {

  private static final IllegalStateException NO_ENGINE = new IllegalStateException("no engine");

  // An engine that cannot open a group
  private static final ScopeEngine FAILS_TO_OPEN =
      new ScopeEngine() {
        @Override
        public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
            Joiner<? super T, ? extends R> joiner,
            @Nullable Duration timeout,
            @Nullable String name) {
          throw NO_ENGINE;
        }
      };

  // The engine in use, but for a second fork, which fails
  private static final ScopeEngine FAILS_ITS_SECOND_FORK =
      new ScopeEngine() {
        @Override
        public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
            Joiner<? super T, ? extends R> joiner,
            @Nullable Duration timeout,
            @Nullable String name) {
          Group<T, R> group = ScopeEngine.current().open(joiner, timeout, name);
          AtomicInteger forks = new AtomicInteger();
          return new Group<>() {
            @Override
            public <U extends T> Subtask<U> fork(Callable<? extends U> task) {
              if (forks.incrementAndGet() == 2) {
                throw NO_ENGINE;
              }
              return group.fork(task);
            }

            @Override
            public R join() throws Throwable {
              return group.join();
            }

            @Override
            public void close() {
              group.close();
            }
          };
        }
      };

  private static void assertOneSourceError(LinkedBlockingQueue<?> queue) {
    assertThat(queue.size()).isEqualTo(1);
    assertThat(queue.peek()).hasFieldOrPropertyWithValue("cause", NO_ENGINE);
  }

  @Test
  @DisplayName("merge fails with an engine's failure to open, and closes the sources it never read")
  @SuppressWarnings({"unchecked", "rawtypes"}) // the queue's signal type is private to VStreamPar
  void mergeFailsWhenTheEngineCannotOpen() {
    AtomicBoolean closed = new AtomicBoolean();
    AtomicBoolean cancelled = new AtomicBoolean();
    LinkedBlockingQueue queue = new LinkedBlockingQueue();
    VStream<Integer> source = VStream.of(1).onFinalize(VTask.exec(() -> closed.set(true)));

    VStreamPar.runMergeScope(FAILS_TO_OPEN, List.of(source), queue, cancelled);

    assertThat(cancelled).isTrue();
    assertOneSourceError(queue);
    assertThat(closed).isTrue();
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }

  @Test
  @DisplayName("a merge that has stopped reports no engine failure")
  @SuppressWarnings({"unchecked", "rawtypes"}) // the queue's signal type is private to VStreamPar
  void stoppedMergeReportsNothing() {
    LinkedBlockingQueue queue = new LinkedBlockingQueue();

    VStreamPar.runMergeScope(FAILS_TO_OPEN, List.of(VStream.of(1)), queue, new AtomicBoolean(true));

    assertThat(queue).isEmpty();
  }

  @Test
  @Timeout(30)
  @DisplayName("merge fails with a fork's failure, not with the interrupt that stops the sources")
  @SuppressWarnings({"unchecked", "rawtypes"}) // the queue's signal type is private to VStreamPar
  void mergeFailsWithTheForkFailure() throws InterruptedException {
    AtomicBoolean cancelled = new AtomicBoolean();
    LinkedBlockingQueue queue = new LinkedBlockingQueue();
    // The first source is forked, and blocks in its pull until the merge stops it
    VStream<Integer> blocked =
        VStream.of(1)
            .mapTask(
                value ->
                    VTask.of(
                        () -> {
                          new CountDownLatch(1).await();
                          return value;
                        }));
    Thread merging =
        Thread.ofVirtual()
            .start(
                () ->
                    VStreamPar.runMergeScope(
                        FAILS_ITS_SECOND_FORK, List.of(blocked, VStream.of(2)), queue, cancelled));
    merging.join();

    assertThat(cancelled).isTrue();
    assertOneSourceError(queue);
  }

  @Test
  @DisplayName("parEvalMapUnordered's stream fails with an engine's failure to open")
  void completionOrderFailsWithIt() {
    VStream<Integer> results =
        CompletionOrderStream.started(FAILS_TO_OPEN, VStream.of(1, 2, 3), 2, VTask::succeed);

    Try<List<Integer>> outcome = results.toList().runSafe();

    assertThat(outcome.isFailure()).isTrue();
    assertThat(((Try.Failure<List<Integer>>) outcome).cause()).isSameAs(NO_ENGINE);
  }
}
