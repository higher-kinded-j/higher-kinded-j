# Glossary: Concurrency & Resilience

~~~admonish info title="What This Page Covers"
- Virtual-thread concurrency, structured scopes, and resilience.
- Part of the [Glossary](../glossary.md); see it for the other categories.
~~~

## Bracket Pattern

**Definition:** A resource management pattern that guarantees cleanup by structuring code as three phases: acquire, use, and release. The release phase executes regardless of whether the use phase succeeds, fails, or is cancelled. Also known as RAII (Resource Acquisition Is Initialization) in C++.

**Structure:**
```
┌─────────────────────────────────────────────────────────────┐
│                    Bracket Pattern                          │
│                                                             │
│  acquire ─────► use ─────► release                          │
│     │            │            ↑                             │
│     │            │            │ (always executed)           │
│     │            └── success ─┘                             │
│     │            └── failure ─┘                             │
│     │            └── cancel ──┘                             │
│     │                                                       │
│  (may fail)   (may fail)   (guaranteed to run)              │
└─────────────────────────────────────────────────────────────┘
```

**Example:**
<!-- verify -->
```java
// Without bracket pattern: manual cleanup is error-prone
Result readManually() throws Exception {
    Connection conn = null;
    try {
        conn = dataSource.getConnection();
        return processData(conn);
    } finally {
        if (conn != null) {
            try { conn.close(); } catch (Exception e) { /* swallowed */ }
        }
    }
}

// With bracket pattern: cleanup is guaranteed
Resource<Connection> connResource = Resource.fromAutoCloseable(
    () -> dataSource.getConnection()
);

VTask<Result> result = connResource.use(conn ->
    VTask.of(() -> processData(conn))
);
// Connection is ALWAYS closed, even on exception or cancellation
```

**Benefits:**
- Eliminates resource leaks
- Cleanup code is colocated with acquisition
- Exception-safe by construction
- Composable: multiple resources release in reverse order (LIFO)

**Related:** [Resource](#resource-vtask), [RAII Pattern](https://en.wikipedia.org/wiki/Resource_acquisition_is_initialization)

---

## Bulkhead

**Definition:** A resilience pattern that caps how many callers may use a shared resource at once, so one slow dependency cannot exhaust all available capacity and sink otherwise-healthy work (named for a ship's watertight compartments). Implemented as semaphore-based concurrency limiting with configurable permits, fairness, and timeout behaviour, and applied as `withBulkhead` in the resilience vocabulary.

**Related:** [Bulkhead](../resilience/bulkhead.md), [Resilience Combinators](#resilience-combinators), [Circuit Breaker](#circuit-breaker)

---

## Circuit Breaker

**Definition:** A resilience pattern that remembers recent failures and stops calling a dependency that is clearly down, so a system does not waste effort on doomed requests whilst a service recovers. It is a state machine across three states: **closed** (calls flow), **open** (calls are rejected immediately once failures cross a threshold), and **half-open** (after a timeout, a few probes are let through, one by default, and other calls are still rejected). Enough probe successes close the breaker, and a failure re-opens it. Applied as `withCircuitBreaker` in the resilience vocabulary.

**Related:** [Circuit Breaker](../resilience/circuit_breaker.md), [Resilience Combinators](#resilience-combinators), [Bulkhead](#bulkhead)

---

## Memoise (VTask)

**Definition:** `VTask.memoize()` gives a task that makes a cache, and from it a task whose runs share one result. The first run runs the original task, runs that start meanwhile wait for it, and later runs give its value. Making the cache is itself an effect, so each run of a program gets its own. A failure is not cached, and the next run tries again.

**Related:** [Promise (VTask)](#promise-vtask), [Ref (VTask)](#ref-vtask), [Shared State](../monads/vtask_shared_state.md#running-a-task-once-with-memoize), [LazyPath](effect-paths.md#lazypath)

---

## Promise (VTask)

**Definition:** A cell that is completed once and read many times, for handing a value from one task to others running at the same time. `complete(value)` gives `true` when it set the value and `false` when another completion got there first. `get()` waits until a value arrives, parking a virtual thread or blocking a platform one, and stops when the thread is interrupted.

**Methods:**
| Method | Use Case |
|--------|----------|
| `create()`, `unsafeCreate()` | Make a `Promise` when a task runs, or at once for a `final` field |
| `complete(value)` | Set the value, if nothing has |
| `get()`, `tryGet()` | Wait for the value, or give it as a `Maybe` without waiting |

**Related:** [Ref (VTask)](#ref-vtask), [Memoise (VTask)](#memoise-vtask), [Shared State](../monads/vtask_shared_state.md#handing-a-value-over-with-promise)

---

## Ref (VTask)

**Definition:** A mutable cell shared by tasks running at the same time, whose reads and writes are themselves `VTask`s, so nothing happens until the program runs. Each update is atomic, and no update is lost under contention. An update's function may run more than once when another task writes first, so it must be pure, and the value should be immutable. `Ref.of` makes the cell as an effect, and `Ref.unsafeCreate` makes it at once, for a `final` field.

**Methods:**
| Method | Use Case |
|--------|----------|
| `get()`, `set(value)`, `getAndSet(value)` | Read the cell, write it, or both in one step |
| `update(f)`, `updateAndGet(f)`, `getAndUpdate(f)` | Apply a pure function atomically |
| `modify(f)` | Store a new value and give a result worked out from the old one |

**Related:** [Promise (VTask)](#promise-vtask), [Memoise (VTask)](#memoise-vtask), [Shared State](../monads/vtask_shared_state.md#a-count-kept-by-many-tasks)

---

## Resilience Combinators

**Definition:** A single `with*` vocabulary for wrapping a computation in a resilience policy: `withCircuitBreaker`, `withRetry`, `withBulkhead` and `withTimeout`, available across the Path family. On the lazy carriers (`IOPath`, `VTaskPath`, [VResultPath](effect-paths.md#vresultpath)) they chain as instance methods; on the eager `EitherPath` the same combinators are static, taking the step as a `Supplier`, because resilience wraps a *computation* and an eager path has already run.

**Railway-aware:** on the typed-error carriers a business `Left` is a value, never retried and never counted as a circuit-breaker failure. Typed overloads opt selected transient errors into retry and land timeouts or rejections as `Left`s rather than thrown exceptions, so resilience never swallows a domain outcome.

**Related:** [Resilience Patterns](../resilience/ch_intro.md), [Retry](#retry), [Circuit Breaker](#circuit-breaker), [Bulkhead](#bulkhead), [Path](effect-paths.md#path), [VResultPath](effect-paths.md#vresultpath)

---

## Resource (VTask)

**Definition:** A type in Higher-Kinded-J that implements the bracket pattern for safe resource management in VTask computations. Resources encapsulate acquisition and release logic, guaranteeing cleanup even when computations fail or are cancelled. Each use acquires its own resource, so one `Resource` can be used many times, nested or at once.

**Factory Methods:**
| Method | Use Case |
|--------|----------|
| `fromAutoCloseable(supplier)` | Wrap Java `AutoCloseable` types |
| `make(acquire, release)` | Custom acquisition and release logic |
| `pure(value)` | Wrap a value with no cleanup needed |

**Composition Methods:**
| Method | Description |
|--------|-------------|
| `map(f)` | Transform the resource value |
| `flatMap(f)` | Chain dependent resources |
| `and(other)` | Combine two resources (releases in LIFO order) |
| `and(r2, r3)` | Combine three resources |
| `withFinalizer(action)` | Add cleanup that runs after release |
| `onFailure(action)` | Add cleanup that runs before release when the use fails |

**Example:**
<!-- verify -->
```java
import org.higherkindedj.hkt.vtask.Resource;

// Create from AutoCloseable
Resource<Connection> conn = Resource.fromAutoCloseable(
    () -> dataSource.getConnection()
);

// Use the resource
VTask<List<User>> users = conn.use(c ->
    VTask.of(() -> userDao.findAll(c))
);

// Compose multiple resources
// A PreparedStatement is AutoCloseable, and its close() throws, which a Consumer cannot
Resource<PreparedStatement> stmt = conn.flatMap(c ->
    Resource.fromAutoCloseable(() -> c.prepareStatement(sql))
);

// Combine independent resources (LIFO release order)
Resource<Tuple2<Connection, FileChannel>> combined =
    conn.and(fileChannel);
// fileChannel released first, then conn

// Add finalizer for logging/metrics
Resource<Lock> lock = Resource.make(
    () -> { rwLock.lock(); return rwLock; },
    Lock::unlock
).withFinalizer(() -> metrics.recordLockRelease());
```

**Related:** [Bracket Pattern](#bracket-pattern), [Scope](#scope), [Resource Documentation](../monads/vtask_resource.md)

---

## Retry

**Definition:** A resilience pattern that runs a failed operation again after a short wait, on the belief that transient failures (a network blip, a database failover) will clear if given time. A `RetryPolicy` sets how many attempts to make, how long to wait between them (fixed, linear, or exponential backoff, optionally with jitter), and which failures are worth retrying. The failure can name its own wait instead, such as a server's `Retry-After`. Applied as `withRetry` in the resilience vocabulary. On the typed-error carriers a business `Left` is a value, not a failure, so it is never retried.

**Related:** [Retry](../resilience/retry.md), [Resilience Combinators](#resilience-combinators), [Circuit Breaker](#circuit-breaker)

---

## Saga

**Definition:** A resilience pattern for a business operation that spans several steps or services, where each step succeeds on its own but the whole only counts if every step completes. Each forward step is paired with a compensating action that undoes it (refund the payment, release the stock). If a later step fails, the compensations of the steps already completed run in reverse order, newest first, to restore a consistent state. Built with `Saga.of` or `SagaBuilder`. Unlike [Resource (VTask)](#resource-vtask), whose cleanup is a fixed infrastructure action, a saga's compensation is business logic that depends on what its step produced.

**Related:** [Saga](../resilience/saga.md), [Resilience Combinators](#resilience-combinators), [Resource (VTask)](#resource-vtask)

---

## Scope

**Definition:** A fluent builder for structured concurrent computations in Higher-Kinded-J. Scope adds functional result handling to structured concurrency, providing factory methods for common joining strategies. The `VTask` from `join()` can run any number of times, and each run joins only its own subtasks.

**Factory Methods:**
| Method | Behaviour |
|--------|-----------|
| `allSucceed()` | Wait for all tasks; fail on first failure |
| `anySucceed()` | Return first success; cancel others |
| `firstComplete()` | Return first result (success or failure); cancel others |
| `accumulating(mapper)` | Collect all errors using `Validated` |
| `withJoiner(joiner)` | Use a `ScopeJoiner` built elsewhere |

**Example:**
<!-- verify -->
```java
import org.higherkindedj.hkt.vtask.Scope;

// All-succeed: parallel fetches that must all complete
VTask<List<UserData>> userData = Scope.<UserData>allSucceed()
    .fork(VTask.of(() -> fetchPermissions(userId)))
    .fork(VTask.of(() -> fetchProfile(userId)))
    .timeout(Duration.ofSeconds(5))
    .join();

// Any-succeed: racing redundant requests
VTask<Package> download = Scope.<Package>anySucceed()
    .fork(VTask.of(() -> fetchFrom(mirror1)))
    .fork(VTask.of(() -> fetchFrom(mirror2)))
    .join();

// Safe result handling
VTask<Try<List<String>>> safe = Scope.<String>allSucceed()
    .fork(task1())
    .fork(task2())
    .joinSafe();  // Returns Try instead of throwing
```

**Related:** [ScopeJoiner](#scopejoiner), [Structured Concurrency](#structured-concurrency), [Scope Documentation](../monads/vtask_scope.md)

---

## ScopeJoiner

**Definition:** A reusable joining policy. A `Scope` takes one to decide how its subtasks' results combine, and `joiner()` builds a new joiner from it for each scope.

**Available Joiners:**
| Joiner | Result Type | Behaviour |
|--------|-------------|-----------|
| `allSucceed()` | `List<T>` | Collect all successful results |
| `anySucceed()` | `T` | First successful result |
| `firstComplete()` | `T` | First result regardless of outcome; cancels the rest |
| `accumulating(mapper)` | `Validated<List<E>, List<T>>` | Collect all errors and successes |

**Example:**
<!-- verify -->
```java
import org.higherkindedj.hkt.vtask.ScopeJoiner;

// Create joiners directly
ScopeJoiner<String, List<String>> allSucceed = ScopeJoiner.allSucceed();
ScopeJoiner<String, Validated<List<AppError>, List<String>>> accum =
    ScopeJoiner.accumulating(AppError::from);

// Use with Scope
VTask<List<String>> result = Scope.withJoiner(allSucceed)
    .fork(task1())
    .fork(task2())
    .join();
```

Each call to `joiner()` returns a new joiner, so one `ScopeJoiner` can serve any number of scopes. On JDK 25 with `--enable-preview`, the opt-in `hkj-structured-jdk25` module's `StructuredJoiners.of(allSucceed)` gives a `StructuredTaskScope.Joiner` for a scope you open yourself.

**Related:** [Scope](#scope), [Validated](data-effects.md#validated), [ScopeJoiner Documentation](../monads/vtask_scope.md)

---

## Structured Concurrency

**Definition:** A programming paradigm where concurrent tasks are organised hierarchically, with child tasks bounded by the lifetime of their parent scope. When a scope completes (successfully or via cancellation), all its child tasks are guaranteed to have completed or been cancelled.

**Key Principles:**
1. **Hierarchy:** Tasks form a tree structure; children cannot outlive parents
2. **Cancellation propagation:** Cancelling a scope cancels all its subtasks
3. **Error propagation:** Failures in subtasks propagate to the parent scope
4. **Clean shutdown:** Resources are released in reverse order of acquisition

**Example:**
<!-- verify -->
```java
// All three fetches are bounded by this scope
VTask<List<UserData>> results = Scope.<UserData>allSucceed()
    .fork(VTask.of(() -> fetchUser(id)))
    .fork(VTask.of(() -> fetchProfile(id)))
    .fork(VTask.of(() -> fetchPreferences(id)))
    .timeout(Duration.ofSeconds(5))
    .join();

// If any task fails or times out:
// - Other tasks are cancelled
// - Resources are cleaned up
// - the failure, or a TimeoutException, reaches the caller
```

**Contrast with Unstructured Concurrency:**
<!-- verify -->
```java
// Unstructured: tasks can outlive their creator
ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
Future<Result> futureA = executor.submit(taskA::run);
Future<Result> futureB = executor.submit(taskB::run);
// If we return early, tasks may still be running!
```

The same two tasks, run the structured way instead:

<!-- verify -->
```java
// Structured: tasks are bounded by scope
List<Result> results = Scope.<Result>allSucceed()
    .fork(taskA)
    .fork(taskB)
    .join()   // builds a VTask: nothing has run yet
    .run();   // forks both tasks and waits for them
// Guaranteed: both tasks have completed by the next line
```

**No preview feature needed:** `Scope` and `ScopeJoiner` run on virtual threads through Higher-Kinded-J's own engine. Java's structured concurrency API (JEP 505/525) is in preview; the opt-in [`hkj-structured-jdk25` module](../tooling/preview_engine.md) runs them on it, on JDK 25 with `--enable-preview`.

**Related:** [Scope](#scope), [ScopeJoiner](#scopejoiner), [Virtual Thread](#virtual-thread)

---

## Virtual Thread

**Definition:** A lightweight thread managed by the JVM rather than the operating system. Introduced in Java 21 (Project Loom), virtual threads consume only kilobytes of memory compared to megabytes for platform threads, enabling millions of concurrent tasks without exhausting system resources.

**Key Characteristics:**
- Managed by JVM, not OS
- Extremely lightweight (kilobytes vs megabytes)
- Blocking operations automatically yield the carrier thread
- No need for reactive/async programming patterns
- Write simple blocking code that scales

**Example:**
<!-- verify -->
```java
// VTask runs on the calling thread, or on a virtual thread with runAsync, Par or Scope
VTask<String> task = VTask.of(() -> {
    // Run on a virtual thread, this blocking call doesn't hold a platform thread
    return httpClient.get("https://api.example.com/data");
});

// Spawn millions of concurrent tasks
List<VTask<Result>> tasks = ids.stream()
    .map(id -> VTask.of(() -> processId(id)))
    .toList();
```

**Why It Matters:** Virtual threads eliminate the traditional trade-off between simple blocking code and scalable concurrency. You can write straightforward sequential code whilst the JVM handles efficient multiplexing across a small pool of carrier threads.

**Related:** [VTask](../monads/vtask_monad.md), [Structured Concurrency](#structured-concurrency)

---

**Previous:** [Optics & Mapping](optics.md)
**Next:** [Release History](../release-history.md)
