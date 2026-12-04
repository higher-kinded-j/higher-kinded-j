// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.VTaskAssert.assertThatVTask;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Ref<A> Test Suite")
// A wait that never ends fails the test rather than hanging the build
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RefTest {

  /** An operation of a {@code Ref} that takes a function, named for the display name. */
  record Updating(String name, UpdateCall call) {
    @Override
    public String toString() {
      return name;
    }
  }

  @FunctionalInterface
  interface UpdateCall {
    VTask<?> on(Ref<Integer> ref, Function<Integer, Integer> f);
  }

  static Stream<Updating> updatingOperations() {
    return Stream.of(
        new Updating("update", Ref::update),
        new Updating("updateAndGet", Ref::updateAndGet),
        new Updating("getAndUpdate", Ref::getAndUpdate),
        new Updating("modify", RefTest::modifyWith));
  }

  /** modify, with {@code f} giving the new value; a null {@code f} reaches modify as null. */
  @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
  private static VTask<String> modifyWith(Ref<Integer> ref, Function<Integer, Integer> f) {
    return ref.<String>modify(f == null ? null : n -> Pair.of(f.apply(n), "result"));
  }

  @Nested
  @DisplayName("Creation")
  class Creation {

    @Test
    @DisplayName("of() gives a new cell each time its task runs")
    void ofGivesANewCellEachRun() {
      VTask<Ref<Integer>> create = Ref.of(1);

      Ref<Integer> first = create.run();
      Ref<Integer> second = create.run();
      first.set(2).run();

      assertThat(second).isNotSameAs(first);
      assertThat(first.get().run()).isEqualTo(2);
      assertThat(second.get().run()).isEqualTo(1);
    }

    @Test
    @DisplayName("unsafeCreate() gives a cell at once, holding the initial value")
    void unsafeCreateGivesACellAtOnce() {
      assertThat(Ref.unsafeCreate("initial").get().run()).isEqualTo("initial");
    }

    @Test
    @DisplayName("of() and unsafeCreate() reject a null initial value")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void creationRejectsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Ref.of(null))
          .withMessage("Ref.of value cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Ref.unsafeCreate(null))
          .withMessage("Ref.unsafeCreate value cannot be null");
    }
  }

  @Nested
  @DisplayName("Reads and writes")
  class ReadsAndWrites {

    @Test
    @DisplayName("set() stores the value and gives Unit")
    void setStoresTheValue() {
      Ref<String> ref = Ref.unsafeCreate("before");

      assertThatVTask(ref.set("after")).succeeds().hasValue(Unit.INSTANCE);
      assertThat(ref.get().run()).isEqualTo("after");
    }

    @Test
    @DisplayName("getAndSet() stores the value and gives the one it replaced")
    void getAndSetGivesTheOldValue() {
      Ref<String> ref = Ref.unsafeCreate("before");

      assertThat(ref.getAndSet("after").run()).isEqualTo("before");
      assertThat(ref.get().run()).isEqualTo("after");
    }

    @Test
    @DisplayName(
        "update(), updateAndGet() and getAndUpdate() apply the function and give their own result")
    void updatesGiveTheirResults() {
      Ref<Integer> ref = Ref.unsafeCreate(1);

      assertThat(ref.update(n -> n + 1).run()).isEqualTo(Unit.INSTANCE);
      assertThat(ref.updateAndGet(n -> n * 10).run()).isEqualTo(20);
      assertThat(ref.getAndUpdate(n -> n - 5).run()).isEqualTo(20);
      assertThat(ref.get().run()).isEqualTo(15);
    }

    @Test
    @DisplayName("modify() stores the new value and gives the result, in one step")
    void modifyStoresAndGives() {
      Ref<Integer> counter = Ref.unsafeCreate(7);

      VTask<Integer> ticket = counter.modify(n -> Pair.of(n + 1, n));

      assertThat(ticket.run()).isEqualTo(7);
      assertThat(ticket.run()).isEqualTo(8);
      assertThat(counter.get().run()).isEqualTo(9);
    }

    @Test
    @DisplayName("modify() that keeps the value gives the result and leaves the cell as it was")
    void modifyKeepingTheValue() {
      Ref<String> ref = Ref.unsafeCreate("kept");

      assertThat(ref.modify(s -> Pair.of(s, s.length())).run()).isEqualTo(4);
      assertThat(ref.get().run()).isEqualTo("kept");
    }

    @Test
    @DisplayName("an operation does nothing until its task runs, and acts again on each run")
    @SuppressWarnings("discarded-effect") // the unrun task is the behaviour under test
    void operationsActOnlyWhenRun() {
      Ref<Integer> ref = Ref.unsafeCreate(0);

      VTask<Unit> increment = ref.update(n -> n + 1);
      ref.set(100);
      assertThat(ref.get().run()).isZero();

      increment.run();
      increment.run();
      assertThat(ref.get().run()).isEqualTo(2);
    }

    @Test
    @DisplayName("the class javadoc example counts each item once, from tasks run at the same time")
    void countsItemsInParallel() {
      List<String> items = List.of("a", "b", "c", "d", "e");

      VTask<Integer> counted =
          Ref.of(0)
              .flatMap(
                  counter ->
                      Par.traverse(items, _ -> counter.update(n -> n + 1))
                          .flatMap(_ -> counter.get()));

      assertThat(counted.run()).isEqualTo(5);
      assertThat(counted.run()).isEqualTo(5);
    }

    @Test
    @DisplayName("Path.vtaskPath() lifts an operation into a VTaskPath")
    void liftsIntoAPath() {
      Ref<Integer> ref = Ref.unsafeCreate(1);

      int result =
          Path.vtaskPath(ref.updateAndGet(n -> n + 1))
              .via(n -> Path.vtaskPath(ref.getAndSet(n * 10)))
              .unsafeRun();

      assertThat(result).isEqualTo(2);
      assertThat(ref.get().run()).isEqualTo(20);
    }
  }

  @Nested
  @DisplayName("Argument checks")
  class ArgumentChecks {

    @Test
    @DisplayName("set() and getAndSet() reject a null value")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void writesRejectNull() {
      Ref<String> ref = Ref.unsafeCreate("value");

      assertThatNullPointerException()
          .isThrownBy(() -> ref.set(null))
          .withMessage("Ref.set value cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> ref.getAndSet(null))
          .withMessage("Ref.getAndSet value cannot be null");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.vtask.RefTest#updatingOperations")
    @DisplayName("operations that take a function reject a null one")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void functionsRejectNull(Updating operation) {
      Ref<Integer> ref = Ref.unsafeCreate(1);

      assertThatNullPointerException()
          .isThrownBy(() -> operation.call().on(ref, null))
          .withMessage("f for " + operation.name() + " cannot be null");
    }
  }

  @Nested
  @DisplayName("A failing function leaves the cell as it was")
  class FailingFunctions {

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.vtask.RefTest#updatingOperations")
    @DisplayName("a function that throws fails the task")
    void throwingFunction(Updating operation) {
      Ref<Integer> ref = Ref.unsafeCreate(1);
      IllegalStateException failure = new IllegalStateException("failed");

      VTask<?> task =
          operation
              .call()
              .on(
                  ref,
                  _ -> {
                    throw failure;
                  });

      assertThatThrownBy(task::run).isSameAs(failure);
      assertThat(ref.get().run()).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.vtask.RefTest#updatingOperations")
    @DisplayName("a function that returns null fails the task")
    @SuppressWarnings("DataFlowIssue") // the mapper deliberately returns null
    void nullReturningFunction(Updating operation) {
      Ref<Integer> ref = Ref.unsafeCreate(1);

      VTask<?> task = operation.call().on(ref, _ -> null);

      assertThatNullPointerException().isThrownBy(task::run);
      assertThat(ref.get().run()).isEqualTo(1);
    }

    @Test
    @DisplayName("modify() fails when its function gives null, or a pair holding null")
    @SuppressWarnings("DataFlowIssue") // the mapper deliberately returns null
    void modifyRejectsNullOutcomes() {
      Ref<Integer> ref = Ref.unsafeCreate(1);

      assertThatNullPointerException()
          .isThrownBy(() -> ref.<String>modify(_ -> null).run())
          .withMessage("f must not return null");
      assertThatNullPointerException()
          .isThrownBy(() -> ref.modify(_ -> Pair.of(null, "result")).run())
          .withMessage("f must not give a null new value");
      assertThatNullPointerException()
          .isThrownBy(() -> ref.modify(n -> Pair.of(n + 1, null)).run())
          .withMessage("f must not give a null result");
      assertThat(ref.get().run()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("Contention")
  class Contention {

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.vtask.RefTest#updatingOperations")
    @DisplayName("the function runs again on the newer value when another write lands first")
    void functionRunsAgainAfterAnotherWrite(Updating operation) {
      Ref<Integer> ref = Ref.unsafeCreate(1);
      AtomicInteger calls = new AtomicInteger();

      operation
          .call()
          .on(
              ref,
              n -> {
                // Stands in for another task's write landing while the function runs
                if (calls.getAndIncrement() == 0) {
                  ref.set(10).run();
                }
                return n + 1;
              })
          .run();

      assertThat(calls).hasValue(2);
      assertThat(ref.get().run()).isEqualTo(11);
    }

    @Test
    @DisplayName("no update is lost when many virtual threads update at once")
    void noUpdateIsLost() {
      int tasks = 200;
      int updatesEach = 100;
      Ref<Integer> counter = Ref.unsafeCreate(0);
      VTask<Unit> increment = counter.update(n -> n + 1);
      VTask<Unit> increments =
          VTask.exec(
              () -> {
                for (int i = 0; i < updatesEach; i++) {
                  increment.run();
                }
              });

      Par.all(Collections.nCopies(tasks, increments)).run();

      assertThat(counter.get().run()).isEqualTo(tasks * updatesEach);
    }

    @Test
    @DisplayName("modify() gives each of many virtual threads a ticket of its own")
    void modifyGivesDistinctTickets() {
      int tasks = 500;
      Ref<Integer> counter = Ref.unsafeCreate(0);
      VTask<Integer> ticket = counter.modify(n -> Pair.of(n + 1, n));

      List<Integer> tickets = Par.all(Collections.nCopies(tasks, ticket)).run();

      assertThat(tickets)
          .containsExactlyInAnyOrderElementsOf(IntStream.range(0, tasks).boxed().toList());
      assertThat(counter.get().run()).isEqualTo(tasks);
    }
  }
}
