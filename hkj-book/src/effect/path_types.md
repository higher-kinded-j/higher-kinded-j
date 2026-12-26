<!-- description: Choose a Higher-Kinded-J Path type by the job: a table from what your Java code must do to the Path that does it, with when each one runs. -->

# Path Types

<!-- source: Herman Melville, Moby-Dick (1851), Chapter XII, "Biographical"; text checked against Project Gutenberg eBook #2701 -->
> *"It is not down in any map; true places never are."*
>
> — Herman Melville, *Moby-Dick*

Melville was speaking of Queequeg's island home. The ways a method can fail
are not down in any map either: its signature seldom says that it may return
null, lose its connection or reject the input. A Path type can say so. A
`MaybePath<User>` may be empty, and an `EitherPath<OrderError, User>` may hold
an `OrderError`.

The pages in this group take one Path type each. This page answers the
question that comes first: *which one do you need?*

~~~admonish info title="What You'll Learn"
- Choose a Path type from the job in front of you
- Say when each Path's steps run, and on which thread
- Find every Path type, what it wraps and where its page is
~~~

---

## Choosing Your Path

Find the job in the first column. Each Path's own page opens with a card that says what it holds, what it replaces and when it runs.

| The job | Path | Why this one |
|---|---|---|
| A value that may be missing, and nobody asks why | [`MaybePath`](path_maybe.md) | Absence is an ordinary answer, with no reason attached |
| A step that can fail, and the caller must know which way | [`EitherPath`](path_either.md) | An error type of your own, and the first error stops the chain |
| Code that throws | [`TryPath`](path_try.md) | The exception is held as the failure, with no `try`/`catch` |
| Every fault in a request, not the first alone | [`ValidationPath`](path_validation.md) | Errors accumulate, each under its field |
| A result that succeeds and still has something to report | [`EitherOrBothPath`](path_either_or_both.md) | Warnings travel beside the value |
| A side effect to describe now and run at the edge | [`IOPath`](path_io.md) | Nothing runs until you run it, and `bracket` releases what it opened |
| Blocking calls to other services, many at a time | [`VTaskPath`](path_vtask.md) | Plain blocking code on virtual threads |
| Those calls, failing with an error type of your own | [`VResultPath`](path_vresult.md) | `EitherPath`'s typed error on virtual threads, with no `Either` to carry by hand |
| Values that arrive a page or an event at a time | [`VStreamPath`](path_vstream.md) | Pulled one at a time, so an endless source is safe |
| A program to run more than one way: live, under test, as a dry run | [`FreePath`](path_free.md) | The program is data, and an interpreter runs it |
| Independent steps to list, batch or run at once | [`FreeApPath`](path_freeap.md) | Every step is known before any runs |
| Your library's own effect, named in its users' signatures | [A `@PathSource` Path](path_source.md) | A generated class with one type parameter |
| Any monad, with no build step | [`GenericPath`](path_source.md#genericpath) | Wraps a value of any type that has a `Monad` instance; needed for `ForPath` and `Path.from` |
| A method that must hand a Java `Optional` on | [`OptionalPath`](path_maybe.md#optionalpath) | `run()` gives the `Optional` back |
| A future another API has already started | [`CompletableFuturePath`](../monads/cf_monad.md#on-a-completablefuturepath) | Recovery and timeouts on a future already running |
| A value to compute once, only if it is needed | [`LazyPath`](../monads/lazy_monad.md#on-a-lazypath) | Cached on first use |
| Configuration that every step reads | [`ReaderPath`](../monads/reader_monad.md#on-a-readerpath) | The environment is passed once, at the end |
| State carried from step to step | [`WithStatePath`](../monads/state_monad.md#on-a-withstatepath) | No mutable variable |
| A log or audit trail beside the result | [`WriterPath`](../monads/writer_monad.md#on-a-writerpath) | Output combined by a `Monoid` |
| A list of results, zipped by position | [`ListPath`](../monads/list_monad.md#every-combination-or-position-by-position) | Batch processing |
| Every combination of choices | [`NonDetPath`](../monads/list_monad.md#every-way-to-ship-an-order) | Non-deterministic search |
| A sequence to run more than once | [`StreamPath`](../monads/stream_monad.md#on-a-streampath) | A fresh stream for each run |
| Recursion too deep for the stack | [`TrampolinePath`](../monads/trampoline_monad.md) | Stack-safe at any depth |
| A plain value, where generic code or a test wants a Path | [`IdPath`](../monads/identity.md) | Always succeeds |

The rows from `CompletableFuturePath` down are taught on the page of the type they wrap, since most code meets them there.

For the everyday Paths, the same choice as a tree:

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

*The tree covers the everyday Paths that hold a result. [`IOPath`](path_io.md) and [`VTaskPath`](path_vtask.md) are the choice for work that should wait to be run.*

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

The choice is not final. `MaybePath` converts to `EitherPath` when a caller starts to ask why, and `TryPath` to `EitherPath` when an exception should become a typed error. [Type Conversions](conversions.md) lists every conversion.

~~~admonish tip title="See Also"
- [Composition Patterns](composition.md) - Combining and sequencing Path operations
- [Type Conversions](conversions.md) - Converting between Path types
- [Cookbook](patterns.md) - Recipes for a service that already returns Paths
~~~

---

**Previous:** [Check Your Understanding](self_check.md)
**Next:** [MaybePath](path_maybe.md)
