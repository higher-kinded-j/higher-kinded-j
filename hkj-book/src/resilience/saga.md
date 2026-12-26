<!-- description: Undo the completed steps of a multi-step Java operation with a saga: each step is declared with its compensation, and a failure runs the compensations newest first. -->

# Saga: Undoing What Cannot Be Undone

~~~admonish info title="What You'll Learn"
- How sagas coordinate multi-step operations with compensating transactions
- How to build sagas with `Saga.of()` and `SagaBuilder`
- How compensation executes in reverse order on failure
- The distinction between Saga and Resource
- How to handle compensation failures
~~~

---

Some operations span multiple services. An e-commerce order might charge a payment, reserve inventory, and schedule shipping. Each step succeeds independently, but the *business transaction* only succeeds if all three complete. If shipping fails after payment and inventory have succeeded, you need to release the inventory and refund the payment, in that order.

This is the saga pattern: each forward step registers a corresponding *compensation* action. On failure, compensations execute in reverse order to restore the system to a consistent state.

~~~admonish example title="See Example Code"
**The order-service code on this page is [ResilienceBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java) and its [ResilienceBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: a charge to give back {#in-use}

The order service charges the card, then stores the order as paid. If the store fails, the customer has paid for an order the service does not hold, and no rollback reaches the payment gateway. The step that can undo the charge is a refund, so the charge is declared together with it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:saga}}
```

A test holds it with a store that cannot be written to. The saga reports which step failed, and the one charge is refunded:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:compensated}}
```

A charge that times out is a different problem: nobody knows whether it happened, so there is nothing yet to refund. The "A Timeout Is Not a Rollback" box under [Choosing Per Step, Not Per Workflow](combined.md#choosing-per-step-not-per-workflow) covers that case.

## The Flow

```mermaid
flowchart LR
    accTitle: A saga compensating after a failed step
    accDescr: Charge Payment completes with pay-123, and Reserve Stock completes with res-456. Schedule Shipping then fails, so the completed steps are compensated, newest first. First res-456 is released, then pay-123 is refunded.
    C["Charge Payment<br/>result: pay-123"] --> R["Reserve Stock<br/>result: res-456"] --> S["Schedule Shipping"]
    S -->|"fails: compensate completed<br/>steps, newest first"| U1["1. Release res-456"]
    U1 --> U2["2. Refund pay-123"]

    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    classDef comp fill:#8caaee,stroke:#1e66f5,color:#232634
    class C,R tier
    class S error
    class U1,U2 comp
```

Key points:
- Shipping failed, so its compensation does not run (nothing to undo)
- Stock was reserved successfully, so its compensation releases the reservation
- Payment was charged successfully, so its compensation issues a refund
- Compensations run in **reverse** order: stock first, then payment

## Saga vs Resource

Both manage cleanup, but for different purposes:

| | Saga | Resource |
|---|------|----------|
| **Cleanup** | Business logic (refund, release, cancel) | Infrastructure (close file, release connection) |
| **Order** | Reverse order of completion | LIFO stack |
| **Depends on** | What the forward step produced | Fixed cleanup action |
| **Scope** | Distributed transactions | Single resource lifecycle |

Use `Resource` for files, connections, and locks. Use `Saga` for multi-step business workflows where each step's undo depends on what that step accomplished.

## Creating a Saga

### Direct Construction

<!-- verify -->
```java
Saga<String> orderSaga = Saga.of(
        VTask.of(() -> paymentService.charge(order)),
        paymentService::refund)
    .andThen(paymentId -> Saga.of(
        VTask.of(() -> inventoryService.reserve(order)),
        inventoryService::release))
    .andThen(reservationId -> Saga.of(
        VTask.of(() -> shippingService.schedule(order)),
        shippingService::cancel));
```

### Using SagaBuilder

For larger sagas, the builder provides a more readable structure:

<!-- verify -->
```java
Saga<String> orderSaga = SagaBuilder.start()
    .step("charge-payment",
        VTask.of(() -> paymentService.charge(order)),
        paymentService::refund)
    .step("reserve-inventory",
        paymentId -> VTask.of(() -> inventoryService.reserve(order, paymentId)),
        inventoryService::release)
    .step("schedule-shipping",
        reservationId -> VTask.of(() -> shippingService.schedule(order, reservationId)),
        shippingService::cancel)
    .build();
```

Step names appear in error reporting, making it clear which step failed and which compensations ran.

A saga needs at least one step. `SagaBuilder.start()` returns a `SagaBuilder.Start`, which offers the step methods but no `build()`. So a builder with no steps fails to compile with `cannot find symbol` for `method build()`. The builder each step returns has a `build()` that never fails.

<!-- verify:rejects "method build()" -->
```java
Saga<Unit> empty = SagaBuilder.start().build(); // does not compile: Start has no build()
```

Where the steps come from data, see [Steps From Data](#steps-from-data).

### Async Compensation

When compensation itself requires an asynchronous operation, use `stepAsync`:

<!-- verify -->
```java
SagaBuilder.start()
    .stepAsync("charge-payment",
        _ -> VTask.of(() -> paymentService.charge(order)),
        paymentId -> VTask.of(() -> {
            paymentService.refund(paymentId);
            return Unit.INSTANCE;
        }))
    .build();
```

### Steps Without Compensation

Some steps are idempotent or represent final actions that do not need undoing:

<!-- verify -->
```java
SagaBuilder.start()
    .step("charge-payment",
        VTask.of(() -> paymentService.charge(order)),
        paymentService::refund)
    .stepNoCompensation("send-confirmation",
        paymentId -> VTask.of(() -> emailService.sendConfirmation(order, paymentId)))
    .build();
```

### Steps From Data {#steps-from-data}

When the steps come from data, such as one reservation per item, there may be none. Hold the builder as a `SagaSteps<Unit>`, the type both stages share. Switching on it to build must then cover `SagaBuilder.Start`, the stage with no steps:

<!-- verify -->
```java
SagaSteps<Unit> steps = SagaBuilder.start();
for (String sku : skus) {
    steps = steps.step("reserve-" + sku,
        VTask.exec(() -> inventoryService.reserveItem(sku)),
        _ -> inventoryService.releaseItem(sku));
}
Maybe<Saga<Unit>> reserveAll = switch (steps) {
    case SagaBuilder<Unit> builder -> Maybe.just(builder.build());
    case SagaBuilder.Start _ -> Maybe.nothing();   // no items, so no saga to run
};
```

Each step the loop adds gives `Unit`, so its compensation takes what it undoes from the loop variable, as `releaseItem(sku)` does. The two stages are closed by design, so the switch needs no default.

## Running a Saga

### run(): Throws on Failure

<!-- verify -->
```java
VTask<String> execution = orderSaga.run();

try {
    String trackingId = execution.run();
    log.info("Order complete: {}", trackingId);
} catch (SagaExecutionException e) {
    // a compensation also failed; e carries the full SagaError
    log.error("Order failed and compensation was incomplete: {}", e.getMessage());
} catch (RuntimeException original) {
    // all compensations succeeded; the step's failure surfaces directly
    // (a checked exception arrives wrapped in VTaskExecutionException)
    log.error("Order failed, fully compensated: {}", original.getMessage());
}
```

If all compensations succeed, the original exception is thrown directly. If any compensation also fails, a `SagaExecutionException` is thrown containing the full `SagaError`.

The saga's own `runSafe()` (distinct from `VTask.runSafe()`, which returns a `Try`) keeps the failure structured instead of thrown. A saga always gives a value, so return `Unit` from a saga with nothing to return. Under `run()` and `runSafe()` alike, a step or a `map` that gives null fails like any other step, and the steps before it are compensated.

### runSafe(): Either with Full Details

<!-- verify -->
```java
VTask<Either<SagaError, String>> safeExecution = orderSaga.runSafe();

Either<SagaError, String> result = safeExecution.run();
result.fold(
    sagaError -> {
        log.error("Saga failed at step '{}': {}",
            sagaError.failedStep(),
            sagaError.originalError().getMessage());

        if (!sagaError.allCompensationsSucceeded()) {
            log.error("Compensation failures: {}",
                sagaError.compensationFailures());
        }
        return null;
    },
    trackingId -> {
        log.info("Order complete: {}", trackingId);
        return null;
    }
);
```

## Handling Compensation Failures

Sometimes compensation itself fails (e.g., the refund service is down). The saga records all compensation results:

<!-- verify -->
```java
// `error` is the SagaError a failed run produced

// Did all compensations succeed?
if (error.allCompensationsSucceeded()) {
    // System is consistent; handle the original error
} else {
    // System may be inconsistent; log for manual intervention
    for (SagaError.CompensationResult cr : error.compensationResults()) {
        cr.result().fold(
            failure -> {
                log.error("Compensation '{}' failed: {}", cr.stepName(), failure);
                alertOps(cr.stepName(), failure);
                return null;
            },
            success -> {
                log.info("Compensation '{}' succeeded", cr.stepName());
                return null;
            }
        );
    }
}
```

## Saga Factory Methods

| Method | Description |
|--------|-------------|
| `Saga.of(action, consumer)` | Single step with synchronous compensation |
| `Saga.of(action, function)` | Single step with async compensation (VTask) |
| `Saga.noCompensation(action)` | Single step with no compensation |
| `saga.andThen(fn)` | Chain another saga step |
| `saga.map(fn)` | Transform the final result |
| `saga.flatMap(fn)` | Chain with another saga |

## The fine print {#the-fine-print}

~~~admonish warning title="Compensation Is Best-Effort"
All compensations are attempted even if some fail. The saga does not stop compensating
on the first compensation failure. This maximises the chance of restoring consistency,
but means that partial compensation is possible. Design your compensations to be
idempotent where possible.
~~~

Each compensation runs with the thread's interrupt status cleared, and the
status is restored afterwards. So when a step fails with the thread left
interrupted by a cancellation, such as a `Scope` timeout, a refund that makes a
blocking call is not cut short.

~~~admonish info title="Key Takeaways"
* **Each completed step registers an undo**: compensations run in reverse order over the steps that finished. A `stepNoCompensation` step's undo does nothing, and `SagaError` lists it as succeeded. The failed step, and anything its action did before failing, have nothing to undo
* **Saga is for business cleanup, Resource for infrastructure**: refunds and releases belong here; files, connections, and locks belong to `Resource`
* **`runSafe()` tells the whole story**: `SagaError` names the failed step and carries every compensation result, so partial compensation is detectable, not silent
* **Compensation is best-effort**: all compensations are attempted even when some fail; design them idempotent so a repeated undo is harmless
~~~

~~~admonish info title="Hands-On Learning"
Practise compensations in [Tutorial 04: Saga Pattern](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/resilience/Tutorial04_Saga.java) (5 exercises).
~~~

~~~admonish tip title="See Also"
- [Combined Patterns](combined.md) - using saga alongside retry and circuit breaker
- [Resource Management](../effect/path_io.md#resource-management) - bracket pattern for infrastructure cleanup
~~~

---

**Previous:** [Bulkhead](bulkhead.md)
**Next:** [Combined Patterns](combined.md)
