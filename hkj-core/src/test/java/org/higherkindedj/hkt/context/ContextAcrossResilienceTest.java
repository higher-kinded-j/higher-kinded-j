// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.Resilience;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A request's context reaches a task inside every resilience guard. A timeout, and so a circuit
 * breaker, runs its task on the caller's own thread, so the task sees both the caller's {@link
 * ScopedValue} bindings, such as its trace id or principal, and its plain {@link ThreadLocal}s,
 * such as a logging context. Only a detached task, which may run on after the caller has moved on,
 * sees neither.
 */
@DisplayName("A request's context reaches a task inside a resilience guard")
class ContextAcrossResilienceTest {

  private static final String TRACE = "trace-1";
  private static final String LOGGING = "mdc-1";
  private static final String SEEN = TRACE + " " + LOGGING;

  /** A plain thread-local, as a logging context or a transaction holder keeps its value. */
  private static final ThreadLocal<String> LOGGING_CONTEXT = new ThreadLocal<>();

  private static String context() {
    return RequestContext.TRACE_ID.orElse("unbound")
        + " "
        + Objects.requireNonNullElse(LOGGING_CONTEXT.get(), "unset");
  }

  private static String seenUnder(Callable<String> run) throws Exception {
    LOGGING_CONTEXT.set(LOGGING);
    try {
      return ScopedValue.where(RequestContext.TRACE_ID, TRACE).call(run::call);
    } finally {
      LOGGING_CONTEXT.remove();
    }
  }

  static Stream<Arguments> vtaskGuards() {
    return Stream.of(
        guard("withTimeout", path -> path.withTimeout(Duration.ofSeconds(5))),
        guard("timeout", path -> path.timeout(Duration.ofSeconds(5))),
        guard("withCircuitBreaker", path -> path.withCircuitBreaker(CircuitBreaker.withDefaults())),
        guard("withBulkhead", path -> path.withBulkhead(Bulkhead.withMaxConcurrent(2))),
        guard("withRetry", path -> path.withRetry(RetryPolicy.fixed(2, Duration.ofMillis(1)))),
        guard(
            "the whole chain",
            path ->
                path.withCircuitBreaker(CircuitBreaker.withDefaults())
                    .withRetry(RetryPolicy.fixed(2, Duration.ofMillis(1)))
                    .withBulkhead(Bulkhead.withMaxConcurrent(2))
                    .withTimeout(Duration.ofSeconds(5))));
  }

  private static Arguments guard(String name, Function<VTaskPath<String>, VTaskPath<String>> g) {
    return Arguments.of(name, g);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("vtaskGuards")
  @DisplayName("on a VTaskPath")
  void onAVTaskPath(String name, Function<VTaskPath<String>, VTaskPath<String>> guard)
      throws Exception {
    VTaskPath<String> guarded = guard.apply(Path.vtask(ContextAcrossResilienceTest::context));

    assertThat(seenUnder(guarded::unsafeRun)).isEqualTo(SEEN);
  }

  @Test
  @DisplayName("on a VResultPath, through a typed timeout and a typed breaker")
  void onAVResultPath() throws Exception {
    VResultPath<String, String> guarded =
        Path.<String, String>vresultDefer(() -> Either.right(context()))
            .withCircuitBreaker(CircuitBreaker.withDefaults(), open -> "open")
            .withTimeout(Duration.ofSeconds(5), () -> "timed out");

    assertThat(seenUnder(() -> guarded.unsafeRun().fold(error -> error, value -> value)))
        .isEqualTo(SEEN);
  }

  @Test
  @DisplayName("on an IOPath, through a timeout and a breaker")
  void onAnIOPath() throws Exception {
    IOPath<String> guarded =
        Path.io(ContextAcrossResilienceTest::context)
            .withCircuitBreaker(CircuitBreaker.withDefaults())
            .withTimeout(Duration.ofSeconds(5));

    assertThat(seenUnder(guarded::unsafeRun)).isEqualTo(SEEN);
  }

  @Test
  @DisplayName("on an EitherPath, through the typed timeout and breaker combinators")
  void onAnEitherPath() throws Exception {
    Callable<String> guarded =
        () ->
            EitherPath.<String, String>withTimeout(
                    () ->
                        EitherPath.withCircuitBreaker(
                            () -> Path.right(context()), CircuitBreaker.withDefaults()),
                    Duration.ofSeconds(5),
                    () -> "timed out")
                .run()
                .fold(error -> error, value -> value);

    assertThat(seenUnder(guarded)).isEqualTo(SEEN);
  }

  @Test
  @DisplayName("through a ResilienceBuilder with a breaker and a timeout")
  void throughAResilienceBuilder() throws Exception {
    VTask<String> guarded =
        Resilience.builder(VTask.of(ContextAcrossResilienceTest::context))
            .withCircuitBreaker(CircuitBreaker.withDefaults())
            .withTimeout(Duration.ofSeconds(5))
            .build();

    assertThat(seenUnder(guarded::run)).isEqualTo(SEEN);
  }

  @Test
  @DisplayName("but not a detached task, which may run on after the caller has moved on")
  void notADetachedTask() throws Exception {
    VTaskPath<String> detached =
        Path.vtask(ContextAcrossResilienceTest::context)
            .detachOnCancel()
            .withTimeout(Duration.ofSeconds(5));

    assertThat(seenUnder(detached::unsafeRun)).isEqualTo("unbound unset");
  }
}
