// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Test suite for ScopeJoiner - a joining policy that builds a ScopeEngine.Joiner for each run. */
@DisplayName("ScopeJoiner<T, R> Test Suite")
class ScopeJoinerTest {

  @Nested
  @DisplayName("Factory Methods")
  class FactoryMethodsTests {

    @Test
    @DisplayName("allSucceed() creates joiner that waits for all tasks")
    void allSucceedCreatesJoinerForAllTasks() {
      ScopeJoiner<String, List<String>> joiner = ScopeJoiner.allSucceed();

      assertThat(joiner).isNotNull();
      assertThat(joiner.joiner()).isNotNull();
    }

    @Test
    @DisplayName("anySucceed() creates joiner that returns first success")
    void anySucceedCreatesJoinerForFirstSuccess() {
      ScopeJoiner<String, String> joiner = ScopeJoiner.anySucceed();

      assertThat(joiner).isNotNull();
      assertThat(joiner.joiner()).isNotNull();
    }

    @Test
    @DisplayName("firstComplete() creates joiner that returns first completion")
    void firstCompleteCreatesJoinerForFirstCompletion() {
      ScopeJoiner<String, String> joiner = ScopeJoiner.firstComplete();

      assertThat(joiner).isNotNull();
      assertThat(joiner.joiner()).isNotNull();
    }

    @Test
    @DisplayName("accumulating() creates joiner that collects errors")
    void accumulatingCreatesJoinerForErrorCollection() {
      ScopeJoiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.accumulating(Throwable::getMessage);

      assertThat(joiner).isNotNull();
      assertThat(joiner.joiner()).isNotNull();
    }

    @Test
    @DisplayName("accumulating() validates non-null errorMapper")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void accumulatingValidatesNonNullErrorMapper() {
      assertThatNullPointerException()
          .isThrownBy(() -> ScopeJoiner.accumulating(null))
          .withMessageContaining("errorMapper must not be null");
    }
  }

  @Nested
  @DisplayName("AllSucceed Joiner")
  class AllSucceedJoinerTests {

    @Test
    @DisplayName("collects all successful results")
    void collectsAllSuccessfulResults() throws Throwable {
      ScopeJoiner<String, List<String>> joiner = ScopeJoiner.allSucceed();

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "first");
        scope.fork(() -> "second");
        scope.fork(() -> "third");

        List<String> result = scope.join();

        assertThat(result).containsExactlyInAnyOrder("first", "second", "third");
      }
    }

    @Test
    @DisplayName("fails if any task fails")
    void failsIfAnyTaskFails() {
      ScopeJoiner<String, List<String>> joiner = ScopeJoiner.allSucceed();

      assertThatThrownBy(
              () -> {
                try (var scope = ScopeEngine.current().open(joiner.joiner())) {
                  scope.fork(() -> "success");
                  scope.fork(
                      () -> {
                        throw new RuntimeException("task failed");
                      });

                  scope.join();
                }
              })
          .isInstanceOf(RuntimeException.class)
          .hasMessage("task failed");
    }
  }

  @Nested
  @DisplayName("AnySucceed Joiner")
  class AnySucceedJoinerTests {

    @Test
    @DisplayName("returns first successful result")
    void returnsFirstSuccessfulResult() throws Throwable {
      ScopeJoiner<String, String> joiner = ScopeJoiner.anySucceed();

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "first");
        scope.fork(
            () -> {
              Thread.sleep(1000);
              return "slow";
            });

        String result = scope.join();

        // Should get the fast result
        assertThat(result).isEqualTo("first");
      }
    }

    @Test
    @DisplayName("fails if all tasks fail")
    void failsIfAllTasksFail() {
      ScopeJoiner<String, String> joiner = ScopeJoiner.anySucceed();

      assertThatThrownBy(
              () -> {
                try (var scope = ScopeEngine.current().open(joiner.joiner())) {
                  scope.fork(
                      () -> {
                        throw new RuntimeException("error1");
                      });
                  scope.fork(
                      () -> {
                        throw new RuntimeException("error2");
                      });

                  scope.join();
                }
              })
          .isInstanceOf(RuntimeException.class)
          .hasMessageMatching("error[12]");
    }
  }

  @Nested
  @DisplayName("FirstComplete Joiner")
  class FirstCompleteJoinerTests {

    @Test
    @DisplayName("returns first completed result (success)")
    void returnsFirstCompletedSuccess() throws Throwable {
      ScopeJoiner<String, String> joiner = ScopeJoiner.firstComplete();

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "fast");
        scope.fork(
            () -> {
              Thread.sleep(1000);
              return "slow";
            });

        String result = scope.join();

        assertThat(result).isEqualTo("fast");
      }
    }

    @Test
    @DisplayName("returns first completed result (failure)")
    void returnsFirstCompletedFailure() {
      ScopeJoiner<String, String> joiner = ScopeJoiner.firstComplete();

      assertThatThrownBy(
              () -> {
                try (var scope = ScopeEngine.current().open(joiner.joiner())) {
                  scope.fork(
                      () -> {
                        throw new RuntimeException("fast failure");
                      });
                  scope.fork(
                      () -> {
                        Thread.sleep(1000);
                        return "slow success";
                      });

                  scope.join();
                }
              })
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("fast failure");
    }

    @Test
    @DisplayName("throws if no subtask completed")
    void throwsIfNoSubtaskCompleted() {
      ScopeJoiner<String, String> joiner = ScopeJoiner.firstComplete();

      assertThatThrownBy(
              () -> {
                try (var scope = ScopeEngine.current().open(joiner.joiner())) {
                  // No tasks forked
                  scope.join();
                }
              })
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("No subtask completed");
    }

    @Test
    @DisplayName("result() returns success value directly")
    void resultReturnsSuccessValueDirectly() throws Throwable {
      ScopeEngine.Joiner<String, String> joiner = ScopeJoiner.<String>firstComplete().joiner();

      try (var scope = ScopeEngine.current().open(joiner)) {
        scope.fork(() -> "result");
        scope.join();
      }

      // Call result() directly on the Joiner the scope used
      String result = joiner.result();
      assertThat(result).isEqualTo("result");
    }

    @Test
    @DisplayName("result() throws on failure")
    void resultThrowsOnFailure() throws Throwable {
      ScopeEngine.Joiner<String, String> joiner = ScopeJoiner.<String>firstComplete().joiner();

      try (var scope = ScopeEngine.current().open(joiner)) {
        scope.fork(
            () -> {
              throw new RuntimeException("task failed");
            });
        try {
          scope.join();
        } catch (Exception e) {
          // Expected
        }
      }

      // Calling result() directly on the Joiner the scope used throws
      assertThatThrownBy(joiner::result)
          .isInstanceOf(RuntimeException.class)
          .hasMessageContaining("task failed");
    }

    @Test
    @DisplayName("the first completion cancels the scope, and a later one does not displace it")
    void firstCompletionCancelsTheScope() throws Throwable {
      // Real, already-completed subtasks, taken from a throwaway scope that has joined
      ScopeEngine.Subtask<String> first;
      ScopeEngine.Subtask<String> later;
      try (var scope = ScopeEngine.current().open(ScopeJoiner.<String>allSucceed().joiner())) {
        first = scope.fork(() -> "winner");
        later = scope.fork(() -> "too late");
        scope.join();
      }

      ScopeEngine.Joiner<String, String> joiner = ScopeJoiner.<String>firstComplete().joiner();

      // Returning true is how a Joiner cancels its scope.
      assertThat(joiner.onComplete(first)).isTrue();
      // A completion racing the cancellation finds the winner already set. This deterministically
      // exercises the CAS-false branch that a live race hits only intermittently.
      assertThat(joiner.onComplete(later)).isFalse();
      assertThat(joiner.result()).isEqualTo("winner");
    }

    @Test
    @DisplayName("a first completion that failed cancels the scope too")
    void aFirstCompletionThatFailedCancelsTheScope() throws Throwable {
      ScopeEngine.Subtask<String> failed;
      try (var scope = ScopeEngine.current().open(ScopeEngine.Joiner.<String>awaitAll())) {
        failed =
            scope.fork(
                () -> {
                  throw new IllegalStateException("failed first");
                });
        scope.join();
      }

      ScopeEngine.Joiner<String, String> joiner = ScopeJoiner.<String>firstComplete().joiner();

      assertThat(joiner.onComplete(failed)).isTrue();
      assertThatThrownBy(joiner::result).hasMessage("failed first");
    }
  }

  @Nested
  @DisplayName("FirstSuccessEither Joiner")
  class FirstSuccessEitherJoinerTests {

    @Test
    @DisplayName("a second successful subtask does not overwrite the winner (deterministic)")
    void secondSuccessDoesNotOverwriteWinner() throws Throwable {
      // Real, already-completed Rights, taken from a throwaway scope that has joined
      ScopeEngine.Subtask<Either<String, String>> won;
      ScopeEngine.Subtask<Either<String, String>> runnerUp;
      try (var scope =
          ScopeEngine.current().open(ScopeJoiner.<Either<String, String>>allSucceed().joiner())) {
        won = scope.fork(() -> Either.<String, String>right("won"));
        runnerUp = scope.fork(() -> Either.<String, String>right("late"));
        scope.join();
      }

      ScopeEngine.Joiner<Either<String, String>, Either<List<String>, String>> joiner =
          ScopeJoiner.<String, String>firstSuccessEither().joiner();

      // The first success wins the winner CAS.
      assertThat(joiner.onComplete(won)).isTrue();
      // A second success finds the winner already set: the compareAndSet fails, so it does not
      // win. This deterministically exercises the CAS-false branch that a live race hits only
      // intermittently (previously flaky coverage).
      assertThat(joiner.onComplete(runnerUp)).isFalse();
      // The original winner still stands.
      assertThat(joiner.result()).isEqualTo(Either.right("won"));
    }

    @Test
    @DisplayName("a Left does not end the race, so a later Right still wins (deterministic)")
    void leftDoesNotEndTheRace() throws Throwable {
      ScopeEngine.Subtask<Either<String, String>> left;
      ScopeEngine.Subtask<Either<String, String>> right;
      try (var scope =
          ScopeEngine.current().open(ScopeJoiner.<Either<String, String>>allSucceed().joiner())) {
        left = scope.fork(() -> Either.<String, String>left("no van"));
        right = scope.fork(() -> Either.<String, String>right("won"));
        scope.join();
      }

      ScopeEngine.Joiner<Either<String, String>, Either<List<String>, String>> joiner =
          ScopeJoiner.<String, String>firstSuccessEither().joiner();

      // Completions delivered Left first: the Left neither wins nor cancels the rest.
      assertThat(joiner.onComplete(left)).isFalse();
      assertThat(joiner.onComplete(right)).isTrue();
      assertThat(joiner.result()).isEqualTo(Either.right("won"));
    }
  }

  @Nested
  @DisplayName("Accumulating Joiner")
  class AccumulatingJoinerTests {

    @Test
    @DisplayName("returns Valid when all tasks succeed")
    void returnsValidWhenAllSucceed() throws Throwable {
      ScopeJoiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.accumulating(Throwable::getMessage);

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "first");
        scope.fork(() -> "second");

        Validated<List<String>, List<String>> result = scope.join();

        assertThat(result.isValid()).isTrue();
        assertThat(result.get()).containsExactlyInAnyOrder("first", "second");
      }
    }

    @Test
    @DisplayName("returns Invalid with all errors when some tasks fail")
    void returnsInvalidWithAllErrors() throws Throwable {
      ScopeJoiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.accumulating(Throwable::getMessage);

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "success");
        scope.fork(
            () -> {
              throw new RuntimeException("error1");
            });
        scope.fork(
            () -> {
              throw new RuntimeException("error2");
            });

        Validated<List<String>, List<String>> result = scope.join();

        assertThat(result.isInvalid()).isTrue();
        assertThat(result.getError()).containsExactlyInAnyOrder("error1", "error2");
      }
    }

    @Test
    @DisplayName("returns Invalid when all tasks fail")
    void returnsInvalidWhenAllTasksFail() throws Throwable {
      ScopeJoiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.accumulating(Throwable::getMessage);

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(
            () -> {
              throw new RuntimeException("error1");
            });
        scope.fork(
            () -> {
              throw new RuntimeException("error2");
            });

        Validated<List<String>, List<String>> result = scope.join();

        assertThat(result.isInvalid()).isTrue();
        assertThat(result.getError()).containsExactlyInAnyOrder("error1", "error2");
      }
    }

    @Test
    @DisplayName("applies error mapper to exceptions")
    void appliesErrorMapperToExceptions() throws Throwable {
      record ErrorInfo(String message, String type) {}

      ScopeJoiner<String, Validated<List<ErrorInfo>, List<String>>> joiner =
          ScopeJoiner.accumulating(
              t -> new ErrorInfo(t.getMessage(), t.getClass().getSimpleName()));

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(
            () -> {
              throw new IllegalArgumentException("bad arg");
            });

        Validated<List<ErrorInfo>, List<String>> result = scope.join();

        assertThat(result.isInvalid()).isTrue();
        assertThat(result.getError())
            .hasSize(1)
            .first()
            .satisfies(
                err -> {
                  assertThat(err.message()).isEqualTo("bad arg");
                  assertThat(err.type()).isEqualTo("IllegalArgumentException");
                });
      }
    }

    @Test
    @DisplayName("result() returns Valid directly when called on joiner")
    void resultReturnsValidDirectly() throws Throwable {
      ScopeEngine.Joiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.<String, String>accumulating(Throwable::getMessage).joiner();

      try (var scope = ScopeEngine.current().open(joiner)) {
        scope.fork(() -> "value");
        scope.join();
      }

      // Call result() directly on the Joiner the scope used
      Validated<List<String>, List<String>> result = joiner.result();
      assertThat(result.isValid()).isTrue();
      assertThat(result.get()).containsExactly("value");
    }

    @Test
    @DisplayName("result() returns Invalid directly when called on joiner")
    void resultReturnsInvalidDirectly() throws Throwable {
      ScopeEngine.Joiner<String, Validated<List<String>, List<String>>> joiner =
          ScopeJoiner.<String, String>accumulating(Throwable::getMessage).joiner();

      try (var scope = ScopeEngine.current().open(joiner)) {
        scope.fork(
            () -> {
              throw new RuntimeException("error");
            });
        scope.join();
      }

      // Call result() directly on the Joiner the scope used
      Validated<List<String>, List<String>> result = joiner.result();
      assertThat(result.isInvalid()).isTrue();
      assertThat(result.getError()).containsExactly("error");
    }
  }

  @Nested
  @DisplayName("One ScopeJoiner, many scopes")
  class OneScopeJoinerManyScopesTests {

    @Test
    @DisplayName("joiner() returns a new Joiner on each call")
    void joinerReturnsANewJoinerOnEachCall() {
      List<ScopeJoiner<?, ?>> joiners =
          List.of(
              ScopeJoiner.allSucceed(),
              ScopeJoiner.anySucceed(),
              ScopeJoiner.firstComplete(),
              ScopeJoiner.accumulating(Throwable::getMessage),
              ScopeJoiner.firstSuccessEither());

      for (ScopeJoiner<?, ?> joiner : joiners) {
        assertThat(joiner.joiner()).isNotSameAs(joiner.joiner());
      }
    }

    @Test
    @DisplayName("two scopes opened from one ScopeJoiner each join their own subtasks")
    void twoScopesEachJoinTheirOwnSubtasks() throws Throwable {
      ScopeJoiner<String, List<String>> joiner = ScopeJoiner.allSucceed();
      List<String> first;
      List<String> second;

      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "first");
        first = scope.join();
      }
      try (var scope = ScopeEngine.current().open(joiner.joiner())) {
        scope.fork(() -> "second");
        second = scope.join();
      }

      assertThat(first).containsExactly("first");
      assertThat(second).containsExactly("second");
    }
  }

  @Nested
  @DisplayName("what a joiner keeps and gives")
  class WhatAJoinerKeeps {

    private static <T> ScopeEngine.Subtask<T> failed(Throwable failure) {
      return new ScopeEngine.Subtask<>() {
        @Override
        public ScopeEngine.Status status() {
          return ScopeEngine.Status.FAILED;
        }

        @Override
        public T get() {
          throw new IllegalStateException();
        }

        @Override
        public Throwable exception() {
          return failure;
        }
      };
    }

    @Test
    @DisplayName("allSucceed keeps the first failure when a second arrives")
    void allSucceedKeepsTheFirstFailure() {
      IOException first = new IOException("first");
      ScopeEngine.Joiner<String, List<String>> joiner = ScopeJoiner.<String>allSucceed().joiner();

      assertThat(joiner.onComplete(failed(first))).isTrue();
      assertThat(joiner.onComplete(failed(new IOException("second")))).isFalse();
      assertThatThrownBy(joiner::result).isSameAs(first);
    }

    @Test
    @DisplayName("accumulating refuses a null from the errorMapper by name")
    void accumulatingRefusesANullError() {
      Try<Validated<List<String>, List<String>>> outcome =
          Scope.<String, String>accumulating(Throwable::getMessage)
              .fork(VTask.fail(new IOException()))
              .join()
              .runSafe();

      assertThat(((Try.Failure<Validated<List<String>, List<String>>>) outcome).cause())
          .isInstanceOf(NullPointerException.class)
          .hasMessage("the errorMapper returned null for a failure");
    }

    @Test
    @DisplayName("accumulating gives lists the caller cannot change")
    void accumulatingGivesUnmodifiableLists() {
      Validated<List<String>, List<String>> valid =
          Scope.<String, String>accumulating(Throwable::getMessage)
              .fork(VTask.succeed("a"))
              .join()
              .run();
      Validated<List<String>, List<String>> invalid =
          Scope.<String, String>accumulating(Throwable::getMessage)
              .fork(VTask.fail(new IOException("down")))
              .join()
              .run();

      assertThatThrownBy(() -> valid.fold(errors -> errors, values -> values).add("b"))
          .isInstanceOf(UnsupportedOperationException.class);
      assertThatThrownBy(() -> invalid.fold(errors -> errors, values -> values).add("up"))
          .isInstanceOf(UnsupportedOperationException.class);
    }
  }
}
