<!-- description: Retry a call that fails now and then in Java with a RetryPolicy: how many attempts, how long between them, which failures count, and why a typed business error is never retried. -->

# Retry: Patience as Policy

~~~admonish info title="What You'll Learn"
- How to configure retry policies with different backoff strategies
- When to use fixed, exponential, linear, or jittered delays
- How to filter retries by exception type
- How a failure such as a server's `Retry-After` can choose the wait before the next attempt
- How to monitor retry attempts with `RetryEvent`, and every policy's with a `RetryObserver`
- How retry integrates with `VTask` and every Path carrier (`IOPath`, `VTaskPath`, `VResultPath`, and the eager `EitherPath`)
- Why a business `Left` is never retried, and how to opt selected transient errors into retry
~~~

---

Networks are unreliable. Services restart. Databases hiccup during failover. Most of these failures are transient: the same request that failed at 14:32:07.003 would have succeeded at 14:32:07.250. A retry policy encodes the belief that patience will be rewarded, whilst also setting a limit on how much patience to exercise.

~~~admonish example title="See Example Code"
**The order-service code on this page is [ResilienceBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java) and its [ResilienceBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: a courier's quote {#in-use}

The order service asks a courier for a delivery quote, and the courier's API drops the odd request. Asking again is harmless, since a quote changes nothing at the courier, so the call earns a retry:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:retry}}
```

The policy is a value: three attempts in all, a fixed wait between them, and only for an `IOException`. `withRetry` wraps the call, and nothing runs until the path does. A test holds the count, with a courier that cannot be reached twice and then answers:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:retried}}
```

When the courier never answers, the retry stops after its third attempt and throws a `RetryExhaustedException`:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:exhausted}}
```

The charge in the same service gets no retry at all: the "Never Retry a Non-Idempotent Step" box under [Railway-Aware Retry on Typed Carriers](#railway-aware-retry-on-typed-carriers) says why.

## Retry on a Path {#path-native-retry}

Retry wraps a **computation**. On the lazy Path carriers (where the computation has not yet run), `withRetry` chains as an instance method:

<!-- verify -->
```java
// IOPath
IOPath<String> resilientIo = Path.io(() -> httpClient.get(url))
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)));

// VTaskPath
VTaskPath<String> resilientTask = Path.vtask(() -> httpClient.get(url))
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)));

// VResultPath: async with a typed error channel
VResultPath<OrderError, Reservation> resilientReservation =
    Path.vresultDefer(() -> inventoryService.reserve(order))
        .withRetry(RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200)));
```

`EitherPath` is an *eager* carrier: by the time an instance exists, the computation has already run, so an instance-chained retry would have nothing left to protect. On `EitherPath` the same `with*` vocabulary is therefore **static**, taking the step as a `Supplier`, applied at the point where the computation still exists:

<!-- verify -->
```java
EitherPath<OrderError, Reservation> reserved =
    EitherPath.withRetry(() -> reserveInventory(order), policy);

// Typically inline, inside a chain:
pipeline().via(order -> EitherPath.withRetry(() -> reserveInventory(order), policy));
```

### Railway-Aware Retry on Typed Carriers

On the typed-error carriers (`EitherPath` and `VResultPath`) retry understands the railway. The default overload retries **thrown exceptions only**: a `Left` is a business decision, not a fault ("card declined" is an answer, and asking again will not change it), so it is returned as-is and never retried.

Some typed errors *are* transient, though (a `SystemError` wrapping a connection reset, say). The typed overload lets a predicate opt those in:

<!-- verify -->
```java
// Instance form on VResultPath
VResultPath<OrderError, Reservation> resilient =
    reserveInventoryAsync(order)
        .withRetry(error -> error instanceof OrderError.SystemError, policy);

// Static form on the eager EitherPath
EitherPath<OrderError, Reservation> reserved = EitherPath.withRetry(
    () -> reserveInventory(order),
    error -> error instanceof OrderError.SystemError,
    policy);
```

The whole loop, drawn once:

```mermaid
flowchart TD
    accTitle: What Retry does with each attempt's outcome
    accDescr: Each attempt runs and has one of five outcomes. A Right is returned, and no retry is needed. A Left the predicate does not select is returned unchanged, as a business answer. An exception the policy does not match is rethrown at once, and so is an open circuit's rejection the policy reads no wait for. A Left the predicate selects, or a retryable exception, leads to a check for attempts left. If any are left, Retry waits as the failure's hint says, or else as the backoff strategy says, and runs the attempt again. If none are, Retry is exhausted, and gives the last Left or a RetryExhaustedException, or rethrows an open circuit's rejection as is.
    A["run the attempt"] --> O{"outcome?"}
    O -->|"Right"| RV(["returned:<br/>no retry needed"])
    O -->|"Left: not selected<br/>by the predicate"| LV(["returned as-is:<br/>a business answer"])
    O -->|"exception: not matched<br/>by the policy"| RX(["rethrown<br/>immediately"])
    O -->|"open circuit,<br/>no wait read"| RX
    O -->|"Left: selected, or a<br/>retryable exception"| N{"attempts<br/>left?"}
    N -->|yes| W["wait: the failure's hint,<br/>else the backoff strategy"] --> A
    N -->|no| X(["exhausted: the last Left, the rejection,<br/>or RetryExhaustedException"])

    classDef process fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    class A,W process
    class O,N decision
    class RV,LV tier
    class X,RX error
```

| Outcome of an attempt | Behaviour |
|-----------------------|-----------|
| `Right` | Returned; no retry |
| `Left`, not selected by the predicate | Returned immediately; business errors are values |
| `Left`, selected by the predicate | Retried per the policy; on exhaustion the **last `Left`** is returned, keeping the error on the typed channel |
| Thrown exception matching the policy's predicate | Retried; on exhaustion `RetryExhaustedException` is thrown |
| `CircuitOpenException` | Rethrown at once, unless the policy's predicate selects it and the policy reads a wait from it; then retried after that wait, up to `maxDelay`, and rethrown as is when the attempts run out |

~~~admonish tip title="Why this matters"
An exception-only retry layer cannot see the difference between "the network dropped the request" and "the card was declined": both arrive as failures, and it is on you to encode business outcomes as exceptions and then remember to exclude every one of them from every policy. On the typed carriers that distinction already exists in the type, so the default is right by construction: answers pass through untouched, faults retry, and opting a genuinely transient typed error into retry is one visible predicate at the call site rather than a hidden convention.
~~~

Internally both typed carriers are backed by one shared railway-aware retry implementation, so `EitherPath` and `VResultPath` behave identically; the only difference is eager-static versus lazy-instance.

~~~admonish warning title="Never Retry a Non-Idempotent Step"
Retry re-invokes the whole step. Wrapping a step with side effects that must happen at most once (a payment, an email, an inventory *commit*) risks performing them twice: an attempt can succeed remotely and still throw on the way back. Confine retry to idempotent steps (reads, validations, reservations that can safely be re-issued) and give everything else a single attempt. See [Combined Patterns](combined.md#path-native-resilience-per-step-protection) for a worked per-step example. A generated HTTP client knows which of its calls are idempotent, and [repeats only those](../spring/declarative_http_clients.md#retrying-what-is-safe-to-repeat).
~~~

## RetryPolicy {#retrypolicy}

`RetryPolicy` is an immutable configuration object that describes how to retry: how many times, how long to wait, and which failures are worth retrying.

### Factory Methods

<!-- verify -->
```java
// Fixed delay: same wait between every attempt
RetryPolicy fixed = RetryPolicy.fixed(3, Duration.ofMillis(100));
// Waits between the 3 attempts: 100ms, 100ms (no wait after the final attempt)

// Exponential backoff: doubling delays
RetryPolicy exponential = RetryPolicy.exponentialBackoff(5, Duration.ofSeconds(1));
// Waits between the 5 attempts: 1s, 2s, 4s, 8s
// (the factory caps delays at 5 minutes; adjust with withMaxDelay, below)

// Exponential with jitter: randomised to prevent thundering herd
RetryPolicy jittered = RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofSeconds(1));
// Waits: 1s, then random in [0, 2s], [0, 4s], [0, 8s]
// (the first delay is fixed; full jitter applies from the second)

// Linear backoff: delays increase by a fixed increment
RetryPolicy linear = RetryPolicy.linear(5, Duration.ofMillis(200));
// Waits between the 5 attempts: 200ms, 400ms, 600ms, 800ms

// No retry: fail immediately
RetryPolicy none = RetryPolicy.noRetry();
```

### Choosing a Backoff Strategy {#choosing-a-backoff-strategy}

```
    Fixed           Exponential        Exponential         Linear
    (predictable)   (aggressive)       + Jitter            (gentle)
                                       (distributed)

    ──X──X──X──     ──X─X──X────X──    ──X─X───X──X────   ──X──X───X────X──
      │  │  │         │ │  │    │        │ │   │  │         │  │   │    │
    100 100 100     100 200 400 800    ~100 ~200 ~400 ~800  200 400 600 800
    ms  ms  ms      ms  ms  ms  ms     ms   ms   ms   ms   ms  ms  ms  ms
```

| Strategy | Best for | Risk |
|----------|----------|------|
| Fixed | Known recovery time (e.g., lock contention) | Can overwhelm a recovering service |
| Exponential | Unknown recovery time | Slow convergence for quick recoveries |
| Exponential + Jitter | Multiple clients retrying the same service | Slightly less predictable |
| Linear | Gentle ramp-up, moderate recovery times | Slower backoff than exponential |

### Configuration {#configuration}

Policies are immutable. Configuration methods return new instances:

<!-- verify -->
```java
RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100))
    .withMaxDelay(Duration.ofSeconds(30))   // Cap the maximum wait
    .retryOn(IOException.class);             // Only retry I/O errors
```

#### Custom Retry Predicates {#custom-retry-predicates}

<!-- verify -->
```java
RetryPolicy selective = RetryPolicy.fixed(3, Duration.ofMillis(100))
    .retryIf(ex ->
        ex instanceof IOException
        || ex instanceof TimeoutException
        || (ex instanceof HttpException http && http.statusCode() >= 500));
```

#### The Builder

For complex policies, the builder offers full control:

<!-- verify -->
```java
RetryPolicy policy = RetryPolicy.builder()
    .maxAttempts(5)
    .initialDelay(Duration.ofMillis(100))
    .backoffMultiplier(2.0)
    .maxDelay(Duration.ofSeconds(30))
    .useJitter(true)
    .retryOn(IOException.class)
    .onRetry(event -> log.warn("Retry #{}: {}",
        event.attemptNumber(), event.lastException().getMessage()))
    .build();
```

## Letting the Failure Choose the Delay {#letting-the-failure-choose-the-delay}

A backoff schedule is a guess. Sometimes the failure knows better. A 503 that says `Retry-After: 30` has named its wait, and an open circuit breaker knows when it will next let a call through. `delayFrom` gives the policy a function that reads that wait from the failure:

<!-- verify -->
```java
RetryPolicy hinted = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
    .delayFrom(RetryAfterHint::read)        // the failure's own wait, where it names one
    .withMaxDelay(Duration.ofMinutes(1));   // and never more than a minute
```

`RetryAfterHint::read` reads any failure that implements `RetryAfterHint`. `CircuitOpenException` does, with the time left before the circuit lets a call through. So does the [HTTP client's](../spring/declarative_http_clients.md#resilience-with-vtaskpath) `ResponseErrorDecodeException`, with the response's `Retry-After`.

| The hint function gives | The retry waits |
|---|---|
| A duration | That duration, with no jitter, capped at `maxDelay`. A negative one waits no time. |
| `Optional.empty()` | As the backoff schedule says; an open circuit's rejection stops the retry instead |

The cap matters, because the server chose the hint. `maxDelay` is what stops a `Retry-After` of one day from holding the retry for a day. The factories and the builder cap at 5 minutes, or at a fixed policy's own delay when that is longer. When the cap cuts a wait short, the retry comes before the server asked, and may be turned away again. The cap is per wait, so on a request path, put a timeout round the retry to bound the whole call, as [The Correct Order](combined.md#the-correct-order) shows. An open circuit's rejection is retried only when the hint gives a wait for it, as `RetryAfterHint::read` does: otherwise the retry stops there, as [Combining with Retry](circuit_breaker.md#combining-with-retry) explains.

### A Wait the Typed Error Carries {#a-wait-the-typed-error-carries}

On the typed carriers, a transient `Left` often carries its wait in a field, decoded from the server's error. Pass a function that reads it, between the predicate and the policy:

<!-- verify -->
```java
VResultPath<OrderError, Reservation> resilient =
    reserveInventoryAsync(order)
        .withRetry(
            error -> error instanceof OrderError.Unavailable,   // which Lefts to retry
            error -> error instanceof OrderError.Unavailable u  // how long each one asks
                ? Optional.of(u.retryAfter())
                : Optional.empty(),
            policy);
```

`EitherPath.withRetry(step, retryOn, delayHint, policy)` is the eager form. Only the function reads a selected `Left`, even when the policy has its own `delayFrom`, and an empty answer follows the backoff schedule. With a function given, the policy's `delayFrom` reads only a thrown exception.

An error type that implements `RetryAfterHint` needs no function of its own:

<!-- verify -->
```java
sealed interface OrderError {
    record SystemError(String detail) implements OrderError {}
    record OutOfStock(String sku) implements OrderError {}

    record Unavailable(Duration retryAfter) implements OrderError, RetryAfterHint {
        @Override
        public Optional<Duration> retryAfterHint() {
            return Optional.of(retryAfter);
        }
    }
}
```

A policy given `delayFrom(RetryAfterHint::read)` then reads such a `Left` on the plain typed `withRetry`, as it reads a failure. The `Left` reaches the policy's hint as an exception that implements `RetryAfterHint` and `RetrySignal`, so a hint of your own should test with `instanceof` rather than cast:

<!-- verify -->
```java
VResultPath<OrderError, Reservation> resilient =
    reserveInventoryAsync(order)
        .withRetry(
            error -> error instanceof OrderError.Unavailable,
            RetryPolicy.exponentialBackoff(3, Duration.ofMillis(200))
                .delayFrom(RetryAfterHint::read));
```

Implementing the interface makes the error type depend on `hkj-core`. An error type in a module that should not depend on it gives its wait through a function instead.

## Monitoring with RetryEvent

The `onRetry` listener receives a `RetryEvent` before each retry attempt:

<!-- verify -->
```java
RetryPolicy monitored = RetryPolicy.exponentialBackoff(5, Duration.ofSeconds(1))
    .onRetry(event -> {
        log.warn("Attempt {} failed; retrying in {}: {}",
            event.attemptNumber(),
            event.nextDelay(),
            event.lastException().getMessage());
        metrics.incrementRetryCount(event.attemptNumber());
    });
```

`RetryEvent` contains:

| Field | Type | Description |
|-------|------|-------------|
| `attemptNumber()` | `int` | The 1-based attempt that just failed |
| `lastException()` | `Throwable` | The exception that triggered this retry |
| `nextDelay()` | `Duration` | How long the system will wait before the next attempt |
| `timestamp()` | `Instant` | When this event occurred |
| `delaySource()` | `DelaySource` | `BACKOFF` when the schedule set the wait, `HINT` when the failure's hint did |

A selected `Left` reaches the listener as an exception that implements `RetrySignal`, whose `selected()` gives the typed error.

### Watching Every Retry {#watching-every-retry}

A listener belongs to one policy, and nobody tells it that the attempts ran out. For metrics, register a `RetryObserver` once at start-up. It sees the retries of every policy in the JVM:

<!-- verify -->
```java
Retry.Observation observation = Retry.observe(new RetryObserver() {
    @Override
    public void onRetry(RetryEvent event) {
        metrics.incrementRetryCount(event.attemptNumber());
    }

    @Override
    public void onExhausted(int attempts, Throwable lastException) {
        log.error("Gave up after {} attempts: {}", attempts, lastException.getMessage());
    }
});

// At shutdown
observation.close();
```

`onExhausted` runs when the last attempt fails in a way the policy retries, even when the caller then gets a `Left` or a fallback. A retry stopped with attempts left, by an interrupt or an open circuit, does not count. An open circuit's rejection on the last attempt does. An exception an observer throws is dropped, so it does not change the retry. But an `InterruptedException`, thrown or among the causes, stops the retry with the interrupt status set, and an `Error` reaches the retry's caller. An observer must not itself retry through the library, or it is told of its own retries.

With Spring Boot Actuator on the classpath, the starter registers one for you, and [counts retries in Micrometer](../spring/spring_boot_integration.md#monitoring-with-spring-boot-actuator).

## On a `VTask`: the `Retry` class {#using-retry}

A Path's `withRetry` is built on the `Retry` class, which works on a `VTask` or a plain call. Reach for it where there is no Path.

### Direct Execution

The `Retry` utility class executes an operation immediately with retry:

<!-- verify -->
```java
String response = Retry.execute(policy, () -> httpClient.get(url));

// Convenience methods
String fast = Retry.withExponentialBackoff(3, Duration.ofMillis(100),
    () -> httpClient.get(url));

String fixed = Retry.withFixedDelay(3, Duration.ofMillis(100),
    () -> httpClient.get(url));
```

### VTask-Native Retry

For lazy, composable retry, use `Retry.retryTask()`:

<!-- verify -->
```java
// Wrap any VTask with retry
VTask<String> resilient = Retry.retryTask(
    VTask.of(() -> httpClient.get(url)),
    RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200))
        .retryOn(IOException.class));

// Simple form with default exponential backoff
VTask<String> resilient2 = Retry.retryTask(
    VTask.of(() -> httpClient.get(url)),
    RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)));
```

Both forms return a lazy `VTask`. Nothing executes until you call `run()`, `runSafe()`, or `runAsync()`. The policy's predicate sees the exception the task threw, so `retryOn(IOException.class)` retries a task that throws `IOException`.

### Retry with Fallback

<!-- verify -->
```java
VTask<String> withFallback = Retry.retryTaskWithFallback(
    VTask.of(() -> httpClient.get(url)),
    RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)),
    lastError -> "default response");
```

The fallback runs when the attempts run out, and when an open circuit's `CircuitOpenException` stops the retry, so a call behind a breaker still gets its default.

### Retry with Recovery Task

<!-- verify -->
```java
VTask<String> withRecovery = Retry.retryTaskWithRecovery(
    VTask.of(() -> primaryService.get(url)),
    RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)),
    lastError -> VTask.of(() -> backupService.get(url)));
```

The recovery runs in the same two cases: the attempts ran out, or an open circuit stopped the retry.

### Composing Retry with Other Patterns

Retry composes naturally with other resilience patterns and effect combinators:

<!-- verify -->
```java
VTask<Data> robust = Retry.retryTask(
        VTask.of(() -> primarySource.fetch()),
        RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)))
    .recover(e -> {
        log.warn("Primary exhausted, trying backup", e);
        return Retry.retryTask(
            VTask.of(() -> backupSource.fetch()),
            RetryPolicy.fixed(2, Duration.ofMillis(100))
        ).run();
    })
    .recover(e -> {
        log.error("All sources failed", e);
        return Data.empty();
    });
```

## Quick Reference {#quick-reference}

| Pattern | Code |
|---------|------|
| Fixed delay | `RetryPolicy.fixed(3, Duration.ofMillis(100))` |
| Exponential backoff | `RetryPolicy.exponentialBackoff(5, Duration.ofSeconds(1))` |
| With jitter | `RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofSeconds(1))` |
| Linear backoff | `RetryPolicy.linear(5, Duration.ofMillis(200))` |
| Cap max delay | `.withMaxDelay(Duration.ofSeconds(30))` |
| Retry specific errors | `.retryOn(IOException.class)` |
| Custom predicate | `.retryIf(ex -> ...)` |
| Let the failure choose the wait | `.delayFrom(RetryAfterHint::read)` |
| Monitor retries | `.onRetry(event -> ...)` |
| Watch every policy's retries | `Retry.observe(observer)` |
| Apply to VTask | `Retry.retryTask(task, policy)` |
| Apply to IOPath / VTaskPath / VResultPath | `path.withRetry(policy)` |
| Wrap an eager EitherPath step | `EitherPath.withRetry(() -> step(), policy)` |
| Railway-aware typed retry | `path.withRetry(retryOn, policy)` / `EitherPath.withRetry(() -> step(), retryOn, policy)` |
| Let a typed error choose the wait | `path.withRetry(retryOn, delayHint, policy)` / `EitherPath.withRetry(() -> step(), retryOn, delayHint, policy)` |
| Simple retry | `Retry.retryTask(task, 3)` |
| Retry with fallback | `Retry.retryTaskWithFallback(task, policy, fallbackFn)` |
| Retry with recovery | `Retry.retryTaskWithRecovery(task, policy, recoveryFn)` |

## The fine print {#the-fine-print}

### Handling Exhausted Retries {#handling-exhausted-retries}

When all attempts fail, `RetryExhaustedException` is thrown with the last failure as its cause, unless that failure is an open circuit's rejection, which is rethrown as is:

<!-- verify -->
```java
try {
    resilient.run();
} catch (RetryExhaustedException e) {
    log.error("All {} retries failed: {}", e.getAttempts(), e.getMessage());
    Throwable lastFailure = e.getCause();
    // Handle the last failure specifically
}
```

An interrupt ends the retry early, whatever the policy's predicate. An attempt that throws an `InterruptedException`, bare or as `VTask.run()` wraps it in a `VTaskExecutionException`, is not run again, and the exception reaches you as thrown, as it would with no retry. A thread interrupted before the next attempt stops the retry too: the interrupt status is set, and `RetryExhaustedException` is thrown with the last attempt's exception as its cause. So does an attempt whose exception, of another kind, holds an `InterruptedException` among its causes, though the attempt cleared the interrupt status: the status is set again. So a [`Scope`](../monads/vtask_scope.md) that cancels a retried task does not wait for further attempts. After an interrupt a recovery task does not start, since a cancelled retry starts no new work. A fallback, or a `bracketOutcome` `onDefect` that maps `InterruptedException`, can check `Thread.currentThread().isInterrupted()` to tell this cancellation from exhaustion.

### When a timeout stops a retry {#timeout-during-back-off}

When `withTimeout` stops a retry during back-off, the `TimeoutException` keeps the last attempt's failure as suppressed. It drops the interrupted retry's report, including the attempt count and interruption message. A stopped wait for a bulkhead permit counts as part of the timeout's cancellation. In both cases, failures from cleanup, such as a failed rollback, are kept. When the caller interrupts a timed task instead, the timeout is not cancelling, so the retry's report is kept whole, as suppressed on the `InterruptedException`.

~~~admonish info title="Key Takeaways"
* **A policy is a value**: immutable `RetryPolicy` objects describe attempts, backoff, and which failures are worth retrying; jitter prevents synchronised thundering herds
* **Retry wraps a computation**: instance-chained `withRetry` on the lazy carriers, static on the eager `EitherPath`
* **The railway is respected**: a business `Left` is an answer and is never retried by default; the typed overload opts transient errors in, and exhaustion returns the last `Left` on the typed channel
* **The failure can choose the wait**: `delayFrom` honours a server's `Retry-After` or an open circuit's time left, and `maxDelay` caps it
* **Only idempotent steps earn retry**: an attempt can succeed remotely and still throw on the way back, so keep payments and other one-shot effects out of retry
~~~

~~~admonish info title="Hands-On Learning"
Practise retry policies in [Tutorial 03: Retry, Bulkhead, and Resilience Composition](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/resilience/Tutorial03_RetryBulkheadResilience.java) (5 exercises).
~~~

~~~admonish tip title="See Also"
- [Circuit Breaker](circuit_breaker.md) - protecting against persistent failures
- [Combined Patterns](combined.md) - composing retry with circuit breaker and bulkhead
- [IOPath: Retry inside a resource](../effect/path_io.md#retry-inside-a-resource) - where the retry goes when a step opens a connection
~~~

---

**Previous:** [Resilience Patterns](ch_intro.md)
**Next:** [Circuit Breaker](circuit_breaker.md)
