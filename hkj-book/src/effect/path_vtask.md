# VTaskPath

`VTaskPath<A>` wraps `VTask<A>` for **virtual thread-based concurrency**.
It brings the lightweight threading of Project Loom to the Effect Path API,
letting you write simple blocking code that scales to millions of concurrent
operations.

> *"The perfect is the enemy of the good."*
>
> — Voltaire, *Dictionnaire philosophique*

Java's reactive libraries pursued a kind of perfection: maximum throughput, minimal thread usage, non-blocking from end to end. The result was powerful but demanding; developers needed to master publishers, subscribers, backpressure, and schedulers before writing their first concurrent operation. The perfect abstraction for performance became the enemy of good code that anyone could read and maintain.

Virtual threads offer a different bargain. Rather than perfecting the abstraction, they changed the underlying economics. When threads cost almost nothing, simple blocking code performs well enough for most applications. VTaskPath embraces this pragmatism: it provides a fluent, composable API for concurrent operations without requiring you to abandon familiar patterns. Good code that works is better than perfect code that mystifies.

~~~admonish info title="What You'll Learn"
- Creating VTaskPath instances via the Path factory
- Composing concurrent operations with familiar `map` and `via` patterns
- Error handling and recovery strategies
- Timeout management for long-running operations
- Parallel execution with the `Par` utilities
- Advanced structured concurrency with `Scope` and `Resource`
- When to choose VTaskPath over IOPath
~~~

~~~admonish title="Hands On Practice"
[TutorialVTaskPath.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/concurrency/TutorialVTaskPath.java)
~~~

~~~admonish example title="See Example Code"
[VTaskPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VTaskPathExample.java)
~~~

---

## Creation

<!-- verify -->
```java
// From a computation (the primary pattern)
VTaskPath<String> fetchData = Path.vtask(() -> httpClient.get(url));

// Pure value (no computation)
VTaskPath<Integer> pure = Path.vtaskPure(42);

// Immediate failure
VTaskPath<String> failed = Path.vtaskFail(new IOException("Network error"));

// From a Runnable (returns Unit)
VTaskPath<Unit> logAction = Path.vtaskExec(() -> logger.info("Starting..."));

// From an existing VTask
VTaskPath<Config> config = Path.vtaskPath(existingVTask);
```

A `VTaskPath` always gives a value. `Path.vtaskPure(null)` throws at the call, and a callable or `map` function that returns null fails the path when it runs, naming that function. A step with nothing to return is `Path.vtaskExec`, which gives `Unit`. [A Task Always Gives a Value](../monads/vtask_monad.md#a-task-always-gives-a-value) sets out the rule every lazy type follows.

Like an `IOPath`, a `VTaskPath` defers execution: nothing happens until
you run the task, and `unsafeRun()` and `runSafe()` run it on the calling
thread. What differs is that its work may throw a checked exception, and
that `runAsync()`, `zipWith`, `Par` and `Scope` run tasks on virtual
threads, at the same time.

---

## Execution Model

```
┌─────────────────────────────────────────────────────────────────┐
│                      VTaskPath<A>                               │
│                                                                 │
│  ┌──────────┐   ┌──────────┐   ┌──────────┐   ┌─────────────┐   │
│  │ describe │ → │  compose │ → │ transform│ → │   execute   │   │
│  │  effect  │   │  effects │   │  results │   │  when you   │   │
│  │          │   │          │   │          │   │   run it    │   │
│  └──────────┘   └──────────┘   └──────────┘   └─────────────┘   │
│                                                                 │
│ Nothing runs until unsafeRun(), runSafe() or runAsync(), or     │
│ until toTryPath(), which runs the task at once                  │
└─────────────────────────────────────────────────────────────────┘
```

Virtual threads are managed by the JVM, not the operating system. Each
consumes only kilobytes of memory (versus megabytes for platform threads),
so you can spawn millions without exhausting resources.

---

## Core Operations

<!-- verify -->
```java
VTaskPath<String> greeting = Path.vtaskPure("Hello");

// Transform with map
VTaskPath<Integer> length = greeting.map(String::length);

// Chain with via
VTaskPath<String> result = greeting
    .map(String::toUpperCase)
    .via(s -> Path.vtask(() -> enrichWithTimestamp(s)))
    .map(s -> s + "!");

// Sequence, discarding first result
VTaskPath<Unit> setup = Path.vtaskExec(() -> initResources());
VTaskPath<Data> withSetup = setup.then(() -> Path.vtask(() -> loadData()));

// Debug with peek
VTaskPath<Integer> debugged = Path.vtaskPure(42)
    .peek(v -> System.out.println("Before: " + v))
    .map(v -> v * 2)
    .peek(v -> System.out.println("After: " + v));
```

---

## Running Tasks

VTaskPath provides three execution methods:

<!-- verify -->
```java
VTaskPath<Integer> task = Path.vtask(() -> compute());

// 1. unsafeRun() - Blocks, may throw
//    Checked exceptions are wrapped in VTaskExecutionException;
//    RuntimeException and Error are thrown directly.
try {
    Integer result = task.unsafeRun();
} catch (VTaskExecutionException e) {
    // Checked exception wrapped: original available via e.getCause()
    handleError(e.getCause());
} catch (RuntimeException e) {
    handleError(e);
}

// 2. runSafe() - Returns Try<A> for functional error handling
Try<Integer> tryResult = task.runSafe();
tryResult.match(
    value -> System.out.println("Success: " + value),
    error -> System.err.println("Failure: " + error.getMessage())
);

// 3. runAsync() - Returns CompletableFuture<A> for async composition
CompletableFuture<Integer> future = task.runAsync();
future.thenAccept(value -> System.out.println("Async result: " + value));
```

~~~admonish note title="Execution Guidance"
Prefer `runSafe()` for most use cases. It captures failures in a `Try`,
maintaining functional error handling throughout your codebase. Use `unsafeRun()`
at system boundaries where you need to interact with exception-based APIs.

`runSafe()`, `catching` and `handleError` see the exception the task threw,
a checked one included. An interrupt passes `catching` and `handleError`
without reaching their function. Only `unsafeRun()`, which cannot throw a checked
exception, wraps one in `VTaskExecutionException`.
~~~

---

## Error Handling

<!-- verify -->
```java
VTaskPath<Config> loadConfig = Path.vtask(() -> configService.load());

// handleError: Transform failure to success value
VTaskPath<Config> withDefault = loadConfig
    .handleError(error -> Config.defaults());

// handleErrorWith: Transform failure to another VTaskPath
VTaskPath<Config> withFallback = loadConfig
    .handleErrorWith(error -> Path.vtask(() -> loadFallbackConfig()));
```

Neither sees an interrupt, so a cancelled request stays cancelled, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains.

### Fallback Chains

Build resilient services with cascading fallbacks:

<!-- verify -->
```java
VTaskPath<Config> resilientConfig =
    Path.vtask(() -> loadFromPrimarySource())
        .handleErrorWith(e -> Path.vtask(() -> loadFromSecondarySource()))
        .handleErrorWith(e -> Path.vtask(() -> loadFromCache()))
        .handleError(e -> Config.defaults());
```

---

## Timeouts

Prevent runaway operations with timeouts:

<!-- verify -->
```java
VTaskPath<Data> slowOperation = Path.vtask(() -> {
    Thread.sleep(5000);
    return fetchData();
});

VTaskPath<Data> withTimeout = slowOperation.timeout(Duration.ofSeconds(2));

Try<Data> result = withTimeout.runSafe();
// result.isFailure() == true (TimeoutException)
```

`withTimeout(duration)` is the same operation under the family-wide `with*` name, so resilience chains read uniformly across `IOPath`, `VTaskPath`, and `VResultPath`. Each combinator wraps everything chained before it, so chain them innermost first, as [The Correct Order](../resilience/combined.md#the-correct-order) explains. The breaker comes first and the timeout last:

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

---

## Parallel Execution with Par

The `Par` utility provides combinators for running VTasks concurrently:

```
┌───────────────────────────────────────────────────────────────┐
│                       Par Combinators                         │
│                                                               │
│  ┌──────────┐   ┌──────────┐   ┌──────────┐   ┌──────────┐    │
│  │   zip    │   │   map2   │   │   all    │   │   race   │    │
│  │  (A, B)  │   │ (A,B)→R  │   │ [A]→[A]  │   │ first A  │    │
│  └──────────┘   └──────────┘   └──────────┘   └──────────┘    │
│                                                               │
│  Each forks virtual threads that start and end together       │
└───────────────────────────────────────────────────────────────┘
```

<!-- verify -->
```java
import org.higherkindedj.hkt.vtask.Par;

// zip: Combine two tasks into a tuple
VTask<String> userTask = VTask.of(() -> fetchUser(id));
VTask<String> profileTask = VTask.of(() -> fetchProfile(id));
VTask<Par.Tuple2<String, String>> both = Par.zip(userTask, profileTask);
// Both execute in parallel

// map2: Combine two tasks with a function
VTask<UserProfile> combined = Par.map2(
    userTask,
    profileTask,
    (user, profile) -> new UserProfile(user, profile)
);

// all: Execute a list of tasks in parallel
List<VTask<Integer>> tasks = List.of(
    VTask.of(() -> compute(1)),
    VTask.of(() -> compute(2)),
    VTask.of(() -> compute(3))
);
VTask<List<Integer>> allResults = Par.all(tasks);

// race: Return first successful result
VTask<String> fastest = Par.race(List.of(
    VTask.of(() -> fetchFromServerA()),
    VTask.of(() -> fetchFromServerB())
));
```

~~~admonish tip title="Structured Concurrency"
Par combinators fork their tasks inside one scope. If any task
fails, sibling tasks are cancelled automatically. This prevents resource
leaks and ensures clean shutdown semantics.
~~~

---

## Scope and Resource

For advanced structured concurrency patterns, use `Scope` and `Resource` directly with VTask:

<!-- verify -->
```java
import org.higherkindedj.hkt.vtask.Scope;
import org.higherkindedj.hkt.vtask.Resource;

// Scope: fluent builder for structured concurrency
VTask<List<String>> results = Scope.<String>allSucceed()
    .fork(VTask.of(() -> fetchUserData(id)))
    .fork(VTask.of(() -> fetchUserProfile(id)))
    .timeout(Duration.ofSeconds(5))
    .join();

// Error accumulation with Validated
VTask<Validated<List<AppError>, List<String>>> validation =
    Scope.<AppError, String>accumulating(AppError::from)
        .fork(validateField1())
        .fork(validateField2())
        .join();

// Resource: bracket pattern for safe resource management
Resource<Connection> conn = Resource.fromAutoCloseable(
    () -> dataSource.getConnection()
);

VTask<List<User>> users = conn.use(c ->
    VTask.of(() -> userDao.findAll(c))
);
```

~~~admonish tip title="See Also"
For Scope, ScopeJoiner, Resource, and the shared state that `Ref`, `Promise` and `memoize()` give, see:
- [Structured Concurrency](../monads/vtask_scope.md) - Scope and ScopeJoiner
- [Resource Management](../monads/vtask_resource.md) - Bracket pattern
- [Shared State](../monads/vtask_shared_state.md) - `Ref` and `Promise`, and `memoize()`, which a `VTaskPath` has too
~~~

---

## Converting Between Path Types

<!-- verify -->
```java
// VTaskPath to TryPath (executes immediately)
VTaskPath<Data> vtask = Path.vtask(() -> fetchData());
TryPath<Data> tryResult = vtask.toTryPath();

// VTaskPath to IOPath (preserves laziness)
IOPath<Data> io = vtask.toIOPath();

// From underlying VTask
VTask<Data> underlying = vtask.run();
VTaskPath<String> backToPath = Path.vtaskPath(VTask.succeed("restored"));
```

---

## VTaskPath vs IOPath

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

---

## Real-World Example

<!-- verify -->
```java
// Parallel service aggregation with timeout and fallback
VTaskPath<Dashboard> loadDashboard(UserId userId) {
    VTask<User> userTask = VTask.of(() -> userService.get(userId));
    VTask<List<Order>> ordersTask = VTask.of(() -> orderService.recent(userId));
    VTask<Analytics> analyticsTask = VTask.of(() -> analyticsService.get(userId));

    return Path.vtaskPath(
        Par.map3(
            userTask,
            ordersTask,
            analyticsTask,
            Dashboard::new
        )
    )
    .timeout(Duration.ofSeconds(5))
    .handleError(e -> Dashboard.empty());
}

// Usage
Try<Dashboard> dashboard = loadDashboard(userId).runSafe();
```

`handleError` gives the empty dashboard when the five seconds run out or a service fails. When the thread running it is interrupted, as when a request is cancelled, the interrupt passes through `handleError`, and `runSafe()` gives a `Failure` holding the `InterruptedException`.

---

~~~admonish info title="Key Takeaways"
* **Virtual Threads:** `runAsync()`, `zipWith`, `Par` and `Scope` run tasks on lightweight JVM-managed threads, enabling millions of concurrent tasks; `unsafeRun()` and `runSafe()` use the calling thread
* **Laziness:** Nothing runs until you call `unsafeRun()`, `runSafe()` or `runAsync()`, or convert the path with `toTryPath()`, which runs it at once
* **Composition:** Use `map` for transformations, `via` for dependent chains, and `Par` combinators for parallel execution
* **Scope:** Use `Scope` for flexible structured concurrency with `allSucceed`, `anySucceed`, `firstComplete`, or `accumulating` joiners
* **Resource:** Use `Resource` for bracket-pattern resource management with guaranteed cleanup
* **Error Handling:** Prefer `runSafe()` to capture failures in `Try`; use `handleError` and `handleErrorWith` for graceful fallbacks
* **Pragmatism:** Write simple blocking code that composes naturally; let virtual threads handle the scalability
~~~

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
- [Patterns and Recipes](patterns.md) - Resilience and resource patterns
~~~

---

**Previous:** [ForPath Traverse](forpath_traverse.md)
**Next:** [VResultPath](path_vresult.md)
