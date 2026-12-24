# Path Types

> *"It is not down on any map; true places never are."*
>
> — Herman Melville, *Moby-Dick*

Melville was speaking of Queequeg's island home, but the observation applies
to software: the territory you're navigating (nullable returns, network
failures, validation errors, deferred effects) isn't marked on any class
diagram. You need to choose your vessel before setting sail.

This chapter covers each Path type in detail. But before cataloguing the
fleet, a more pressing question: *which one do you need?*

~~~admonish info title="What You'll Learn"
- How to choose the right Path type for your situation
- Overview of all available Path types
- When each type is the right tool, and when it isn't
~~~

---

## Choosing Your Path

Before diving into specifics, orient yourself by the problem you're solving:

```
                             START HERE
                                 │
                      Can the operation fail?
                           /          \
                         No            Yes
                         │              │
                  Is the value      Do you need ALL
                  optional?          errors at once?
                   /     \            /          \
                 Yes      No        Yes           No
                  │        │         │             │
              MaybePath  IdPath  ValidationPath    │
                                              Is the error a
                                              typed domain error
                                              or an exception?
                                               /            \
                                            Typed        Exception
                                             │              │
                                      Is the work        TryPath
                                      asynchronous?
                                       /        \
                                     Yes         No
                                      │           │
                                 VResultPath  EitherPath
```

*The decision tree above covers seven everyday path types. For deferred side effects, see [`IOPath`](path_io.md) and [`VTaskPath`](path_vtask.md). For stack-safe recursion, see [`TrampolinePath`](../monads/trampoline_monad.md), and for free-monad DSLs [`FreePath`](path_free.md) and [`FreeApPath`](path_freeap.md); [Advanced Paths](advanced_topics.md) tours them.*

### _"The value might not exist"_

You're dealing with absence: a lookup that returns nothing, an optional
configuration, a field that might be null.

**Reach for [`MaybePath`](path_maybe.md)** if absence is normal and expected, not an error
condition. Nobody needs to know *why* the value is missing.

**Reach for [`OptionalPath`](path_maybe.md#optionalpath)** if you're bridging to Java's `Optional` ecosystem
and want to stay close to the standard library.

### _"The operation might fail, and I need to know why"_

Something can go wrong, and the error carries information: a validation
message, a typed error code, a domain-specific failure.

**Reach for [`EitherPath`](path_either.md)** when you control the error type and want typed,
structured errors.

**Reach for [`TryPath`](path_try.md)** when you're wrapping code that throws exceptions and
want to stay in exception-land (with `Throwable` as the error type).

**Reach for [`VResultPath`](path_vresult.md)** when the fallible operation is also
asynchronous: the typed-error railway of `EitherPath` running on `VTask` virtual
threads (`VTask<Either<E, A>>`), without hand-carrying an `Either` through `VTaskPath`.

### _"I need ALL the errors, not just the first"_

Multiple independent validations, and stopping at the first failure would
be unkind to your users.

**Reach for [`ValidationPath`](path_validation.md)** with `zipWithAccum` to accumulate every error.

### _"The operation has side effects I want to defer"_

You're reading files, calling APIs, writing to databases, effects that
shouldn't happen until you're ready.

**Reach for [`IOPath`](path_io.md)** to describe the effect without executing it. Nothing
runs until you call `unsafeRun()` or `runSafe()`.

### _"I need concurrent operations at scale"_

You're building services that handle many concurrent requests, calling
multiple APIs in parallel, or processing streams of events.

**Reach for [`VTaskPath`](path_vtask.md)** for virtual thread-based concurrency. Write
simple blocking code that scales to millions of concurrent tasks without
the complexity of reactive streams. When those concurrent operations fail with a
typed domain error rather than an exception, reach for
[`VResultPath`](path_vresult.md) instead.

### _"I need lazy streaming with virtual threads"_

You have data arriving from paginated APIs, sensors, or infinite sequences,
and you want to process it lazily without materialising everything in memory.

**Reach for [`VStreamPath`](path_vstream.md)** for pull-based streaming of
effectful elements. Elements are produced one at a time, the consumer controls the pace,
and terminal operations bridge back to `VTaskPath`.

### _"I need stack-safe recursion"_

Deep recursive algorithms that would blow the stack with direct recursion.

**Reach for [`TrampolinePath`](../monads/trampoline_monad.md)** for guaranteed stack safety regardless of depth.

### _"I want to build an interpretable DSL"_

Separate description from execution, test with mock interpreters, or support
multiple interpretation strategies.

**Reach for [`FreePath`](path_free.md)** for sequential DSLs or
[`FreeApPath`](path_freeap.md) for parallel/static-analysis-friendly DSLs.

### _"The operation always succeeds"_

No failure case, no absence; you just want Path operations on a pure value.

**Reach for [`IdPath`](../monads/identity.md)** when you need a trivial Path for generic code or testing.

### _"None of the above"_

You have a custom monad, or you're writing highly generic code.

**Reach for [`GenericPath`](path_source.md#genericpath)** as the escape hatch; it wraps any `Kind<F, A>`
with a `Monad` instance. When your library ships the effect, and its users write the type in their
own signatures, [generate a Path class for it with `@PathSource`](path_source.md) instead. Keep
`GenericPath` where they need `ForPath`, `Path.from`, or a witness with type arguments.

---

## Creating Paths {#creating-paths}

The `Path` class provides factory methods for all Path types. A small sampler:

<!-- verify -->
```java
// MaybePath: optional values
MaybePath<String> greeting = Path.just("Hello");
MaybePath<String> empty = Path.nothing();
MaybePath<User> user = Path.maybe(repository.findById(id));

// EitherPath: typed errors
EitherPath<String, Integer> success = Path.right(42);
EitherPath<String, Integer> failure = Path.left("Something went wrong");

// TryPath: exception handling
TryPath<Config> config = Path.tryOf(() -> loadConfig());

// IOPath: deferred side effects
IOPath<Instant> timestamp = Path.io(Instant::now);
```

For a checked exception, use [`Path.ioCallable`](path_io.md#creation). A call such as `Files.readString` stays deferred. `Path.vtask` also accepts a `Callable`. Use `Try.attempt` when you want to run the call immediately.

## When Does It Run, and Where? {#when-does-it-run}

A Path either does its work as the chain is built, or waits until you run it. The difference decides when a card is charged, so know it before you chain a step with a side effect.

| Path | A step runs | On | `run()` gives |
|---|---|---|---|
| `MaybePath`, `EitherPath`, `TryPath`, `ValidationPath` | on the line that adds it, or never, when the value is on the other track | the thread that builds the chain | the result, already worked out |
| `IOPath` | each time `unsafeRun()`, `runSafe()` or `toTryPath()` is called | the thread that calls it | an `IO` that has not run |
| `VTaskPath` | each time `unsafeRun()`, `runSafe()`, `toTryPath()` or `runAsync()` is called | the thread that calls it, or a new virtual thread for `runAsync()`; a step that forks runs its paths on virtual threads of their own | a `VTask` that has not run |
| `VResultPath` | each time `unsafeRun()` or `runAsync()` is called | the same as `VTaskPath` | a `VTask<Either<E, A>>` that has not run |

The [Quick Reference](#quick-reference) table's Evaluation column says when every other Path runs. A test holds each row of this table, and the rest of this section shows them.

**A Path that holds a value has run by the time you have it.** The step has run once, and `run()` runs nothing again:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:at_once}}
```

**An `IOPath` waits, and runs again on every call.** Build it where you like; nothing happens until `unsafeRun()`, `runSafe()` or `toTryPath()`:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:io}}
```

**A `VTaskPath` waits too, and `runAsync()` moves it to a virtual thread.** `unsafeRun()` and `runSafe()` stay on the thread that calls them, and `toTryPath()` runs the path as well:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:vtask}}
```

**A `VResultPath` runs as a `VTaskPath` does**, and hands back an `Either`:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:vresult}}
```

**On a `VTaskPath`, `zipWith` and `parZipWith` each start a virtual thread for both paths**, and run them at the same time. Each path here waits until the other has started, so the call returns only because both ran at once:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:par}}
```

**An `IOPath`'s `zipWith` runs one path after the other**, on the thread that calls it:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:io_zip}}
```

**Its `parZipWith` starts a virtual thread for each**, and runs them at the same time:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EffectBehaviourClaims.java:io_par}}
```

A thread that a step starts does not always see what the first thread carried, such as a trace id or the signed-in user. A `parZipWith` fork keeps the request data that is registered, and `runAsync()` keeps none. [Integration with VTask and Scope](context_request.md#integration-with-vtask-and-scope) lists every operator that starts a thread and what it sees there.

---

## Quick Reference {#quick-reference}

| Path Type | Wraps | Error Type | Evaluation | Key Use Case |
|-----------|-------|------------|------------|--------------|
| [`MaybePath<A>`](path_maybe.md) | `Maybe<A>` | None (absence) | Immediate | Optional values |
| [`EitherPath<E, A>`](path_either.md) | `Either<E, A>` | `E` (typed) | Immediate | Typed error handling |
| [`TryPath<A>`](path_try.md) | `Try<A>` | `Throwable` | Immediate | Exception wrapping |
| [`IOPath<A>`](path_io.md) | `IO<A>` | `Throwable` | **Deferred** | Side effects |
| [`VTaskPath<A>`](path_vtask.md) | `VTask<A>` | `Throwable` | **Deferred** | Virtual thread concurrency |
| [`VResultPath<E, A>`](path_vresult.md) | `VTask<Either<E, A>>` | `E` (typed) | **Deferred** | Async work with a typed domain error |
| [`VStreamPath<A>`](path_vstream.md) | `VStream<A>` | Via VTask | **Lazy pull** | Lazy streaming of effectful elements |
| [`ValidationPath<E, A>`](path_validation.md) | `Validated<E, A>` | `E` (accumulated) | Immediate | Form validation |
| [`EitherOrBothPath<L, A>`](path_either_or_both.md) | `EitherOrBoth<L, A>` | `L` (fatal, or non-fatal warnings alongside a value) | Immediate | Success that may carry warnings |
| [`IdPath<A>`](../monads/identity.md) | `Id<A>` | None (always succeeds) | Immediate | Pure values |
| [`OptionalPath<A>`](path_maybe.md#optionalpath) | `Optional<A>` | None (absence) | Immediate | Java stdlib bridge |
| [`GenericPath<F, A>`](path_source.md#genericpath) | `Kind<F, A>` | Depends on monad | Depends | Custom monads |
| [`TrampolinePath<A>`](../monads/trampoline_monad.md) | `Trampoline<A>` | None | **Deferred** | Stack-safe recursion |
| [`FreePath<F, A>`](path_free.md) | `Free<F, A>` | None | Interpreted | DSL building |
| [`FreeApPath<F, A>`](path_freeap.md) | `FreeAp<F, A>` | None | Interpreted | Applicative DSLs |
| [`CompletableFuturePath<A>`](../monads/cf_monad.md#on-a-completablefuturepath) | `CompletableFuture<A>` | `Exception` | Already running | Async work from a `CompletableFuture` API |
| [`LazyPath<A>`](../monads/lazy_monad.md#on-a-lazypath) | `Lazy<A>` | None | **Deferred**, then cached | A value computed once, on first use |
| [`ReaderPath<R, A>`](../monads/reader_monad.md#on-a-readerpath) | `Reader<R, A>` | None | **Deferred** until given an environment | Dependency injection |
| [`WithStatePath<S, A>`](../monads/state_monad.md#on-a-withstatepath) | `State<S, A>` | None | **Deferred** until given a start state | Stateful computation |
| [`WriterPath<W, A>`](../monads/writer_monad.md#on-a-writerpath) | `Writer<W, A>` | None | Immediate | Logging and audit trails |
| [`ListPath<A>`](../monads/list_monad.md#every-combination-or-position-by-position) | `List<A>` | None | Immediate | Batch processing, zipped by position |
| [`NonDetPath<A>`](../monads/list_monad.md#every-way-to-ship-an-order) | `List<A>` | None | Immediate | Every combination of choices |
| [`StreamPath<A>`](../monads/stream_monad.md#on-a-streampath) | `Stream<A>` | None | **Deferred**, and can run again | A sequence you can run more than once |

---

## Path Types by Category

### Value Containers (Immediate Evaluation)

These types wrap values and evaluate operations immediately:

- **[MaybePath](path_maybe.md)** - For values that might be absent
- **[OptionalPath](path_maybe.md#optionalpath)** - Bridge to Java's `Optional`
- **[IdPath](../monads/identity.md)** - Always contains a value (identity); taught on its Foundations page
- **[WriterPath](../monads/writer_monad.md#on-a-writerpath)** - A value with the log that produced it

### Error Handling (Immediate Evaluation)

These types handle failures with different strategies:

- **[EitherPath](path_either.md)** - Typed errors, short-circuit on first failure
- **[TryPath](path_try.md)** - Exception-based errors
- **[ValidationPath](path_validation.md)** - Accumulate all errors
- **[EitherOrBothPath](path_either_or_both.md)** - Success that can still carry non-fatal warnings
- **[CompletableFuturePath](../monads/cf_monad.md#on-a-completablefuturepath)** - Async work already running, which fails with an exception

### Deferred Computation

These types describe computations without executing them:

- **[IOPath](path_io.md)** - Side effects, runs when you call `unsafeRun()`
- **[VTaskPath](path_vtask.md)** - Virtual thread concurrency, runs when you call `unsafeRun()`
- **[VResultPath](path_vresult.md)** - Async work with a typed domain error (`VTask<Either<E, A>>`)
- **[VStreamPath](path_vstream.md)** - Lazy pull-based streaming of effectful elements
- **[TrampolinePath](../monads/trampoline_monad.md)** - Stack-safe recursion; taught on its Foundations page
- **[LazyPath](../monads/lazy_monad.md#on-a-lazypath)** - Computed once, on first use, then cached
- **[ReaderPath](../monads/reader_monad.md#on-a-readerpath)** - Runs when given an environment
- **[WithStatePath](../monads/state_monad.md#on-a-withstatepath)** - Runs from a start state, and threads it through each step

### Sequences

These types hold many values:

- **[ListPath](../monads/list_monad.md#every-combination-or-position-by-position)** - A list, zipped by position
- **[NonDetPath](../monads/list_monad.md#every-way-to-ship-an-order)** - A list of choices, combined in every way
- **[StreamPath](../monads/stream_monad.md#on-a-streampath)** - A sequence that can run more than once

### DSL Building

These types support building domain-specific languages:

- **[FreePath](path_free.md)** - Sequential, monadic DSLs
- **[FreeApPath](path_freeap.md)** - Parallel, applicative DSLs

### Universal

- **[GenericPath](path_source.md#genericpath)** - Works with any monad
- **[Custom Paths with `@PathSource`](path_source.md)** - A named Path generated for your own effect

---

## Summary: Choosing Your Vessel

| Scenario | Path Type | Why |
|----------|-----------|-----|
| Value might be absent | `MaybePath` | Simple presence/absence |
| Operation might fail with typed error | `EitherPath` | Structured error handling |
| Wrapping exception-throwing code | `TryPath` | Exception → functional bridge |
| Side effects to defer | `IOPath` | Lazy, referential transparency |
| Concurrent operations at scale | `VTaskPath` | Virtual threads, simple blocking code |
| Async operation with a typed error | `VResultPath` | Virtual threads plus a typed error channel |
| Lazy streaming of effectful elements | `VStreamPath` | Pull-based, infinite-safe, backpressure |
| Need ALL validation errors | `ValidationPath` | Error accumulation |
| Success that still carries warnings | `EitherOrBothPath` | Non-fatal warnings kept beside the value |
| Bridging Java's Optional | `OptionalPath` | Stdlib compatibility |
| Always succeeds, pure value | `IdPath` | Generic/testing contexts |
| Custom monad | `GenericPath` | Universal escape hatch |
| Your library's own effect, named in users' signatures | A `@PathSource` Path | One type parameter, typed recovery |
| Deep recursion without stack overflow | `TrampolinePath` | Stack-safe trampolining |
| DSL with sequential operations | `FreePath` | Interpretable programs |
| DSL with independent operations | `FreeApPath` | Static analysis, parallel |
| Async work from a `CompletableFuture` API | `CompletableFuturePath` | Recovery and timeouts on a future already running |
| A value to compute once, only if needed | `LazyPath` | Cached on first use |
| Configuration that every step reads | `ReaderPath` | The environment is passed once, at the end |
| State carried from step to step | `WithStatePath` | No mutable variable |
| A log or audit trail beside the result | `WriterPath` | Output combined by a `Monoid` |
| A list of results, zipped by position | `ListPath` | Batch processing |
| Every combination of choices | `NonDetPath` | Non-deterministic search |
| A sequence to run more than once | `StreamPath` | A fresh stream for each run |

The choice isn't always obvious, and that's fine. You can convert between
types as your needs evolve (`MaybePath` to `EitherPath` when you need error
messages, `TryPath` to `EitherPath` when you want typed errors). The
[Type Conversions](conversions.md) chapter covers these conversions in detail.

~~~admonish tip title="See Also"
- [Composition Patterns](composition.md) - Combining and sequencing Path operations
- [Type Conversions](conversions.md) - Converting between Path types
- [Cookbook](patterns.md) - Common usage patterns
~~~

---

**Previous:** [Capstone: Placing an Order](capstone.md)
**Next:** [MaybePath](path_maybe.md)
