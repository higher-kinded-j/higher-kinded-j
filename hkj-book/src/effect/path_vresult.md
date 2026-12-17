# VResultPath

> _"Behind the hieroglyphic streets there would either be a transcendent meaning, or only the earth."_
>
> — Thomas Pynchon, *The Crying of Lot 49*

_Async work that can fail with a typed, domain error: the railway for the shape real services actually have._

Pynchon's binary is a dread; for a service call it is the goal. Every remote request settles onto exactly one of two channels: a value, or a typed, domain reason it produced none. `VTask<Either<E, A>>` (call something remote, get back either a value or a typed failure) is the single most common effect stack in real services. HKJ models both halves well separately (`VTaskPath` for async, `EitherPath` for typed errors); `VResultPath<E, A>` is their composition as a first-class path, so neither `Kind` ceremony nor a hand-rolled `EitherT` bridge ever surfaces:

<!-- verify -->
``` java
VResultPath<OrderError, OrderResult> process(OrderRequest request) {
    return validateShippingAddress(request.shippingAddress())    // VResultPath<OrderError, Address>
        .via(addr     -> lookupAndValidateCustomer(request.customerId()))
        .via(customer -> buildValidatedOrder(request, customer))
        .via(order    -> reserveThenFulfil(order))               // short-circuits on first failure
        .recoverWith(this::retryOnce)                            // typed-error-aware recovery
        .mapError(this::enrich);                                 // transform the error channel
}
```

It speaks the family vocabulary exactly (`map`/`via`/`then` on the success channel, `mapError`/`recover`/`recoverWith`/`orElse`/`bimap` on the error channel), so it reads as "an `EitherPath` that happens to be async". `run()` returns the carrier `VTask<Either<E, A>>` for the boundary; nothing executes until it runs, and defects (thrown exceptions) stay on the `VTask` failure channel, never masquerading as typed errors.

~~~admonish info title="What You'll Learn"
- Constructing VResultPath with the `Path.vresult*` factories
- Running independent calls at once with `ForPath.par`, and chaining the rest with `ForPath`
- Speaking the family vocabulary (`map`/`via`/`then`, `mapError`/`recover`/`recoverWith`/`bimap`) over `VTask<Either<E, A>>`
- Outcome-aware structured concurrency: `firstSuccess`, `allSucceed`, `allSucceedAccumulating`, `withTimeout`, `bracketOutcome`
- Railway-aware resilience: `withRetry`/`withCircuitBreaker`/`withBulkhead`/`withTimeout`
- Escaping the path back to `VTask<Either<E, A>>`, `EitherPath`, or `VTaskPath`
~~~

~~~admonish example title="See Example Code:"
[EnhancedOrderWorkflow.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/order/workflow/EnhancedOrderWorkflow.java)
~~~

---

## Construction

<!-- verify -->
``` java
VResultPath<E, A> p1 = Path.vresultRight(value);          // pure success
VResultPath<E, A> p2 = Path.vresultLeft(error);           // typed failure
VResultPath<E, A> p3 = Path.vresultEither(either);        // lift a decided Either
VResultPath<E, A> p4 = Path.vresult(vtaskOfEither);       // lift the carrier
VResultPath<E, A> p5 = Path.vresultDefer(() -> decide()); // defer the decision itself
```

---

## Several calls in one comprehension {#several-calls}

`ForPath` keeps every value a later step needs in scope. `par` runs calls that do not depend on each other at once, each on a virtual thread of its own:

<!-- verify -->
``` java
VResultPath<OrderError, OrderResult> place(OrderRequest request) {
    return ForPath.par(
            lookupAndValidateCustomer(request.customerId()),       // these two calls
            validateShippingAddress(request.shippingAddress()))    // run at once
        .from(t -> buildValidatedOrder(request, t._1()))           // then this, after both
        .from(t -> reserveThenFulfil(t._3()))
        .yield((customer, address, order, result) -> result);
}
```

The first failure cancels the other call. A `Left` becomes the result, and a thrown exception fails the path. `zipWith` and `zipWith3` run their paths one after the other instead, and stop at the first `Left`. `VTaskPath.zipWith` runs both at once. To call a path once for each element of a list, return `VResultPath.allSucceed` from a `from` step. [ForPath Parallel Composition](forpath_par.md#vresultpath-typed-errors-run-at-once) has the details.

---

## Outcome-aware structured concurrency {#outcome-aware-structured-concurrency}

The structured-concurrency surface keeps typed failures **in the value channel**: no thrown-and-recovered domain errors, no `instanceof` bridges, no side flags.

<!-- verify -->
``` java
// First warehouse to succeed wins; typed failures do not abort, they're collected.
VResultPath<NonEmptyList<OrderError>, Reservation> fromAnyWarehouse =
    VResultPath.firstSuccess(List.of(warehouse1, warehouse2, warehouse3))
        .withTimeout(Duration.ofSeconds(10), () -> NonEmptyList.of(OrderError.timeout()));

// Compensation is decided from the result value, not an AtomicBoolean.
VResultPath<OrderError, OrderResult> fulfilled =
    VResultPath.bracketOutcome(
        reserveInventory(order),                              // acquire
        reservation -> payThenShip(order, reservation),       // use
        (reservation, outcome) -> outcome.isRight()
            ? confirm(reservation)
            : releaseAndRefund(reservation),                  // release sees the outcome
        SystemError::fromDefect);                             // defects join the typed channel here
```

- **`firstSuccess`**: first `Right` wins and cancels the rest; if every candidate fails, the result is `Left` of **all** their errors (`NonEmptyList`, in candidate order). A winning `Right` outranks defects: a candidate that throws is a defect, and it fails the race only when no candidate ever succeeds.
- **`allSucceed`**: fail-fast; the first typed failure cancels the remaining tasks and becomes the result.
- **`allSucceedAccumulating`**: run everything to completion, unless a task throws, and collect every typed failure at once. A task that throws is a defect: it fails the whole operation and cancels the tasks still running.
- **`withTimeout(duration, onTimeout)`**: a timeout becomes the designated typed error, on the railway.
- **`bracketOutcome`**: once the resource is acquired, release *always* runs and receives the outcome as an `Either<Maybe<E>, B>`, so confirm-vs-compensate is decided from the result. A typed failure from `acquire` skips both `use` and `release`, since nothing was acquired. This is the substrate the order example's deferred compensation Saga hangs on.
  - A typed failure from `use` arrives as `Left(Just(error))`. A defect inside `use` is typed through `onDefect` first, so it arrives the same way whenever `onDefect` can build one.
  - If `onDefect` throws or returns null, release still runs and sees `Left(Nothing)`. The path then fails with what `onDefect` threw, or with a `NullPointerException` whose cause is the defect.
- **`bracketOutcome` after a cancellation**: release runs with the interrupt status cleared, so a release that blocks is not cut short, and the status is restored afterwards. When `use` throws an `InterruptedException`, the status is set again once release has run, so code after the path still sees it.

~~~admonish note title="Why these live on VResultPath, not Scope"
`Scope.firstSuccess(...)` would read naturally, but `Scope` lives in `hkt.vtask`, which `hkt.effect` depends on; statics there referencing `VResultPath` would create a package cycle. The combinators sit on `VResultPath`, implemented over the same `Scope`/`ScopeJoiner` substrate, where `ScopeJoiner.firstSuccessEither()` is the `Either`-aware joiner.
~~~

---

## Resilience

The full `with*` resilience vocabulary chains directly on the path, and every combinator is railway-aware: a typed `Left` is a *value*, not a fault. Each combinator wraps everything chained before it, so chain them innermost first, as [The Correct Order](../resilience/combined.md#the-correct-order) explains:

<!-- verify -->
``` java
VResultPath<OrderError, Reservation> guarded =
    reserveInventory(order)
        .withCircuitBreaker(breaker, open -> OrderError.unavailable("inventory"))
        .withRetry(error -> error instanceof OrderError.SystemError, policy)
        .withBulkhead(bulkhead, full -> OrderError.busy("inventory"))
        .withTimeout(Duration.ofSeconds(5), () -> OrderError.timeout());
```

The breaker counts each attempt that throws. An open circuit lands as `Unavailable`, a case of its own rather than a `SystemError`, so the retry's predicate does not select it and the retry stops there. A fault returned as a `Left` is retried but never counted, so let a fault the breaker should see throw. The timeout bounds the whole of it, waits included.

- **`withRetry(policy)`**: retries *defects* (thrown exceptions) only; a `Left` is a business decision and completes the path as-is, never retried.
- **`withRetry(retryOn, policy)`**: railway-aware; additionally retries a `Left` that `retryOn` selects (e.g. a transient `SystemError`); on exhaustion the **last `Left`** is returned, keeping the error on the typed channel.
- **`withRetry(retryOn, delayHint, policy)`**: the railway-aware retry, where `delayHint` reads how long a selected `Left` asks to wait, as [A Wait the Typed Error Carries](../resilience/retry.md#a-wait-the-typed-error-carries) shows.
- **`withCircuitBreaker(breaker[, onOpen])`**: a `Left` never trips the breaker (it is a successfully computed value); only defects count. With `onOpen`, an open-circuit rejection lands as a typed `Left` instead of a defect.
- **`withBulkhead(bulkhead[, onFull])`**: bounds how many callers run the computation concurrently; with `onFull`, a rejection lands as a typed `Left`.
- **`withTimeout(duration, onTimeout)`**: as above, the timeout becomes the designated typed error, on the railway. The computation is interrupted, and the `Left` arrives once it has stopped. Put `detachOnCancel()` before it for the `Left` on time, as [VTaskPath](path_vtask.md#timeouts) explains.

Because the path is lazy, protection wraps the *computation*: apply the combinators before the boundary `run()`. Do not wrap a non-idempotent step, such as a payment without an idempotency key, in retry. See [Resilience Patterns](../resilience/ch_intro.md) for the per-carrier availability table and per-step guidance.

---

## Escaping the path

<!-- verify -->
``` java
VTask<Either<E, A>> carrier = path.run();                 // the boundary type
Either<E, A>        result  = path.unsafeRun();           // blocking: a typed failure is a Left
EitherPath<E, A>   decided = path.toEitherPath();         // blocking: runs the task
VTaskPath<A>       collapsed = path.toVTaskPath(e -> new DomainException(e)); // typed error -> failure channel
VTask<B>           folded  = path.fold(this::onError, this::onValue);
```

~~~admonish tip title="See Also"
- [VTaskPath](path_vtask.md) - The async half
- [EitherPath](path_either.md) - The typed-error half and the shared vocabulary
- [Effect Path Overview](effect_path_overview.md) - Where every path sits in the lattice
~~~

---

**Previous:** [VTaskPath](path_vtask.md)
**Next:** [Composition Patterns](composition.md)
