// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.transformers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.context.ConfigContext;
import org.higherkindedj.hkt.effect.context.ErrorContext;
import org.higherkindedj.hkt.effect.context.MutableContext;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.io.IOKind;
import org.higherkindedj.hkt.state.StateTuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 05: Effect Contexts — transformers behind the Path API's methods.
 *
 * <p>Pain → Promise. Tutorials 01 to 04 write transformers out: a {@code Monad} to pass in, a
 * {@code Kind} to widen and narrow, and a witness type in each signature. The library wraps the
 * common stacks, each in a class with a Path's {@code map} and {@code via}, and this tutorial takes
 * three:
 *
 * <pre>
 *   // EitherT over IO, written out:
 *   Kind&lt;EitherTKind.Witness&lt;IOKind.Witness, String&gt;, Integer&gt; written;
 *
 *   // The same stack as an Effect Context:
 *   ErrorContext&lt;?, String, Integer&gt; wrapped;
 * </pre>
 *
 * <p>Java idiom anchor.
 *
 * <ul>
 *   <li>{@link ErrorContext} wraps {@code EitherT}: work that waits to be run, and may fail with a
 *       typed error. {@code VResultPath} holds the same two things on a {@code VTask}.
 *   <li>{@link ConfigContext} wraps {@code ReaderT}: the configuration Spring would inject, passed
 *       in when the workflow is run.
 *   <li>{@link MutableContext} wraps {@code StateT}: a running total that would otherwise be a
 *       {@code ThreadLocal} or a field.
 * </ul>
 *
 * <p>Prerequisites: the Effect API journey. This tutorial needs none of Tutorials 01 to 04, so it
 * may be taken first.
 *
 * <p>For the pages beside this tutorial see <a
 * href="../../../../../../../../hkj-book/src/effect/effect_contexts.md">Effect Contexts</a>.
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 */
@DisplayName("Tutorial 05: Effect Contexts")
public class Tutorial05_EffectContexts {

  /** Helper for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /**
   * Exercise 1: {@link ErrorContext} — typed errors plus deferred IO.
   *
   * <p>{@link ErrorContext} wraps an {@code EitherT} monad transformer. It does for an {@code IO}
   * what {@code VResultPath} does for a {@code VTask}: the work waits to be run, and may end in a
   * typed error. Internally it composes {@link Either} with an IO layer; from our point of view it
   * is one type with a Path's {@code map}, {@code via} and {@code recover}. Its {@code io} factory
   * takes work that may throw, and a function that turns each exception into a typed error.
   *
   * <pre>
   *   // Nudge:    One workflow has its value already, and one has already failed.
   *   // Strategy: success and failure, on ErrorContext, each take one argument.
   *   // Spoiler:  ErrorContext.success(42) / ErrorContext.failure("Something went wrong")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: ErrorContext combines typed errors with deferred IO")
  void exercise1_errorContext() {
    // TODO: Make a workflow that gives 42
    ErrorContext<?, String, Integer> success = answerRequired();

    // TODO: Make a workflow that has failed with "Something went wrong"
    ErrorContext<?, String, Integer> failure = answerRequired();

    Either<String, Integer> successResult = success.runIO().unsafeRun();
    assertThatEither(successResult).hasRight(42);

    Either<String, Integer> failureResult = failure.runIO().unsafeRun();
    assertThatEither(failureResult).hasLeft("Something went wrong");

    // The same map and recover as the Path API.
    Either<String, String> mapped = success.map(n -> "got " + n).runIO().unsafeRun();
    assertThatEither(mapped).hasRight("got 42");

    Either<String, Integer> recovered = failure.recover(err -> -1).runIO().unsafeRun();
    assertThatEither(recovered).hasRight(-1);
  }

  /**
   * Exercise 2: {@link ConfigContext} — dependency injection as a value.
   *
   * <p>{@link ConfigContext} wraps a {@code ReaderT} monad transformer. Instead of passing a
   * configuration value down through every method, we describe the workflow once and run it later
   * with a configuration. {@code ask()} retrieves the whole config; {@code pure(v)} lifts a value;
   * {@code io(f)} is "compute a value from the config".
   *
   * <pre>
   *   // Nudge:    First get the whole configuration. Then build the address from it, one part at a time.
   *   // Strategy: ask, on ConfigContext, gives the configuration. At the head of a chain it needs the
   *   //           configuration's type written out. via chains a step on it: ConfigContext.pure for a
   *   //           value you have, and ConfigContext.io for one the configuration still has to supply.
   *   // Spoiler:  ConfigContext.ask()
   *   //           ConfigContext.&lt;AppConfig&gt;ask()
   *   //               .via(cfg -&gt; ConfigContext.pure(cfg.apiUrl() + "/users"))
   *   //               .via(
   *   //                   endpoint -&gt;
   *   //                       ConfigContext.&lt;AppConfig, String&gt;io(
   *   //                           cfg -&gt; endpoint + "?timeout=" + cfg.timeout()))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: ConfigContext threads configuration through a workflow")
  void exercise2_configContext() {
    record AppConfig(String apiUrl, int timeout, boolean debug) {}

    AppConfig config = new AppConfig("https://api.example.com", 30, true);

    // TODO: Read the whole configuration
    ConfigContext<?, AppConfig, AppConfig> getConfig = answerRequired();

    AppConfig result = getConfig.runWithSync(config);
    assertThat(result.apiUrl()).isEqualTo("https://api.example.com");

    // map picks one field.
    ConfigContext<?, AppConfig, String> getUrl = getConfig.map(AppConfig::apiUrl);
    assertThat(getUrl.runWithSync(config)).isEqualTo("https://api.example.com");

    // TODO: Build the API's /users address, then add the timeout as a query parameter in a step of
    //       its own, which reads the configuration again
    ConfigContext<?, AppConfig, String> workflow = answerRequired();

    String url = workflow.runWithSync(config);
    assertThat(url).isEqualTo("https://api.example.com/users?timeout=30");

    // local runs the same workflow with a changed configuration.
    ConfigContext<?, AppConfig, String> patient =
        workflow.local(cfg -> new AppConfig(cfg.apiUrl(), cfg.timeout() * 2, cfg.debug()));
    assertThat(patient.runWithSync(config)).isEqualTo("https://api.example.com/users?timeout=60");
  }

  /**
   * Exercise 3: {@link MutableContext} — workflow-local state.
   *
   * <p>{@link MutableContext} wraps a {@code StateT} monad transformer. Use it when a workflow
   * needs to accumulate or transform state without resorting to a {@code ThreadLocal} or a mutable
   * field. The state is local to the workflow and explicit in the type.
   *
   * <pre>
   *   // Nudge:    The new state comes from the old one.
   *   // Strategy: MutableContext.modify takes a function from the state to the next state.
   *   // Spoiler:  MutableContext.&lt;Counter&gt;modify(c -&gt; new Counter(c.count() + 10))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: MutableContext threads state through a workflow")
  void exercise3_mutableContext() {
    record Counter(int count) {}

    Counter initial = new Counter(0);

    // get reads the current state.
    Counter current = MutableContext.<Counter>get().evalWith(initial).unsafeRun();
    assertThat(current.count()).isEqualTo(0);

    // TODO: Add ten to the count
    MutableContext<?, Counter, Unit> addTen = answerRequired();

    Counter modified = addTen.execWith(initial).unsafeRun();
    assertThat(modified.count()).isEqualTo(10);

    // put replaces the state, and the step given to then reads the new one.
    MutableContext<?, Counter, String> workflow =
        MutableContext.<Counter>put(new Counter(3))
            .then(() -> MutableContext.<Counter>get().map(c -> "Final: " + c.count()));

    StateTuple<Counter, String> resultTuple = workflow.runWith(initial).unsafeRun();
    assertThat(resultTuple.value()).isEqualTo("Final: 3");
    assertThat(resultTuple.state().count()).isEqualTo(3);
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Diagnostic: Things People Get Wrong
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Diagnostic: do not call {@code .runIO().unsafeRun()} in the middle of a workflow.
   *
   * <p>An {@link ErrorContext} describes work. {@code runIO().unsafeRun()} does that work, there
   * and then. Called half way, it takes the reading while the workflow is still being built,
   * whether or not anything runs the rest.
   *
   * <p>The first assertion shows the wrong shape: the reading is taken though nobody has run {@code
   * early}. Write the right one, where building the workflow does nothing at all.
   *
   * <p>The variables here name {@code IOKind.Witness} where the other exercises write {@code ?}.
   * {@code via} needs it, to see that the step's context and this one are over the same {@code IO}.
   *
   * <pre>
   *   // Nudge:    Describe all of the work first. The test runs it, on the last lines only.
   *   // Strategy: map, on the reading, doubles it, and via takes the check, which can fail. Leave
   *   //           runIO and unsafeRun to the test.
   *   // Spoiler:  reading.map(n -&gt; n * 2).via(requirePositive)
   * </pre>
   */
  @Test
  @DisplayName("Diagnostic: build the whole workflow first, then run once at the boundary")
  void diagnostic_runOnlyAtTheBoundary() {
    AtomicInteger readings = new AtomicInteger();
    ErrorContext<IOKind.Witness, String, Integer> reading =
        ErrorContext.io(
            () -> {
              readings.incrementAndGet();
              return 10;
            },
            Throwable::getMessage);
    Function<Integer, ErrorContext<IOKind.Witness, String, Integer>> requirePositive =
        n -> n > 0 ? ErrorContext.success(n) : ErrorContext.failure("not positive");

    // Wrong: the reading has been taken, and nobody has run `early`.
    ErrorContext<IOKind.Witness, String, Integer> early =
        ErrorContext.fromEither(reading.runIO().unsafeRun()).via(requirePositive);
    assertThat(readings).hasValue(1);
    readings.set(0);

    // TODO: Double the reading, then check that it is positive, without running anything
    ErrorContext<IOKind.Witness, String, Integer> workflow = answerRequired();

    assertThat(readings).as("readings before the workflow is run").hasValue(0);

    assertThatEither(workflow.runIO().unsafeRun()).hasRight(20);
    assertThat(readings).as("readings after one run").hasValue(1);
  }

  /*
   * Where to next?
   *   • Tutorial 01 — When Path Isn't Enough. The same idea with the transformer written out, for an
   *     outer type that no Effect Context wraps.
   *   • The Effect Contexts pages in the book, which add the contexts for Maybe, Optional and VTask.
   */
}
