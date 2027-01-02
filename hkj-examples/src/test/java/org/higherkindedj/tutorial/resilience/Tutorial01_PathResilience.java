// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.resilience;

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
 * Tutorial 01: Path-Based Resilience.
 *
 * <p>Pain → Promise. A call to another service needs a retry, a circuit breaker and a fallback, and
 * by hand that is a loop, a counter and a {@code try}/{@code catch} around every call. On a
 * VTaskPath each guard is one method in the chain:
 *
 * <pre>
 *   Path.vtask(() -&gt; service.fetch())
 *       .withCircuitBreaker(breaker)
 *       .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100))
 *           .retryOn(IOException.class))
 *       .handleError(e -&gt; defaultResponse);
 * </pre>
 *
 * <p>Each guard wraps everything chained before it, so the order of the chain is the order of the
 * layers. The diagnostic at the end shows what the wrong order costs. Tutorials 02 to 04 take the
 * patterns one at a time, on a plain VTask.
 *
 * <p>A circuit breaker counts failures. While it is closed, calls go through. After too many
 * failures it opens, and refuses calls for a while without making them.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>VTaskPath.withRetry() for fluent retry composition
 *   <li>VTaskPath.catching(), asMaybe(), asTry() for error wrapping
 *   <li>VTaskPath.withCircuitBreaker() for inline circuit breaker protection
 *   <li>VStreamPath.recover() for stream error handling
 *   <li>VStreamPath.mapTask() for per-element effectful processing
 *   <li>VTaskContext provides a simplified Layer 2 API with resilience built in
 * </ul>
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 *
 * <p>Requirements: Java 25 or later
 *
 * <p>Replace each {@code answerRequired()} call with the correct code to make the tests pass.
 */
@DisplayName("Tutorial 01: Path-Based Resilience")
public class Tutorial01_PathResilience {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // ===========================================================================
  // Part 1: VTaskPath Retry
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: VTaskPath Retry")
  class VTaskPathRetry {

    /**
     * Exercise 1: VTaskPath retry via {@code withRetry}.
     *
     * <pre>
     *   // Nudge:    The path can be told to try again, given a rule for how often.
     *   // Strategy: withRetry takes a RetryPolicy, and RetryPolicy.fixed makes one
     *   //           from a number of attempts and a wait.
     *   // Spoiler:  unstable.withRetry(RetryPolicy.fixed(3, Duration.ofMillis(10)))
     * </pre>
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

      // TODO: Try `unstable` up to 3 times, 10ms apart
      VTaskPath<String> retriedPath = answerRequired();

      String result = retriedPath.unsafeRun();
      assertThat(result).isEqualTo("success");
      assertThat(attempts.get()).isEqualTo(3);
    }
  }

  // ===========================================================================
  // Part 2: VTaskPath Error Wrapping
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: VTaskPath Error Wrapping")
  class VTaskPathErrorWrapping {

    /**
     * Exercise 2: convert exceptions into typed values.
     *
     * <pre>
     *   // Nudge:    Each part holds the failure as a value, and keeps more or less of it.
     *   // Strategy: 2a: catching takes a function from the exception to an error of your own.
     *   //           2b: asMaybe drops the exception.
     *   //           2c: asTry keeps it.
     *   // Spoiler:  2a: failing.catching(Throwable::toString)
     *   //           2b: failing.asMaybe()
     *   //           2c: failing.asTry()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 2a: Use catching to convert errors to Either")
    void exercise2a_catching() {
      VTaskPath<String> failing =
          Path.vtask(
              () -> {
                throw new RuntimeException("Connection refused");
              });

      // TODO: Hold the failure as a Left that carries the exception's toString()
      VTaskPath<Either<String, String>> caught = answerRequired();

      Either<String, String> result = caught.unsafeRun();
      assertThatEither(result).isLeft().hasLeft("java.lang.RuntimeException: Connection refused");
    }

    @Test
    @DisplayName("Exercise 2b: Use asMaybe to convert errors to Nothing")
    void exercise2b_asMaybe() {
      VTaskPath<String> failing =
          Path.vtask(
              () -> {
                throw new RuntimeException("Not found");
              });

      // TODO: Turn the failure into Nothing
      VTaskPath<Maybe<String>> maybePath = answerRequired();

      Maybe<String> result = maybePath.unsafeRun();
      assertThatMaybe(result).isNothing();
    }

    @Test
    @DisplayName("Exercise 2c: Use asTry to capture errors in Try")
    void exercise2c_asTry() {
      VTaskPath<Integer> failing =
          Path.vtask(
              () -> {
                throw new ArithmeticException("Division by zero");
              });

      // TODO: Hold the outcome so that the exception can still be read
      VTaskPath<Try<Integer>> tryPath = answerRequired();

      Try<Integer> result = tryPath.unsafeRun();
      assertThatTry(result).isFailure();
    }
  }

  // ===========================================================================
  // Part 3: VTaskPath with Circuit Breaker
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: VTaskPath with Circuit Breaker")
  class VTaskPathCircuitBreaker {

    /**
     * Exercise 3: VTaskPath chain with inline circuit breaker.
     *
     * <pre>
     *   // Nudge:    A value, its text, then the guard around both.
     *   // Strategy: Path.vtaskPure starts from a value, and map formats it. withCircuitBreaker
     *   //           goes last, because it guards what is chained before it.
     *   // Spoiler:  Path.vtaskPure(42).map(n -&gt; "Answer: " + n).withCircuitBreaker(breaker)
     * </pre>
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

      // TODO: Start from the value 42, turn it into "Answer: 42", and guard the path
      //       with `breaker`
      VTaskPath<String> protectedPath = answerRequired();

      String result = protectedPath.unsafeRun();
      assertThat(result).isEqualTo("Answer: 42");
      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
    }
  }

  // ===========================================================================
  // Part 4: VStreamPath Error Handling
  // ===========================================================================

  @Nested
  @DisplayName("Part 4: VStreamPath Error Handling")
  class VStreamPathErrors {

    /**
     * Exercise 4: VStreamPath element recovery.
     *
     * <pre>
     *   // Nudge:    One bad element need not end the stream.
     *   // Strategy: recover takes a function from the error to a value that stands in
     *   //           for the element that failed.
     *   // Spoiler:  stream.recover(
     *   //               error -&gt; {
     *   //                 errorCount.incrementAndGet();
     *   //                 return "recovered";
     *   //               })
     * </pre>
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

      // TODO: Put "recovered" in place of an element that failed, and count each failure
      //       in errorCount
      VStreamPath<String> safeStream = answerRequired();

      List<String> result = safeStream.toList().unsafeRun();
      assertThat(result).containsExactly("item-1", "item-2", "recovered", "item-4", "item-5");
      assertThat(errorCount.get()).isEqualTo(1);
    }

    /**
     * Exercise 5: VStreamPath per-element {@code mapTask}.
     *
     * <pre>
     *   // Nudge:    Each element becomes a task, and the stream runs it when it is pulled.
     *   // Strategy: Path.vstreamOf makes the stream. mapTask takes a function from an element
     *   //           to a VTask, and VTask.succeed makes a task from a value.
     *   // Spoiler:  Path.vstreamOf("a", "b").mapTask(s -&gt; VTask.succeed(s.toUpperCase()))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 5: VStreamPath mapTask runs a task for each element")
    void exercise5_vstreamPathMapTask() {
      // TODO: Stream "a" and "b", with a task for each element that gives it in capitals
      VStreamPath<String> processed = answerRequired();

      List<String> result = processed.toList().unsafeRun();
      assertThat(result).containsExactly("A", "B");
    }
  }

  // ===========================================================================
  // Part 5: VTaskContext Resilience
  // ===========================================================================

  @Nested
  @DisplayName("Part 5: VTaskContext Resilience")
  class VTaskContextResilience {

    /**
     * Exercise 6: VTaskContext layered resilience.
     *
     * <pre>
     *   // Nudge:    The same layers as on a path: the work, the breaker, the retry, the fallback.
     *   // Strategy: VTaskContext.of takes the work. withCircuitBreaker, retry and recover follow
     *   //           in that order, and retry takes the attempts and the first wait.
     *   // Spoiler:  VTaskContext.&lt;String&gt;of(
     *   //                   () -&gt; {
     *   //                     int attempt = attempts.incrementAndGet();
     *   //                     if (attempt &lt; 2) {
     *   //                       throw new RuntimeException("fail");
     *   //                     }
     *   //                     return "context-result";
     *   //                   })
     *   //               .withCircuitBreaker(breaker)
     *   //               .retry(3, Duration.ofMillis(10))
     *   //               .recover(error -&gt; "fallback")
     * </pre>
     */
    @Test
    @DisplayName("Exercise 6: VTaskContext with retry and circuit breaker")
    void exercise6_vtaskContextResilience() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      AtomicInteger attempts = new AtomicInteger(0);

      // TODO: Build a context whose work counts its attempts, throws on the first and gives
      //       "context-result" on the second. Guard it with the breaker, then up to 3 attempts
      //       starting 10ms apart, then "fallback" when they all fail.
      VTaskContext<String> ctx = answerRequired();

      // VTaskContext.runSafe() returns Try<String>
      Try<String> result = ctx.runSafe();
      assertThatTry(result).isSuccess();
      assertThat(result.orElse("oops")).isEqualTo("context-result");
    }
  }

  // ===========================================================================
  // Diagnostic: Things People Get Wrong
  // ===========================================================================

  @Nested
  @DisplayName("Diagnostic: the breaker goes inside the retry")
  class LayersInTheWrongOrder {

    /**
     * Diagnostic: the chain below compiles and runs, and hides most of the failures from the
     * breaker.
     *
     * <pre>
     *   call.withRetry(policy).withCircuitBreaker(breaker)
     * </pre>
     *
     * <p>Each guard wraps what is chained before it, so here the breaker sees one failure for every
     * three calls the retry makes. A breaker set to open at two failures is still closed after
     * three calls to a service that is down.
     *
     * <p>Build the chain so that the breaker counts every call. It then opens after the second, and
     * the third attempt is refused without reaching the service.
     *
     * <pre>
     *   // Nudge:    The breaker must see each attempt, so it belongs next to the call.
     *   // Strategy: The same two methods, withCircuitBreaker and withRetry, the other way round.
     *   // Spoiler:  call.withCircuitBreaker(breaker).withRetry(policy)
     * </pre>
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

      // TODO: Guard `call` with the breaker and the retry, in the order that lets the breaker
      //       count every call
      VTaskPath<String> guarded = answerRequired();

      assertThatTry(guarded.runSafe()).isFailure();
      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
      assertThat(calls.get()).isEqualTo(2);
    }
  }

  // ===========================================================================
  // Bonus: Complete Example
  // ===========================================================================

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * This test demonstrates a complete path-based resilience workflow:
     *
     * <ol>
     *   <li>VTaskPath with retry and circuit breaker
     *   <li>Chain of transformations with error wrapping
     *   <li>VTaskContext for simplified execution
     * </ol>
     *
     * <p>This is provided as a reference - no exercise to complete.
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

  /**
   * Congratulations! You've completed Tutorial 01: Path-Based Resilience
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How to use VTaskPath.withRetry() for fluent retry composition
   *   <li>How to use catching(), asMaybe(), asTry() to wrap errors in typed values
   *   <li>How to add withCircuitBreaker() inline in a VTaskPath chain, inside the retry
   *   <li>How to use VStreamPath.recover() for stream error handling
   *   <li>How to use VStreamPath.mapTask() for per-element effectful processing
   *   <li>How VTaskContext provides a simplified API with built-in resilience
   * </ul>
   *
   * <p>Next: Tutorial 02 - Circuit Breaker, the first of the patterns on its own
   */
}
