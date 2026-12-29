<!-- description: Ask two services at the same time with VTaskPath: blocking Java calls on virtual threads, with a fallback, a time limit and a result held as a Try. -->

# VTaskPath

_Blocking work that waits to be run, and runs side by side on virtual threads._

~~~admonish abstract title="VTaskPath at a glance"
| | |
|---|---|
| **Holds** | a `VTask<A>`: a description of work that may block, which gives a value or throws |
| **Replaces** | an `ExecutorService`, the `Future`s it hands back, and the `try`/`catch` around each `get()` |
| **Fails with** | the exception the work threw, a checked one included; an `Error` is thrown on, not held |
| **Runs when** | a run method is called, and again for each call: `runSafe()` and `unsafeRun()` on the calling thread, joined tasks on virtual threads at the same time; see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [VTask](../monads/vtask_monad.md) |
| **Choose it when** | the work blocks on I/O and parts of it can run at the same time; for a typed error on the same work choose [VResultPath](path_vresult.md), and [Path Types Overview](path_types.md) compares the rest |
~~~

<!-- source: a proverb Voltaire quotes, in Italian in the article "Art dramatique" (Questions sur l'Encyclopédie, 1770; later editions print it in the Dictionnaire philosophique) and as "Le mieux est l'ennemi du bien" in La Bégueule (1772); this is its usual English form -->
> *"The perfect is the enemy of the good."*
>
> — Voltaire, *Dictionnaire philosophique*

Java's reactive libraries pursued a kind of perfection: maximum throughput, minimal thread usage, non-blocking from end to end. The price was the learning: publishers, subscribers, backpressure and schedulers, all before a first concurrent operation. The perfect abstraction for performance became the enemy of good code that anyone could read and maintain.

Virtual threads offer a different bargain. Rather than perfecting the abstraction, they changed the underlying economics. When threads cost almost nothing, simple blocking code performs well enough for most applications. VTaskPath embraces this pragmatism: it provides a fluent, composable API for concurrent operations without requiring you to abandon familiar patterns. Good code that works is better than perfect code that mystifies.

~~~admonish info title="What You'll Learn"
- Put a blocking call on a `VTaskPath`, and say when it runs
- Run two calls at the same time and join their results
- Give a failed call a fallback, and a slow one a time limit
- Choose between `runSafe()`, `unsafeRun()` and `runAsync()`
~~~

~~~admonish title="Hands On Practice"
[TutorialVTaskPath.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/concurrency/TutorialVTaskPath.java)
~~~

~~~admonish example title="See Example Code"
**The code on this page is [VTaskPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java) and its [VTaskPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. A longer program: [VTaskPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VTaskPathExample.java).
~~~

---

## In use: pricing an order {#in-use}

The order service prices an order in euros. It needs two answers from other systems: the exchange rate, and the courier's quote for delivery. Each is a call that blocks and may throw an `IOException`, and neither needs the other.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:price_record}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:price}}
```

`Path.vtask` takes a `Callable`, so the call it wraps may throw a checked exception, and it puts the call on a `VTaskPath` without making it. `parZipWith` joins the two: when the path is run, the calls are made at the same time, each on a virtual thread, and the function is given both answers. The price takes as long as the slower service, not the two added together. `VTaskPathBookTest` holds this with two services that each wait for the other to have been asked. `ForPath.par`, on the page before this one, is the same join written as a comprehension.

`runSafe()` runs the path and holds the result as a `Try`: a `Success` with the value, or a `Failure` with the exception. Here `rates` answers 1.17, `down` is a rate service that cannot be reached, and the courier quotes 3.50 for an order worth 40.00:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:outcomes}}
```

The second run failed with the exception the rate service threw. `unsafeRun()` runs a path too, and gives the value itself or throws. It declares no checked exception, so for this `IOException` it throws a `VTaskExecutionException` with the original as its cause.

The third run is the same step with two guards:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:guarded}}
```

`handleError` gives the stored rate in place of a failure, so a rate service that is down no longer fails the price. `withTimeout` gives the courier a limit. A courier that does not answer in time fails the path with a `TimeoutException`. Here `stalled` is a courier that never answers:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBookTest.java:time_limit}}
```

~~~admonish note title="`OrderError` so far"
`NotFound`, `AlreadyShipped`, and `CheckoutError` with `PaymentDeclined` and `PaymentUnavailable`. This page adds none: a `VTaskPath` fails with an exception, not with a case of the service's error. [VResultPath](path_vresult.md), the next page, puts the two together.
~~~

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `VTaskPath` as it is. The starter runs it on a virtual thread and writes the value as the response body. A failure becomes an error response, HTTP 500 unless configured or the exception declares a status, and a path's own `TimeoutException` is such a failure. The starter's separate limit on the whole request, 30 seconds by default, answers HTTP 504.
~~~

~~~admonish tip title="You can ship now"
`Path.vtask` for each blocking call, `parZipWith` to run two at the same time, `handleError` for a fallback, `withTimeout` for a limit and `runSafe()` at the edge are enough to call other systems side by side. The rest of the page lists the other operations, then the fine print.
~~~

~~~admonish question title="Checkpoint: how many quotes?" id="check-vtaskpath-built-twice"
A method calls `price` twice, for the same order and the same courier, and keeps both paths. It then calls `runSafe()` on the first. How many times has the courier been asked for a quote?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-vtaskpath-built-twice-answer"
**Once.** Building a `VTaskPath` asks nobody anything, however many are built. Each run of a path makes its calls, so the one `runSafe()` is the one quote. `VTaskPathBookTest` holds this. Where this lives: [In use](#in-use).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBookTest.java:built_twice}}
```
~~~

~~~admonish question title="Checkpoint: runSafe or unsafeRun?" id="check-vtaskpath-run-methods"
The rate service throws an `IOException`. One caller runs the path with `runSafe()`, and another with `unsafeRun()`. What does each get?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-vtaskpath-run-methods-answer"
**`runSafe()` gives a `Failure` holding the `IOException`. `unsafeRun()` throws a `VTaskExecutionException` with the `IOException` as its cause.** `unsafeRun()` has to wrap a checked exception, and throws a `RuntimeException` as it is. `runSafe()` wraps nothing. `VTaskPathBookTest` holds both. Where this lives: [Running tasks](#running-tasks).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBookTest.java:run_methods}}
```
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.vtask`, `Path.vtaskPure`, `Path.vtaskFail`, `Path.vtaskExec`, `Path.vtaskPath` | make a `VTaskPath` from a call, a value, a failure, a `Runnable` or a `VTask` | [Creation](#creation) |
| `map`, `via`, `then`, `peek` | change the value, chain a step, run one after another, look at the value | [Core operations](#core-operations) |
| `parZipWith` | run two paths at the same time and join their results | [In use](#in-use) |
| `zipWith`, `zipWith3`, `race` | join two or three paths at the same time, or keep the first to succeed | [Par, Scope and Resource](#parallel-execution-with-par) |
| `runSafe`, `unsafeRun`, `runAsync` | run the path | [Running tasks](#running-tasks) |
| `handleError`, `handleErrorWith` | give a value, or another path, in place of a failure | [Error handling](#error-handling) |
| `withTimeout`, `timeout`, `detachOnCancel` | limit how long the work may take | [Timeouts](#timeouts) |
| `toTryPath`, `toIOPath`, `run` | move to another Path, or take the `VTask` out | [Converting between Path types](#converting-between-path-types) |

Each section's code runs in one program, so a value made in one section, such as `rate` or `unreachable`, is used in the next.

## Creation {#creation}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:creation}}
```

A `VTaskPath` always gives a value. `Path.vtaskPure(null)` throws at the call, and a callable or `map` function that returns null fails the path when it runs, naming that function. A step with nothing to return is `Path.vtaskExec`, which gives `Unit`. [A Task Always Gives a Value](../monads/vtask_monad.md#a-task-always-gives-a-value) sets out the rule every lazy type follows.

Like an `IOPath`, a `VTaskPath` defers execution: nothing happens until
you run the task, and `unsafeRun()` and `runSafe()` run it on the calling
thread. What differs is that its work may throw a checked exception, and
that `runAsync()`, `zipWith`, `Par` and `Scope` run tasks on virtual
threads, at the same time.

## Execution model {#execution-model}

Nothing runs until `unsafeRun()`, `runSafe()` or `runAsync()` is called, or until `toTryPath()`, which runs the task at once.

Virtual threads are managed by the JVM, not the operating system. Each
consumes only kilobytes of memory (versus megabytes for platform threads),
so you can spawn millions without exhausting resources.

## Core operations {#core-operations}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:core}}
```

## Running tasks {#running-tasks}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:running}}
```

~~~admonish note title="Which run method"
Prefer `runSafe()` for most use cases. It captures failures in a `Try`,
maintaining functional error handling throughout your codebase. Use `unsafeRun()`
at system boundaries where you need to interact with exception-based APIs.

`runSafe()`, `catching` and `handleError` see the exception the task threw,
a checked one included. An interrupt passes `catching` and `handleError`
without reaching their function. Only `unsafeRun()`, which cannot throw a checked
exception, wraps one in `VTaskExecutionException`.
~~~

## Error handling {#error-handling}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:errors}}
```

Neither sees an interrupt, so a cancelled request stays cancelled, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains.

## Converting between Path types {#converting-between-path-types}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vtask/VTaskPathBook.java:converting}}
```

A checked exception from the task reaches the `IOPath` from `toIOPath()` as thrown.
A `retryIf` predicate can match its type directly.

## VTaskPath vs IOPath {#vtaskpath-vs-iopath}

| Aspect | VTaskPath | IOPath |
|--------|-----------|--------|
| **Thread Model** | Caller's thread for `unsafeRun()`; virtual threads for `runAsync()`, `zipWith`, `Par` and `Scope` | Caller's thread |
| **Parallelism** | Built-in via `Par`, `Scope` | Manual composition |
| **`zipWith` Behaviour** | Parallel (uses `Par.map2`) | Sequential |
| **Structured Concurrency** | Yes, with `Scope` and `Resource` | No |
| **Async Support** | `runAsync()` returns `CompletableFuture` | No built-in async |
| **Resource Usage** | Kilobytes per task | N/A (single-threaded) |

**Choose VTaskPath when:**
- You need lightweight concurrency at scale
- You want structured concurrency with proper cancellation
- Simple blocking code is preferable to reactive complexity

**Choose IOPath when:**
- Single-threaded execution is sufficient
- You want explicit control over which thread runs the computation
- You're building a library that shouldn't impose thread choices

## Par, Scope and Resource {#parallel-execution-with-par}

`parZipWith` and `zipWith` are built on `Par`, which works on a plain `VTask`. On the path itself, `zipWith` does what `parZipWith` does, `zipWith3` joins three paths, and `race` keeps the first to succeed. For a list of tasks, or a group that needs more control, take the task out with `run()`, use the tool that fits, and put the result back with `Path.vtaskPath`:

- [Running tasks at the same time](../monads/vtask_monad.md#parallel-composition-with-par): `Par.zip`, `map2`, `all`, `traverse` and `race`, for a list of tasks or the first to succeed.
- [Structured Concurrency](../monads/vtask_scope.md): `Scope`, for a group of tasks with one time limit, or one that keeps every error.
- [Resource Management](../monads/vtask_resource.md): `Resource`, for a connection or a file that must be closed however the work ends.
- [Shared State](../monads/vtask_shared_state.md): `Ref` and `Promise`, and `memoize()`, which a `VTaskPath` has too.

## The fine print {#the-fine-print}

### Timeouts {#timeouts}

`timeout(duration)` fails the path with a `TimeoutException` when the work takes longer, as [In use](#in-use) shows. A `handleError` after it sees that exception like any other failure. Inside `parZipWith`, "the caller's own thread" in what follows is the virtual thread the join forked for that path. `withTimeout(duration)` is the same operation under the family-wide `with*` name, so resilience chains read uniformly across `IOPath`, `VTaskPath`, and `VResultPath`. Each combinator wraps everything chained before it, so chain them innermost first, as [The Correct Order](../resilience/combined.md#the-correct-order) explains. The breaker comes first and the timeout last:

<!-- verify -->
```java
VTaskPath<Data> guarded = Path.vtask(() -> fetchData())
    .withCircuitBreaker(serviceBreaker)
    .withRetry(RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(200))
        .retryOn(IOException.class))
    .withBulkhead(serviceBulkhead)
    .withTimeout(Duration.ofSeconds(2));
```

The breaker counts each attempt. The retry repeats only an `IOException`, so it stops at the first attempt the open circuit turns away. Every retry stops there unless its policy retries the rejection and waits with `delayFrom(RetryAfterHint::read)`. The timeout bounds the whole of it, waits included.

The computation runs on the caller's own thread, so it sees the caller's `ScopedValue` bindings and `ThreadLocal`s, such as the [request context](context_request.md) or a logging context. A shared timer interrupts it when the time runs out, and the `TimeoutException` arrives once it has stopped, so the computation is not left running. A computation that ignores interruption holds the failure back until it finishes, as in a [`Scope` with a `timeout`](../monads/vtask_scope.md#timing-a-scope-out). So does one blocked where an interrupt cannot reach it, such as in `CompletableFuture.join()`, `Lock.lock()` or a `synchronized` block. On a platform thread, such as a servlet container's worker without virtual threads, a blocking socket read is one of these, as a JDBC driver or `HttpURLConnection` makes: only a virtual thread's interrupt stops one. Run the caller on a virtual thread, give the client a read timeout, or detach the call, as the next example does.

To fail when the time runs out instead, put `detachOnCancel()` before the timeout. The computation is still interrupted, but nothing waits for it to stop:

<!-- verify -->
```java
VTaskPath<Data> onTime = Path.vtask(() -> fetchData())
    .detachOnCancel()
    .withTimeout(Duration.ofSeconds(2));
```

Put it inside the timeout: `withTimeout(d).detachOnCancel()` changes nothing for that timeout. A [circuit breaker](../resilience/circuit_breaker.md) guarding a call that can hang works the same way: protect the detached call, and the breaker counts it when its `callTimeout` runs out.

Detach only work whose leftovers are harmless, since it may still be running after the caller has moved on. A detached call runs on a thread of its own, so it sees neither the caller's `ScopedValue` bindings nor its plain `ThreadLocal`s, registered or not: bind or set again inside it what it reads. A cancelled detached call no longer counts against a bulkhead's limit, and each retry after a timeout can leave one more behind.

A `TimeoutException` thrown inside the computation is reported as the budget running out too, with that exception as its cause, where the budget's own has none. An interrupt of the caller reaches the computation directly, since both run on one thread. Once the computation stops, the timeout throws `InterruptedException`, unless the computation swallowed the interrupt and left no sign of it, or the time ran out first. The path's `unsafeRun()` reports it wrapped in `VTaskExecutionException`, and `runSafe()` holds the `InterruptedException` itself; each sets the interrupt status. To land the timeout as a typed `Left` instead of a failure, use [`VResultPath.withTimeout(duration, onTimeout)`](path_vresult.md#resilience). See [Resilience Patterns](../resilience/ch_intro.md) for the per-carrier availability table.

### Interrupts {#interrupts}

An interrupt is a request to stop, not a failure to recover from. `handleError`, `handleErrorWith` and `catching` do not see one, so a cancelled request stays cancelled: `runSafe()` gives a `Failure` holding the `InterruptedException`. [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains why.

---

~~~admonish info title="Hands-On Learning"
Practise VTaskPath composition in [TutorialVTaskPath.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/concurrency/TutorialVTaskPath.java) (9 exercises).
~~~

~~~admonish example title="Benchmarks"
VTaskPath has dedicated JMH benchmarks measuring wrapper overhead on top of raw VTask. Key expectations:

- **VTaskPath vs raw VTask:** 5-15% overhead (wrapper allocation plus delegation cost)
- **`let()` vs `from()`:** `let()` is ~20% faster as it avoids VTaskPath wrapping
- Wrapper overhead > 30% is a warning sign suggesting unnecessary allocation
- Comparison benchmarks against IOPath are also available

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskPathBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskPathVsIOPathBenchmark.*"
```
See [Benchmarks & Performance](../benchmarks.md) for full details, comparison benchmarks, and how to interpret results.
~~~

~~~admonish tip title="See Also"
- [VTask Monad](../monads/vtask_monad.md) - Underlying type with full API details
- [VResultPath](path_vresult.md) - The composition of this path with the typed-error half: `VTask<Either<E, A>>` as one railway
- [Structured Concurrency](../monads/vtask_scope.md) - Scope and ScopeJoiner for task coordination
- [Resource Management](../monads/vtask_resource.md) - Bracket pattern for safe resource handling
- [Shared State](../monads/vtask_shared_state.md) - `Ref`, `Promise` and `memoize()` for state that tasks share
- [IOPath](path_io.md) - The synchronous effect path, run on the calling thread
- [Composition Patterns](composition.md) - More composition techniques applicable to all Path types
- [Resilience Patterns](../resilience/ch_intro.md) - Retry, circuit breaker, bulkhead and saga
~~~

---

**Previous:** [ForPath Comprehension](forpath_comprehension.md)
**Next:** [VResultPath](path_vresult.md)
