// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A request's {@link ScopedValue} bindings, such as its trace id or principal, reach a task inside
 * every resilience guard: a timeout and a circuit breaker run the task on a thread of their own,
 * started as a structured fork so that it sees them.
 */
@DisplayName("Scoped values reach a task inside a resilience guard")
class ScopedValuesAcrossResilienceTest {

  private static final String TRACE = "trace-1";

  private static String traceId() {
    return RequestContext.TRACE_ID.orElse("unbound");
  }

  private static String seenUnder(Supplier<String> run) throws Exception {
    return ScopedValue.where(RequestContext.TRACE_ID, TRACE).call(run::get);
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
    VTaskPath<String> guarded = guard.apply(Path.vtask(ScopedValuesAcrossResilienceTest::traceId));

    assertThat(seenUnder(guarded::unsafeRun)).isEqualTo(TRACE);
  }

  @Test
  @DisplayName("on a VResultPath, through a typed timeout and a typed breaker")
  void onAVResultPath() throws Exception {
    VResultPath<String, String> guarded =
        Path.<String, String>vresultDefer(() -> Either.right(traceId()))
            .withCircuitBreaker(CircuitBreaker.withDefaults(), open -> "open")
            .withTimeout(Duration.ofSeconds(5), () -> "timed out");

    assertThat(seenUnder(() -> guarded.unsafeRun().fold(error -> error, value -> value)))
        .isEqualTo(TRACE);
  }

  @Test
  @DisplayName("on an IOPath, through a timeout and a breaker")
  void onAnIOPath() throws Exception {
    IOPath<String> guarded =
        Path.io(ScopedValuesAcrossResilienceTest::traceId)
            .withCircuitBreaker(CircuitBreaker.withDefaults())
            .withTimeout(Duration.ofSeconds(5));

    assertThat(seenUnder(guarded::unsafeRun)).isEqualTo(TRACE);
  }

  @Test
  @DisplayName("but not a detached task, which may run on after the caller has left them")
  void notADetachedTask() throws Exception {
    VTaskPath<String> detached =
        Path.vtask(ScopedValuesAcrossResilienceTest::traceId)
            .detachOnCancel()
            .withTimeout(Duration.ofSeconds(5));

    assertThat(seenUnder(detached::unsafeRun)).isEqualTo("unbound");
  }
}
