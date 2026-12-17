// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.context.SecurityContext;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamPar;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("ContextPropagation: what a fork carries")
class ContextPropagationTest {

  @Test
  @DisplayName("the request and security contexts register their own keys")
  void contextsRegisterTheirKeys() {
    // Naming a key initialises its class, which is when it registers, so the keys are named
    // before the registered ones are read
    List<ScopedValue<?>> named =
        List.of(
            RequestContext.TRACE_ID,
            RequestContext.DEADLINE,
            SecurityContext.PRINCIPAL,
            SecurityContext.SESSION_ID);

    assertThat(ContextPropagation.keys()).containsAll(named);
  }

  @Test
  @DisplayName("a key registers once, however often it is given, after those before it")
  void registersOnce() {
    ScopedValue<String> first = ScopedValue.newInstance();
    ScopedValue<String> second = ScopedValue.newInstance();

    ContextPropagation.register(first, first);
    ContextPropagation.register(second, first);

    assertThat(ContextPropagation.keys())
        .containsOnlyOnce(first)
        .containsSubsequence(first, second);
  }

  @Test
  @DisplayName("the keys cannot be changed through the list, which a later register replaces")
  void keysAreASnapshot() {
    List<ScopedValue<?>> before = ContextPropagation.keys();
    ScopedValue<String> key = ScopedValue.newInstance();

    assertThatThrownBy(before::clear).isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> before.add(key)).isInstanceOf(UnsupportedOperationException.class);

    ContextPropagation.register(key);

    assertThat(before).doesNotContain(key);
    assertThat(ContextPropagation.keys()).contains(key);
  }

  @Test
  @DisplayName("a null key is refused by name, and registers nothing given with it")
  void refusesNull() {
    ScopedValue<String> key = ScopedValue.newInstance();

    assertThatThrownBy(() -> ContextPropagation.register(key, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("a key to register must not be null");
    assertThatThrownBy(() -> ContextPropagation.register((ScopedValue<?>[]) null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("keys must not be null");
    assertThat(ContextPropagation.keys()).doesNotContain(key);
  }

  @Test
  @DisplayName("registering nothing new leaves the registered keys as they are")
  void registeringAgainChangesNothing() {
    ScopedValue<String> key = ScopedValue.newInstance();
    ContextPropagation.register(key);
    List<ScopedValue<?>> before = ContextPropagation.keys();

    ContextPropagation.register(key);
    ContextPropagation.register();

    assertThat(ContextPropagation.keys()).isSameAs(before);
  }

  @Test
  @DisplayName("carrying gives the task itself when no registered key is bound")
  void carryingNothingGivesTheTask() {
    Callable<String> task = () -> "a";

    assertThat(ContextPropagation.carrying(task)).isSameAs(task);
  }

  @Test
  @DisplayName("carrying binds each registered key as the calling thread has it, and no other")
  void carryingBindsRegisteredKeys() throws Exception {
    ScopedValue<String> unregistered = ScopedValue.newInstance();
    Callable<String> task =
        () ->
            RequestContext.TRACE_ID.get()
                + "/"
                + RequestContext.TENANT_ID.get()
                + "/"
                + unregistered.isBound();

    Callable<? extends String> carried =
        ScopedValue.where(RequestContext.TRACE_ID, "req-7")
            .where(RequestContext.TENANT_ID, "acme")
            .where(unregistered, "left behind")
            .call(() -> ContextPropagation.carrying(task));

    // Run on a thread that has nothing bound, as a fork is
    AtomicReference<@Nullable String> seen = new AtomicReference<>();
    Thread fork =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    seen.set(carried.call());
                  } catch (Exception e) {
                    seen.set(e.toString());
                  }
                });
    fork.join();

    assertThat(seen.get()).isEqualTo("req-7/acme/false");
  }

  @Test
  @DisplayName("carrying refuses a null task by name")
  void carryingRefusesNull() {
    assertThatThrownBy(() -> ContextPropagation.carrying(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("task must not be null");
  }

  @Test
  @DisplayName("carryingKeys gives the task itself when no registered key is bound")
  void carryingKeysNothingGivesTheTask() {
    Callable<String> task = () -> "a";

    assertThat(ContextPropagation.carryingKeys(task)).isSameAs(task);
  }

  @Test
  @DisplayName("carryingKeys refuses a null task by name")
  void carryingKeysRefusesNull() {
    assertThatThrownBy(() -> ContextPropagation.carryingKeys(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("task must not be null");
  }

  @Nested
  @DisplayName("a registered thread-local")
  class ThreadLocals {

    // Plain, not inheritable, so a new thread starts with nothing in it
    private final ThreadLocal<String> local = new ThreadLocal<>();

    @Test
    @DisplayName("reaches the task, and the task's thread holds nothing afterwards")
    void reachesTheTask() throws Exception {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        Callable<String> carried = carriedWith("forked", () -> "saw " + local.get());

        assertThat(onAThreadOfItsOwn(() -> carried.call() + ", then " + local.get()))
            .isEqualTo("saw forked, then null");
      }
    }

    @Test
    @DisplayName("gives the task's thread back the value it held before")
    void putsBackWhatTheThreadHeld() throws Exception {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        Callable<String> carried = carriedWith("forked", () -> "saw " + local.get());

        String seen =
            onAThreadOfItsOwn(
                () -> {
                  local.set("its own");
                  return carried.call() + ", then " + local.get();
                });

        assertThat(seen).isEqualTo("saw forked, then its own");
      }
    }

    @Test
    @DisplayName("is put back when the task fails, and when it throws InterruptedException")
    void putBackWhenTheTaskFails() throws Exception {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        Callable<String> failing =
            carriedWith(
                "forked",
                () -> {
                  throw new IllegalStateException("failed holding " + local.get());
                });
        Callable<String> interrupted =
            carriedWith(
                "forked",
                () -> {
                  throw new InterruptedException("interrupted holding " + local.get());
                });

        assertThat(onAThreadOfItsOwn(() -> failureThenHeld(failing)))
            .isEqualTo("failed holding forked, then its own");
        assertThat(onAThreadOfItsOwn(() -> failureThenHeld(interrupted)))
            .isEqualTo("interrupted holding forked, then its own");
      }
    }

    @Test
    @DisplayName("is not carried when the forking thread holds none, so carrying gives the task")
    void nothingHeldCarriesNothing() {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        Callable<String> task = () -> "a";

        assertThat(ContextPropagation.carrying(task)).isSameAs(task);
      }
    }

    @Test
    @DisplayName("is carried with the registered keys")
    void carriedWithTheKeys() throws Exception {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        local.set("forked");
        Callable<String> carried;
        try {
          carried =
              ScopedValue.where(RequestContext.TRACE_ID, "req-7")
                  .call(
                      () ->
                          ContextPropagation.carrying(
                              () -> RequestContext.TRACE_ID.get() + " " + local.get()));
        } finally {
          local.remove();
        }

        assertThat(onAThreadOfItsOwn(carried)).isEqualTo("req-7 forked");
      }
    }

    @Test
    @DisplayName("is not set by carryingKeys, which binds the keys alone")
    void notSetByCarryingKeys() throws Exception {
      List<String> calls = Collections.synchronizedList(new ArrayList<>());
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local);
          ContextPropagation.Registration _ = logging("written", calls)) {
        local.set("forked");
        Callable<String> carried;
        try {
          carried =
              ScopedValue.where(RequestContext.TRACE_ID, "req-7")
                  .call(
                      () ->
                          ContextPropagation.carryingKeys(
                              () -> RequestContext.TRACE_ID.get() + " " + local.get()));
        } finally {
          local.remove();
        }

        assertThat(onAThreadOfItsOwn(carried)).isEqualTo("req-7 null");
        assertThat(calls).isEmpty();
      }
    }

    @Test
    @DisplayName("sets values in the order registered, and puts them back in the reverse order")
    void setInOrderPutBackInReverse() throws Exception {
      List<String> calls = Collections.synchronizedList(new ArrayList<>());
      try (ContextPropagation.Registration _ = logging("first", calls);
          ContextPropagation.Registration _ = logging("second", calls)) {
        Callable<String> carried = ContextPropagation.carrying(() -> "ran");

        assertThat(onAThreadOfItsOwn(carried)).isEqualTo("ran");
        assertThat(calls)
            .containsExactly("write first", "write second", "clear second", "clear first");
      }
    }

    @Test
    @DisplayName("a value that cannot be set fails the task, after those set are put back")
    void aValueThatCannotBeSetFailsTheTask() throws Exception {
      List<String> calls = Collections.synchronizedList(new ArrayList<>());
      try (ContextPropagation.Registration _ = logging("first", calls);
          ContextPropagation.Registration _ =
              ContextPropagation.registerThreadLocal(
                  () -> "held",
                  value -> {
                    throw new IllegalStateException("cannot set " + value);
                  },
                  () -> calls.add("clear unset"))) {
        Callable<String> carried = ContextPropagation.carrying(() -> "ran");

        assertThatThrownBy(() -> onAThreadOfItsOwn(carried))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot set held");
        assertThat(calls).containsExactly("write first", "clear first");
      }
    }

    @Test
    @DisplayName(
        "a value that cannot be put back fails a task that succeeded, and is suppressed in one"
            + " that failed")
    void aValueThatCannotBePutBack() {
      try (ContextPropagation.Registration _ = unclearable("first");
          ContextPropagation.Registration _ = unclearable("second")) {
        Callable<String> succeeding = ContextPropagation.carrying(() -> "ran");
        Callable<String> failing =
            ContextPropagation.carrying(
                () -> {
                  throw new IllegalArgumentException("task failed");
                });

        // Put back in the reverse order: the second first, then the first, suppressed in it
        assertThatThrownBy(() -> onAThreadOfItsOwn(succeeding))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear second")
            .satisfies(
                e ->
                    assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessage("cannot clear first")));
        assertThatThrownBy(() -> onAThreadOfItsOwn(failing))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("task failed")
            .satisfies(
                e ->
                    assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessage("cannot clear second")));
      }
    }

    @Test
    @DisplayName(
        "a value that cannot be put back is thrown in place of a failure that keeps no suppressed"
            + " exception, and holds that failure")
    void aValueThatCannotBePutBackReplacesAFailureWithoutSuppression() {
      RuntimeException withoutSuppression =
          new RuntimeException("task failed", null, false, false) {};
      try (ContextPropagation.Registration _ = unclearable("first")) {
        Callable<String> failing =
            ContextPropagation.carrying(
                () -> {
                  throw withoutSuppression;
                });

        assertThatThrownBy(() -> onAThreadOfItsOwn(failing))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear first")
            .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(withoutSuppression));
      }
    }

    @Test
    @DisplayName(
        "a value that cannot be put back fails a forked VResultPath that ends in a Left, as one"
            + " that ends in a Right")
    void aValueThatCannotBePutBackFailsALeft() {
      try (ContextPropagation.Registration _ = unclearable("first")) {
        VResultPath<String, List<String>> lefts =
            VResultPath.allSucceed(
                List.of(
                    Path.vresult(VTask.succeed(Either.left("typed"))),
                    Path.vresult(VTask.succeed(Either.left("typed")))));

        assertThatThrownBy(lefts::unsafeRun)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear first");
      }
    }

    @Test
    @DisplayName(
        "an Error from putting one value back still lets the others be put back, and keeps the"
            + " task's failure")
    void anErrorFromPuttingBack() throws Exception {
      List<String> calls = Collections.synchronizedList(new ArrayList<>());
      try (ContextPropagation.Registration _ = logging("first", calls);
          ContextPropagation.Registration _ =
              clearing(
                  () -> {
                    throw new AssertionError("cannot clear second");
                  })) {
        Callable<String> succeeding = ContextPropagation.carrying(() -> "ran");
        Callable<String> failing =
            ContextPropagation.carrying(
                () -> {
                  throw new IllegalArgumentException("task failed");
                });

        assertThatThrownBy(() -> onAThreadOfItsOwn(succeeding))
            .isInstanceOf(ExecutionException.class)
            .cause()
            .isInstanceOf(AssertionError.class)
            .hasMessage("cannot clear second");
        assertThatThrownBy(() -> onAThreadOfItsOwn(failing))
            .isInstanceOf(IllegalArgumentException.class)
            .satisfies(
                e ->
                    assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessage("cannot clear second")));
        assertThat(calls)
            .containsExactly("write first", "clear first", "write first", "clear first");
      }
    }

    @Test
    @DisplayName("a failure thrown twice is reported once, not suppressed onto itself")
    void aFailureThrownTwice() {
      IllegalStateException shared = new IllegalStateException("shared");
      try (ContextPropagation.Registration _ =
              clearing(
                  () -> {
                    throw shared;
                  });
          ContextPropagation.Registration _ =
              clearing(
                  () -> {
                    throw shared;
                  })) {
        Callable<String> succeeding = ContextPropagation.carrying(() -> "ran");
        Callable<String> failing =
            ContextPropagation.carrying(
                () -> {
                  throw shared;
                });

        assertThatThrownBy(() -> onAThreadOfItsOwn(succeeding))
            .isSameAs(shared)
            .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
        assertThatThrownBy(() -> onAThreadOfItsOwn(failing))
            .isSameAs(shared)
            .satisfies(e -> assertThat(e.getSuppressed()).isEmpty());
      }
    }

    @Test
    @DisplayName(
        "closing stops forks carrying it, closing again does nothing, and a fork already made"
            + " keeps its value")
    void closing() throws Exception {
      ContextPropagation.Registration registration = ContextPropagation.registerThreadLocal(local);
      Callable<String> madeBefore;
      try {
        madeBefore = carriedWith("forked", () -> "saw " + local.get());
      } finally {
        registration.close();
      }
      List<ContextPropagation.Registration> afterClosing = ContextPropagation.threadLocals();
      registration.close();
      Callable<String> task = () -> "a";

      assertThat(afterClosing).doesNotContain(registration);
      assertThat(ContextPropagation.threadLocals()).isSameAs(afterClosing);
      local.set("forked");
      try {
        assertThat(ContextPropagation.carrying(task)).isSameAs(task);
      } finally {
        local.remove();
      }
      assertThat(onAThreadOfItsOwn(madeBefore)).isEqualTo("saw forked");
    }

    @Test
    @DisplayName(
        "sets the same value at each run of the task it gives, on two threads at once, and puts"
            + " back each thread's own")
    void eachRunPutsBackItsThreadsOwn() throws Exception {
      CyclicBarrier together = new CyclicBarrier(2);
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local);
          ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
        Callable<String> carried =
            carriedWith(
                "forked",
                () -> {
                  together.await(5, TimeUnit.SECONDS);
                  return local.get();
                });
        Callable<String> twiceHolding = () -> carried.call() + " " + carried.call();

        Future<String> first = threads.submit(holding("first", twiceHolding));
        Future<String> second = threads.submit(holding("second", twiceHolding));

        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("forked forked, then first");
        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("forked forked, then second");
      }
    }

    @Test
    @DisplayName("is registered anew each time, so closing one registration leaves the other")
    void eachRegistrationIsItsOwn() throws Exception {
      try (ContextPropagation.Registration kept = ContextPropagation.registerThreadLocal(local)) {
        ContextPropagation.registerThreadLocal(local).close();

        assertThat(ContextPropagation.threadLocals()).contains(kept);
        assertThat(onAThreadOfItsOwn(carriedWith("forked", local::get))).isEqualTo("forked");
      }
    }

    @Test
    @DisplayName("refuses null by name")
    void refusesNull() {
      Runnable clear = () -> {};

      assertThatThrownBy(() -> ContextPropagation.registerThreadLocal(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("threadLocal must not be null");
      assertThatThrownBy(() -> ContextPropagation.registerThreadLocal(null, local::set, clear))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("read must not be null");
      assertThatThrownBy(() -> ContextPropagation.registerThreadLocal(local::get, null, clear))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("write must not be null");
      assertThatThrownBy(() -> ContextPropagation.registerThreadLocal(local::get, local::set, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("clear must not be null");
    }

    @Test
    @DisplayName("reaches each task Par, Scope and parEvalMap fork")
    void reachesEachFork() {
      try (ContextPropagation.Registration _ = ContextPropagation.registerThreadLocal(local)) {
        VTask<String> read = VTask.of(() -> "" + local.get());
        VTask<String> par = Par.map2(read, read, (a, b) -> a + " " + b);
        VTask<List<String>> scope =
            Scope.<String>allSucceed().timeout(Duration.ofSeconds(5)).fork(read).fork(read).join();
        VTask<List<String>> stream = VStreamPar.parEvalMap(VStream.of(1, 2), 2, _ -> read).toList();

        local.set("forked");
        try {
          assertThat(par.run()).isEqualTo("forked forked");
          assertThat(scope.run()).containsExactly("forked", "forked");
          assertThat(stream.run()).containsExactly("forked", "forked");
        } finally {
          local.remove();
        }
      }
    }

    // Carries the registered thread-locals as a thread holding value would
    private Callable<String> carriedWith(String value, Callable<String> task) {
      local.set(value);
      try {
        return ContextPropagation.carrying(task);
      } finally {
        local.remove();
      }
    }

    // Runs the task on a thread that holds value, and gives what it gives and what the thread
    // holds afterwards
    private Callable<String> holding(String value, Callable<String> task) {
      return () -> {
        local.set(value);
        return task.call() + ", then " + local.get();
      };
    }

    // Runs the task on a thread that holds a value of its own, and gives its failure's message
    // and what the thread holds afterwards
    private String failureThenHeld(Callable<String> task) {
      local.set("its own");
      try {
        task.call();
        return "did not fail";
      } catch (Exception e) {
        return e.getMessage() + ", then " + local.get();
      }
    }

    // A value that only the registering thread holds, whose writes and clears are logged
    private static ContextPropagation.Registration logging(String name, List<String> calls) {
      Thread holder = Thread.currentThread();
      return ContextPropagation.registerThreadLocal(
          () -> Thread.currentThread() == holder ? name : null,
          value -> calls.add("write " + value),
          () -> calls.add("clear " + name));
    }

    // A value that only the registering thread holds, which a thread that held none cannot clear
    private static ContextPropagation.Registration unclearable(String name) {
      return clearing(
          () -> {
            throw new IllegalStateException("cannot clear " + name);
          });
    }

    // A value that only the registering thread holds, put back on a thread that held none by clear
    private static ContextPropagation.Registration clearing(Runnable clear) {
      Thread holder = Thread.currentThread();
      return ContextPropagation.registerThreadLocal(
          () -> Thread.currentThread() == holder ? "held" : null, _ -> {}, clear);
    }

    // Runs work on a new virtual thread, which inherits nothing, and gives its result or failure
    private static <U> U onAThreadOfItsOwn(Callable<U> work) throws Exception {
      try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
        try {
          return executor.submit(work).get();
        } catch (ExecutionException e) {
          if (e.getCause() instanceof Exception cause) {
            throw cause;
          }
          throw e;
        }
      }
    }
  }
}
