<!-- description: Stop calling a Java dependency that is down with a circuit breaker: it opens after repeated failures, turns calls away at once, probes for recovery, and never counts a typed business error. -->

# Circuit Breaker: Learning When to Stop

~~~admonish info title="What You'll Learn"
- How the circuit breaker state machine works (CLOSED, OPEN, HALF_OPEN)
- How to configure failure thresholds, recovery timeouts, and call timeouts
- How to protect VTask operations with a shared circuit breaker
- How to chain `withCircuitBreaker` on Path carriers, and why a `Left` never trips the circuit
- How to use fallbacks when the circuit rejects a call
- How to monitor circuit breaker health via metrics
~~~

---

A retry policy assumes that trying again will eventually work. Sometimes it will not. If the database is down, retrying every 200 milliseconds for the next 30 seconds just generates 150 doomed requests. The service needs time to recover, and hammering it with traffic makes recovery harder.

A circuit breaker solves this by tracking recent failures and, when enough accumulate, *stopping* calls entirely for a cooling-off period. After the period expires, it cautiously lets probe requests through, as many at once as the successes it still needs (one by default), and turns the rest away. If the probes succeed, normal traffic resumes. If one fails, the circuit re-opens.

~~~admonish example title="See Example Code"
**The order-service code on this page is [ResilienceBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java) and its [ResilienceBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: a courier that has gone down {#in-use}

The order service asks a courier for a quote. When the courier is down, each call waits and fails, and callers queue behind it. One breaker, shared by every call to that courier, notices the failures and stops asking:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:breaker}}
```

A test holds what "stops asking" means. The breaker opens at its second failure, and the third call is turned away with a `CircuitOpenException` before it reaches the courier:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:opened}}
```

The charge in the same service is guarded on the typed railway, where a refused card is an answer and not a fault. Five declines leave the circuit closed:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:decline_not_counted}}
```


## The State Machine

```mermaid
stateDiagram-v2
    accTitle: The circuit breaker's three states
    accDescr: The breaker starts CLOSED, where calls go through and a success resets the failure count. When consecutive failures reach failureThreshold, it moves to OPEN, where calls are rejected at once with CircuitOpenException. When openDuration expires, it moves to HALF_OPEN. From there it returns to CLOSED when successThreshold probes succeed, and to OPEN when any probe fails.
    state "<b>CLOSED</b><br/>calls go through, and<br/>a success resets<br/>the failure count" as CLOSED
    state "<b>OPEN</b><br/>calls are rejected at once<br/>with CircuitOpenException" as OPEN
    state "<b>HALF_OPEN</b>" as HALF_OPEN
    [*] --> CLOSED
    CLOSED --> OPEN : consecutive failures<br/>reach failureThreshold
    OPEN --> HALF_OPEN : openDuration<br/>expires
    HALF_OPEN --> CLOSED : successThreshold<br/>probes succeed
    HALF_OPEN --> OPEN : any probe<br/>fails

    classDef closed fill:#a6d189,stroke:#40a02b,color:#232634
    classDef open fill:#e78284,stroke:#d20f39,color:#232634
    classDef probing fill:#e5c890,stroke:#df8e1d,color:#232634
    class CLOSED closed
    class OPEN open
    class HALF_OPEN probing
```

| State | Behaviour | Transitions to |
|-------|-----------|----------------|
| **CLOSED** | All calls allowed. Consecutive failures counted. | OPEN (when failures reach threshold) |
| **OPEN** | All calls rejected immediately with `CircuitOpenException`. | HALF_OPEN (after open duration expires) |
| **HALF_OPEN** | A call runs as a probe while running and successful probes are fewer than `successThreshold`. Any other call is rejected with a `CircuitOpenException` whose `status()` is `HALF_OPEN`. | CLOSED (`successThreshold` probes succeed) or OPEN (a probe fails) |

The `CircuitOpenException` a breaker throws records no stack trace. An open breaker turns calls away as fast as they arrive, which is when the service behind it can least afford the cost, and a trace would cost more than the call it stands for. Give each breaker a name, and its rejections carry it in their message, so a log still says which breaker turned a call away:

<!-- verify -->
```java
CircuitBreaker shippingBreaker = CircuitBreaker.create("shipping", config);

// A rejection's message: Circuit breaker 'shipping' is OPEN, retry after PT41.2S
```

## A Breaker on a Path {#path-native-circuit-breakers}

The lazy Path carriers chain breaker protection directly, with one breaker shared by every call to the dependency:

<!-- verify -->
```java
IOPath<String> guarded = Path.io(() -> paymentService.getStatus(orderId))
    .withCircuitBreaker(paymentBreaker);

VTaskPath<String> guardedAsync = Path.vtask(() -> paymentService.getStatus(orderId))
    .withCircuitBreaker(paymentBreaker);
```

On the typed-error carriers the breaker is railway-aware: a `Left` is a *successfully computed value* (the service answered, just not with a `Right`), so it does **not** count as a breaker failure. Only thrown exceptions (defects) trip the circuit. A stream of "customer not found" responses will never open the circuit; a stream of connection resets will.

~~~admonish tip title="Why this matters"
A circuit breaker measures *service health*, not business outcomes. A breaker that counts every non-success trips on a healthy service the moment clients send a burst of bad requests, taking the service away from everyone else exactly when it was answering correctly. On the typed carriers the largest class of non-successes, business `Left`s, is excluded by construction; `recordFailure` then only has to classify what still arrives as a thrown exception.
~~~

The typed overloads keep the breaker's rejection on the typed channel instead of surfacing `CircuitOpenException`:

<!-- verify -->
```java
// VResultPath: instance combinator, rejection lands as a Left
VResultPath<OrderError, Reservation> guarded =
    reserveInventoryAsync(order)
        .withCircuitBreaker(
            inventoryBreaker,
            open -> OrderError.SystemError.circuitBreakerOpen("inventory"));

// EitherPath is eager, so the combinator is static and takes the step as a Supplier
EitherPath<OrderError, Reservation> reserved = EitherPath.withCircuitBreaker(
    () -> reserveInventory(order),
    inventoryBreaker,
    open -> OrderError.SystemError.circuitBreakerOpen("inventory"));
```

Without the `onOpen` argument, the rejection propagates as-is: a thrown `CircuitOpenException` on `EitherPath`, a defect on the `VTask` failure channel for `VResultPath`.

## Configuration

<!-- verify -->
```java
CircuitBreakerConfig config = CircuitBreakerConfig.builder()
    .failureThreshold(5)                      // 5 failures before opening
    .successThreshold(3)                      // 3 probes must succeed to close
    .openDuration(Duration.ofSeconds(30))     // Stay open for 30 seconds
    .callTimeout(Duration.ofSeconds(5))       // Each call times out after 5s
    .recordFailure(ex ->                      // Only count certain exceptions
        !(ex instanceof BusinessValidationException))
    .build();
```

| Setting | Default | Description |
|---------|---------|-------------|
| `failureThreshold` | 5 | Consecutive failures before the circuit opens |
| `successThreshold` | 1 | Successful probes in HALF_OPEN before closing; running and successful probes together never exceed it |
| `openDuration` | 60s | How long the circuit stays open |
| `callTimeout` | 10s | Timeout applied to each protected call: a slower call is interrupted, and fails once it has stopped |
| `recordFailure` | all exceptions | Predicate determining which exceptions count |

The `recordFailure` predicate is important: not every exception means the service is unhealthy. A `400 Bad Request` or a business validation error reflects a problem with the *request*, not the *service*. Only count failures that indicate the service itself is struggling. A cancelled call counts as neither a success nor a failure, whatever `recordFailure` says, and its `InterruptedException` passes through.

## Creating a Circuit Breaker

<!-- verify -->
```java
// With custom configuration
CircuitBreaker configured = CircuitBreaker.create(config);

// With sensible defaults
CircuitBreaker defaults = CircuitBreaker.withDefaults();
```

## Metrics

<!-- verify -->
```java
CircuitBreakerMetrics m = breaker.metrics();

log.info("Circuit breaker: total={}, success={}, failed={}, rejected={}, transitions={}",
    m.totalCalls(), m.successfulCalls(), m.failedCalls(),
    m.rejectedCalls(), m.stateTransitions());
```

| Metric | Description |
|--------|-------------|
| `totalCalls` | Total calls attempted (including rejected and cancelled) |
| `successfulCalls` | Calls recorded as successes, including those whose exception `recordFailure` does not select |
| `failedCalls` | Calls that failed (counted by the failure predicate) |
| `rejectedCalls` | Calls rejected because the circuit was open, or half-open with every probe place taken |
| `stateTransitions` | Number of state transitions |
| `lastStateChange` | When the last transition occurred |

## Manual Control

<!-- verify -->
```java
// Reset to CLOSED, with its failure and probe counts at zero
breaker.reset();

// Manually trip to OPEN (e.g., during maintenance)
breaker.tripOpen();

// Inspect current state
CircuitBreaker.Status status = breaker.currentStatus();
```

## On a `VTask`: `protect` {#protecting-vtask-operations}

The `protect()` method is generic. A single circuit breaker instance can protect calls that return different types:

<!-- verify -->
```java
CircuitBreaker paymentBreaker = CircuitBreaker.create(
    CircuitBreakerConfig.builder()
        .failureThreshold(3)
        .openDuration(Duration.ofSeconds(30))
        .build());

// Protects a call returning String
VTask<String> getStatus = paymentBreaker.protect(
    VTask.of(() -> paymentService.getStatus(orderId)));

// Same breaker protects a call returning BigDecimal
VTask<BigDecimal> getBalance = paymentBreaker.protect(
    VTask.of(() -> paymentService.getBalance(accountId)));

// Both share state: failures from either call count towards the threshold
```

This is the correct design. A circuit breaker protects a *service endpoint*, not a specific return type.

### Fallbacks

When the breaker rejects a call, because it is open or half-open with every probe place taken, `protect()` throws `CircuitOpenException`. Use `protectWithFallback()` to provide a default value instead:

<!-- verify -->
```java
VTask<String> withFallback = paymentBreaker.protectWithFallback(
    VTask.of(() -> paymentService.getStatus(orderId)),
    ex -> "status-unavailable");
```

The fallback runs only for `CircuitOpenException`. Any other failure passes through as thrown.

Or compose with `recover()` for more control:

<!-- verify -->
```java
VTask<String> resilient = paymentBreaker.protect(
        VTask.of(() -> paymentService.getStatus(orderId)))
    .recover(ex -> {
        if (ex instanceof CircuitOpenException coe) {
            log.warn("Payment service down, retry after {}", coe.retryAfter());
            return cachedStatus(orderId);
        }
        return "unknown";
    });
```

## Combining with Retry

A common pattern is to combine circuit breaker with retry. The order matters:

<!-- verify -->
```java
// Circuit breaker inside retry: each retry attempt checks the circuit
VTask<String> resilient = Retry.retryTask(
    paymentBreaker.protect(VTask.of(() -> paymentService.get(url))),
    RetryPolicy.exponentialBackoff(3, Duration.ofMillis(200)));
```

The retry stops at the first attempt the open circuit turns away, and rethrows its `CircuitOpenException`, because the circuit breaker has already determined the service is unhealthy. Every retry does this, even one whose predicate selects the rejection, unless the policy also reads the rejection's wait; a predicate that leaves the rejection out stops there in any case. `RetryAfterHint::read` reads a server's `Retry-After` and the circuit's wait alike, so on a request path, a policy that waits for the server and should still stop at the circuit names what it retries with `retryOn`. A service may guard such a call again with the same breaker; the inner guard still counts each attempt, as [Which calls count, and when](#which-calls-count) describes. [Combined Patterns](combined.md) introduces `ResilienceBuilder`, which applies this ordering for you without manual wiring.

A caller that can afford to wait, such as a batch job, may retry the rejection instead. Give the policy `delayFrom(RetryAfterHint::read)`, and each retry waits for the circuit's time left rather than for its backoff, so it does not arrive early only to be turned away again. The policy must retry the rejection too, as a factory's policy does until `retryOn` or `retryIf` narrows it. Keep `maxDelay` at least as long as the breaker's open duration: a shorter cap cuts the wait, and the retry spends an attempt on the open circuit:

<!-- verify -->
```java
// A batch job that can wait: each retry waits for the circuit to half-open
VTask<String> patient = Retry.retryTask(
    paymentBreaker.protect(VTask.of(() -> paymentService.get(url))),
    RetryPolicy.fixed(5, Duration.ofSeconds(1))
        .delayFrom(RetryAfterHint::read)
        .withMaxDelay(Duration.ofMinutes(2)));
```

## The fine print {#the-fine-print}

### Which calls count, and when {#which-calls-count}

A call counts towards the state it was admitted in. One still running when the circuit opens, or when `reset()` closes it, finishes without moving it, though the metrics still count it. So a slow success from before an outage cannot close the circuit while it is half-open. A half-open rejection's `retryAfter()` is the call timeout, and an open one's is the time left before the circuit half-opens.

A call counts each attempt once, at the guard nearest the dependency. A repository and the service that calls it may each guard one dependency with the same breaker, as in `io.withCircuitBreaker(b).withRetry(p).withCircuitBreaker(b)`. The inner guard, reached on the call's thread or a thread the call starts, checks the circuit, times the attempt and counts it. So once the circuit opens, the retry's next attempt is turned away, and the retry stops there unless its policy waits the rejection out. Nor can a fallback between the guards hide a failure: put the fallback outside the outer guard. The outer guard counts nothing, and while the circuit stays in the state it admitted the call in, its probe place goes to the first inner attempt. A guard reached after the call has finished is a call of its own. A thread an executor starts during the call belongs to the call while it runs.

### A call that will not stop {#a-call-that-will-not-stop}

A call slower than `callTimeout` counts once it has stopped. So a call that hangs where an interrupt cannot reach it would keep the circuit closed, or, running as a half-open probe, hold its place until it stops. With the default threshold of one, every other call is turned away meanwhile. A blocking socket read on a platform thread is such a call. Detach the call before protecting it, and the breaker counts it when the time runs out:

<!-- verify -->
```java
VTask<String> counted = paymentBreaker.protect(
    VTask.of(() -> paymentService.getStatus(orderId)).detachOnCancel());
```

[VTaskPath](../effect/path_vtask.md#timeouts) says when detaching is safe.

~~~admonish info title="Key Takeaways"
* **Three states**: CLOSED counts consecutive failures and opens at `failureThreshold`; OPEN rejects instantly for `openDuration`
* **Recovery is probed**: HALF_OPEN runs a call as a probe while running and successful probes are fewer than `successThreshold`, and turns the rest away; that many successes close it, and any probe failure re-opens it
* **One breaker per protected endpoint**: `protect()` is generic, so a single instance guards every call to that endpoint and they share failure state; unrelated endpoints get their own breakers
* **Only faults trip it**: on the typed carriers a business `Left` never counts; the `onOpen` overload lands rejections as typed `Left`s
* **Tune `recordFailure`**: a 400 or a validation error reflects the request, not the service; count only what signals an unhealthy dependency
~~~

~~~admonish info title="Hands-On Learning"
Practise configuring a breaker, opening it, answering a refused call and reading its counts in [Tutorial 02: Circuit Breaker Pattern](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/resilience/Tutorial02_CircuitBreaker.java) (6 exercises).
~~~

~~~admonish tip title="See Also"
- [Retry](retry.md) - backoff strategies and retry configuration
- [Bulkhead](bulkhead.md) - concurrency limiting
- [Combined Patterns](combined.md) - composing all patterns with ResilienceBuilder
~~~

---

**Previous:** [Retry](retry.md)
**Next:** [Bulkhead](bulkhead.md)
