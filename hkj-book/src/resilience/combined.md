<!-- description: Layer a circuit breaker, a retry, a bulkhead and a timeout round one Java call in the right order, and choose per step which of them a call should get. -->

# Combined Patterns: Layered Defences

~~~admonish info title="What You'll Learn"
- How to compose retry, circuit breaker, and bulkhead into a single protected operation
- Why the ordering of resilience patterns matters
- How to use `ResilienceBuilder` for correct, readable composition
- How resilience patterns integrate with VTask, VStream, and the Path API
- Which `with*` combinators are available on each Path carrier
- How to apply resilience per step, protecting the idempotent and leaving the non-idempotent alone
~~~

---

Each resilience pattern addresses a different failure mode. Retry handles transient failures. Circuit breaker handles persistent failures. Bulkhead handles resource exhaustion. In production, services face all three simultaneously. The question is how to layer them.

~~~admonish example title="See Example Code"
**The order-service code on this page is [ResilienceBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java) and its [ResilienceBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: two calls, two policies {#in-use}

The order service makes two calls that can fail, and they do not get the same guards.

Asking the courier for a quote is safe to repeat, so it takes all four layers. They are chained innermost first, which is the order this page is about:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:layered}}
```

A test holds the first of those comments: a courier that fails twice is asked three times, and the breaker counts two failures, one for each failed attempt.

Charging the card is not safe to repeat, since a charge that threw may still have taken the money. It gets no retry. A breaker is safe on it, since a breaker never repeats a call, and so is a time limit. Both land as the service's typed error:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:pay}}
```

The two endings of the charge are not the same, though they share an error here. An open circuit means the gateway was never asked. A timeout means nobody knows whether the card was charged, which the "A Timeout Is Not a Rollback" box under [Choosing Per Step, Not Per Workflow](#choosing-per-step-not-per-workflow) takes up. A slow charge is ended by whichever is shorter, the time limit or the breaker's own `callTimeout`, and the customer gets the same typed error either way. The breaker does not see them alike. If the time limit ends the call, the breaker counts it neither for nor against the circuit, as for any [cancelled call](circuit_breaker.md#configuration). If `callTimeout` ends it, the breaker counts a failure, unless its `recordFailure` leaves timeouts out.

[The Correct Order](#the-correct-order) explains the first chain, and [Choosing Per Step, Not Per Workflow](#choosing-per-step-not-per-workflow) the difference between the two.

## The Ordering Problem

The order in which patterns wrap the underlying call determines their behaviour. Consider retry and circuit breaker:

```
    CORRECT: Circuit breaker inside retry
    ─────────────────────────────────────
    Retry sees each attempt individually.
    Circuit breaker records each attempt's outcome.
    If the circuit opens, retry stops at the first attempt it turns away.

    ┌─────────────────────────────────────────────┐
    │ Retry                                       │
    │   attempt 1 ──▶ ┌──────────────────┐ ──▶ ✗  │
    │   attempt 2 ──▶ │ Circuit Breaker  │ ──▶ ✗  │
    │   attempt 3 ──▶ │                  │ ──▶ ✓  │
    │                 └──────────────────┘        │
    └─────────────────────────────────────────────┘


    COSTLY: Breaker outside the retry
    ─────────────────────────────────
    Circuit breaker sees one "call" that internally retries.
    A single logical failure counts as one failure, not three.
    The circuit breaker has an inaccurate picture of service health.

    ┌──────────────────┐
    │ Circuit Breaker  │
    │  ┌──────────────────────────────────┐
    │  │ Retry                            │
    │  │  attempt 1 ──▶ task ──▶ ✗        │
    │  │  attempt 2 ──▶ task ──▶ ✗        │  ── counts as
    │  │  attempt 3 ──▶ task ──▶ ✗        │     ONE failure
    │  └──────────────────────────────────┘
    └──────────────────┘
```

Guarding the call with one breaker on both sides of the retry, as a repository and the service that calls it may, counts as the inner guard alone does: each attempt once. [Which calls count, and when](circuit_breaker.md#which-calls-count) has the rule.

## The Correct Order {#the-correct-order}

`ResilienceBuilder` applies patterns in a fixed order, from outermost to innermost:

```
    ┌───────────────────────────────────────────────────────────────┐
    │ 1. Timeout (outermost)                                        │
    │    Cancels all of it, retries included, when time runs out    │
    │                                                               │
    │   ┌───────────────────────────────────────────────────────┐   │
    │   │ 2. Bulkhead                                           │   │
    │   │    Limits concurrent access to the protected resource │   │
    │   │                                                       │   │
    │   │   ┌─────────────────────────────────────────────┐     │   │
    │   │   │ 3. Retry                                    │     │   │
    │   │   │    Re-attempts on transient failure         │     │   │
    │   │   │                                             │     │   │
    │   │   │   ┌───────────────────────────────────────┐ │     │   │
    │   │   │   │ 4. Circuit Breaker (innermost)        │ │     │   │
    │   │   │   │    Each attempt checks circuit state  │ │     │   │
    │   │   │   │                                       │ │     │   │
    │   │   │   │         ┌──────────┐                  │ │     │   │
    │   │   │   │         │   Task   │                  │ │     │   │
    │   │   │   │         └──────────┘                  │ │     │   │
    │   │   │   └───────────────────────────────────────┘ │     │   │
    │   │   └─────────────────────────────────────────────┘     │   │
    │   └───────────────────────────────────────────────────────┘   │
    └───────────────────────────────────────────────────────────────┘
```

On a Path, each `with*` combinator wraps everything chained before it, so **fluent order is nesting order**. Chain the layers from the innermost out: `withCircuitBreaker`, `withRetry`, `withBulkhead`, then `withTimeout`. The book writes `ResilienceBuilder` calls in the same order, though the builder accepts any. For a time limit on each attempt, set the breaker's `callTimeout`; `withTimeout` bounds the whole call.

This ordering ensures:
- The **timeout** cancels the entire operation, including all retries and wait times, when its time runs out
- The **bulkhead** prevents too many concurrent operations from even starting
- **Retry** re-attempts the inner operation, each attempt independently
- The **circuit breaker** evaluates each attempt, and the first `CircuitOpenException` stops the retry. Every retry declines it, the builder's, a fluent `withRetry`'s and one you build with `Retry` alike, and the caller gets it at once, not a `RetryExhaustedException` after more waits.
- **A policy that reads the rejection's wait retries it instead**, when its predicate selects the rejection. Give it `.delayFrom(RetryAfterHint::read)`, and each retry waits as long as the rejection says, capped at `maxDelay`; a `retryOn` that names other failures stops at the circuit all the same, as [Circuit Breaker](circuit_breaker.md#combining-with-retry) shows

## Path-Native Resilience: Per-Step Protection

The `with*` vocabulary is available across the Path family, so resilience composes in the same fluent chains as `map` and `via`. The principle throughout: **resilience wraps a computation**. On the lazy carriers (`IOPath`, `VTaskPath`, `VResultPath`) the computation has not yet run, so the combinators chain as instance methods. `EitherPath` is eager (by the time an instance exists, the computation already ran), so there the same combinators are static, taking the step as a `Supplier`.

### Per-Carrier Availability

| Combinator | `IOPath` | `VTaskPath` | `VResultPath` | `EitherPath` (static) |
|------------|:--------:|:-----------:|:-------------:|:---------------------:|
| `withRetry(policy)` | ✓ | ✓ | ✓ | ✓ |
| `withRetry(retryOn, policy)`: typed errors opt in | · | · | ✓ | ✓ |
| `withRetry(retryOn, delayHint, policy)`: a typed error names its wait | · | · | ✓ | ✓ |
| `retry(maxAttempts, initialDelay)` convenience | ✓ | ✓ | · | · |
| `withTimeout(duration)` | ✓ | ✓ | · | · |
| `withTimeout(duration, onTimeout)`: timeout as a typed `Left` | · | · | ✓ | ✓ |
| `detachOnCancel()`: a timeout fails on time, without waiting for the computation to stop | ✓ | ✓ | ✓ | · |
| `withCircuitBreaker(breaker)` | ✓ | ✓ | ✓ | ✓ |
| `withCircuitBreaker(breaker, onOpen)`: rejection as a typed `Left` | · | · | ✓ | ✓ |
| `withBulkhead(bulkhead)` | ✓ | ✓ | ✓ | ✓ |
| `withBulkhead(bulkhead, onFull)`: rejection as a typed `Left` | · | · | ✓ | ✓ |

(✓ = available; · = not applicable on that carrier.) An `EitherPath` step that cannot stop at once fails on time as a `VResultPath` with `detachOnCancel().withTimeout(duration, onTimeout)`.

The typed carriers (`EitherPath`, `VResultPath`) are **railway-aware** throughout, backed by one shared retry implementation:

- A business `Left` is a value, not a fault: it is **never retried** by default, and it **never trips a circuit breaker** (only thrown exceptions count as failures).
- The typed `withRetry(retryOn, policy)` overload opts selected transient errors in; on exhaustion the **last `Left`** is returned, staying on the typed channel.
- The `onTimeout` / `onOpen` / `onFull` overloads land timeouts, open-circuit rejections, and bulkhead rejections as typed `Left`s instead of thrown exceptions.
- A timeout interrupts the computation, and returns the typed timeout once it has stopped, so the computation is not left running behind it. A computation that ignores interruption, or blocks where an interrupt cannot reach it, holds the `Left` back until it finishes; on `VResultPath`, [`detachOnCancel()`](../effect/path_vtask.md#timeouts) gives it on time instead.

On `IOPath` and `VTaskPath` there is no typed channel, so `withTimeout(duration)` surfaces the timeout on the failure channel (`IOPath` fails with a `CompletionException` wrapping the `TimeoutException`; `VTaskPath` fails with the `TimeoutException` itself), and breaker/bulkhead rejections propagate as exceptions.

### Choosing Per Step, Not Per Workflow

Resilience granularity matters more than resilience coverage. The worked example: an order pipeline where reserving inventory is idempotent (a reservation can safely be re-issued) but charging the card is not.

<!-- verify -->
```java
// Shared infrastructure: one breaker per dependency, not per call
CircuitBreaker inventoryBreaker = CircuitBreaker.withDefaults();

RetryPolicy transientPolicy =
    RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200));

// Typed errors worth retrying: transient infrastructure failures, but never a
// rejection the breaker has already made. An open circuit means "stop asking".
Predicate<OrderError> transientError =
    error -> error instanceof OrderError.SystemError s
        && !"CIRCUIT_BREAKER_OPEN".equals(s.code());

EitherPath<OrderError, Shipment> workflow =
    validateOrder(request)
        // IDEMPOTENT step: reserving stock is safe to re-run, so it earns the
        // full treatment: breaker innermost (typed, so an open circuit lands
        // as a Left), railway-aware retry around it. A business Left such as
        // "out of stock" passes straight through: it is an answer, not a fault.
        .via(order ->
            EitherPath.withRetry(
                () ->
                    EitherPath.withCircuitBreaker(
                        () -> reserveInventory(order),
                        inventoryBreaker,
                        open -> OrderError.SystemError.circuitBreakerOpen("inventory")),
                transientError,
                transientPolicy))
        // NOT idempotent: a payment retried after the charge actually succeeded
        // double-bills the customer. No retry, no breaker; only a typed time
        // budget, arriving as a Left rather than a thrown TimeoutException.
        .via(reservation ->
            EitherPath.withTimeout(
                () -> chargePayment(reservation),
                Duration.ofSeconds(10),
                () -> OrderError.SystemError.timeout("payment", Duration.ofSeconds(10))))
        .via(payment -> createShipment(payment));
```

The layering inside the inventory step follows [the correct order](#the-correct-order): the breaker is inside the retry, so each attempt is individually recorded, and the `transientError` predicate refuses to retry an open-circuit rejection.

~~~admonish warning title="A Timeout Is Not a Rollback"
An interrupt stops the payment step, but the charge may already have reached the payment provider. So `Left(timeout)` on that step means the charge's outcome is *unknown*, not that it did not happen. Never respond to a payment timeout by simply retrying; reconcile with the payment provider, or use a [Saga](saga.md) to compensate.
~~~

The same shape works on the async railway: `VResultPath` carries these combinators as instance methods, chained as [The Correct Order](#the-correct-order) describes, so the earlier combinator sits inside. `.withCircuitBreaker(breaker, onOpen).withRetry(retryOn, policy)` therefore keeps the breaker innermost, each attempt individually recorded, with the retry predicate refusing the open-circuit `Left` exactly as `transientError` does in the inventory step.

The order example's [`ConfigurableOrderWorkflow`](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/order/workflow/ConfigurableOrderWorkflow.java) applies this per-step discipline in full: retry confined to an idempotent pre-flight, the committing phase given a single attempt under a typed timeout; see [Order Workflow: Production Patterns](../hkts/order-production.md).

### The Breaker Outside the Retry {#breaker-outside-the-retry}

Chaining the breaker straight after the retry, as in `.withRetry(retryOn, policy).withCircuitBreaker(breaker, onOpen)`, is the one deviation from [the correct order](#the-correct-order), and it has a price. What it buys: when the breaker's `onOpen` gives a `Left` that the retry's `retryOn` selects, the retry never sees it, so the predicate need not exclude it. What it costs:

- **The breaker sees a whole retry loop as one call.** Three failed attempts count as one failure at most, so the circuit opens later than its `failureThreshold` says.
- **A loop that runs out may count as a success.** It ends in a `RetryExhaustedException`, which a `recordFailure` that names exception types does not count. On `VResultPath`, a loop that ends in a retried `Left` counts as a success too, so the circuit may never open.
- **The breaker's `callTimeout` bounds the whole loop.** It times the loop, backoff waits included, rather than each attempt.

Choose it only when the whole retry loop, waits included, fits within the breaker's `callTimeout`, and say why in a comment beside the chain.

## Using ResilienceBuilder

<!-- verify -->
```java
CircuitBreaker serviceBreaker = CircuitBreaker.create(
    CircuitBreakerConfig.builder()
        .failureThreshold(5)
        .openDuration(Duration.ofSeconds(30))
        .build());

Bulkhead serviceBulkhead = Bulkhead.withMaxConcurrent(10);

RetryPolicy retryPolicy = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200))
    .retryOn(IOException.class)
    .onRetry(e -> log.warn("Retry #{}: {}", e.attemptNumber(),
        e.lastException().getMessage()));

VTask<Response> resilientCall = Resilience.<Response>builder(
        VTask.of(() -> httpClient.get(url)))
    .withCircuitBreaker(serviceBreaker)
    .withRetry(retryPolicy)
    .withBulkhead(serviceBulkhead)
    .withTimeout(Duration.ofSeconds(30))
    .withFallback(ex -> Response.fallback())
    .build();

Response response = resilientCall.run();
```

The builder methods can be called in any order; patterns are always applied in the correct sequence. The fallback runs for any failure but an [interrupt](../monads/vtask_monad.md#an-interrupt-is-a-stop), which passes through. Without `withTimeout`, a bulkhead wait, or a retry that an interrupt stops between attempts, throws its own exception with the interrupt status set, and the fallback runs for that.

~~~admonish tip title="Why this matters"
A misordered chain is silent: hand-wired resilience with the breaker accidentally outside the retry compiles, runs, and even works in tests, then misreports service health in production, where one logical failure counts once instead of once per attempt. `ResilienceBuilder` makes that accident unrepresentable: whatever order you call its methods in, the layers land with the timeout outermost and the breaker innermost. The principle is the same as the mapper's [truthful tiers](../mapping/tiers.md): make the accidental composition unrepresentable, and name the deliberate one.
~~~

## Convenience Methods

For simpler combinations, the `Resilience` utility class provides direct methods:

<!-- verify -->
```java
// Circuit breaker + retry
VTask<String> protected1 = Resilience.withCircuitBreakerAndRetry(
    VTask.of(() -> service.call()),
    serviceBreaker,
    retryPolicy);

// All three core patterns
VTask<String> protected2 = Resilience.protect(
    VTask.of(() -> service.call()),
    serviceBreaker,
    retryPolicy,
    serviceBulkhead);
```

## Stream Integration

Resilience patterns compose with `VStream` through per-element VTask composition:

<!-- verify -->
```java
// Per element: a retry round a circuit breaker
List<UserProfile> profiles = Path.vstreamFromList(userIds)
    .parEvalMap(4, id ->
        Retry.retryTask(
            serviceBreaker.protect(VTask.of(() -> profileService.fetch(id))),
            retryPolicy))
    .recover(ex -> UserProfile.unknown())
    .toList()
    .unsafeRun();
```

The `Resilience` utility provides convenience functions for this pattern:

<!-- verify -->
```java
// Equivalent, using helper functions
Function<String, VTask<UserProfile>> resilientFetch =
    Resilience.withRetryPerElement(
        Resilience.withCircuitBreakerPerElement(
            id -> VTask.of(() -> profileService.fetch(id)),
            serviceBreaker),
        retryPolicy);

List<UserProfile> profiles = Path.vstreamFromList(userIds)
    .parEvalMap(4, resilientFetch)
    .recover(ex -> UserProfile.unknown())
    .toList()
    .unsafeRun();
```

## Pattern Selection Guide

Not every service needs every pattern. The [chapter introduction's decision flow](ch_intro.md#which-pattern-do-you-need) chooses by failure mode; this is the same choice as a reference table:

| Failure mode | Pattern | Why |
|-------------|---------|-----|
| Transient errors (network blips) | Retry | Trying again usually works |
| Service outage (deployment, crash) | Circuit Breaker | Stop wasting effort on a dead service |
| Resource exhaustion (connection pool) | Bulkhead | Prevent one slow service from consuming all threads |
| Unbounded latency | Timeout | Ensure callers do not wait forever |
| Multi-step distributed operations | Saga | Automatic compensation for partial failures |

## Complete Example

The order service's two guarded calls are in the [In use](#in-use) section, and its [saga](saga.md#in-use) refunds a charge whose order could not be stored. One case remains: a payment that *is* retried.

### When a retry is safe: an idempotency key {#when-a-retry-is-safe}

A payment is retried here only because the gateway takes an idempotency key: it charges a key once, and answers a repeated key with the first charge's result. Make the key once per charge, before the first attempt, so that every retry repeats it; a key made inside the task would be new on each attempt and protect nothing. Without such a key, leave `withRetry` out, as [Choosing Per Step](#choosing-per-step-not-per-workflow) says. The fallback tells two endings apart. A call turned away before any attempt started charged nothing, and can be tried later. Once an attempt has started, any failure, even an open circuit on a later attempt, leaves the charge unknown until the provider answers for the key.

<!-- verify -->
```java
// Shared infrastructure
CircuitBreaker paymentBreaker = CircuitBreaker.create(
    CircuitBreakerConfig.builder()
        .failureThreshold(3)
        .openDuration(Duration.ofSeconds(60))
        .recordFailure(ex -> ex instanceof IOException
            || ex instanceof TimeoutException)
        .build());

Bulkhead paymentBulkhead = Bulkhead.withMaxConcurrent(5);

RetryPolicy paymentRetry = RetryPolicy.exponentialBackoffWithJitter(
        3, Duration.ofMillis(500))
    .retryOn(IOException.class)
    .withMaxDelay(Duration.ofSeconds(5))
    .onRetry(e -> metrics.recordPaymentRetry(e));

// Build resilient payment call: one key per charge, so a retry cannot charge twice
String idempotencyKey = UUID.randomUUID().toString();
// Set when an attempt starts: from then on the charge may have reached the provider
AtomicBoolean sent = new AtomicBoolean();

VTask<PaymentResult> chargePayment = Resilience.<PaymentResult>builder(
        VTask.of(() -> {
            sent.set(true);
            return paymentGateway.charge(order, idempotencyKey);
        }))
    .withCircuitBreaker(paymentBreaker)
    .withRetry(paymentRetry)
    .withBulkhead(paymentBulkhead)
    .withTimeout(Duration.ofSeconds(15))
    .withFallback(ex -> sent.get()
        // Whatever ended the call, a lost response, a spent retry, a circuit that opened
        // between attempts or the timeout, an attempt may have charged
        ? PaymentResult.unknown("Reconcile charge " + idempotencyKey + " with the provider")
        // Turned away before any attempt, by the circuit or the bulkhead: nothing was charged
        : PaymentResult.deferred("Payment service temporarily unavailable"))
    .build();

// Execute
PaymentResult result = chargePayment.run();
```

~~~admonish info title="Key Takeaways"
* **Fluent order is nesting order**: on a Path, chain `withCircuitBreaker`, `withRetry`, `withBulkhead`, then `withTimeout`
* **Order is meaning**: the timeout, outermost of the protection layers, bounds everything including waits (a `withFallback` recovery runs after it, outside the budget); the breaker innermost sees every attempt individually; retry inside a breaker misreports health
* **The builder makes the right order the only order**: call `with*` in any sequence and `ResilienceBuilder` layers them correctly
* **Grant resilience per step, not per workflow**: idempotent steps earn retry and a breaker; non-idempotent steps get a typed time budget, a breaker if you want one, and no automatic retry
* **A typed timeout is not a rollback**: the interrupted charge may already have reached the provider, so a payment timeout means *unknown*, and the answer is reconciliation or a [Saga](saga.md), never a blind retry
~~~

~~~admonish info title="Hands-On Learning"
Put the layers in order, and see what the wrong order costs, in [Tutorial 01: Path-Based Resilience](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/resilience/Tutorial01_PathResilience.java) (9 exercises).
~~~

~~~admonish tip title="See Also"
- [Retry](retry.md) - backoff strategies and retry configuration
- [Circuit Breaker](circuit_breaker.md) - state machine and service protection
- [Bulkhead](bulkhead.md) - concurrency limiting
- [Saga](saga.md) - compensating transactions
~~~

---

**Previous:** [Saga](saga.md)
**Next:** [Look It Up](../effect/look_it_up.md)
