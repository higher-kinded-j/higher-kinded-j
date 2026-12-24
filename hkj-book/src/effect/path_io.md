# IOPath

`IOPath<A>` wraps `IO<A>` for **deferred** side-effectful computations.
Nothing happens until you explicitly run it, as with `VTaskPath` and the other deferred Paths.

> *"Buy the ticket, take the ride... and if it occasionally gets a little
> heavier than what you had in mind, well... maybe chalk it up to forced
> consciousness expansion."*
>
> — Hunter S. Thompson, *Fear and Loathing in Las Vegas*

Thompson's advice applies here. When you call `unsafeRun()`, you've bought
the ticket. The effects will happen. There's no going back. Until that moment,
an `IOPath` is just a description: a plan you haven't committed to yet.

~~~admonish info title="What You'll Learn"
- Creating IOPath instances
- Deferred execution model
- Error handling patterns
- Resource management (bracket, withResource)
- Parallel execution
- When to use (and when not to)
~~~

---

## Creation {#creation}

<!-- verify -->
```java
// Pure value (no effects)
IOPath<Integer> pure = Path.ioPure(42);

// Read the file only when the path runs.
IOPath<String> readFile = Path.ioCallable(() -> Files.readString(Paths.get("data.txt")));

// From existing IO
IOPath<Connection> conn = Path.ioPath(databaseIO);
```

Use `Path.ioCallable` for a call that can throw a checked exception. Each run calls it again.
On its own, `IO.fromCallable` passes the original exception through without a wrapper.
The unsafe runner does not declare it, so use `runSafe()` to capture it in a `Try`
or `handleError` to supply a fallback.

Steps such as `withCircuitBreaker` and `withTimeout` in [Resilience](#resilience)
and `parZipWith` and `race` in [Parallel Execution](#parallel-execution) wrap a
checked exception in `VTaskExecutionException`. A retry after one of these steps
must match the cause, for example `retryIf(e -> e.getCause() instanceof IOException)`.
If `withRetry` itself declines to retry a checked exception, `handleError` receives
a `RuntimeException` with that exception as its cause.

An `IOPath` always gives a value. `Path.ioPure(null)` throws at the call, and a supplier or `map` function that returns null fails the path when it runs, naming that function. A step with nothing to return is `Path.ioRunnable`, which gives `Unit`. [A Task Always Gives a Value](../monads/vtask_monad.md#a-task-always-gives-a-value) sets out the rule every lazy type follows.

~~~admonish tip title="A computation that throws"
`Path.vtask` takes a `Callable`, so a throwing computation goes in as it stands:
`Path.vtask(() -> Files.readString(path))`. See [VTaskPath](path_vtask.md).
~~~

---

## Core Operations (All Deferred)

<!-- verify -->
```java
IOPath<String> content = Path.io(() -> fetchFromApi(url));

// Transform (deferred)
IOPath<Data> data = content.map(this::parse);

// Chain (deferred)
IOPath<Result> result = content.via(c -> Path.io(() -> process(c)));

// Combine (deferred)
IOPath<String> header = Path.io(() -> readHeader());
IOPath<String> body = Path.io(() -> readBody());
IOPath<String> combined = header.zipWith(body, (h, b) -> h + "\n" + b);

// Sequence (discarding first result)
IOPath<Unit> setup = Path.ioRunnable(() -> log("Starting..."));
IOPath<Data> withSetup = setup.then(() -> Path.io(() -> loadData()));
```

---

## Execution: Buying the Ticket

<!-- verify -->
```java
IOPath<String> io = Path.io(() -> fetchData());

// Execute (may throw)
String value = io.unsafeRun();

// Execute safely (captures exceptions)
Try<String> captured = io.runSafe();

// Convert to TryPath (executes immediately)
TryPath<String> tryPath = io.toTryPath();
```

The naming is deliberate. `unsafeRun` warns you: referential transparency
ends here. Side effects are about to happen. Call it at the boundaries of
your system (in your `main` method, your HTTP handler, your message consumer),
not scattered throughout your business logic.

---

## Error Handling

<!-- verify -->
```java
// Recover with a value; this catches an Error too
IOPath<Config> orDefaults = Path.io(() -> loadConfig())
    .handleError(ex -> {
        log("config failed: " + ex);
        return Config.defaults();
    });

// Recover with another effect, which runs only when the first fails
IOPath<Config> withBackup = Path.io(() -> loadConfig())
    .handleErrorWith(ex -> Path.io(() -> loadBackupConfig()));

// Run cleanup whatever the outcome; a failure stays a failure
IOPath<Config> withCleanup = Path.io(() -> loadConfig())
    .guarantee(() -> releaseResources());
```

`handleError` gives a value for every failure, so a `handleErrorWith` after it sees only a failure of the recovery function itself. `guarantee` combines with either, and its cleanup still runs when chained after one.

---

## Resource Management

### bracket

The `bracket` pattern ensures resources are properly released:

<!-- verify -->
```java
IOPath<Report> report = IOPath.bracket(
    () -> pool.borrow(),           // acquire
    conn -> conn.query(sql),       // use
    conn -> pool.release(conn)     // release
);
```

### withResource

`withResource` closes an `AutoCloseable` resource after use. The open can
throw a checked exception.

<!-- verify -->
```java
IOPath<List<String>> lines = IOPath.withResource(
    () -> Files.newBufferedReader(Paths.get("data.txt")),
    reader -> reader.lines().toList()
);
```

`bracket`, `bracketIO`, `withResource` and `withResourceIO` take a `Callable`
to acquire the resource. A failure to open it reaches `runSafe()` as the
original exception. Open one resource per acquire and put any work that
can fail after the open in the use function.

`bracketIO` and `withResourceIO` take a use function that returns an `IOPath`.
Use `Path.ioCallable` for a checked call there. A custom release in `bracket`
or `bracketIO` takes a `Consumer`. To release a resource with a checked
`IOException`, for example, wrap it in an `UncheckedIOException`.
[The bracket Pattern](advanced_topics.md#the-bracket-pattern) explains which
exception is reported when release fails.

---

## Parallel Execution

<!-- verify -->
```java
IOPath<String> fetchA = Path.io(() -> callServiceA());
IOPath<String> fetchB = Path.io(() -> callServiceB());

// Run in parallel, combine results
IOPath<String> combined = fetchA.parZipWith(fetchB, (a, b) -> a + b);

// Race: the first to succeed wins
IOPath<String> fastest = fetchA.race(fetchB);

// Run many in parallel
List<IOPath<String>> ios = List.of(io1, io2, io3);
IOPath<List<String>> all = PathOps.parSequenceIO(ios);
```

---

## Resilience

The full `with*` vocabulary chains directly on the path (circuit breaker, retry, bulkhead and time budget), all lazy until `unsafeRun()`. Each combinator wraps everything chained before it, so chain them innermost first, as [The Correct Order](../resilience/combined.md#the-correct-order) explains:

<!-- verify -->
```java
IOPath<String> resilient = Path.io(() -> callFlakyService())
    .withCircuitBreaker(serviceBreaker)                      // shared breaker per dependency
    .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(50))   // repeats an I/O failure only,
        .retryOn(UncheckedIOException.class))                // and stops at an open circuit
    .withBulkhead(serviceBulkhead)                           // cap concurrent callers
    .withTimeout(Duration.ofSeconds(2));                     // bounds it all, waits included
```

`retryOn` matches the class thrown, not its cause. A `Path.io` supplier cannot throw a checked `IOException`, so name the unchecked exception your client throws, here `UncheckedIOException`.
For `Path.ioCallable` after a circuit breaker, see [Creation](#creation) for how to match the cause.

`retry(maxAttempts, initialDelay)` is shorthand for `withRetry` with exponential backoff and jitter from that delay, retrying every exception but an open circuit's rejection. Use one retry per chain: two nest, and their attempts multiply.

`IOPath` has no typed error channel, so failures surface on the failure channel: `withTimeout` fails with a `CompletionException` wrapping the `TimeoutException` (the same surfacing as `CompletableFuturePath.withTimeout`), a circuit breaker that turns the call away throws `CircuitOpenException`, and a full bulkhead throws `BulkheadFullException`. When the time runs out, the computation is interrupted, and the path fails once it has stopped; to fail on time whether or not it can stop, put `detachOnCancel()` before `withTimeout`, as [VTaskPath](path_vtask.md#timeouts) explains. An interrupt of the caller reaches it too, and surfaces as a `VTaskExecutionException` wrapping the `InterruptedException`, with the interrupt status set. `handleError`, `handleErrorWith`, `catching` and `asMaybe` let it through, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains. To land a timeout or rejection as a typed `Left` instead, use the static `EitherPath` combinators (`EitherPath.withTimeout(step, duration, onTimeout)` and friends).

See [Resilience Patterns](../resilience/ch_intro.md) for the per-carrier availability table, and the [Cookbook](patterns.md) for more recipes.

---

## Lazy Evaluation in Action

<!-- verify -->
```java
IOPath<String> effect = Path.io(() -> {
    System.out.println("Side effect!");  // Not printed yet
    return "result";
});

// Still nothing
IOPath<Integer> transformed = effect.map(String::length);

// NOW it runs
Integer length = transformed.unsafeRun();  // Prints "Side effect!"
```

---

## When to Use

`IOPath` is right when:
- You're performing side effects (file I/O, network, database)
- You want lazy evaluation: describe now, execute later
- You want referential transparency throughout your core logic
- You need to compose complex effect pipelines before committing

`IOPath` is wrong when:
- You want immediate execution → use [TryPath](path_try.md)
- There are no side effects → use [EitherPath](path_either.md) or [MaybePath](path_maybe.md)

~~~admonish example title="Benchmarks"
IOPath has dedicated JMH benchmarks measuring wrapper overhead on top of raw IO. Key expectations:

- **IOPath vs raw IO:** 5-15% overhead (wrapper allocation plus delegation cost)
- Wrapper overhead > 30% is a warning sign suggesting unnecessary allocation
- Comparison benchmarks against VTaskPath are available for choosing between effect types

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*IOPathBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskPathVsIOPathBenchmark.*"
```
See [Benchmarks & Performance](../benchmarks.md) for full details, comparison benchmarks, and how to interpret results.
~~~

~~~admonish tip title="See Also"
- [IO Monad](../monads/io_monad.md) - Underlying type for IOPath
- [VTaskPath](path_vtask.md) - Virtual thread-based alternative for concurrent workloads
- [Composition Patterns](composition.md) - More composition techniques
- [Cookbook](patterns.md) - Resilience and resource patterns
- [Advanced Topics](advanced_topics.md) - Deep dive on IOPath features
~~~

---

**Previous:** [EitherOrBothPath](path_either_or_both.md)
**Next:** [VStreamPath](path_vstream.md)
