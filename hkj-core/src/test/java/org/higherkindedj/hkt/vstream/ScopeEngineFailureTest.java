// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("VStream: an engine that fails to open a group")
class ScopeEngineFailureTest {

  private static final IllegalStateException NO_ENGINE = new IllegalStateException("no engine");

  private static final ScopeEngine FAILING =
      new ScopeEngine() {
        @Override
        public <T extends @Nullable Object, R extends @Nullable Object> Group<T, R> open(
            Joiner<? super T, ? extends R> joiner,
            @Nullable Duration timeout,
            @Nullable String name) {
          throw NO_ENGINE;
        }
      };

  @Test
  @DisplayName("merge stops and reports the failure as a source's, and still closes the sources")
  @SuppressWarnings({"unchecked", "rawtypes"}) // the queue's signal type is private to VStreamPar
  void mergeReportsTheFailure() {
    AtomicBoolean closed = new AtomicBoolean();
    AtomicBoolean cancelled = new AtomicBoolean();
    LinkedBlockingQueue queue = new LinkedBlockingQueue();
    VStream<Integer> source = VStream.of(1).onFinalize(VTask.exec(() -> closed.set(true)));

    VStreamPar.runMergeScope(FAILING, List.of(source), queue, cancelled);

    assertThat(cancelled).isTrue();
    assertThat(queue).hasSize(1);
    assertThat(queue.peek()).hasFieldOrPropertyWithValue("cause", NO_ENGINE);
    assertThat(closed).isTrue();
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }

  @Test
  @DisplayName("parEvalMapUnordered's stream fails with it, where it would end as if empty")
  void completionOrderFailsWithIt() {
    VStream<Integer> results =
        CompletionOrderStream.started(FAILING, VStream.of(1, 2, 3), 2, VTask::succeed);

    Try<List<Integer>> outcome = results.toList().runSafe();

    assertThat(outcome.isFailure()).isTrue();
    assertThat(((Try.Failure<List<Integer>>) outcome).cause()).isSameAs(NO_ENGINE);
  }
}
