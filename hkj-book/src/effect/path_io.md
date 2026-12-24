<!-- description: Describe a side effect in Java now and run it later with IOPath: nothing happens until unsafeRun, each run does the work again, and bracket releases what it opened. -->

# IOPath

_Work described now and run later, as many times as you run it._

~~~admonish abstract title="IOPath at a glance"
| | |
|---|---|
| **Holds** | an `IO<A>`: a description of work that gives an `A` when it is run |
| **Replaces** | a method that does its file, network or database work the moment it is called, and the `try`/`finally` that closes what it opened |
| **Fails with** | the exception the work threw, when it is run; there is no typed error |
| **Runs when** | `unsafeRun()` or `runSafe()` is called, on the calling thread, and again on each call: see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [IO](../monads/io_monad.md) |
| **Choose it when** | the work should wait until the edge of the program, or must release a resource. For work on virtual threads, choose [VTaskPath](path_vtask.md); [Path Types Overview](path_types.md) compares the rest |
~~~

> *"Buy the ticket, take the ride... and if it occasionally gets a little
> heavier than what you had in mind, well... maybe chalk it up to forced
> consciousness expansion."*
>
> — Hunter S. Thompson, *Fear and Loathing in Las Vegas*

Thompson's advice applies here. When you call `unsafeRun()`, you've bought
the ticket. The effects will happen. There's no going back. Until that moment,
an `IOPath` is just a description: a plan you haven't committed to yet.

~~~admonish info title="What You'll Learn"
- Describe work without running it, and say when it runs
- Wrap a call that throws a checked exception
- Recover from a failure, and run cleanup whatever happens
- Open, use and release a resource with `bracket` and `withResource`
- Read what a timeout, an open circuit and an interrupt look like on an `IOPath`
~~~

~~~admonish example title="See Example Code"
**The code on this page is [IOPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java) and its [IOPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/io/IOPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## In use: a payment written to the ledger {#in-use}

Once an order is paid for, the order service writes a line to its ledger of payments. The write opens a writer, adds the line and closes the writer, and it must not happen if a later step of the request fails. So the method only describes the write, and the caller runs it once everything else has succeeded:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:record}}
```

`recordPayment` returns at once and has done nothing. A test holds that: the path is built, and mapped, and no writer has been opened.

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/io/IOPathBookTest.java:deferred}}
```

Running it does the work, and running it again does the work again:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:outcomes}}
```

That is the difference from `EitherPath` and `TryPath`, which hold a result that already exists. An `IOPath` holds the work itself.

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `IOPath` as it is, and the starter runs it on the request's thread.
~~~

~~~admonish tip title="You can ship now"
`Path.io` or `Path.ioCallable` to describe the work, `map` and `via` to add steps, and one `unsafeRun()` at the edge of the program are enough to keep side effects out of your business logic. The rest of the page lists the other operations, then the fine print.
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.ioPure`, `Path.io`, `Path.ioCallable`, `Path.ioRunnable`, `Path.ioPath` | describe a value, a computation, one that throws a checked exception, one with nothing to return, or wrap an `IO` | [Creation](#creation) |
| `map`, `via`, `zipWith`, `then` | add a step to the description | [Core Operations](#core-operations-all-deferred) |
| `unsafeRun`, `runSafe`, `toTryPath` | run it | [Execution](#execution-buying-the-ticket) |
| `handleError`, `handleErrorWith`, `guarantee` | recover, or clean up | [Error Handling](#error-handling) |
| `IOPath.bracket`, `IOPath.withResource` | open, use and release | [Resource Management](#resource-management) |
| `parZipWith`, `race` | run two at once | [Parallel Execution](#parallel-execution) |
| `withCircuitBreaker`, `withRetry`, `withBulkhead`, `withTimeout` | guard a call to another service | [Resilience](#resilience) |

### When another Path fits better {#when-to-use}

- When the work should run at once and its exception be held: [TryPath](path_try.md).
- When there is no side effect: [EitherPath](path_either.md) or [MaybePath](path_maybe.md).
- When many calls should run at the same time on virtual threads: [VTaskPath](path_vtask.md), or [VResultPath](path_vresult.md) for typed errors.

## Creation {#creation}

The page's code needs these imports from the library:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.io.IO;
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:creation}}
```

Use `Path.ioCallable` for a call that can throw a checked exception. Each run calls it again.

## Core Operations (All Deferred)

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:core}}
```

## Execution: Buying the Ticket

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:execution}}
```

The naming is deliberate. `unsafeRun` warns you: from here the work is done,
and cannot be undone. Call it at the boundaries of
your system (in your `main` method, your HTTP handler, your message consumer),
not scattered throughout your business logic.

`toTryPath()` runs the work to get its result, so what it returns is no longer deferred.

## Error Handling

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:errors}}
```

`handleError` gives a value for every failure, so a `handleErrorWith` after it sees only a failure of the recovery function itself. `guarantee` combines with either, and its cleanup still runs when chained after one.

## Resource Management

### bracket

`bracket` takes three functions: one opens the resource, one uses it, and one releases it. The release runs whether the use returned or threw. [The first example](#in-use) is a `bracket`, and a test holds that its writer is closed when the write throws:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/io/IOPathBookTest.java:released}}
```

`bracket`, `bracketIO`, `withResource` and `withResourceIO` take a `Callable`
to acquire the resource, so the open can throw a checked exception. A failure
to open it reaches `runSafe()` as the original exception. Open one resource per
acquire and put any work that can fail after the open in the use function.

`bracketIO` and `withResourceIO` take a use function that returns an `IOPath`.
Use `Path.ioCallable` for a checked call there. A custom release in `bracket`
or `bracketIO` takes a `Consumer`. To release a resource with a checked
`IOException`, for example, wrap it in an `UncheckedIOException`.
[The bracket Pattern](advanced_topics.md#the-bracket-pattern) explains which
exception is reported when release fails.

### withResource

For an `AutoCloseable`, `withResource` closes it for you:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:with_resource}}
```

## Parallel Execution

`parZipWith` runs two `IOPath`s at the same time and joins their results, and `race` gives the first to succeed. [Parallel Composition](composition.md#parallel-composition) teaches both, with `PathOps.parZip3`, `parZip4` and `parSequenceIO` for more than two.

## Resilience

The `with*` methods chain on the path, and nothing runs until `unsafeRun()`. Each wraps everything chained before it, so chain them innermost first, as [The Correct Order](../resilience/combined.md#the-correct-order) explains:

<!-- verify -->
```java
IOPath<String> resilient = Path.io(() -> callFlakyService())
    .withCircuitBreaker(serviceBreaker)                      // shared breaker per dependency
    .withRetry(RetryPolicy.fixed(3, Duration.ofMillis(50))   // repeats an I/O failure only,
        .retryOn(UncheckedIOException.class))                // and stops at an open circuit
    .withBulkhead(serviceBulkhead)                           // cap concurrent callers
    .withTimeout(Duration.ofSeconds(2));                     // bounds it all, waits included
```

[Resilience Patterns](../resilience/ch_intro.md) teaches each of the four, and says which Paths have them.

## The fine print {#the-fine-print}

### Values and exceptions {#values-and-exceptions}

- **An `IOPath` always gives a value.** `Path.ioPure(null)` throws at the call, and a supplier or `map` function that returns null fails the path when it runs, naming that function. A step with nothing to return is `Path.ioRunnable`, which gives `Unit`. [A Task Always Gives a Value](../monads/vtask_monad.md#a-task-always-gives-a-value) sets out the rule every lazy type follows.
- **A checked exception passes through as it was thrown.** On its own, `IO.fromCallable` passes the original exception through without a wrapper. The unsafe runner does not declare it, so use `runSafe()` to capture it in a `Try` or `handleError` to supply a fallback.
- **A resilience or parallel step wraps a checked exception.** `withCircuitBreaker`, `withTimeout`, `parZipWith` and `race` wrap it in `VTaskExecutionException`. A retry after one of these steps must match the cause, for example `retryIf(e -> e.getCause() instanceof IOException)`. If `withRetry` itself declines to retry a checked exception, `handleError` receives a `RuntimeException` with that exception as its cause.

A test holds the null rule:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/io/IOPathBookTest.java:nulls}}
```

- **A release that throws is reported as try-with-resources reports it.** When the use has failed too, `bracket` throws the use's exception, with the release's suppressed onto it. After a successful use, the release's exception fails the path on its own.

### Guards, timeouts and interrupts {#guards-timeouts-and-interrupts}

- **`retryOn` matches the class thrown, not its cause.** A `Path.io` supplier cannot throw a checked `IOException`, so name the unchecked exception your client throws, such as `UncheckedIOException`.
- **Use one retry per chain.** `retry(maxAttempts, initialDelay)` is shorthand for `withRetry` with exponential backoff and jitter from that delay, retrying every exception but an open circuit's rejection. Two retries nest, and their attempts multiply.
- **Every failure is an exception, since there is no typed error.** `withTimeout` fails with a `CompletionException` wrapping the `TimeoutException`, as `CompletableFuturePath.withTimeout` does. A circuit breaker that turns the call away throws `CircuitOpenException`, and a full bulkhead throws `BulkheadFullException`. To land a timeout or a rejection as a typed `Left`, use `EitherPath.withTimeout(step, duration, onTimeout)` and its companions.
- **A timeout interrupts the work and waits for it to stop.** The path fails once it has stopped; to fail on time whether or not it can stop, put `detachOnCancel()` before `withTimeout`, as [VTaskPath](path_vtask.md#timeouts) explains.
- **An interrupt is not a failure to recover from.** An interrupt of the caller surfaces as a `VTaskExecutionException` wrapping the `InterruptedException`, with the interrupt status set. `handleError`, `handleErrorWith`, `catching` and `asMaybe` let it through, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains.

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
- [IO](../monads/io_monad.md): the type an `IOPath` holds
- [VTaskPath](path_vtask.md): deferred work on virtual threads
- [Composition Patterns](composition.md): running `IOPath`s at the same time
- [Resilience Patterns](../resilience/ch_intro.md): the four guards, one page each
~~~

---

**Previous:** [EitherOrBothPath](path_either_or_both.md)
**Next:** [VStreamPath](path_vstream.md)
