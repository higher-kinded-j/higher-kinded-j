# Higher-Kinded-J Resilience Patterns Reference

Package: `org.higherkindedj.hkt.resilience`

## 0. Start Here: Resilience Lives on the Path

Retry, timeout, circuit breaker and bulkhead are **methods on the path itself**. Reach for the
static helpers (`Retry.retryTask`, `breaker.protect`) only when you are holding a bare `VTask`
rather than a path. Each `with*` wraps everything chained before it, so chain them innermost
first: breaker, retry, bulkhead, timeout (section 5 says why).

<!-- verify -->
```java
IOPath<Response> resilient = Path.io(() -> httpClient.get(url))
    .withCircuitBreaker(serviceBreaker)
    .withRetry(retryPolicy.retryOn(UncheckedIOException.class)) // an I/O failure only
    .withBulkhead(serviceBulkhead)
    .withTimeout(Duration.ofSeconds(30));
```

### Which path has what

| Path | `with*` form | Failure model |
|------|--------------|---------------|
| `IOPath<A>` | Instance methods | Untyped: failure is a thrown exception |
| `VTaskPath<A>` | Instance methods | Untyped: failure is a thrown exception |
| `VResultPath<E, A>` | Instance methods, **typed overloads** | Typed `E` in the value channel; defects still throw |
| `EitherPath<E, A>` | **Static**, taking a `Supplier` thunk | Eager, so it must be re-invocable to be retried |

`IOPath` / `VTaskPath` take the plain four: `withRetry(policy)`, `withTimeout(duration)`,
`withCircuitBreaker(breaker)`, `withBulkhead(bulkhead)`.

A timeout interrupts the computation and fails once it has stopped. A call blocked where an
interrupt cannot reach it (`CompletableFuture.join()`, `Lock.lock()`, `synchronized`) holds the
failure back. To fail at the deadline anyway, put `.detachOnCancel()` before `withTimeout`, or
protect `task.detachOnCancel()` with a breaker; the work is interrupted but not waited for. Detach only
work whose leftovers are harmless.

When a timeout stops a retry during back-off, the last attempt's failure is kept as suppressed on
the timeout. The retry report is dropped along with its attempt count and interruption message.
An interrupted wait for a bulkhead permit counts as part of the timeout's cancellation. Failures
from cleanup are kept in either case.

`EitherPath` is eager (there is no effect left to re-run), so its combinators are static and take a
thunk that rebuilds the step:

<!-- verify -->
```java
EitherPath<ApiError, Response> r =
    EitherPath.withRetry(() -> Path.either(callService(request)), retryPolicy);
```

As on a `VResultPath`, a `Left` is retried only if you pass a predicate that selects it,
`withRetry(thunk, retryOn, policy)`. Without one, only an exception the thunk throws is.

---

## 0.1 VResultPath: Railway-Aware Resilience

This is the reason `VResultPath` exists. It separates two things that ordinary async code conflates:

- a **typed domain failure** (`Left`): the service answered, and the answer was "no"
- a **defect**: a thrown exception; something is broken

Resilience should react to the second, not the first. A validation rejection is not an outage:
retrying it will fail identically, and letting it trip a circuit breaker will take down a healthy
service. So on `VResultPath`, **by default a `Left` is never retried and never trips the breaker.**

<!-- verify -->
```java
VResultPath<ApiError, Response> call =
    Path.<ApiError, Response>vresultDefer(() -> callService(request))
        .withCircuitBreaker(breaker, open -> new ApiError.Overloaded()) // open circuit -> typed Left
        .withRetry(retryPolicy)                                         // defects only
        .withBulkhead(bulkhead, full -> new ApiError.Overloaded())      // rejection -> typed Left
        .withTimeout(Duration.ofSeconds(30), ApiError.Timeout::new);    // timeout -> typed Left
```

Every failure mode can be brought onto the typed channel, so the caller handles one `sealed`
hierarchy instead of a mix of `Left`s and exceptions.

| Method | Effect |
|--------|--------|
| `withTimeout(duration, Supplier<E> onTimeout)` | Timeout becomes a typed `Left`, not a thrown `TimeoutException` |
| `withRetry(policy)` | Retries **defects only**: a `Left` is a value, never retried |
| `withRetry(Predicate<E> retryOn, policy)` | Opt selected *transient* `Left`s into retry; on exhaustion returns the last `Left` |
| `withRetry(retryOn, Function<E, Optional<Duration>> delayHint, policy)` | As above, and `delayHint` reads how long a selected `Left` asks to wait, e.g. from a field the server sent |
| `withCircuitBreaker(breaker)` | A `Left` never counts as a failure |
| `withCircuitBreaker(breaker, Function<CircuitOpenException, E> onOpen)` | The breaker's rejection, open or half-open, arrives as a typed `Left` |
| `withBulkhead(bulkhead)` / `withBulkhead(bulkhead, Function<BulkheadFullException, E> onFull)` | Same, for saturation |

Opt a genuinely transient rejection into retry explicitly:

```java
.withRetry(e -> e instanceof ApiError.Timeout, retryPolicy)   // a Timeout the service returns
// The outer withTimeout's Left arrives outside the retry, so it is never retried.
```

### Structured concurrency

<!-- verify -->
```java
// If every candidate fails, you get EVERY error, hence NonEmptyList<E>
VResultPath<NonEmptyList<ApiError>, Response> fastest = VResultPath.firstSuccess(replicas);

VResultPath<ApiError, List<Response>> all = VResultPath.allSucceed(tasks);            // fail-fast
VResultPath<NonEmptyList<ApiError>, List<Response>> every =
    VResultPath.allSucceedAccumulating(tasks);                                        // every typed error

VResultPath<ApiError, Response> guarded =
    VResultPath.bracketOutcome(acquire, use, release, onDefect);  // release sees Either<Maybe<E>, B>
```

Both `firstSuccess` and `allSucceedAccumulating` widen the error to `NonEmptyList<E>`: if nothing
succeeded there is at least one reason, and the type says so.

---

## 1. Retry

Retries a failing operation with configurable backoff. Assumes transient failures will resolve.

### RetryPolicy Factory Methods

<!-- verify -->
```java
RetryPolicy.fixed(3, Duration.ofMillis(100));                    // 3 attempts, 100ms between them
RetryPolicy.exponentialBackoff(5, Duration.ofSeconds(1));         // 5 attempts, so 4 waits: 1s, 2s, 4s, 8s
RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofSeconds(1)); // 1s, then random up to 2s, 4s, 8s (spreads out clients that failed together)
RetryPolicy.linear(5, Duration.ofMillis(200));                    // 4 waits: 200ms, 400ms, 600ms, 800ms
RetryPolicy.noRetry();                                            // One attempt
```

### Configuration (immutable: methods return new instances)

<!-- verify -->
```java
RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100))
    .withMaxDelay(Duration.ofSeconds(30))   // Cap maximum wait
    .retryIf(ex -> ex instanceof IOException || ex instanceof TimeoutException)  // Which to retry
    .onRetry(event -> log.warn("Retry #{}: {}", event.attemptNumber(), event.lastException().getMessage()));
```

`.retryOn(IOException.class)` is the short form for one class. `retryOn` and `retryIf` set the same rule,
so the later one replaces the earlier. Both see the exception as `withRetry` receives it. On an `IOPath`,
a `withCircuitBreaker`, `withBulkhead` or `withTimeout` inside the retry wraps a checked exception, so
match its cause: `.retryIf(ex -> ex.getCause() instanceof IOException)`. A `VTaskPath` does not wrap it.

Let the failure choose the wait: a server's `Retry-After`, or an open circuit's time left. The hint
replaces the backoff delay, with no jitter, and `maxDelay` caps each hinted wait; an empty hint keeps
the schedule, except that an open circuit's rejection then stops the retry. `RetryEvent.delaySource()`
says which one set the wait (`HINT` or `BACKOFF`). `RetryAfterHint::read` reads a server's
`Retry-After` and the circuit's wait alike, so a request-path policy that waits for the server and
should stop at the circuit names what it retries with `retryOn`.

A policy given `delayFrom(RetryAfterHint::read)` also reads a typed `Left` that implements
`RetryAfterHint`, on the plain `withRetry(retryOn, policy)`; without `delayFrom`, that retry follows
the backoff schedule. The `Left` reaches the hint as an exception that implements `RetrySignal`, so a custom hint tests
with `instanceof`, never casts.

<!-- verify -->
```java
RetryPolicy hinted = RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
    .delayFrom(RetryAfterHint::read)          // CircuitOpenException, ResponseErrorDecodeException, ...
    .withMaxDelay(Duration.ofMinutes(1));   // never longer, whatever the server asks
```

For metrics over every policy, register one `RetryObserver` with `Retry.observe(observer)`: it sees
each retry and each time the attempts run out, and closing the returned `Observation` stops it. The
Spring Boot starter does this when Actuator is on the classpath, as `hkj.retry.retries` and `hkj.retry.exhausted`.

Builder for full control:
<!-- verify -->
```java
RetryPolicy policy = RetryPolicy.builder()
    .maxAttempts(5).initialDelay(Duration.ofMillis(100))
    .backoffMultiplier(2.0).maxDelay(Duration.ofSeconds(30))
    .useJitter(true).retryOn(IOException.class)
    .onRetry(event -> log.warn("Attempt {} failed", event.attemptNumber()))
    .build();
```

### Usage

<!-- verify -->
```java
// Direct execution: a Supplier throws only unchecked exceptions, so the policy must retry those
Response direct = Retry.execute(retryPolicy, () -> httpClient.get(url));

// Wrap VTask (lazy: nothing runs until run()/runSafe()/runAsync())
VTask<Response> resilient = Retry.retryTask(VTask.of(() -> httpClient.get(url)), policy);

// With fallback on exhaustion
VTask<Response> withFallback =
    Retry.retryTaskWithFallback(VTask.of(() -> httpClient.get(url)), policy, lastError -> Response.fallback());

// With recovery task
VTask<Response> withRecovery =
    Retry.retryTaskWithRecovery(VTask.of(() -> httpClient.get(url)), policy, lastError -> VTask.of(() -> backup.get(url)));
```

On an `IOPath` or a `VTaskPath`, chain `.withRetry(policy)` instead.

All retries exhausted throws `RetryExhaustedException` (cause = last failure); an open circuit's
`CircuitOpenException` is rethrown as is, and `retryTaskWithFallback`/`retryTaskWithRecovery` recover
from it.

## 2. Circuit Breaker

Stops calling a failing service to let it recover. Tracks consecutive failures and trips open when threshold reached.

### States

| State | Behaviour | Transitions to |
|-------|----------|----------------|
| CLOSED | All calls allowed; failures counted | OPEN (failures reach threshold) |
| OPEN | All calls rejected with `CircuitOpenException` | HALF_OPEN (after openDuration expires) |
| HALF_OPEN | A call runs as a probe while running and successful probes are fewer than `successThreshold`; other calls rejected with `CircuitOpenException` (`status()` is `HALF_OPEN`) | CLOSED (`successThreshold` probes succeed) or OPEN (a probe fails) |

A call one breaker guards twice (a repository and the service that calls it, `io.withCircuitBreaker(b).withRetry(p).withCircuitBreaker(b)`) counts each attempt once, at the guard nearest the dependency: the inner guard checks the circuit, times and counts each attempt, so once the circuit opens, the retry's next attempt is turned away and, unless its policy waits the rejection out, the retry stops there, and the outer guard counts nothing. A fallback between the guards cannot hide a failure; put it outside the outer guard. A thread an executor starts during the call belongs to the call while it runs.

### Configuration

<!-- verify -->
```java
CircuitBreakerConfig config = CircuitBreakerConfig.builder()
    .failureThreshold(5)                      // Consecutive failures before opening (default: 5)
    .successThreshold(3)                      // Probes needed in HALF_OPEN to close; running + successful probes never exceed it (default: 1)
    .openDuration(Duration.ofSeconds(30))     // How long circuit stays open (default: 60s)
    .callTimeout(Duration.ofSeconds(5))       // Timeout per protected call (default: 10s)
    .recordFailure(ex -> !(ex instanceof BusinessValidationException))  // Which exceptions count
    .build();
```

### Usage

<!-- verify -->
```java
CircuitBreaker breaker = CircuitBreaker.create(config);  // or CircuitBreaker.withDefaults()

// Protect a VTask (generic: one breaker can protect different return types)
VTask<String> guarded = breaker.protect(VTask.of(() -> service.call()));

// With fallback
VTask<String> withFallback = breaker.protectWithFallback(
    VTask.of(() -> service.call()), ex -> "fallback-value");

// Metrics
CircuitBreakerMetrics m = breaker.metrics();
// m.totalCalls(), m.successfulCalls(), m.failedCalls(), m.rejectedCalls(), m.stateTransitions()

// Manual control
breaker.reset();       // Reset to CLOSED
breaker.tripOpen();    // Force OPEN (e.g., maintenance)
breaker.currentStatus();
```

## 3. Saga

Coordinates multi-step distributed operations with compensating transactions. On failure, compensations run in reverse order.

### Key Concepts

- Each forward step registers a compensation action (undo)
- On failure, compensations execute in reverse order of completion
- The failed step's compensation does NOT run (nothing to undo)
- All compensations are attempted even if some fail (best-effort)

### Creating a Saga

<!-- verify -->
```java
// Direct chaining
Saga<String> saga = Saga.of(
        VTask.of(() -> paymentService.charge(order)),
        paymentId -> { paymentService.refund(paymentId); })
    .andThen(paymentId -> Saga.of(
        VTask.of(() -> inventoryService.reserve(order, paymentId)),
        reservationId -> { inventoryService.release(reservationId); }))
    .andThen(reservationId -> Saga.of(
        VTask.of(() -> shippingService.schedule(order)),
        trackingId -> { shippingService.cancel(trackingId); }));
```

<!-- verify -->
```java
// SagaBuilder (named steps for error reporting)
Saga<String> saga = SagaBuilder.start()
    .step("charge-payment",
        VTask.of(() -> paymentService.charge(order)),
        paymentId -> { paymentService.refund(paymentId); })
    .step("reserve-inventory",
        paymentId -> VTask.of(() -> inventoryService.reserve(order, paymentId)),
        reservationId -> { inventoryService.release(reservationId); })
    .stepNoCompensation("send-confirmation",  // Idempotent step, no undo needed
        reservationId -> VTask.of(() -> emailService.sendConfirmation(order, reservationId)))
    .build();
```

`SagaBuilder.start()` has no `build()`, so a saga with no steps does not compile. Where the steps
come from data and there may be none, hold the builder as a `SagaSteps<Unit>` and switch on it:

<!-- verify -->
```java
SagaSteps<Unit> steps = SagaBuilder.start();
for (String sku : skus) {
    steps = steps.step("reserve-" + sku,
        VTask.exec(() -> inventory.reserveItem(sku)),
        _ -> inventory.releaseItem(sku));   // each loop step gives Unit
}
Maybe<Saga<Unit>> reserveAll = switch (steps) {
    case SagaBuilder<Unit> builder -> Maybe.just(builder.build());
    case SagaBuilder.Start _ -> Maybe.nothing();   // no items, so no saga to run
};
```

### Running

<!-- verify -->
```java
// run(): a VTask that fails with the step's own exception, or with a SagaExecutionException
// (the step's exception is its cause) if undoing an earlier step failed too
Try<String> result = saga.run().runSafe();

// runSafe(): a VTask of Either<SagaError, String>, with what was undone
Either<SagaError, String> outcome = saga.runSafe().run();
// SagaError: .failedStep(), .originalError(), .allCompensationsSucceeded(), .compensationFailures()
```

### Factory Methods

| Method | Description |
|--------|-------------|
| `Saga.of(action, consumer)` | Step with synchronous compensation |
| `Saga.of(action, function)` | Step with async compensation (VTask) |
| `Saga.noCompensation(action)` | Step without compensation |
| `.andThen(fn)` | Chain next step |
| `.map(fn)` / `.flatMap(fn)` | Transform result / chain sagas |

## 4. Bulkhead

Limits concurrent access to a resource to prevent cascading failures from one slow service exhausting all threads.

### Configuration

<!-- verify -->
```java
Bulkhead simple = Bulkhead.withMaxConcurrent(10);

Bulkhead configured = Bulkhead.create(BulkheadConfig.builder()
    .maxConcurrent(5)                         // Max simultaneous executions (default: 10)
    .maxWait(10)                              // Max callers in wait queue (default: 0 = no limit)
    .waitTimeout(Duration.ofSeconds(2))       // Wait timeout for permit (default: 5s)
    .fairness(true)                           // FIFO ordering (default: false)
    .build());
```

### Usage

<!-- verify -->
```java
VTask<Result> guarded = bulkhead.protect(VTask.of(() -> database.query(sql)));
// When full, a call waits up to waitTimeout for a permit, then fails with BulkheadFullException.
// It fails at once if maxWait is set and that many calls are waiting already

// Inspect state
bulkhead.availablePermits();
bulkhead.activeCount();
```

Bulkhead vs VStreamPar: Bulkhead is per-service (shared across callers). VStreamPar is per-stream (within a pipeline). They compose naturally.

A call guarded twice by one bulkhead, as in `io.withBulkhead(b).map(f).withBulkhead(b)`, takes one permit: a guard reached again on the call's thread, or inside a `withTimeout` or circuit breaker, runs on the permit the call holds. A fork (`Par`, `Scope`, `parEvalMap`, `runAsync`), or a task detached with `detachOnCancel`, takes a permit of its own. So once calls hold every permit, their guarded forks wait `waitTimeout` and fail, at any `maxConcurrent`: guard the forks, not the call that starts them.

## 5. Combining Patterns

### Correct Ordering (outermost to innermost)

1. **Timeout**: cancels the whole operation, retries included, when its time runs out
2. **Bulkhead**: limits concurrent access
3. **Retry**: re-attempts on transient failure
4. **Circuit Breaker**: each attempt checks circuit state (innermost)

Put the circuit breaker inside the retry, so that each attempt is recorded individually.

### Preferred: chain the `with*` methods on the path

Each `with*` wraps everything chained before it: **fluent order is nesting order**. So chain them
innermost first, the reverse of the list above:

<!-- verify -->
```java
VResultPath<ApiError, Response> resilient =
    Path.<ApiError, Response>vresultDefer(() -> callService(request))
        .withCircuitBreaker(breaker, open -> new ApiError.Overloaded())
        .withRetry(retryPolicy)
        .withBulkhead(bulkhead, full -> new ApiError.Overloaded())
        .withTimeout(Duration.ofSeconds(30), ApiError.Timeout::new);
```

Every retry stops at the first `CircuitOpenException` the breaker inside it throws, fluent, built or
by hand (`Retry.retryTask`), unless its policy retries the rejection and waits it out with
`delayFrom(RetryAfterHint::read)`, up to `maxDelay`; a `retryOn` that names other failures stops
there all the same. `retryOn` matches the class thrown, not its cause: a `Path.io` supplier throws
`UncheckedIOException`, never a checked `IOException`. On an `IOPath`, a breaker, bulkhead or timeout
inside the retry wraps the `IOException` that `Path.ioCallable` throws, so match the cause there. On `VResultPath` with `onOpen`, the open
circuit is a `Left` that stop does not reach: `withRetry(policy)` never retries it, but a `retryOn`
predicate that selects it retries it, so leave it out unless the policy reads its wait. Chaining
the breaker after the retry costs the breaker its count: it sees a whole retry loop as one call, a
loop that runs out may count as a success, and its call timeout bounds the loop. Mark such a chain
with a comment saying "breaker outside the retry" and then why.

### ResilienceBuilder (for a bare `VTask`; applies correct order regardless of call order)

<!-- verify -->
```java
VTask<Response> resilient = Resilience.<Response>builder(
        VTask.of(() -> httpClient.get(url)))
    .withCircuitBreaker(serviceBreaker)
    .withRetry(retryPolicy)
    .withBulkhead(serviceBulkhead)
    .withTimeout(Duration.ofSeconds(30))
    .withFallback(ex -> Response.fallback())
    .build();
```

### Convenience Methods

<!-- verify -->
```java
// Circuit breaker + retry
VTask<String> two = Resilience.withCircuitBreakerAndRetry(task, breaker, retryPolicy);

// All three core patterns (bulkhead outermost, breaker innermost)
VTask<String> three = Resilience.protect(task, breaker, retryPolicy, bulkhead);
```

### Stream Integration

<!-- verify -->
```java
// Per-element resilience in parallel streams
List<UserProfile> profiles = Path.vstreamFromList(userIds)
    .parEvalMap(4, id ->
        Retry.retryTask(
            serviceBreaker.protect(VTask.of(() -> profileService.fetch(id))),
            retryPolicy))
    .recover(ex -> UserProfile.unknown())
    .toList()
    .unsafeRun();

// Using per-element helpers
Function<String, VTask<UserProfile>> resilientFetch =
    Resilience.withRetryPerElement(
        Resilience.withCircuitBreakerPerElement(id -> VTask.of(() -> profileService.fetch(id)), serviceBreaker),
        retryPolicy);
```

### Pattern Selection

| Failure Mode | Pattern |
|-------------|---------|
| Transient errors (network blips) | Retry |
| Service outage | Retry + Circuit Breaker |
| Limited capacity | Retry + Bulkhead |
| All failure modes | Retry + Circuit Breaker + Bulkhead + Timeout |
| Multi-step distributed ops | Saga |
