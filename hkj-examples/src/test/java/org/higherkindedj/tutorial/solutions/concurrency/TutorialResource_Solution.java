// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.VTaskAssert.assertThatVTask;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Resource;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Solutions for Tutorial: Resource Management with the Bracket Pattern.
 *
 * <p>Two facts carry every exercise here:
 *
 * <ul>
 *   <li>A {@code Resource} is a description of acquire and release. Nothing is acquired until the
 *       {@code VTask} that {@code use} or {@code useSync} returns is run, and each run acquires and
 *       releases afresh.
 *   <li>Release always runs once the acquire has succeeded: after a normal result, after a failure
 *       and after a cancellation. Composed resources are released in reverse order of acquisition.
 * </ul>
 */
@DisplayName("Tutorial: Resource Management with Bracket Pattern (Solutions)")
public class TutorialResource_Solution {

  // ===========================================================================
  // Part 1: Creating Resources
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating Resources")
  class CreatingResources {

    /**
     * Why this is idiomatic: {@code Resource.fromAutoCloseable} reuses the {@code close()} the type
     * already has, so the release cannot drift from what try-with-resources would do. The acquire
     * is a {@code Callable}, so a constructor reference works, and so does a factory that throws a
     * checked exception.
     *
     * <p>Alternative: {@code Resource.make(TestConnection::new, TestConnection::close)}. Same
     * behaviour, but it names the release twice; keep {@code make} for types that are not {@code
     * AutoCloseable}.
     *
     * <p>Common wrong attempt: {@code Resource.pure(new TestConnection())}. It compiles and returns
     * the right query result, but {@code pure} has no release, so the connection is never closed
     * and the second assertion fails.
     */
    @Test
    @DisplayName("Exercise 1: Create Resource from AutoCloseable")
    void exercise1_fromAutoCloseable() {
      AtomicBoolean closed = new AtomicBoolean(false);

      // A simple AutoCloseable for testing
      class TestConnection implements AutoCloseable {
        @Override
        public void close() {
          closed.set(true);
        }

        String query() {
          return "result";
        }
      }

      Resource<TestConnection> connResource = Resource.fromAutoCloseable(TestConnection::new);

      // Use the resource and verify it gets closed
      VTask<String> task = connResource.useSync(TestConnection::query);

      assertThatVTask(task).whenRun().succeeds().hasValue("result");
      assertThat(closed.get()).as("Resource should be closed after use").isTrue();
    }

    /**
     * Why this is idiomatic: {@code Resource.make(acquire, release)} pairs the two halves of the
     * lifecycle in one expression, so a reader sees what undoes the acquire right beside it. The
     * release receives the acquired value, here the handle.
     *
     * <p>Alternative: {@code Resource.fromAutoCloseable} on a small wrapper class whose {@code
     * close()} records the release. More code for the same result.
     *
     * <p>Common wrong attempt: putting {@code events.add("acquired")} outside the acquire lambda.
     * It then runs once, when the resource is described, not each time it is acquired. This test
     * runs the task once, so it cannot tell; a second run would record a release with no acquire.
     */
    @Test
    @DisplayName("Exercise 2: Create Resource with make()")
    void exercise2_makeResource() {
      List<String> events = new ArrayList<>();

      Resource<String> resource =
          Resource.make(
              () -> {
                events.add("acquired");
                return "handle";
              },
              handle -> events.add("released"));

      VTask<String> task = resource.useSync(h -> h.toUpperCase());

      assertThatVTask(task).whenRun().succeeds().hasValue("HANDLE");
      assertThat(events).containsExactly("acquired", "released");
    }
  }

  // ===========================================================================
  // Part 2: Using Resources
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: Using Resources")
  class UsingResources {

    /**
     * Why this is idiomatic: {@code use} takes a function that returns a {@code VTask}, so the work
     * done with the resource can itself be a task, such as a query that may fail. The resource is
     * released once that task finishes, whatever its outcome.
     *
     * <p>Alternative: {@code resource.useSync(value -> value * 2)}, when the body is a plain
     * computation that cannot fail in an interesting way.
     *
     * <p>Common wrong attempt: {@code resource.useSync(value -> VTask.of(() -> value * 2))}. {@code
     * useSync} wraps whatever its function returns, so the result is a {@code
     * VTask<VTask<Integer>>} and the assignment does not compile.
     */
    @Test
    @DisplayName("Exercise 3: Use resource with VTask")
    void exercise3_useWithVTask() {
      AtomicInteger counter = new AtomicInteger(0);

      Resource<Integer> resource =
          Resource.make(
              () -> {
                counter.incrementAndGet();
                return 21;
              },
              value -> counter.decrementAndGet());

      VTask<Integer> task = resource.use(value -> VTask.of(() -> value * 2));

      assertThatVTask(task).whenRun().succeeds().hasValue(42);
      assertThat(counter.get()).as("Resource should be released").isZero();
    }

    /**
     * Why this is idiomatic: {@code runSafe()} returns the failure as a {@code Try}, so the test
     * can check both the failure and the release without a {@code try}/{@code catch}. The release
     * ran before {@code runSafe()} returned.
     *
     * <p>Alternative: {@code failingTask.run()} inside {@code assertThatThrownBy}. It checks the
     * same thing with the exception thrown rather than returned.
     *
     * <p>Common wrong attempt: {@code failingTask.run()}. It returns a {@code String} and throws
     * the body's exception, so it neither fits {@code Try<String>} nor lets the test inspect the
     * failure; {@code runSafe()} is the call that returns it.
     */
    @Test
    @DisplayName("Exercise 4: Resource released on failure")
    void exercise4_releasedOnFailure() {
      AtomicBoolean released = new AtomicBoolean(false);

      Resource<String> resource = Resource.make(() -> "resource", value -> released.set(true));

      VTask<String> failingTask =
          resource.use(
              r ->
                  VTask.of(
                      () -> {
                        throw new RuntimeException("Computation failed");
                      }));

      Try<String> result = failingTask.runSafe();

      assertThatTry(result).isFailure();
      assertThat(released.get()).as("Resource must be released even on failure").isTrue();
    }
  }

  // ===========================================================================
  // Part 3: Composing Resources
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: Composing Resources")
  class ComposingResources {

    /**
     * Why this is idiomatic: {@code flatMap} expresses "the inner resource needs the outer one", as
     * a statement needs its connection. The composed resource releases the inner one first, then
     * the outer, and if the inner acquire fails, the outer is still released.
     *
     * <p>Alternative: nesting two {@code use} calls, {@code outer.use(o -> innerFor(o).use(...))},
     * where {@code innerFor} builds the inner {@code Resource}. It runs in the same order, but the
     * composed {@code Resource} can be passed around and used more than once.
     *
     * <p>Common wrong attempt: {@code outer.map(o -> o + "-INNER")}. The value is right, but {@code
     * map} acquires nothing, so the inner acquire and release events never happen.
     */
    @Test
    @DisplayName("Exercise 5: Chain resources with flatMap")
    void exercise5_flatMapResources() {
      List<String> events = new ArrayList<>();

      Resource<String> outer =
          Resource.make(
              () -> {
                events.add("acquire-outer");
                return "OUTER";
              },
              v -> events.add("release-outer"));

      Resource<String> chained =
          outer.flatMap(
              o ->
                  Resource.make(
                      () -> {
                        events.add("acquire-inner");
                        return o + "-INNER";
                      },
                      v -> events.add("release-inner")));

      String result = chained.useSync(v -> v).run();

      assertThat(result).isEqualTo("OUTER-INNER");
      // LIFO order: inner released before outer
      assertThat(events)
          .containsExactly("acquire-outer", "acquire-inner", "release-inner", "release-outer");
    }

    /**
     * Why this is idiomatic: {@code and} combines two resources that do not depend on each other
     * into one that yields both values as a {@code Par.Tuple2}. It acquires {@code first}, then
     * {@code second}, and releases them in reverse; if the second acquire fails, the first is
     * released.
     *
     * <p>Alternative: {@code first.flatMap(f -> second.map(s -> new Par.Tuple2<>(f, s)))}. The same
     * order and release, written out; {@code and} says the two are independent.
     *
     * <p>Common wrong attempt: choosing {@code and} to save time, expecting the two acquires to
     * overlap. It acquires them one after the other, so a slow second acquire adds its full time to
     * the first's. {@code Par.Tuple2} is only a pair, borrowed from the {@code Par} class; it does
     * not mean the two were acquired in parallel.
     */
    @Test
    @DisplayName("Exercise 6: Combine resources with and()")
    void exercise6_andResources() {
      List<String> events = new ArrayList<>();

      Resource<String> first =
          Resource.make(
              () -> {
                events.add("acquire-first");
                return "first";
              },
              v -> events.add("release-first"));

      Resource<String> second =
          Resource.make(
              () -> {
                events.add("acquire-second");
                return "second";
              },
              v -> events.add("release-second"));

      Resource<Par.Tuple2<String, String>> combined = first.and(second);

      String result = combined.useSync(tuple -> tuple.first() + " + " + tuple.second()).run();

      assertThat(result).isEqualTo("first + second");
      // LIFO: second released before first
      assertThat(events)
          .containsExactly("acquire-first", "acquire-second", "release-second", "release-first");
    }
  }

  // ===========================================================================
  // Part 4: Advanced Patterns
  // ===========================================================================

  @Nested
  @DisplayName("Part 4: Advanced Patterns")
  class AdvancedPatterns {

    /**
     * Why this is idiomatic: {@code map} changes the value a resource yields and leaves its acquire
     * and release alone. The release still receives the original value, so a resource can hand out
     * something derived from what it holds and still close the original.
     *
     * <p>Alternative: {@code numberResource.flatMap(n -> Resource.pure(n * 2))}. It gives the same
     * value, but {@code flatMap} is for acquiring a second resource, and here there is none.
     *
     * <p>Common wrong attempt: {@code numberResource.useSync(n -> n * 2)}. That describes a use of
     * the resource and returns a {@code VTask<Integer>}, not a {@code Resource}, so the assignment
     * does not compile.
     */
    @Test
    @DisplayName("Exercise 7: Transform with map")
    void exercise7_mapResource() {
      Resource<Integer> numberResource = Resource.pure(21);

      Resource<Integer> doubled = numberResource.map(n -> n * 2);

      Integer result = doubled.useSync(n -> n).run();
      assertThat(result).isEqualTo(42);
    }

    /**
     * Why this is idiomatic: {@code withFinalizer} adds a step that runs after the release, even if
     * the release throws, without touching the release itself. Use it for work that belongs to the
     * resource's end but not to its cleanup, such as a log line or a metric.
     *
     * <p>Alternative: {@code onFailure(value -> ...)}, when the extra step should run only when the
     * use fails, and before the release, as a rollback must.
     *
     * <p>Common wrong attempt: adding the event inside the {@code useSync} body. It would then be
     * recorded before the release, and not at all if the body threw.
     */
    @Test
    @DisplayName("Exercise 8: Add finaliser")
    void exercise8_withFinalizer() {
      List<String> events = new ArrayList<>();

      Resource<String> base =
          Resource.make(
              () -> {
                events.add("acquired");
                return "resource";
              },
              v -> events.add("released"));

      Resource<String> withCleanup = base.withFinalizer(() -> events.add("finalised"));

      withCleanup.useSync(r -> r).run();

      assertThat(events).containsExactly("acquired", "released", "finalised");
    }

    /**
     * Why this is idiomatic: {@code Resource.pure} wraps a value that needs no cleanup, so it can
     * take part in {@code and} and {@code flatMap} beside resources that do. Its release does
     * nothing.
     *
     * <p>Alternative: {@code managedResource.map(managed -> new Par.Tuple2<>(10, managed))}, which
     * avoids the second resource altogether when the value is a constant.
     *
     * <p>Common wrong attempt: {@code Resource.pure(loadSettings())}, expecting the load to wait
     * until the resource is used. {@code pure} takes a value, so the load runs when the resource is
     * described; work that should wait belongs in the acquire of {@code Resource.make}.
     */
    @Test
    @DisplayName("Exercise 9: Use pure for simple values")
    void exercise9_pureResource() {
      AtomicBoolean released = new AtomicBoolean(false);

      Resource<Integer> pureResource = Resource.pure(10);

      Resource<String> managedResource = Resource.make(() -> "managed", v -> released.set(true));

      Resource<Par.Tuple2<Integer, String>> combined = pureResource.and(managedResource);

      String result = combined.useSync(t -> t.first() + ": " + t.second()).run();

      assertThat(result).isEqualTo("10: managed");
      assertThat(released.get()).isTrue();
    }
  }

  // ===========================================================================
  // Bonus: Complete Example
  // ===========================================================================

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * Why this is idiomatic: the statement depends on the connection, so {@code flatMap} composes
     * them into one {@code Resource}, and {@code use} runs the query inside both. The events show
     * the whole lifecycle: acquired outside in, released inside out.
     *
     * <p>Alternative: {@code connection.and(otherResource)}, when a second resource does not need
     * the first.
     *
     * <p>Common wrong attempt: opening the statement inside the {@code use} body with a plain
     * constructor call. Nothing would close it, and the events list would have no {@code
     * close-stmt}.
     */
    @Test
    @DisplayName("Complete workflow example")
    void completeWorkflowExample() {
      List<String> events = new ArrayList<>();

      // Simulated database resources
      Resource<String> connection =
          Resource.make(
              () -> {
                events.add("connect");
                return "conn-1";
              },
              conn -> events.add("disconnect"));

      Resource<String> statement =
          connection.flatMap(
              conn ->
                  Resource.make(
                      () -> {
                        events.add("prepare");
                        return "stmt-for-" + conn;
                      },
                      stmt -> events.add("close-stmt")));

      // Execute query
      VTask<String> query =
          statement.use(
              stmt ->
                  VTask.of(
                      () -> {
                        events.add("execute");
                        return "result-from-" + stmt;
                      }));

      assertThatVTask(query).whenRun().succeeds().hasValue("result-from-stmt-for-conn-1");
      assertThat(events)
          .containsExactly("connect", "prepare", "execute", "close-stmt", "disconnect");
    }
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Diagnostic: Things People Get Wrong
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Diagnostic: release runs even when the body throws.
   *
   * <p>Why this is idiomatic: this is the bracket pattern's whole promise. Whether the {@code use}
   * body returns or throws, the release runs exactly once, and {@code runSafe()} then reports the
   * body's failure.
   *
   * <p>Alternative: {@code resource.useSync(value -> { throw ...; })}. The same guarantee holds for
   * a plain body.
   *
   * <p>Common wrong attempt: catching the exception inside the body to "make sure" the release
   * runs. The release does not depend on it, and catching there hides the failure from the caller.
   */
  @Test
  @DisplayName("Diagnostic: release runs even when the body throws")
  void diagnostic_releaseAlwaysRuns() {
    AtomicBoolean released = new AtomicBoolean(false);

    Resource<String> resource =
        Resource.make(() -> "acquired-handle", handle -> released.set(true));

    Try<Integer> result =
        resource
            .use(
                value ->
                    VTask.<Integer>of(
                        () -> {
                          throw new RuntimeException("body blew up");
                        }))
            .runSafe();

    assertThatTry(result).isFailure();
    assertThat(released.get()).isTrue();
  }
}
