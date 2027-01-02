---
name: hkj-guide
description: "Help with Higher-Kinded-J (HKJ) Java library: choose Path types (MaybePath, EitherPath, TryPath, ValidationPath, IOPath, VTaskPath, VResultPath, EitherOrBothPath), set up Gradle/Maven, migrate imperative Java code to Effect Paths, fix compiler errors (including an API a later release removed or renamed), understand the railway model. Also: NonEmptyList, EitherOrBoth (inclusive-or, success with warnings), open-arity accumulating assembly (fields()/accumulate()), path-native resilience (withRetry/withTimeout/withCircuitBreaker/withBulkhead, a Retry-After wait via RetryPolicy.delayFrom(RetryAfterHint::read)), shared state between virtual-thread tasks (Ref, Promise, memoize()), TimeSource"
---

# Higher-Kinded-J Guide

You are helping a developer use the **Higher-Kinded-J (HKJ)** Java library. HKJ provides composable error handling via the **Effect Path API** and type-safe immutable data navigation via **Optics / Focus DSL**. It requires **Java 25 or later**, and no preview feature: the library itself never needs `--enable-preview`, though a project may pass it for its own code. A task forked by `Par`, `Scope` or `parEvalMap` is guaranteed the caller's `ScopedValue` bindings of registered keys, and the opt-in `hkj-structured-jdk25` engine carries every binding; `ContextPropagation.register(KEY)`, in `org.higherkindedj.hkt.propagation`, registers an application's own key, and `ContextPropagation.registerThreadLocal(threadLocal)` a `ThreadLocal` whose value each fork holds; for the logging MDC, `registerThreadLocal(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear)`. Both `registerThreadLocal` forms give a `Registration`, and closing it stops the carrying. Call `registerThreadLocal` once per value, at start-up: each call adds another registration. A `VTaskPath` or `VStreamPath` that a Spring controller returns carries the registered keys and thread-locals onto the thread that runs it, and the Spring Boot starter registers the logging MDC and Spring Security's context itself. Work on a thread an operator starts itself, such as `runAsync`, `detachOnCancel`, `parEvalMapUnordered` or a merge of several streams, carries neither, even inside such a path. The one-argument form suits a thread-local with no initial value that holds an immutable value, since the forks share the object its `get` gives.

Key entry point: `org.higherkindedj.hkt.effect.Path`, the factory for all Path types.

## When to load supporting files

- If the user asks about **migrating imperative code** (try/catch, Optional, null checks, CompletableFuture, guard clauses), load `reference/migration-recipes.md`
- If the user asks about **service layer patterns, validation pipelines, closing a resource, fallbacks, or testing patterns**, load `reference/patterns.md`
- If the user asks about **retry, circuit breaker, saga, bulkhead, or `VResultPath`**, load `reference/resilience.md`
- For **optics, lenses, Focus DSL** in depth, suggest `/hkj-optics`
- For **record <-> DTO mapping, merging, or generated assembly** (`@GenerateMapping`, `@GenerateMerge`, `@GenerateAssembly`, `@GenerateErrorEnvelope`), suggest `/hkj-mapping`
- For **effect handlers, @EffectAlgebra, Free monads**, suggest `/hkj-effects`
- For **combining effects with optics** (.focus() on paths), suggest `/hkj-bridge`
- For **Spring Boot integration**, suggest `/hkj-spring`
- For **architecture patterns** (functional core / imperative shell, `TimeSource`), suggest `/hkj-arch`
- For **testing** (assertions, optic laws, `SteppableClock`), suggest `/hkj-test`

---

## Path Type Decision Tree

```
                         START HERE
                             |
                  Can the operation fail?
                       /          \
                     No            Yes
                     |              |
              Is the value      Do you need ALL
              optional?          errors at once?
               /     \            /          \
             Yes      No        Yes           No
              |        |         |             |
          MaybePath  IdPath  ValidationPath    |
                                          Is the error a
                                          typed domain error
                                          or an exception?
                                           /            \
                                        Typed        Exception
                                         |              |
                                     EitherPath     TryPath
                                         |
                              Is it also asynchronous?
                                         |
                                        Yes
                                         |
                                    VResultPath
```

**Can a success still carry warnings?** Neither `Either` (exclusive) nor `Validated` (no partial
value) can express "it worked, but here's what was degraded". That shape is `EitherOrBothPath` --
see *Inclusive-Or* below.

Additional considerations:
- **Deferred side effects** (IO, network, DB): `IOPath`
- **Virtual thread concurrency**: `VTaskPath`
- **Virtual threads + a typed domain error**: `VResultPath` (`VTask<Either<E, A>>`)
- **Success that may carry warnings**: `EitherOrBothPath`
- **Lazy streaming of effectful elements**: `VStreamPath`
- **Stack-safe recursion**: `TrampolinePath`
- **Dependency injection / config**: `ReaderPath`
- **Logging / audit trail**: `WriterPath`
- **Stateful computation**: `WithStatePath`
- **Async (CompletableFuture)**: `CompletableFuturePath`
- **Interpretable DSL**: `FreePath`
- **java.util.Optional bridge**: `OptionalPath`
- **Non-deterministic / combinations**: `NonDetPath`

---

## Path Types Quick Reference

| Path Type | For | Create | Extract |
|-----------|-----|--------|---------|
| `MaybePath<A>` | Absence | `Path.maybe(v)`, `Path.just(v)`, `Path.nothing()` | `.run()` -> `Maybe<A>` |
| `EitherPath<E, A>` | Typed errors | `Path.right(v)`, `Path.left(e)`, `Path.either(e)` | `.run()` -> `Either<E, A>` |
| `TryPath<A>` | Exceptions | `Path.tryOf(() -> ...)`, `Path.success(v)`, `Path.failure(ex)` | `.run()` -> `Try<A>` |
| `ValidationPath<E, A>` | Accumulating errors | `Path.validNel(v)`, `Path.invalidNel(e)`; with a semigroup of your own, such as `Semigroups.list()` for lists of errors, `Path.valid(v, sg)`, `Path.invalid(e, sg)` | `.run()` -> `Validated<E, A>` |
| `IOPath<A>` | Deferred side effects | `Path.io(() -> ...)`, `Path.ioCallable(callable)` for checked exceptions, `Path.ioPure(v)` | `.unsafeRun()` -> `A` |
| `VTaskPath<A>` | Virtual threads | `Path.vtask(() -> ...)`, `Path.vtaskPure(v)` | `.unsafeRun()` -> `A` |
| `VResultPath<E, A>` | Virtual threads + typed error | `Path.vresultRight(v)`, `Path.vresultLeft(e)`, `Path.vresultDefer(() -> either)` | `.unsafeRun()` -> `Either<E, A>` |
| `EitherOrBothPath<L, A>` | Success that may carry warnings | `Path.rightNel(v)`, `Path.leftNel(e)`, `Path.bothNel(warn, v)` | `.run()` -> `EitherOrBoth<L, A>` |
| `VStreamPath<A>` | Values that arrive one at a time | `Path.vstreamFromList(list)`, `Path.vstreamIterate(seed, fn)` | `.toList().unsafeRun()` -> `List<A>` |
| `ReaderPath<R, A>` | Dependency injection | `Path.reader(r)`, `Path.ask()`, `Path.asks(fn)` | `.run(env)` -> `A` |
| `WriterPath<W, A>` | Logging, audit | `Path.writer(w, m)`, `Path.tell(log, m)` | `.run()` -> `Writer<W, A>` |
| `WithStatePath<S, A>` | Stateful computation | `Path.state(s)`, `Path.getState()` | `.run(initial)` -> `(S, A)` |
| `TrampolinePath<A>` | Stack-safe recursion | `Path.trampolineDone(v)`, `Path.trampolineDefer(s)` | `.run()` -> `A` |
| `LazyPath<A>` | Deferred, memoised | `Path.lazyDefer(() -> ...)`, `Path.lazyNow(v)` | `.get()` -> `A` |
| `CompletableFuturePath<A>` | Async | `Path.future(cf)`, `Path.futureAsync(() -> ...)` | `.run()` -> `CompletableFuture<A>` |
| `ListPath<A>` | Batch (positional zip) | `Path.listPath(list)` | `.run()` -> `List<A>` |
| `StreamPath<A>` | Sequences you can run more than once | `Path.stream(stream)`, `Path.streamIterate(seed, f)` | `.run()` -> `Stream<A>` |
| `NonDetPath<A>` | Non-deterministic | `Path.list(list)` | `.run()` -> `List<A>` |
| `IdPath<A>` | Pure values | `Path.id(v)` | `.run()` -> `Id<A>` |
| `OptionalPath<A>` | Optional bridge | `Path.optional(opt)`, `Path.present(v)` | `.run()` -> `Optional<A>` |
| `FreePath<F, A>` | DSL building | `Path.freePure(v, f)`, `Path.freeLift(fa, f)` | `.foldMap(nat, m)` |
| `FreeApPath<F, A>` | Independent steps, all known before any runs | `Path.freeApPure(v, f)`, `Path.freeApLift(fa, f)` | `.foldMapKind(nat, applicative)` |
| `GenericPath<F, A>` | Custom monads | `Path.generic(kind, monad)` | `.runKind()` -> `Kind<F, A>` |

### When a path runs

| Path | A step runs |
|------|-------------|
| `MaybePath`, `OptionalPath`, `EitherPath`, `TryPath`, `ValidationPath`, `EitherOrBothPath`, `IdPath`, `WriterPath`, `ListPath`, `NonDetPath` | Once, on the line that adds it (once for each element of a list). `run()` runs nothing: it hands back the result |
| `CompletableFuturePath` | Once, when the step before it completes. The future you lift has already started |
| `IOPath`, `VTaskPath`, `VResultPath` | Not until `unsafeRun()`, `runSafe()`, `runAsync()` or a conversion marked "(runs it)", and again on every such call. `run()` gives the effect inside, which has not run |
| `VStreamPath`, `StreamPath` | Not until you use the result: run the `VTaskPath` that `toList()` gives, or consume the `Stream` that `run()` gives. Again on every use. The exception is the `Stream` you give `Path.stream`: it is read to its end on that line, and its own steps do not run again. To put that off too, give `StreamPath.fromSupplier` a supplier that makes a new `Stream` each time |
| `ReaderPath`, `WithStatePath`, `TrampolinePath` | Not until `run(...)`, and again on every call |
| `LazyPath` | Not until the first `get()`, which keeps the answer, or the exception, for every later one. A `get()` that is cancelled, or runs out of memory or stack, keeps nothing, and the next one tries again |
| `FreePath`, `FreeApPath` | Not until you interpret it, and again on every interpretation |
| `GenericPath` | When its monad runs it: at once for `Maybe`, and not until it is run for `IO` |

So `Path.<OrderError, Order>right(order).via(this::charge)` charges the card at once, and an `IOPath`
that charges it charges twice if it is run twice. Building an `IOPath` and dropping it does nothing.

---

## Operators Quick Reference

### Transformation
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.map(fn)` | Transform the success value | All paths |
| `.peek(fn)` | Observe without changing | All paths |
| `.focus(optic)` | Navigate into nested field via optics | MaybePath, EitherPath, TryPath, ValidationPath, EitherOrBothPath, IOPath, VTaskPath, VStreamPath, OptionalPath, IdPath |

### Chaining
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.via(fn)` | Chain to another path (flatMap) | All paths except FreeApPath |
| `.flatMap(fn)` | Alias for `via` | All paths except FreeApPath |
| `.then(supplier)` | Sequence, ignoring previous value | All paths except FreeApPath |

### Combination
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.zipWith(other, fn)` | Combine two independent paths; the first error wins | All paths |
| `.zipWith3(b, c, fn)` | Combine three; the first error wins | All paths |
| `.parZipWith(other, fn)` | Run two at once | IOPath, VTaskPath, CompletableFuturePath |
| `.zipWithAccum(other, fn)` | Combine, accumulating errors | ValidationPath, EitherOrBothPath |
| `.zipWith3Accum(b, c, fn)` | Combine three, accumulating errors | ValidationPath, EitherOrBothPath |

`zipWith` cannot stop a call that has been made. On an `EitherPath`, or any other path that does not
wait to be run, both sides have run by the time it compares them. Use `via` or `ForPath` where a
failure must stop the next call.

### Error Handling
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.recover(fn)` | Error -> success value | MaybePath, EitherPath, TryPath, ValidationPath, EitherOrBothPath, VResultPath, VStreamPath, CompletableFuturePath, FreePath, GenericPath |
| `.recoverWith(fn)` | Error -> new path | MaybePath, EitherPath, TryPath, ValidationPath, EitherOrBothPath, VResultPath, VStreamPath, CompletableFuturePath, GenericPath |
| `.orElse(supplier)` | Try an alternative path | MaybePath, EitherPath, TryPath, ValidationPath, EitherOrBothPath, VResultPath, CompletableFuturePath, FreePath |
| `.handleError(fn)` | Exception -> success value | IOPath, VTaskPath |
| `.handleErrorWith(fn)` | Exception -> new path | IOPath, VTaskPath |
| `.guarantee(runnable)` | Run a clean-up step, whatever happens | IOPath, VTaskPath |
| `.mapError(fn)` | Transform the error, as described after this table | MaybePath, EitherPath, TryPath, VResultPath, CompletableFuturePath, VTaskPath, VStreamPath |
| `.mapErrorWith(fn, semigroup)` | Transform the error type, with a semigroup for the new type so errors still accumulate | ValidationPath, EitherOrBothPath |
| `.ensure(test, onFail)` | Keep a success only if it passes `test`, otherwise fail with `onFail(value)` | EitherPath |

`recover` and `handleError` answer for every failure the path carries. On a `TryPath`, `IOPath`,
`VTaskPath`, `VStreamPath` or `CompletableFuturePath` a failure is an exception, so a bug, such as a
`NullPointerException` in an earlier step, becomes the fallback too. To answer for one exception, use
`recoverWith` or `handleErrorWith`, and fail again with any other. On a `MaybePath`, `EitherPath`,
`ValidationPath`, `EitherOrBothPath` or `VResultPath`, `recover` answers for the error value only: an
exception that a step throws passes through it.

`OptionalPath` has neither: use `orElsePath(value)` or `orElsePathGet(supplier)`. A `GenericPath`
recovers only if it was built with `GenericPath.of(kind, monadError)`: on one from `Path.generic`,
`recover` throws `UnsupportedOperationException`. `FreePath.handleError` takes the error's class and a
function that returns another `FreePath`.

On an `EitherPath` or `VResultPath`, `mapError` changes the error type and keeps the kind of path. On
a `VTaskPath` or `VStreamPath` it swaps one exception for another.

`mapError` on a `MaybePath` or `TryPath` moves the chain onto an `EitherPath`, so the steps after
it return an `EitherPath`: a step that returns a `MaybePath` or `TryPath` there does not compile.
On a `CompletableFuturePath` it moves the chain onto a `VResultPath` the same way.

On a `ValidationPath` or `EitherOrBothPath`, use `mapErrorWith`: their `mapError` has no semigroup
for the new type, so it throws `UnsupportedOperationException` on an error or a warning. After a
success it throws later, when two errors are combined.

### Logging
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.tell(log)` | Append `log` to the log, keeping the value | WriterPath |
| `.listen()` | Pair the value with the log so far, leaving the log as it is | WriterPath |

`listen(log)` with an argument is deprecated for removal in 0.7.0: it appends, as `tell(log)` does.

### Extraction
| Operator | What It Does | Available On |
|----------|-------------|--------------|
| `.run()` | Give what the path holds: a result, or an effect that has not run. On a `TrampolinePath`, `ReaderPath` or `WithStatePath` it runs the steps | All paths except LazyPath, FreePath, FreeApPath, GenericPath |
| `.unsafeRun()` | Run the deferred effect (may throw) | IOPath, VTaskPath, VResultPath |
| `.runSafe()` | Run it, returning `Try` | IOPath, VTaskPath |
| `.runAsync()` | Start on a virtual thread, returning a `CompletableFuture` | VTaskPath, VResultPath |
| `.fold(onErr, onOk)` | Handle both tracks | MaybePath, EitherPath, TryPath, ValidationPath, VResultPath, OptionalPath, EitherOrBothPath |
| `.getOrElse(default)` | Extract or use default | MaybePath, EitherPath, TryPath, ValidationPath, VResultPath, OptionalPath, EitherOrBothPath |

`run` takes the environment on a `ReaderPath`, and the first state on a `WithStatePath`. On a
`VResultPath`, `unsafeRun()` gives the `Either`, `runAsync()` completes with it, and `fold` and
`getOrElse` give a `VTask` still to be run. `EitherOrBothPath.fold` takes a third function, for a
value with warnings. A `MaybePath` or `OptionalPath` has no error, so its first argument to `fold` is
a supplier.

**Rule of thumb**: Use `map` when your function returns a plain value (`A -> B`). Use `via` when your function returns a Path (`A -> Path<B>`).

---

## Type Conversions

| From | To | Method |
|------|----|--------|
| `MaybePath<A>` | `EitherPath<E, A>` | `.toEitherPath(error)`, `.toEitherPath(errorSupplier)` |
| `MaybePath<A>` | `TryPath<A>` | `.toTryPath(exceptionSupplier)` |
| `MaybePath<A>` | `ValidationPath<E, A>` | `.toValidationPath(error, semigroup)`, `.toValidationPathGet(errorSupplier, semigroup)` |
| `MaybePath<A>` | `OptionalPath<A>` | `.toOptionalPath()` |
| `OptionalPath<A>` | `EitherPath<E, A>` | `.toEitherPath(error)`, `.toEitherPath(errorSupplier)` |
| `OptionalPath<A>` | `ValidationPath<E, A>` | `.toValidationPath(error, semigroup)`, `.toValidationPathGet(errorSupplier, semigroup)` |
| `OptionalPath<A>` | `MaybePath<A>` | `.toMaybePath()` |
| `EitherPath<E, A>` | `MaybePath<A>` | `.toMaybePath()` (drops the error) |
| `EitherPath<E, A>` | `OptionalPath<A>` | `.toOptionalPath()` (drops the error) |
| `EitherPath<E, A>` | `TryPath<A>` | `.toTryPath(errorToException)` |
| `EitherPath<E, A>` | `ValidationPath<E, A>` | `.toValidationPath(semigroup)` |
| `TryPath<A>` | `EitherPath<E, A>` | `.toEitherPath(exceptionToError)` |
| `TryPath<A>` | `ValidationPath<E, A>` | `.toValidationPath(exceptionToError, semigroup)` |
| `TryPath<A>` | `MaybePath<A>` | `.toMaybePath()` (drops the exception) |
| `ValidationPath<E, A>` | `EitherPath<E, A>` | `.toEitherPath()` |
| `EitherOrBothPath<L, A>` | `EitherPath<L, A>` | `.toEitherPathDroppingWarnings()`, `.toEitherPathFailingOnWarnings()` |
| `IOPath<A>` | `TryPath<A>` | `.toTryPath()` (runs it) |
| `VTaskPath<A>` | `TryPath<A>` | `.toTryPath()` (runs it) |
| `VTaskPath<A>` | `IOPath<A>` | `.toIOPath()` |
| `VResultPath<E, A>` | `EitherPath<E, A>` | `.toEitherPath()` (runs it) |
| `VResultPath<E, A>` | `VTaskPath<A>` | `.toVTaskPath(errorToException)` |
| `CompletableFuturePath<A>` | `EitherPath<Exception, A>` | `.toEitherPath()` (waits for the future) |
| `EitherOrBoth<L, R>` | `Either<L, R>` | `.toEitherDroppingWarnings()`, `.toEitherFailingOnWarnings()` |
| `EitherOrBoth<L, R>` | `Validated<L, R>` | `.toValidated()` |
| `FocusPath<S, A>` | `MaybePath<A>` | `.toMaybePath(source)` |
| `FocusPath<S, A>` | `EitherPath<E, A>` | `.toEitherPath(source)`, or `.toEitherPath(source, error)` for a focus that may be null |
| `AffinePath<S, A>` | `MaybePath<A>` | `.toMaybePath(source)` |
| `AffinePath<S, A>` | `EitherPath<E, A>` | `.toEitherPath(source, error)`, `.toEitherPath(source, errorSupplier)` |

---

## VResultPath: the async typed-error railway

`VResultPath<E, A>` wraps `VTask<Either<E, A>>`. It is an `EitherPath` that happens to be
asynchronous. Use it whenever a virtual-thread operation has a **typed domain failure**.

The distinction that matters:

| Type | Wraps | Failure channel |
|------|-------|-----------------|
| `VTaskPath<A>` | `VTask<A>` | Untyped: a thrown exception, and nothing else |
| `VResultPath<E, A>` | `VTask<Either<E, A>>` | **Typed** `E` in the *value* channel; defects still throw |

So a business failure (`Left`) is a **value**, not an exception. A defect (a thrown bug) stays on the
`VTask` channel. Keeping those two apart is what makes the resilience combinators safe (see below).

<!-- verify -->
```java
VResultPath<OrderError, Receipt> receipt =
    validateAddress(request)
        .via(addr -> lookupCustomer(request))
        .map(Customer::preferredPayment)
        .recoverWith(err -> retryOnce(request))
        .mapError(OrderError::enrich);
```

Create: `Path.vresultRight(v)`, `Path.vresultLeft(e)`, `Path.vresultEither(either)`,
`Path.vresult(vtaskOfEither)`, `Path.vresultDefer(() -> either)` (a supplier of an `Either`, not of
a bare value).
Leave: `.unsafeRun()` runs it on this thread and gives the `Either<E, A>`; `.runAsync()` starts it
on a virtual thread and gives a `CompletableFuture<Either<E, A>>`. A `Left` is a value either way:
only an exception the task itself throws escapes. `.run()` gives the lazy `VTask<Either<E, A>>`,
`.toEitherPath()` runs it into an `EitherPath`, and `.toVTaskPath(errorToException)` moves a `Left`
onto the exception channel.

Combine: `zipWith` runs two paths one after the other, unlike `VTaskPath.zipWith`. To run
independent calls at once, use `ForPath.par(a, b)` (see ForPath Comprehensions below); for one call
per list element, `VResultPath.allSucceed(paths)`.

**Resilience is now on the path itself**: `.withCircuitBreaker(...)`, `.withRetry(...)`,
`.withBulkhead(...)`, `.withTimeout(...)`, chained innermost first. On `VResultPath` it is
railway-aware: a `Left` is never retried and never trips the breaker, because a business rejection
is not an outage. Load `reference/resilience.md` for the full story.

---

## Shared state between tasks: `Ref`, `Promise` and `memoize`

For tasks that run at the same time, `org.higherkindedj.hkt.vtask` has three tools. Each operation
returns a `VTask`, so nothing happens until the program runs, and making the cell is part of the
program too.

| Need | Use | Plain Java it replaces |
|------|-----|------------------------|
| A cell many tasks read and change | `Ref.of(initial)`, then `get`, `set`, `update`, `updateAndGet`, `modify` | `AtomicReference` |
| A value one task hands to others | `Promise.create()`, then `complete(value)` once; `get()` waits for it | A `CompletableFuture` completed by hand |
| A task run once, its result shared | `task.memoize()`, a `VTask<VTask<A>>`: the outer task makes the cache | A field filled under a lock |

<!-- verify -->
```java
VTask<Integer> packed =
    Ref.of(0).flatMap(count ->
        Par.map2(count.update(n -> n + 2), count.update(n -> n + 1), (a, b) -> a)
            .flatMap(done -> count.get()));

VTask<String> slip =
    Promise.<String>create().flatMap(tracking ->
        Par.map2(
            bookCourier().flatMap(tracking::complete),
            tracking.get().map(number -> "Slip for " + number),
            (booked, text) -> text));

VTask<List<String>> quotes =
    fetchToken().memoize().flatMap(token ->
        Par.map2(
            token.flatMap(t -> quote("fast", t)),
            token.flatMap(t -> quote("cheap", t)),
            (fast, cheap) -> List.of(fast, cheap)));
```

- **An update's function may run more than once** when tasks write at the same time, so keep it
  pure, and hold an immutable value in the `Ref`.
- **Share the inner memoised task** (`token` above) between the branches. `memoize().flatMap(t -> t)`
  makes a new cache on every run and caches nothing.
- **`memoize` does not cache a thrown failure**: the next run tries again. A completed `Promise`
  ignores a second `complete`, which gives `false`.
- **Memoise a path or context.** `Path.vtaskPath(task)` lifts any of these tasks onto a `VTaskPath`.
  `VTaskPath`, `VResultPath` and `VTaskContext` all have `memoize()`. The outer effect creates a
  fresh cache on each run. A `VResultPath` caches a `Left` as a computed value. To retry a transient
  `Left`, apply `withRetry` before `memoize()`.

---

## NonEmptyList: the total error channel

`org.higherkindedj.hkt.nonemptylist.NonEmptyList`: a list that cannot be empty, by construction.
It is the canonical carrier for an accumulating error channel: if a computation failed, there is at
least one reason, and the type should say so.

<!-- verify -->
```java
NonEmptyList<String> reasons = NonEmptyList.of("too short", "no digit");
String first = reasons.head();   // total: no Optional, no throw. This is the whole point.
```

| Create | Notes |
|--------|-------|
| `NonEmptyList.of(head, rest...)` | Head is separate, so emptiness is unrepresentable |
| `NonEmptyList.single(v)` | One element |
| `NonEmptyList.fromList(list)` | Returns `Maybe<NonEmptyList<A>>`: the empty case is handled here, once |
| `NonEmptyList.semigroup()` | The canonical combine for accumulation |

Ops: `head()`, `last()`, `size()`, `map`, `flatMap`, `foldLeft`, `reverse`, `concat`, `append`,
`prepend`, `reduce(sg)`, `min/max(cmp)`, `stream()`, `toJavaList()`.

Use the `Nel` factories to get a `NonEmptyList` error channel without naming a semigroup:

<!-- verify -->
```java
Validated<NonEmptyList<String>, Integer> v = Validated.invalidNel("bad");
ValidationPath<NonEmptyList<String>, Integer> p = Path.invalidNel("bad");
```

The race / first-success combinators take `NonEmptyList` overloads too (on `PathOps`), which removes
the empty-list `IllegalArgumentException` from the API entirely:
`PathOps.raceVTask(nel)`, `firstVTaskSuccess(nel)`, `firstSuccess(nel)`, `raceIO(nel)`,
`firstCompletedSuccess(nel)`.

---

## Open-Arity Assembly: `fields()` and `accumulate()`

Build a record from many independently-validated parts, collecting **every** failure. Available on
three carriers, each in a labelled and an unlabelled flavour. The ladder tops out at **16** fields.

| Carrier | Labelled (`FieldError`) | Unlabelled (your error type) |
|---------|-------------------------|------------------------------|
| `Validated` | `Validated.fields()` | `Validated.accumulate()` |
| `ValidationPath` | `Path.fields()` | `Path.accumulate()` |
| `EitherOrBoth` | `EitherOrBoth.fields()` | `EitherOrBoth.accumulate()` |

Note the `ValidationPath` twins live on **`Path`**, not on `ValidationPath`.

<!-- verify -->
```java
// Labelled: errors carry the field name, so they locate themselves
Validated<NonEmptyList<FieldError>, User> user =
    Validated.fields()
        .field("name",  Name.parse(dto.name()))
        .field("email", Email.parse(dto.email()))
        .field("age",   Age.parse(dto.age()))
        .apply(User::new);          // every invalid field reported, not just the first

// Unlabelled: .and(...) instead of .field(label, ...)
Validated<NonEmptyList<String>, User> u =
    Validated.accumulate()
        .and(parseName(dto.name()))
        .and(parseEmail(dto.email()))
        .apply(User::new);
```

**Checking a list.** `Validated.traverse(items, Rules::checkRule)` puts each item's zero-based
position before its errors. A null item reports `must not be null` at that position. Wrap the result
in `Validated.under("overrides", result)` to turn `2.key` into `overrides.2.key` outside an assembly.
For a single item, `Validated.under(2, child)` turns `key` into `2.key`.

**A constructor that may refuse the fields** (a compact constructor enforcing an invariant): end a
labelled ladder with `construct(User::new, "not a valid User")` instead of `apply(User::new)`. Once
every field is valid, a `RuntimeException` the constructor throws becomes an unlabelled `FieldError`
carrying its message, or the fallback when it has none, so an enclosing `field(label, ...)` locates
it; `apply` lets it escape. Only the labelled builders have it, and on `EitherOrBoth` a refusal keeps
the warnings collected so far.

**Past 16 fields, reach for `@GenerateAssembly`** (see `/hkj-mapping`): it emits a curried `ap` chain
at exactly the record's arity, so it has no ceiling. This ladder stops at 16.

---

## Inclusive-Or: `EitherOrBoth` and `EitherOrBothPath`

`org.higherkindedj.hkt.eitherorboth.EitherOrBoth<L, R>` is the inclusive or (`Ior` / `These`
elsewhere): **`Left`** (fatal), **`Right`** (clean success), or **`Both`** (success *carrying*
non-fatal warnings). Right-biased.

Reach for it when a success can still be degraded: a config that loaded but fell back to defaults,
an import that succeeded but skipped rows. `Either` cannot say this (exclusive), and `Validated`
cannot (it has no partial value).

<!-- verify -->
```java
EitherOrBoth<String, Config> result = EitherOrBoth.both("port invalid, using 8080", config);

String rendered = result.fold(
    err          -> "failed: " + err,
    cfg          -> "ok",
    (warn, cfg)  -> "ok, with warning: " + warn);
```

Factories: `left(l)`, `right(r)`, `both(l, r)`, `fromEither(e)`, `fromValidated(v)`.
Accessors: `isLeft()` / `isRight()` / `isBoth()`, `getLeft()` -> `Maybe<L>`, `getRight()` -> `Maybe<R>`.

`EitherOrBothPath` is the Path wrapper. It is unusual in implementing **both** protocols:

| Protocol | Methods | Behaviour |
|----------|---------|-----------|
| `Chainable` | `via`, `zipWith` | Short-circuits on `Left` |
| `Accumulating` | `zipWithAccum`, `andAlso` | Parallel; collects every warning |

```java
Path.right(v, semigroup)   Path.left(e, semigroup)   Path.both(warn, v, semigroup)
Path.rightNel(v)           Path.leftNel(e)           Path.bothNel(warn, v)   // bake in NonEmptyList.semigroup()
```

**The one thing to get right:** `flatMap` / `ap` **short-circuit**. `EitherOrBoth` is a lawful monad,
*not* a Validated-style accumulator; only `Both` warnings accumulate as they pass through. The
collect-everything behaviour lives in `zipWithAccum` / `accumulate()` / `fields()`, which are
deliberately **not** monadic. Do not assume the monad accumulates.

---

## ForPath Comprehensions

`ForPath` provides for-comprehension syntax directly with Path types (up to 12 chained bindings):

<!-- verify -->
```java
EitherPath<AppError, Result> result = ForPath.from(fetchUser(id))
    .from(user -> validateUser(user))
    .from(t -> checkInventory(items))
    .yield((user, validated, inventory) -> createOrder(user, validated, inventory));
```

After the first binding, `.from()` receives the accumulated bindings as a `Tuple` (`t._1()`,
`t._2()`, ...); `.yield()` takes them apart again as separate parameters.

| Path Type | Entry Point | Supports `when()` guard |
|-----------|-------------|------------------------|
| `MaybePath<A>` | `ForPath.from(maybePath)` | Yes |
| `EitherPath<E, A>` | `ForPath.from(eitherPath)` | No |
| `TryPath<A>` | `ForPath.from(tryPath)` | No |
| `IOPath<A>` | `ForPath.from(ioPath)` | No |
| `VTaskPath<A>` | `ForPath.from(vtaskPath)` | No |
| `VResultPath<E, A>` | `ForPath.from(vresultPath)` | No |
| `NonDetPath<A>` | `ForPath.from(nonDetPath)` | Yes |

Operations: `.from()` (bind/flatMap), `.let()` (pure value), `.when()` (guard/filter), `.yield()` (final transform).

`ForPath.par(a, b)` declares two independent paths. On `VTaskPath` and `VResultPath` it runs them at
once, on virtual threads, and the first failure cancels the other; `VResultPath.zipWith` runs them
one after the other. On the other path types `par` combines them in order.

---

## Project Setup

### Gradle Plugin (Recommended)

```gradle
// build.gradle.kts
plugins {
    id("io.github.higher-kinded-j.hkj") version "LATEST_VERSION"
}
```

This single line configures dependencies, annotation processors, and compile-time checks.

It also adds **`-parameters`** to every compile task automatically. Do not add it by hand: the
plugin (and the Maven lifecycle participant) wire it unconditionally, `@GenerateMapping` relies on
it to read constructor parameter names, and Gradle's incremental build needs it, since it hands the
processors unchanged types as class files. The Gradle plugin adds **`-implicit:class`** too, which
keeps a modular source set's incremental build passing under `-Werror`. A Gradle build set up by hand passes both.

### Manual Gradle Setup

```gradle
plugins { java }

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(25)) }
}

dependencies {
    implementation("io.github.higher-kinded-j:hkj-core:LATEST_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-processor-plugins:LATEST_VERSION")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-implicit:class"))
}
```

### Maven Setup

The Maven plugin adds `hkj-core`, the annotation processors, the compile-time checks and the compiler
flags. It needs `<extensions>true</extensions>`:

```xml
<plugin>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-maven-plugin</artifactId>
    <version>LATEST_VERSION</version>
    <extensions>true</extensions>
</plugin>
```

It sets the compiler's `<release>` to 25 where the build names none. The library runs on Java 25 or
later, so raise a lower one. No preview flag is needed.

Without the plugin, depend on `hkj-core`, and put `hkj-processor-plugins` in the
`<annotationProcessorPaths>` of `maven-compiler-plugin`: with the dependency alone, no
`@Generate...` annotation generates anything.
[Manual Gradle and Maven Setup](https://higher-kinded-j.github.io/latest/tooling/manual_setup.md) has
the whole `pom.xml`.

### Opt-in: the JDK's `StructuredTaskScope`

On JDK 25 only, `preview = true` in either build plugin adds the `hkj-structured-jdk25` module, which runs `Par` and `Scope` on the JDK's preview `StructuredTaskScope` and needs `--enable-preview` at run time. Suggest it in two cases only: a forked task must see a `ScopedValue` the application cannot register, or the application opens a `StructuredTaskScope` of its own and wants a `ScopeJoiner` to decide its result, through `StructuredJoiners.of(joiner)`.

---

## Common Compiler Errors

### 1. "EitherPath<Object,User> cannot be converted to EitherPath<AppError,User>", or "no instance(s) of type variable(s) B exist so that EitherPath<Object,B> conforms to …"

**Cause**: `Path.right(user)` names no error type. Where the target gives one, such as a return type,
an argument or a declared variable, `Path.right(user)` compiles as it is. Where nothing does, as with
`var` or at the head of a chain, javac makes `E` an `Object`. The second message is the one for a
chain that starts so; with `var`, the first comes on a later line, where the real type is needed.
**Fix**: Name the types where the chain starts.

<!-- verify -->
```java
EitherPath<AppError, User> fromTarget = Path.right(user);    // compiles: the variable gives E

EitherPath<AppError, ValidatedUser> chained =
    Path.<AppError, User>right(user)                         // the head of a chain needs them
        .via(u -> validateUser(u));
```

### 2. "MaybePath<User> cannot be converted to Chainable<? extends EitherPath<…>,B>"

**Cause**: A step must be the chain's own kind of Path. The capability interfaces carry the Path's
family, so javac rejects a step of another kind; the HKJ checker adds `Path type mismatch in via()`.
**Fix**: Convert at the boundary.

<!-- verify -->
```java
EitherPath<OrderError, User> found =
    Path.<OrderError, String>right(id)
        .via(uid -> Path.maybe(userRepository.findById(uid))
            .toEitherPath(new OrderError.UserNotFound(uid)));
```

### 3. "String cannot be converted to Chainable<…>", or "method via … cannot be applied to given types"

**Cause**: The function returns a plain value instead of a Path. javac gives the first for a lambda
and the second for a method reference.
**Fix**: Use `map` for plain transforms, `via` for Path-returning functions.

<!-- verify -->
```java
EitherPath<AppError, ValidatedUser> validated =
    Path.<AppError, User>right(user)
        .map(u -> new User(u.name().strip(), u.email()))   // A -> B, a plain value
        .via(u -> validateUser(u));                        // A -> Path<B>
```

### 4. "lambda body is neither value nor void compatible", or "inference variable B has incompatible bounds"

**Cause**: The first means that a branch of the lambda returns nothing. The second means that the
lambda's result is not the type the target declares, or that its branches return different types.
The `equality constraints` line in the message has the type the target wants, and `lower bounds` the
one the lambda gives.
**Fix**: Return the target's type from every branch. Moving the lambda into a named method shows which
branch does not.

### 5. "EitherPath<DbError,User> cannot be converted to Chainable<? extends EitherPath<? extends AppError,?>,B>"

**Cause**: A step fails with an error the chain does not carry. Read the `Chainable<…>` as "the
chain is typed on `AppError`". A step may fail with a subtype of the chain's error, such as one
variant of a sealed error, but not with an unrelated type or a wider one.
**Fix** for an unrelated error: map it into the chain's inside the step.

<!-- verify -->
```java
EitherPath<OrderError, Address> address =
    Path.<OrderError, User>right(user)
        .via(u -> loadAddress(u)                            // EitherPath<DbError, Address>
            .mapError(OrderError.DatabaseFailed::new));
```

**Fix** for a chain typed on one variant, such as `UserNotFound`, or for `inference variable E has
incompatible bounds`: write the wider type where the chain is typed. The HKJ checker's note names
the place.
- `.<AppError>toEitherPath(...)`, `.<AppError>mapError(Variant::new)` or `Path.<AppError, User>right(...)`
- `.<AppError>mapError(e -> e)` after a helper that returns `EitherPath<UserNotFound, User>`
- `.mapErrorWith(e -> e, semigroup)` on a `ValidationPath` or `EitherOrBothPath`; for `NonEmptyList`
  errors, map the list: `.mapErrorWith(errors -> errors.<AppError>map(e -> e), NonEmptyList.semigroup())`

### 6. "wrong number of type arguments; required 2" on `Chainable<A>` (3 on `Recoverable<E, A>`)

**Cause**: Code names a capability type with the arguments of a release before 0.6.0. Each capability
interface now takes the Path's family first.
**Fix**: Write `Chainable<?, A>`, `Effectful<?, A>` or `Recoverable<?, E, A>` to map, recover and run;
declare the family as a type parameter, `<P, A> Chainable<P, A>`, to chain. The OpenRewrite recipe
`org.higherkindedj.openrewrite.AddPathFamily` does the first for you.

### 7. "cannot find symbol", or "cannot be applied to given types", on an HKJ API you remember

**Cause**: A release after the one you learnt it from removed or renamed it, or the project's
release is older than the API. Examples are a Focus path's `atKey(key)` and `@PathConfig`, and a
no-argument `each()`, which reports "cannot be applied to given types" because `each(instance)`
remains.
**Fix**: Write for the release in the project's build file.
[Upgrading](https://higher-kinded-j.github.io/latest/release-history/upgrading.md) has a table of the
removals in each release from 0.5.0. Each row gives the replacement and, where there is one, the
OpenRewrite recipe that migrates it. It also lists the APIs due to go in the next release.
**Also**: an API deprecated for removal still compiles, but javac's `[removal]` warning fails a
`-Werror` build, and the same page lists its replacement. `fold` on `Try` and `TryPath` changed its
argument order: up to 0.4.x the success function came first, 0.5.x has only `foldFailureFirst`, and
from 0.6.0 `fold` takes the failure function first. A call in the wrong order can compile, so check
it against the project's release.

---

## Core Pattern: Railway-Oriented Pipeline

<!-- verify -->
```java
// Flat, composable, readable
public EitherPath<OrderError, Order> processOrder(String userId, OrderRequest request) {
    return Path.maybe(userRepository.findById(userId))
        .<OrderError>toEitherPath(new OrderError.UserNotFound(userId))
        .via(user -> Path.either(validator.validate(request))
            .<OrderError>mapError(OrderError.ValidationFailed::new)
            .via(validated -> Path.tryOf(() -> paymentService.charge(user, validated.amount()))
                .toEitherPath(OrderError.PaymentFailed::new))
            .map(payment -> createOrder(user, request, payment)));
}
```

`toEitherPath` takes the error **value** here; a `Supplier` overload defers building it to the
`Nothing` branch, for an error that is not free to construct. The `<OrderError>` witness widens the
error from the concrete `UserNotFound` to the sealed parent, which is what the rest of the chain is
typed on. `.<OrderError>mapError` does the same for the inner chain, whose next step fails with
`PaymentFailed`.
A step that needs an earlier binding (`user`, here) nests inside the `via` that bound it; when the
nesting gets deep, reach for `ForPath`, which keeps every binding in scope and stays flat.

Success flows down the pipeline. Failures short-circuit automatically: no `try`/`catch`, no null
checks, no early returns.

---

## Debugging Tips

- Use `.peek(v -> log.debug("value: {}", v))` to observe intermediate values without breaking the chain
- Use method references (`.via(this::lookupOrder)`) instead of lambdas for clearer stack traces
- Stack traces: look for YOUR package name at the top (the failing business logic) and skip library internals (`Either.flatMap`, `EitherPath.via`)
