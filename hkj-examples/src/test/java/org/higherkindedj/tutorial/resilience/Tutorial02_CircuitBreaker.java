// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.time.Duration;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.resilience.CircuitBreakerMetrics;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 02: Circuit Breaker Pattern.
 *
 * <p>Pain → Promise. When a downstream service is failing, naively retrying every request makes
 * things worse: we hammer a struggling service, hold up our own threads, and turn a downstream
 * incident into a cascade. Hand-rolled circuit-breaker logic is one {@code AtomicInteger} per
 * service plus per-call {@code if (failures > threshold) throw} scaffolding.
 *
 * <p>{@link CircuitBreaker} captures the same state machine as a value:
 *
 * <pre>
 *   var breaker = CircuitBreaker.create(CircuitBreakerConfig.builder()
 *       .failureThreshold(3)
 *       .openDuration(Duration.ofSeconds(10))
 *       .build());
 *
 *   VTask&lt;Response&gt; guarded = breaker.protect(() -&gt; service.fetch());
 * </pre>
 *
 * <p>Java idiom anchor: this is the same pattern as Resilience4j's CircuitBreaker, expressed as a
 * composable value rather than a per-call decorator. {@code protect}, {@code protectWithFallback},
 * and {@link CircuitBreakerMetrics} cover the common production needs.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>CircuitBreakerConfig configures failure thresholds and open durations
 *   <li>CircuitBreaker.protect() wraps a VTask with circuit breaker protection
 *   <li>When the circuit opens, calls are rejected with CircuitOpenException
 *   <li>protectWithFallback() provides a graceful degradation path
 *   <li>CircuitBreakerMetrics provides observability into circuit behaviour
 * </ul>
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 *
 * <p>Requirements: Java 25 or later
 *
 * <p>Replace each {@code answerRequired()} call with the correct code to make the tests pass.
 */
@DisplayName("Tutorial 02: Circuit Breaker Pattern")
public class Tutorial02_CircuitBreaker {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // ===========================================================================
  // Part 1: Creating and Configuring a Circuit Breaker
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating and Configuring a Circuit Breaker")
  class CreatingCircuitBreakers {

    /**
     * Exercise 1: Build a configured CircuitBreaker.
     *
     * <pre>
     *   // Nudge:    A breaker needs two numbers: how many failures open it, and how long it stays open.
     *   // Strategy: CircuitBreakerConfig.builder() has a method for each, failureThreshold and
     *   //           openDuration. CircuitBreaker.create takes the config that build() gives.
     *   // Spoiler:  CircuitBreakerConfig.builder()
     *   //               .failureThreshold(3)
     *   //               .openDuration(Duration.ofMillis(100))
     *   //               .build()
     *   //           CircuitBreaker.create(config)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 1: Create a CircuitBreaker with custom config")
    void exercise1_createCircuitBreaker() {
      // TODO: Configure a breaker that opens after 3 failures and stays open for 100ms
      CircuitBreakerConfig config = answerRequired();

      // TODO: Create a breaker from that config
      CircuitBreaker breaker = answerRequired();

      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
    }

    /**
     * Exercise 2: protect() wraps a VTask in the breaker.
     *
     * <pre>
     *   // Nudge:    The breaker takes a task, and gives back a guarded one.
     *   // Strategy: protect, on the breaker, takes the task to guard.
     *   // Spoiler:  breaker.protect(fetchData)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 2: Protect a VTask with the circuit breaker")
    void exercise2_protectVTask() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      VTask<String> fetchData = VTask.succeed("Hello from service");

      // TODO: Guard fetchData with the breaker
      VTask<String> protectedTask = answerRequired();

      String result = protectedTask.run();
      assertThat(result).isEqualTo("Hello from service");
    }
  }

  // ===========================================================================
  // Part 2: Circuit Breaker State Transitions
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: Circuit Breaker State Transitions")
  class StateTransitions {

    /**
     * Exercise 3: Open the circuit by hitting the threshold.
     *
     * <pre>
     *   // Nudge:    Only a call that runs can fail, and this one must fail as often as the threshold says.
     *   // Strategy: Guard the task with protect, and run it with runSafe, which returns the failure
     *   //           where run would throw it. A loop does it three times.
     *   // Spoiler:  for (int i = 0; i &lt; 3; i++) {
     *   //             breaker.protect(failingTask).runSafe();
     *   //           }
     * </pre>
     */
    @Test
    @DisplayName("Exercise 3: Circuit opens after threshold failures")
    void exercise3_circuitOpensAfterThreshold() {
      CircuitBreakerConfig config =
          CircuitBreakerConfig.builder()
              .failureThreshold(3)
              .openDuration(Duration.ofSeconds(60))
              .build();
      CircuitBreaker breaker = CircuitBreaker.create(config);

      VTask<String> failingTask = VTask.fail(new RuntimeException("Service down"));

      // TODO: Run the guarded task until the circuit opens, letting no exception escape
      answerRequired();

      // After 3 failures, the circuit should be OPEN
      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
    }

    /**
     * Exercise 4: Capture {@link CircuitOpenException} from a tripped circuit.
     *
     * <pre>
     *   // Nudge:    A refused call is a failure too, and a failure can be held as a value.
     *   // Strategy: runSafe, on the guarded task, gives a Try. fold takes one function for the
     *   //           exception and one for the value.
     *   // Spoiler:  breaker.protect(task).runSafe()
     *   //           result.fold(ex -&gt; ex, value -&gt; new AssertionError("not open"))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 4: Handle CircuitOpenException")
    void exercise4_handleCircuitOpenException() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      // Manually trip the circuit open
      breaker.tripOpen();

      VTask<String> task = VTask.succeed("Should not execute");

      // TODO: Run the guarded task, holding the outcome as a Try
      Try<String> result = answerRequired();

      assertThatTry(result).isFailure();

      // TODO: Take the exception out of the Try, or an AssertionError if the call succeeded
      Throwable error = answerRequired();

      assertThat(error).isInstanceOf(CircuitOpenException.class);
      CircuitOpenException coe = (CircuitOpenException) error;
      assertThat(coe.status()).isEqualTo(CircuitBreaker.Status.OPEN);
    }
  }

  // ===========================================================================
  // Part 3: Fallback and Metrics
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: Fallback and Metrics")
  class FallbackAndMetrics {

    /**
     * Exercise 5: Graceful degradation with {@code protectWithFallback}.
     *
     * <pre>
     *   // Nudge:    Decide what to answer when the breaker refuses the call.
     *   // Strategy: protectWithFallback takes the task, and a function from the error to a value.
     *   // Spoiler:  breaker.protectWithFallback(task, error -&gt; "Fallback response")
     * </pre>
     */
    @Test
    @DisplayName("Exercise 5: Use protectWithFallback for graceful degradation")
    void exercise5_protectWithFallback() {
      CircuitBreaker breaker = CircuitBreaker.withDefaults();
      breaker.tripOpen();

      VTask<String> task = VTask.succeed("Primary response");

      // TODO: Guard the task, answering "Fallback response" when the breaker refuses the call
      VTask<String> protectedTask = answerRequired();

      String result = protectedTask.run();
      assertThat(result).isEqualTo("Fallback response");
    }

    /**
     * Exercise 6: Inspect breaker metrics.
     *
     * <pre>
     *   // Nudge:    The breaker has been counting.
     *   // Strategy: The metrics method takes a snapshot of its counts.
     *   // Spoiler:  breaker.metrics()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 6: Inspect circuit breaker metrics")
    void exercise6_checkMetrics() {
      CircuitBreakerConfig config =
          CircuitBreakerConfig.builder()
              .failureThreshold(3)
              .openDuration(Duration.ofSeconds(60))
              .build();
      CircuitBreaker breaker = CircuitBreaker.create(config);

      // Run 2 successful calls
      breaker.protect(VTask.succeed("ok")).runSafe();
      breaker.protect(VTask.succeed("ok")).runSafe();

      // Run 1 failed call
      breaker.protect(VTask.fail(new RuntimeException("fail"))).runSafe();

      // TODO: Take a snapshot of the breaker's counts
      CircuitBreakerMetrics metrics = answerRequired();

      assertThat(metrics.totalCalls()).isEqualTo(3);
      assertThat(metrics.successfulCalls()).isEqualTo(2);
      assertThat(metrics.failedCalls()).isEqualTo(1);
    }
  }

  // ===========================================================================
  // Bonus: Complete Example
  // ===========================================================================

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * This test demonstrates a complete circuit breaker workflow:
     *
     * <ol>
     *   <li>Create a circuit breaker with a low failure threshold
     *   <li>Protect a service call
     *   <li>Observe it opening after failures
     *   <li>Use fallback when open
     * </ol>
     *
     * <p>This is provided as a reference - no exercise to complete.
     */
    @Test
    @DisplayName("Complete circuit breaker workflow example")
    void completeCircuitBreakerWorkflow() {
      CircuitBreakerConfig config =
          CircuitBreakerConfig.builder()
              .failureThreshold(2)
              .openDuration(Duration.ofMillis(100))
              .build();
      CircuitBreaker breaker = CircuitBreaker.create(config);

      // Simulate 2 failures to open the circuit
      VTask<String> failing = VTask.fail(new RuntimeException("timeout"));
      breaker.protect(failing).runSafe();
      breaker.protect(failing).runSafe();

      assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);

      // Use fallback when circuit is open
      VTask<String> withFallback =
          breaker.protectWithFallback(VTask.succeed("primary"), error -> "cached response");

      String result = withFallback.run();
      assertThat(result).isEqualTo("cached response");

      // Check metrics
      CircuitBreakerMetrics metrics = breaker.metrics();
      assertThat(metrics.failedCalls()).isEqualTo(2);
      assertThat(metrics.stateTransitions()).isGreaterThanOrEqualTo(1);
    }
  }

  /**
   * Congratulations! You've completed Tutorial 02: Circuit Breaker Pattern
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How to configure a CircuitBreaker with custom thresholds and durations
   *   <li>How to protect VTask operations with circuit breaker protection
   *   <li>How the circuit transitions from CLOSED to OPEN after reaching the failure threshold
   *   <li>How CircuitOpenException is thrown when the circuit is open
   *   <li>How to use protectWithFallback for graceful degradation
   *   <li>How to inspect CircuitBreakerMetrics for observability
   * </ul>
   *
   * <p>Next: Tutorial 03 - Retry, Bulkhead, and Resilience composition
   */
}
