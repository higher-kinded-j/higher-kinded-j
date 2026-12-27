// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.transformers;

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

/** Solution for Tutorial 05: Effect Contexts — teaching-solution format. */
@DisplayName("Tutorial 05 Solution: Effect Contexts")
public class Tutorial05_EffectContexts_Solution {

  // ─── Exercise 1 ────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: ErrorContext bundles {@code Either} (typed error) with deferred IO into
   * a single fluent value. The error keeps its type from step to step, and we never accidentally
   * execute the workflow before we are ready.
   *
   * <p>Alternative: write {@code CompletableFuture<Either<E, A>>} by hand and chain with {@code
   * thenCompose}. Works, but keeps two error models alive (the {@code Either} and the future's
   * {@code .exceptionally}); ErrorContext collapses both.
   *
   * <p>Common wrong attempt: calling {@code unsafeRun()} in the middle of the chain. That does the
   * work so far while the workflow is still being built. Leave {@code unsafeRun()} to the boundary;
   * see the diagnostic exercise.
   */
  @Test
  @DisplayName("Exercise 1: ErrorContext combines typed errors with deferred IO")
  void exercise1_errorContext() {
    ErrorContext<?, String, Integer> success = ErrorContext.success(42);
    ErrorContext<?, String, Integer> failure = ErrorContext.failure("Something went wrong");

    Either<String, Integer> successResult = success.runIO().unsafeRun();
    assertThatEither(successResult).hasRight(42);

    Either<String, Integer> failureResult = failure.runIO().unsafeRun();
    assertThatEither(failureResult).hasLeft("Something went wrong");

    Either<String, String> mapped = success.map(n -> "got " + n).runIO().unsafeRun();
    assertThatEither(mapped).hasRight("got 42");

    Either<String, Integer> recovered = failure.recover(err -> -1).runIO().unsafeRun();
    assertThatEither(recovered).hasRight(-1);
  }

  // ─── Exercise 2 ────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: ConfigContext makes the configuration dependency explicit in the type.
   * The same workflow can be run against different configs in tests; in production we run once at
   * the boundary with the real config.
   *
   * <p>Alternative: one {@code map}, as in {@code ask().map(cfg -> cfg.apiUrl() + ...)}. It is
   * enough while one function builds the whole address. Two steps let each read the part it needs.
   *
   * <p>Common wrong attempt: capturing the config in a closure outside the ConfigContext pipeline.
   * Works, but reintroduces the global state we were trying to avoid.
   */
  @Test
  @DisplayName("Exercise 2: ConfigContext threads configuration through a workflow")
  void exercise2_configContext() {
    record AppConfig(String apiUrl, int timeout, boolean debug) {}

    AppConfig config = new AppConfig("https://api.example.com", 30, true);

    ConfigContext<?, AppConfig, AppConfig> getConfig = ConfigContext.ask();
    AppConfig result = getConfig.runWithSync(config);
    assertThat(result.apiUrl()).isEqualTo("https://api.example.com");

    ConfigContext<?, AppConfig, String> getUrl = getConfig.map(AppConfig::apiUrl);
    assertThat(getUrl.runWithSync(config)).isEqualTo("https://api.example.com");

    ConfigContext<?, AppConfig, String> workflow =
        ConfigContext.<AppConfig>ask()
            .via(cfg -> ConfigContext.pure(cfg.apiUrl() + "/users"))
            .via(
                endpoint ->
                    ConfigContext.<AppConfig, String>io(
                        cfg -> endpoint + "?timeout=" + cfg.timeout()));

    String url = workflow.runWithSync(config);
    assertThat(url).isEqualTo("https://api.example.com/users?timeout=30");

    ConfigContext<?, AppConfig, String> patient =
        workflow.local(cfg -> new AppConfig(cfg.apiUrl(), cfg.timeout() * 2, cfg.debug()));
    assertThat(patient.runWithSync(config)).isEqualTo("https://api.example.com/users?timeout=60");
  }

  // ─── Exercise 3 ────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: MutableContext makes "we're keeping a counter" explicit in the type
   * signature. The state is local to the workflow — no {@code ThreadLocal}, no module-level field,
   * no risk of leaking the state into another request.
   *
   * <p>Alternative: capture an {@code int[]} array in a closure. It is compact, and any code that
   * holds the array can change it.
   *
   * <p>Common wrong attempt: using {@code modify} when {@code put} fits better, or vice versa.
   * Reach for {@code put} when the new state is a constant; for {@code modify} when it depends on
   * the current state.
   */
  @Test
  @DisplayName("Exercise 3: MutableContext threads state through a workflow")
  void exercise3_mutableContext() {
    record Counter(int count) {}

    Counter initial = new Counter(0);

    Counter current = MutableContext.<Counter>get().evalWith(initial).unsafeRun();
    assertThat(current.count()).isEqualTo(0);

    MutableContext<?, Counter, Unit> addTen =
        MutableContext.modify(c -> new Counter(c.count() + 10));

    Counter modified = addTen.execWith(initial).unsafeRun();
    assertThat(modified.count()).isEqualTo(10);

    MutableContext<?, Counter, String> workflow =
        MutableContext.<Counter>put(new Counter(3))
            .then(() -> MutableContext.<Counter>get().map(c -> "Final: " + c.count()));

    StateTuple<Counter, String> resultTuple = workflow.runWith(initial).unsafeRun();
    assertThat(resultTuple.value()).isEqualTo("Final: 3");
    assertThat(resultTuple.state().count()).isEqualTo(3);
  }

  // ─── Diagnostic ────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the workflow is a value until the edge of the program runs it, so the
   * caller decides when the work happens, and how often.
   *
   * <p>Alternative: a test may call {@code runIO().unsafeRun()} several times, once for each case.
   * Each call does the whole of the work again.
   *
   * <p>Common wrong attempt: {@code ErrorContext.fromEither(reading.runIO().unsafeRun())}, to take
   * the value out early and put it back. It passes every check on the value. Only the count of
   * readings shows that the work was done too soon.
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

    ErrorContext<IOKind.Witness, String, Integer> workflow =
        reading.map(n -> n * 2).via(requirePositive);

    assertThat(readings).as("readings before the workflow is run").hasValue(0);

    assertThatEither(workflow.runIO().unsafeRun()).hasRight(20);
    assertThat(readings).as("readings after one run").hasValue(1);
  }
}
