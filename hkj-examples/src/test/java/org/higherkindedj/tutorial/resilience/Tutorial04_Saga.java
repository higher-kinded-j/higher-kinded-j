// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.util.concurrent.atomic.AtomicBoolean;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.Saga;
import org.higherkindedj.hkt.resilience.SagaBuilder;
import org.higherkindedj.hkt.resilience.SagaError;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 04: Saga Pattern for Distributed Compensation.
 *
 * <p>Pain → Promise. Long-running multi-service workflows cannot use database transactions — if
 * step 3 fails, we have to undo steps 1 and 2 by issuing compensating calls. Hand-rolled sagas are
 * a stack of "did we do this?" booleans plus a giant try/catch with manual rollback in reverse
 * order.
 *
 * <p>{@link Saga} captures the action/compensation pair per step and the reverse-order cleanup
 * automatically:
 *
 * <pre>
 *   Saga&lt;OrderConfirmed&gt; placeOrder = SagaBuilder.start()
 *       .step("reserve", reserveInventory, releaseInventory)
 *       .step("charge", chargeCustomer, refundCustomer)
 *       .step("ship", shipOrder, cancelShipment)
 *       .build();
 * </pre>
 *
 * <p>Java idiom anchor: same pattern as the Sagas in Eventuate or Axon, expressed as a value we can
 * compose, test, and run. Failure of any step triggers compensation of all preceding steps in
 * reverse order.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>Saga.of() creates a single step with an action and compensation
 *   <li>andThen() chains sagas so that failure triggers reverse compensation
 *   <li>SagaBuilder provides a fluent API for multi-step sagas
 *   <li>runSafe() returns Either&lt;SagaError, A&gt; for structured error handling
 *   <li>SagaError captures the original error and compensation results
 * </ul>
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 *
 * <p>Requirements: Java 25 or later
 *
 * <p>Replace each {@code answerRequired()} call with the correct code to make the tests pass.
 */
@DisplayName("Tutorial 04: Saga Pattern")
public class Tutorial04_Saga {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // ===========================================================================
  // Part 1: Creating Simple Sagas
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating Simple Sagas")
  class CreatingSimpleSagas {

    /**
     * Exercise 1: Build a Saga with a compensation.
     *
     * <pre>
     *   // Nudge:    A step is something to do, and how to undo it.
     *   // Strategy: Saga.of takes the task and the compensation. Write the type of the compensation's
     *   //           parameter, since a bare lambda here fits more than one overload.
     *   // Spoiler:  Saga.of(VTask.succeed("payment-123"), (String _) -&gt; compensated.set(true))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 1: Create a simple saga with compensation")
    void exercise1_createSimpleSaga() {
      AtomicBoolean compensated = new AtomicBoolean(false);

      // TODO: Make a saga whose action gives "payment-123" and whose compensation sets
      //       `compensated` to true
      Saga<String> saga = answerRequired();

      // Execute the saga - since it succeeds, compensation should NOT be called
      String result = saga.run().run();
      assertThat(result).isEqualTo("payment-123");
      assertThat(compensated.get()).isFalse();
    }

    /**
     * Exercise 2: Chain saga steps with {@code andThen}.
     *
     * <pre>
     *   // Nudge:    The second step needs the first one's result.
     *   // Strategy: andThen takes a function from that result to the next Saga. Saga.of takes a
     *   //           compensation even when there is nothing to undo, and here it can be an empty lambda.
     *   // Spoiler:  Saga.of(VTask.succeed("step1-result"), (String _) -&gt; {})
     *   //               .andThen(prev -&gt; Saga.of(VTask.succeed(prev + ":step2-result"), (String _) -&gt; {}))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 2: Chain saga steps with andThen")
    void exercise2_chainSagaSteps() {
      // TODO: Chain two steps. The first gives "step1-result", and the second adds
      //       ":step2-result" to it. Neither has anything to undo.
      Saga<String> saga = answerRequired();

      String result = saga.run().run();
      assertThat(result).isEqualTo("step1-result:step2-result");
    }
  }

  // ===========================================================================
  // Part 2: Compensation on Failure
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: Compensation on Failure")
  class CompensationOnFailure {

    /**
     * Exercise 3: Compensation runs on failure.
     *
     * <pre>
     *   // Nudge:    Only a step that finished is undone, so the failure belongs in the second.
     *   // Strategy: Saga.of and andThen again. VTask.fail makes a task that fails with the exception
     *   //           you give it.
     *   // Spoiler:  Saga.of(VTask.succeed("step1"), (String _) -&gt; step1Compensated.set(true))
     *   //               .andThen(
     *   //                   _ -&gt;
     *   //                       Saga.of(
     *   //                           VTask.&lt;String&gt;fail(new RuntimeException("step2 failed")),
     *   //                           (String _) -&gt; {}))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 3: Verify compensation runs on failure")
    void exercise3_compensationOnFailure() {
      AtomicBoolean step1Compensated = new AtomicBoolean(false);

      // TODO: Build a saga of two steps. The first succeeds, and its compensation sets
      //       step1Compensated to true. The second fails with a RuntimeException.
      Saga<String> saga = answerRequired();

      // Execute safely - the saga should fail, triggering compensation
      var tryResult = saga.run().runSafe();

      assertThatTry(tryResult).isFailure();
      assertThat(step1Compensated.get()).isTrue();
    }
  }

  // ===========================================================================
  // Part 3: SagaBuilder and runSafe()
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: SagaBuilder and runSafe()")
  class SagaBuilderAndRunSafe {

    /**
     * Exercise 4: SagaBuilder fluent multi-step.
     *
     * <pre>
     *   // Nudge:    Each step has a name, an action and a compensation.
     *   // Strategy: SagaBuilder.start() begins the saga, step adds one, and build finishes it. After
     *   //           the first step, the action can be a function of the result before it.
     *   // Spoiler:  SagaBuilder.start()
     *   //               .step("charge", VTask.succeed("payment-456"), _ -&gt; {})
     *   //               .step("reserve", prev -&gt; VTask.succeed(prev + ":reserved"), _ -&gt; {})
     *   //               .build()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 4: Use SagaBuilder for multi-step saga")
    void exercise4_sagaBuilder() {
      // TODO: Build a saga of two named steps. "charge" gives "payment-456", and "reserve"
      //       adds ":reserved" to it. Neither has anything to undo.
      Saga<String> saga = answerRequired();

      String result = saga.run().run();
      assertThat(result).isEqualTo("payment-456:reserved");
    }

    /**
     * Exercise 5: {@code runSafe} returns Either&lt;SagaError, A&gt;.
     *
     * <pre>
     *   // Nudge:    Ask for the failure as a value.
     *   // Strategy: runSafe gives a task that holds an Either, and run runs that task.
     *   // Spoiler:  failingSaga.runSafe().run()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 5: Handle SagaError with runSafe()")
    void exercise5_sagaRunSafe() {
      Saga<String> failingSaga =
          Saga.of(VTask.succeed("step1-ok"), (String s) -> {})
              .andThen(
                  _ ->
                      Saga.of(
                          VTask.<String>fail(new RuntimeException("Network timeout")),
                          (String s) -> {}));

      // TODO: Run the saga, holding its outcome as an Either
      Either<SagaError, String> result = answerRequired();

      // The result should be a Left containing the SagaError
      assertThatEither(result)
          .isLeft()
          .hasLeftSatisfying(
              error -> {
                assertThat(error.originalError()).isInstanceOf(RuntimeException.class);
                assertThat(error.originalError().getMessage()).isEqualTo("Network timeout");
                assertThat(error.allCompensationsSucceeded()).isTrue();
              });
    }
  }

  // ===========================================================================
  // Bonus: Complete Example
  // ===========================================================================

  @Nested
  @DisplayName("Bonus: Complete Example")
  class CompleteExample {

    /**
     * This test demonstrates a complete saga workflow simulating an order process:
     *
     * <ol>
     *   <li>Charge payment (with refund compensation)
     *   <li>Reserve inventory (with release compensation)
     *   <li>Schedule shipping (fails, triggering compensations)
     * </ol>
     *
     * <p>This is provided as a reference - no exercise to complete.
     */
    @Test
    @DisplayName("Complete saga workflow with compensation")
    void completeSagaWorkflow() {
      AtomicBoolean paymentRefunded = new AtomicBoolean(false);
      AtomicBoolean inventoryReleased = new AtomicBoolean(false);

      Saga<String> orderSaga =
          SagaBuilder.start()
              .step("charge-payment", VTask.succeed("pay-789"), _ -> paymentRefunded.set(true))
              .step(
                  "reserve-inventory",
                  _ -> VTask.succeed("inv-456"),
                  _ -> inventoryReleased.set(true))
              .step(
                  "schedule-shipping",
                  _ -> VTask.fail(new RuntimeException("No carriers available")),
                  (String _) -> {})
              .build();

      Either<SagaError, String> result = orderSaga.runSafe().run();

      // Saga failed at shipping step
      assertThatEither(result).isLeft();
      SagaError error = result.getLeft();
      assertThat(error.failedStep()).isEqualTo("schedule-shipping");

      // Both earlier steps were compensated
      assertThat(paymentRefunded.get()).isTrue();
      assertThat(inventoryReleased.get()).isTrue();
      assertThat(error.allCompensationsSucceeded()).isTrue();
    }
  }

  /**
   * Congratulations! You've completed Tutorial 04: Saga Pattern
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How to create sagas with Saga.of() pairing actions with compensations
   *   <li>How to chain saga steps with andThen()
   *   <li>How compensation runs in reverse order on failure
   *   <li>How to use SagaBuilder for fluent multi-step saga construction
   *   <li>How to use runSafe() for structured error handling with SagaError
   * </ul>
   *
   * <p>You have completed the resilience tutorials. Next: the capstone, which puts a circuit
   * breaker around the save in one order pipeline.
   */
}
