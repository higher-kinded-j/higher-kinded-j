// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.context.VTaskContext;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Solution for Tutorial01 PathResilience — teaching-solution format.
 *
 * <p>This solution file follows the chapter's <em>teaching solution</em> conventions established by
 * the Foundations journey: read the working code first, then the commentary on <em>why</em> the
 * chosen form is idiomatic. The complete-with-commentary template (Why this is idiomatic /
 * Alternative / Common wrong attempt on every exercise) lives in the Foundations solutions
 * coretypes/Tutorial01_KindBasics_Solution.java as the canonical reference.
 *
 * <p>The exercise bodies below are correct working code. Per-exercise teaching commentary is being
 * rolled out across the chapter; if this file does not yet have it, treat the reference code as the
 * answer and consult the pilot solution for the format guide.
 *
 * <p>For the chapter-level guidance on how to learn from a solution, see the <a
 * href="../../../../../../../../../hkj-book/src/tutorials/solutions_guide.md">Solutions Guide</a>
 * in the book.
 */
@DisplayName("Tutorial 01: Path-Based Resilience (Solutions)")
public class Tutorial01_PathResilience_Solution {

  @Nested
  @DisplayName("Part 1: VTaskPath Retry")
  class VTaskPathRetry {

    /**
     * Why this is idiomatic: {@code path.withRetry(policy)} attaches the retry policy to the path
     * itself. The wrapper retries failures up to the policy limit before surfacing them.
     *
     * <p>Alternative: external {@code Retry.retryTask} on the underlying VTask. Equivalent; the
     * path-level wrapper composes with other path combinators.
     *
     * <p>Common wrong attempt: assume the retry runs the path's setup again. Only the body is
     * retried; setup like {@code Path.vtask(...)} runs once to capture the lambda.
     */
    @Test
    @DisplayName("Exercise 1: VTaskPath withRetry and retry")
    void exercise1_vtaskPathRetry() {
      AtomicInteger attempts = new AtomicInteger(0);

      VTaskPath<String> unstable =
          Path.vtask(
              () -> {
                int attempt = attempts.incrementAndGet();
                if (attempt < 3) {
                  throw new RuntimeException("Attempt " + attempt + " failed");
                }
                return "success";
              });

      // SOLUTION: Add retry using withRetry and a fixed policy
      VTaskPath<String> retriedPath =
          unstable.withRetry(RetryPolicy.fixed(3, Duration.ofMillis(10)));

      String result = retriedPath.unsafeRun();
      assertThat(result).isEqualTo("success");
      assertThat(attempts.get()).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("Part 2: VTaskPath Error Wrapping")
  class VTaskPathErrorWrapping {

    /**
     * Why this is idiomatic: {@code path.catching(mapper)} turns an exception into an {@code
     * Either<L, R>} where {@code L} comes from the mapper. The path now carries the error as a
     * value.
     *
     * <p>Alternative: try/catch around {@code unsafeRun}. Loses the path's combinator surface; the
     * wrapped Either keeps the work composable.
     *
     * <p>Common wrong attempt: catch a specific exception type and assume the mapper sees it. The
     * mapper receives a {@code Throwable}; cast inside if a richer type is needed.
     */
    @Test
    @DisplayName("Exercise 2a: Use catching to convert errors to Either")
    void exercise2a_catching() {
      VTaskPath<String> failing =
          Path.vtask(
              () -> {
                throw new RuntimeException("Connection refused");
              });

      // SOLUTION: Use catching to wrap the error as Either<String, String>
      VTaskPath<Either<String, String>> caught = failing.catching(Throwable::toString);

      Either<String, String> result = caught.unsafeRun();
      assertThatEither(result).isLeft().hasLeft("java.lang.RuntimeException: Connection refused");
    }

    /**
     * Why this is idiomatic: {@code path.asMaybe()} converts a failing path to {@code
     * Maybe.nothing()} and a successful path to {@code Maybe.just}. The exception is dropped in
     * favour of a typed absence.
     *
     * <p>Alternative: {@code catching} into {@code Either} and project to Maybe. Same outcome;
     * {@code asMaybe} is the named shorthand.
     *
     * <p>Common wrong attempt: assume the original exception is preserved. It is dropped; use
     * {@code asTry} or {@code catching} when the error details matter.
     */
    @Test
    @DisplayName("Exercise 2b: Use asMaybe to convert errors to Nothing")
    void exercise2b_asMaybe() {
      VTaskPath<String> failing =
          Path.vtask(
              () -> {
                throw new RuntimeException("Not found");
              });

      // SOLUTION: Use asMaybe to convert failure to Nothing
      VTaskPath<Maybe<String>> maybePath = failing.asMaybe();

      Maybe<String> result = maybePath.unsafeRun();
      assertThatMaybe(result).isNothing();
    }

    /**
     * Why this is idiomatic: {@code path.asTry()} captures the result in a {@code Try<A>},
     * preserving both the value (on success) and the exception (on failure). The richest of the
     * three error wrappers.
     *
     * <p>Alternative: {@code catching} for typed errors or {@code asMaybe} for presence/absence.
     * Pick by how much detail the caller needs.
     *
     * <p>Common wrong attempt: use {@code asTry} when only presence matters. The Try carries the
     * entire {@code Throwable}; reach for {@code asMaybe} when the error details are not used.
     */
    @Test
    @DisplayName("Exercise 2c: Use asTry to capture errors in Try")
    void exercise2c_asTry() {
      VTaskPath<Integer> failing =
          Path.vtask(
              () -> {
                throw new ArithmeticException("Division by zero");
              });

      // SOLUTION: Use asTry to wrap the result in Try<Integer>
      VTaskPath<Try<Integer>> tryPath = failing.asTry();

      Try<Integer> result = tryPath.unsafeRun();
      assertThatTry(result).isFailure();
    }
  }

  @Nested
  @DisplayName("Part 3: VTaskPath with Circuit Breaker")
  class VTaskPathCircuitBreaker {

    /**
     * Why this is idiomatic: {@code path.withCircuitBreaker(breaker)} wraps everything chained
     * before it, the {@code map} included: fluent order is nesting order. This {@code map} only
     * formats a number, so it costs nothing inside the breaker. A {@code map} that can throw, such
     * as one that parses, is another matter: the breaker counts its failure, and its time counts
     * against the breaker's call timeout. A step chained after the breaker runs outside it.
     *
     * <p>Alternative: protect only the risky call, as in {@code Path.vtask(() ->
     * service.fetch()).withCircuitBreaker(breaker).map(...)}, so the {@code map} runs outside the
     * breaker and outside its call timeout.
     *
     * <p>Common wrong attempt: place {@code withCircuitBreaker} before the effectful step. Order
     * matters: the breaker guards only what is chained before it, so it must come after the call
     * that may fail.
     */
    @Test
    @DisplayName("Exercise 3: VTaskPath withCircuitBreaker in a chain")
    void exercise3_vtaskPathCircuitBreaker() {
      CircuitBreaker breaker =
          CircuitBreaker.create(
              CircuitBreakerConfig.builder()
                  .failureThreshold(5)
                  .openDuration(Duration.ofSeconds(30))
                  .build());

      // SOLUTION: Chain map and withCircuitBreaker
      VTaskPath<String> protectedPath =
          Path.vtaskPure(42).map(n -> "Answer: " + n).withCircuitBreaker(breaker);

      String result = protectedPath.unsafeRun();
      assertThat(result).isEqualTo("Answer: 42");
      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
    }
  }

  @Nested
  @DisplayName("Part 4: VStreamPath Error Handling")
  class VStreamPathErrors {

    /**
     * Why this is idiomatic: {@code stream.recover(handler)} replaces a failing element with the
     * handler's result. The stream continues with subsequent elements; the failure is logged and a
     * fallback substituted.
     *
     * <p>Alternative: filter out failing elements with a try inside {@code mapTask}. Loses
     * positions in the stream; recover preserves order with placeholders.
     *
     * <p>Common wrong attempt: assume {@code recover} aborts the stream on the first error. It
     * applies per-element; the stream continues.
     */
    @Test
    @DisplayName("Exercise 4: VStreamPath recover from element errors")
    void exercise4_vstreamPathRecover() {
      AtomicInteger errorCount = new AtomicInteger(0);

      VStreamPath<String> stream =
          Path.vstreamOf(1, 2, 3, 4, 5)
              .mapTask(
                  n ->
                      VTask.of(
                          () -> {
                            if (n == 3) {
                              throw new RuntimeException("Bad element: 3");
                            }
                            return "item-" + n;
                          }));

      // SOLUTION: Use recover for both error counting and fallback value
      VStreamPath<String> safeStream =
          stream.recover(
              error -> {
                errorCount.incrementAndGet();
                return "recovered";
              });

      List<String> result = safeStream.toList().unsafeRun();
      assertThat(result).containsExactly("item-1", "item-2", "recovered", "item-4", "item-5");
      assertThat(errorCount.get()).isEqualTo(1);
    }

    /**
     * Why this is idiomatic: {@code stream.mapTask(fn)} applies an effectful function to each
     * element. Each element runs in its own VTask; combine with retry/breaker per element if
     * needed.
     *
     * <p>Alternative: {@code stream.map(fn)} when the function is pure. The task variant earns its
     * keep when each element calls a remote service.
     *
     * <p>Common wrong attempt: assume failures abort the stream. Pair with {@code recover} or
     * {@code asMaybe} to keep the stream flowing past failed elements.
     */
    @Test
    @DisplayName("Exercise 5: VStreamPath mapTask runs a task for each element")
    void exercise5_vstreamPathMapTask() {
      AtomicInteger callCount = new AtomicInteger(0);

      // SOLUTION: Use mapTask to apply a VTask function to each element
      VStreamPath<String> processed =
          Path.vstreamOf("a", "b").mapTask(s -> VTask.succeed(s.toUpperCase()));

      List<String> result = processed.toList().unsafeRun();
      assertThat(result).containsExactly("A", "B");
    }
  }

  @Nested
  @DisplayName("Part 5: VTaskContext Resilience")
  class VTaskContextResilience {

    /**
     * Why this is idiomatic: {@code VTaskContext.of(supplier).withCircuitBreaker(breaker).retry(n,
     * delay).recover(fn)} composes the resilience stack at the Layer-2 ergonomic API, breaker
     * innermost so it counts each attempt. Returns a {@code Try<A>} from {@code runSafe()}. {@code
     * retry(n, delay)} retries every exception but an open circuit's rejection, which stops it; in
     * production, pass {@code withRetry} a policy that names what it retries, such as {@code
     * retryOn(IOException.class)}.
     *
     * <p>Alternative: drop to {@code VTask} with the {@code Resilience} builder. Equivalent stack;
     * the Context API stays cleaner.
     *
     * <p>Common wrong attempt: forget that {@code .runSafe()} returns {@code Try}, not the raw
     * value.
     * Inspect or unwrap explicitly.
     */
    @Test
    @DisplayName("Exercise 6: VTaskContext with retry and circuit breaker")
    void exercise6_vtaskContextResilience() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      AtomicInteger attempts = new AtomicInteger(0);

      // SOLUTION: Build VTaskContext with retry, circuit breaker, and recovery
      VTaskContext<String> ctx =
          VTaskContext.<String>of(
                  () -> {
                    int attempt = attempts.incrementAndGet();
                    if (attempt < 2) {
                      throw new RuntimeException("fail");
                    }
                    return "context-result";
                  })
              .withCircuitBreaker(breaker)
              .retry(3, Duration.ofMillis(10))
              .recover(error -> "fallback");

      // VTaskContext.runSafe() returns Try<String>
      Try<String> result = ctx.runSafe();
      assertThatTry(result).isSuccess();
      assertThat(result.orElse("oops")).isEqualTo("context-result");
    }
  }

  @Nested
  @DisplayName("Diagnostic: the breaker goes inside the retry")
  class LayersInTheWrongOrder {

    /**
     * Why this is idiomatic: each guard wraps what is chained before it, so the breaker next to the
     * call counts every attempt. It opens after the second failure, and the third attempt is
     * refused without reaching a service that is already down.
     *
     * <p>Alternative: {@code Resilience.builder}, which applies the layers in this order whatever
     * order they are written in.
     *
     * <p>Common wrong attempt: {@code call.withRetry(policy).withCircuitBreaker(breaker)}. The
     * breaker then sees one failure for each three calls. It is still closed after this run, and
     * all three attempts reached the service.
     */
    @Test
    @DisplayName("Diagnostic: put the layers in order so the breaker counts every call")
    void diagnostic_breakerInsideTheRetry() {
      AtomicInteger calls = new AtomicInteger(0);
      CircuitBreaker breaker =
          CircuitBreaker.create(
              CircuitBreakerConfig.builder()
                  .failureThreshold(2)
                  .openDuration(Duration.ofSeconds(30))
                  .build());
      RetryPolicy policy = RetryPolicy.fixed(3, Duration.ofMillis(10));

      VTaskPath<String> call =
          Path.vtask(
              () -> {
                calls.incrementAndGet();
                throw new IOException("service down");
              });

      // SOLUTION: The breaker next to the call, and the retry around it
      VTaskPath<String> guarded = call.withCircuitBreaker(breaker).withRetry(policy);

      assertThatTry(guarded.runSafe()).isFailure();
      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
      assertThat(calls.get()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * Why this is idiomatic: a complete resilience chain on both VTaskPath and VTaskContext sides.
     * Each layer composes naturally with the rest of the path/context vocabulary.
     *
     * <p>Alternative: Layer-1 {@code Resilience} builder for explicit control. The path/context
     * surfaces are the ergonomic faces of the same stack.
     *
     * <p>Common wrong attempt: mix VTaskPath and VTaskContext stacks in the same pipeline. Stay in
     * one layer per pipeline; convert at the boundary.
     */
    @Test
    @DisplayName("Complete path-based resilience example")
    void completePathResilience() {
      CircuitBreaker breaker =
          CircuitBreaker.create(
              CircuitBreakerConfig.builder()
                  .failureThreshold(5)
                  .openDuration(Duration.ofSeconds(30))
                  .build());

      // VTaskPath with full resilience chain
      VTaskPath<String> resilientPath =
          Path.vtaskPure("raw-data")
              .map(s -> s.toUpperCase())
              .withCircuitBreaker(breaker)
              .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(10)).retryOn(IOException.class))
              .handleError(error -> "default-data");

      String pathResult = resilientPath.unsafeRun();
      assertThat(pathResult).isEqualTo("RAW-DATA");

      // VTaskContext with retry and recovery
      Try<String> contextResult =
          VTaskContext.pure("context-value")
              .map(String::toUpperCase)
              .retry(2, Duration.ofMillis(10))
              .recover(error -> "RECOVERED")
              .runSafe();

      assertThatTry(contextResult).isSuccess();
      assertThat(contextResult.orElse("fail")).isEqualTo("CONTEXT-VALUE");

      // VStreamPath with error recovery
      List<String> streamResult =
          Path.vstreamOf(1, 2, 3)
              .map(n -> "item-" + n)
              .recover(error -> "recovered")
              .toList()
              .unsafeRun();

      assertThat(streamResult).containsExactly("item-1", "item-2", "item-3");
    }
  }
}
