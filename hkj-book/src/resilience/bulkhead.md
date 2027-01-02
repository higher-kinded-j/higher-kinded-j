<!-- description: Limit how many callers reach one Java dependency at a time with a bulkhead, so a slow service cannot take every thread, and turn the extra caller away as a typed error. -->

# Bulkhead: Containing the Blast Radius

~~~admonish info title="What You'll Learn"
- How a bulkhead isolates resource usage to prevent cascading failures
- How to configure concurrency limits, wait queues, and fairness
- The distinction between Bulkhead and VStreamPar
- How to protect VTask operations with concurrency limiting
- How to chain `withBulkhead` on Path carriers, with typed rejections on the railway
- Why a call that passes two guards of one bulkhead takes a single permit
~~~

---

A ship's bulkhead divides the hull into compartments. If one compartment floods, the others stay dry. Without bulkheads, a single breach sinks the entire vessel.

Software systems face the same risk. If your application calls three external services and one becomes very slow, every thread that calls that service blocks indefinitely. Eventually those threads are exhausted and the other two services, both perfectly healthy, become unreachable because there are no threads left to call them. One slow service has sunk the ship.

A `Bulkhead` prevents this by limiting how many concurrent callers can access a shared resource. If the limit is reached, additional callers either wait briefly or are turned away immediately.

~~~admonish example title="See Example Code"
**The order-service code on this page is [ResilienceBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java) and its [ResilienceBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: one charge too many {#in-use}

The payment gateway allows the order service a fixed number of charges at a time. A bulkhead holds the service to that number, and a charge that would exceed it waits for a permit. It is turned away, on the typed railway, once it has waited the bulkhead's `waitTimeout`, or at once if `maxWait` is set and that many callers are already waiting:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/resilience/ResilienceBook.java:bulkhead}}
```

A test holds it with a bulkhead of one and a gateway that is slow to answer. While the first charge holds the only permit, the second gets `PaymentUnavailable`, and never reaches the gateway:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/resilience/ResilienceBookTest.java:full}}
```

## How It Works

```mermaid
flowchart TD
    accTitle: What a bulkhead does with a call
    accDescr: A call that finds a permit free runs, then gives the permit back. If none is free, maxWait is set, and that many callers are already waiting, the call is turned away at once with a BulkheadFullException. Otherwise it waits, for up to waitTimeout. If it gets a permit in that time the call runs, and if not it is turned away with the same exception.
    C["a call arrives"] --> P{"permit<br/>free?"}
    P -->|yes| R(["runs, then gives<br/>the permit back"])
    P -->|no| M{"maxWait set,<br/>and reached?"}
    M -->|yes| X(["BulkheadFullException"])
    M -->|no| W["waits, for up to<br/>waitTimeout"]
    W -->|"it gets a permit"| R
    W -->|"time runs out"| X

    classDef process fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef decision fill:#e5c890,stroke:#df8e1d,color:#232634
    classDef tier fill:#a6d189,stroke:#40a02b,color:#232634
    classDef error fill:#e78284,stroke:#d20f39,color:#232634
    class C,W process
    class P,M decision
    class R tier
    class X error
```

In words: a call runs as soon as it has a permit. One that gets none is turned away, at once when the queue is full, or when `waitTimeout` runs out. A call that reaches the same bulkhead again, on its own thread, runs on the permit it already holds, as [One Call, One Permit](#one-call-one-permit) explains.

## A Bulkhead on a Path {#path-native-bulkheads}

The lazy Path carriers chain bulkhead protection directly:

<!-- verify -->
```java
IOPath<Result> guarded = Path.io(() -> database.query(sql))
    .withBulkhead(dbBulkhead);

VTaskPath<Result> guardedAsync = Path.vtask(() -> database.query(sql))
    .withBulkhead(dbBulkhead);
```

On the typed-error carriers, the typed overload keeps a rejected execution on the typed channel: `BulkheadFullException` becomes a `Left` instead of a thrown exception or defect.

<!-- verify -->
```java
// VResultPath: instance combinator, rejection lands as a Left
VResultPath<OrderError, Reservation> guarded =
    reserveInventoryAsync(order)
        .withBulkhead(
            inventoryBulkhead,
            full -> OrderError.SystemError.fromException("Inventory service busy", full));

// EitherPath is eager, so the combinator is static and takes the step as a Supplier
EitherPath<OrderError, Reservation> reserved = EitherPath.withBulkhead(
    () -> reserveInventory(order),
    inventoryBulkhead,
    full -> OrderError.SystemError.fromException("Inventory service busy", full));
```

Without the `onFull` argument, `BulkheadFullException` propagates as-is.

## Creating a Bulkhead

<!-- verify -->
```java
// Simple: just a concurrency limit
Bulkhead dbBulkhead = Bulkhead.withMaxConcurrent(10);

// Full configuration
Bulkhead apiBulkhead = Bulkhead.create(BulkheadConfig.builder()
    .maxConcurrent(5)                         // 5 concurrent callers
    .maxWait(10)                              // Up to 10 callers can wait
    .waitTimeout(Duration.ofSeconds(2))       // Wait up to 2 seconds for a permit
    .fairness(true)                           // FIFO ordering for waiting callers
    .build());
```

| Setting | Default | Description |
|---------|---------|-------------|
| `maxConcurrent` | 10 | Maximum simultaneous executions |
| `maxWait` | 0 | Maximum callers in the wait queue (0 = no limit) |
| `waitTimeout` | 5s | How long to wait for a permit before giving up |
| `fairness` | false | Whether to serve waiting callers in FIFO order |

## Bulkhead vs VStreamPar

Both limit concurrency, but at different scopes (`VStreamPar` is the stream `parEvalMap` family):

| | Bulkhead | VStreamPar |
|---|----------|------------|
| **Scope** | Per-service (shared across callers) | Per-stream (within a pipeline) |
| **Use case** | "This database allows 10 connections" | "Process this stream with 4 in-flight" |
| **Shared** | One instance across the application | Per-stream instance |
| **Semantics** | Acquire/release permit | Bounded parallel map |

They compose naturally. A stream can use VStreamPar for pipeline parallelism and have each element's processing protected by a shared bulkhead:

<!-- verify -->
```java
Bulkhead serviceBulkhead = Bulkhead.withMaxConcurrent(10);

Path.vstreamFromList(userIds)
    .parEvalMap(4, id ->
        serviceBulkhead.protect(
            VTask.of(() -> userService.fetch(id))))
    .toList()
    .unsafeRun();
```

Here, `parEvalMap(4, ...)` limits the stream to 4 in-flight elements, whilst `serviceBulkhead` ensures that across all streams in the application, no more than 10 concurrent calls reach the user service.

## Inspecting State

<!-- verify -->
```java
int available = dbBulkhead.availablePermits();  // How many more callers can enter
int active = dbBulkhead.activeCount();           // How many callers are currently executing
```

## On a `VTask`: `protect` {#protecting-vtask-operations}

<!-- verify -->
```java
Bulkhead dbBulkhead = Bulkhead.withMaxConcurrent(10);

VTask<Result> protectedQuery = dbBulkhead.protect(
    VTask.of(() -> database.query(sql)));

// When the permit is acquired, the task runs normally.
// When the bulkhead is full, BulkheadFullException is thrown.
Result result = protectedQuery.run();
```

Like `CircuitBreaker.protect()`, the method is generic: one bulkhead can protect calls returning different types. The bulkhead passes on the task's failure unchanged, so `runSafe()` gives the task's own exception, such as an `IOException`.

### Handling Rejection

When the bulkhead cannot accept a caller, it throws `BulkheadFullException`:

<!-- verify -->
```java
VTask<Result> resilient = dbBulkhead.protect(
        VTask.of(() -> database.query(sql)))
    .recover(ex -> {
        if (ex instanceof BulkheadFullException) {
            log.warn("Database connection pool exhausted");
            return Result.fromCache(sql);
        }
        throw (ex instanceof RuntimeException re) ? re : new RuntimeException(ex);
    });
```

A guarded fork of a guarded call can be turned away too, while it waits for the permit its own call holds. [One Call, One Permit](#one-call-one-permit) shows how to avoid that.

The `BulkheadFullException` a full bulkhead throws records no stack trace, since a trace would cost more than the call it stands for, and a bulkhead turns callers away when the work behind it is busiest. Give each bulkhead a name, and its rejections carry it in their message:

<!-- verify -->
```java
Bulkhead reportsBulkhead = Bulkhead.create("reports", BulkheadConfig.builder().maxConcurrent(4).build());

// A rejection's message: Bulkhead 'reports' full: maxConcurrent=4, waiting=0
```

One thrown because the waiting thread was interrupted keeps its trace: it reports a cancellation, not a full bulkhead.

## The fine print {#the-fine-print}

### One Call, One Permit {#one-call-one-permit}

A repository and the service that calls it may each guard one dependency with the same bulkhead. The call then passes two guards, but takes one permit. A `ReentrantLock` works the same way: a thread that holds it can lock it again without waiting, and a thread it starts is not the holder. A bulkhead goes one step further, because its permit also follows the call onto the thread a timeout runs it on.

<!-- verify -->
```java
IOPath<Result> query = Path.io(() -> database.query(sql))
    .withBulkhead(dbBulkhead)               // the repository's guard
    .withTimeout(Duration.ofSeconds(2))
    .withBulkhead(dbBulkhead);              // the service's guard takes no second permit
```

Whether the inner guard needs a permit of its own depends on what lies between the two guards:

| Between the guards | Inner guard's permit | Why |
|---|---|---|
| `map`, `withRetry` or `recover` | The call's | One thread runs the call |
| `withTimeout`, or a circuit breaker's call timeout | The call's | The timed task runs on the call's own thread |
| A fork, as `Par`, `Scope`, `parEvalMap` and `runAsync` start | Its own | It runs beside the call, so it counts against `maxConcurrent` |
| `detachOnCancel` | Its own | A cancelled call stops waiting, and the detached task runs on beside it |

A [circuit breaker](circuit_breaker.md#which-calls-count) counts a fork as part of the call. A bulkhead gives the fork a permit of its own, because the fork runs at the same time as the rest of the call. The call keeps its permit while it waits for a guarded fork. So once calls hold every permit, each of their forks waits for `waitTimeout` and fails with `BulkheadFullException`, however large `maxConcurrent` is. Guard the forks, not the call that starts them. The same goes for a guarded task under `detachOnCancel`.

~~~admonish info title="Key Takeaways"
* **A bulkhead protects everyone else**: capping concurrent access to one slow dependency keeps the shared capacity available to healthy ones; waiting for a permit is itself bounded by `waitTimeout`, and `maxWait` bounds the queue
* **One instance per resource**: like a breaker, a bulkhead is shared application-wide; `protect()` is generic across return types
* **A guard reached again reuses the call's permit**: on the call's thread or under a timeout, but a thread the call starts takes its own
* **Rejection is explicit**: a full bulkhead throws `BulkheadFullException`, or lands as a typed `Left` via the `onFull` overload on the railway carriers
* **Different scope from `parEvalMap`**: VStreamPar bounds one pipeline's parallelism; a bulkhead bounds a shared resource across the whole application, and the two compose
~~~

~~~admonish info title="Hands-On Learning"
Practise sending a task through a bulkhead in Exercise 3 of [Tutorial 03: Retry, Bulkhead, and Resilience Composition](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/resilience/Tutorial03_RetryBulkheadResilience.java) (5 exercises).
~~~

~~~admonish tip title="See Also"
- [Circuit Breaker](circuit_breaker.md) - detecting and responding to service failures
- [Combined Patterns](combined.md) - using bulkhead with retry and circuit breaker
~~~

---

**Previous:** [Circuit Breaker](circuit_breaker.md)
**Next:** [Saga](saga.md)
