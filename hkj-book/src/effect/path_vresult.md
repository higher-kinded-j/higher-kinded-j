<!-- description: Run a Java service call later with VResultPath and keep its typed error: a time limit and an open circuit land as a Left, and a declined card is never retried. -->

# VResultPath

<!-- source: Thomas Pynchon, The Crying of Lot 49 (1966), the last chapter; wording checked in studies that quote it -->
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

~~~admonish abstract title="VResultPath at a glance"
| | |
|---|---|
| **Holds** | a `VTask<Either<E, A>>`: work that waits to be run, and gives a `Right` with the value or a `Left` with an error of type `E` |
| **Replaces** | a `CompletableFuture` whose exceptions a caller unwraps to find out what went wrong |
| **Fails with** | the first `Left` a step gives, on the typed track; an exception a step throws stays an exception |
| **Runs when** | a run method is called, and again for each call, on the caller's thread for `unsafeRun()`: see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [VTask](../monads/vtask_monad.md#on-a-vresultpath) and [Either](../monads/either_monad.md) |
| **Choose it when** | the work calls another system and its caller must tell the failures apart; [Path Types Overview](path_types.md) compares the rest |
~~~

~~~admonish info title="What You'll Learn"
- Write a step that waits to be run and fails with a typed error
- Land a time limit and an open circuit as a `Left`, not an exception
- Say which failures a retry repeats, and why a charge has none
- Run calls at once, or race them, and keep every typed error
- Leave the path for a `VTask`, an `EitherPath` or a `VTaskPath`
~~~

~~~admonish example title="See Example Code"
**The first section of this page is [VResultPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vresult/VResultPathBook.java) and its [VResultPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vresult/VResultPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. A longer program: [EnhancedOrderWorkflow.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/order/workflow/EnhancedOrderWorkflow.java).
~~~

---

## In use: paying for an order {#in-use}

The order service's pay step calls the payment gateway, and a gateway can be slow, down or simply unwilling. On an [`EitherPath`](path_either.md) the step charged the card on the line that built it. Here it waits to be run, and each way the gateway can let it down becomes one of the service's own errors:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vresult/VResultPathBook.java:pay}}
```

`charge` reads top to bottom, each line wrapping the ones before it:

1. `Path.vresultDefer` takes a supplier of an `Either`, and does not call it until the path is run. The gateway is asked then. The two types are written out for the reader: the error is the gateway's own until `mapError`.
2. `mapError` turns the gateway's refusal into the service's `PaymentDeclined`, as it did on `EitherPath`.
3. `withCircuitBreaker` puts a [circuit breaker](../resilience/circuit_breaker.md) round the call: once enough calls have thrown, it stops asking the gateway for a while. The function says what an open circuit becomes: `PaymentUnavailable`.
4. `withTimeout` gives the whole of it a time limit, and says what running out of time becomes: `PaymentUnavailable` again. The charge is interrupted, and the `Left` arrives once it has stopped, as [Timeouts](path_vtask.md#timeouts) explains.

There is no `withRetry`. A retry repeats a call that threw, and a call that threw may still have taken the money.

`payable` finds the order and applies the rule when the path is run:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vresult/VResultPathBook.java:payable}}
```

`unsafeRun()` runs the path and hands back the `Either`. A step that threw still throws here. Here it is for an order that can be paid, a card the gateway refuses, and an order that has shipped:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vresult/VResultPathBook.java:outcomes}}
```

Nothing is looked up or charged before that call:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vresult/VResultPathBookTest.java:waits}}
```

A test draws the run for a gateway that never answers, with a limit of 50 milliseconds. Each line is a step with the track its value left on:

<pre class="hkj-railway-diagram" role="img" aria-label="The pay step for a gateway that does not answer in time. Payable leaves the order on the success track as a Right. Charge moves to the failure track with a Left holding PaymentUnavailable.">
{{#include ../../../hkj-examples/src/test/resources/golden/effect-vresultpath-railway.html.golden}}</pre>

In words: the time ran out, and the caller got a `Left` it can switch over, where a `VTaskPath` would have failed with a `TimeoutException`.

An open circuit lands the same way, and the gateway is not asked at all:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vresult/VResultPathBook.java:breaker}}
```

The breaker counts calls that throw. A declined card is an answer, not a fault, so it does not count: `VResultPathBookTest` declines twenty charges and finds the circuit still closed. A charge that this time limit cuts short counts as neither, so a gateway that is only slow does not open the circuit. The breaker's own `callTimeout` is the setting for that.

~~~admonish note title="`OrderError` so far"
`NotFound`, `AlreadyShipped`, and `CheckoutError` with `PaymentDeclined` and `PaymentUnavailable`. This page adds none, and gives `PaymentUnavailable` its two real sources: a time limit and an open circuit.
~~~

~~~admonish tip title="At the Spring boundary"
The [Spring Boot starter](../spring/spring_boot_integration.md) has no handler for a `VResultPath`. Convert at the edge: `toEitherPath()` runs the path and gives an `EitherPath`, and `toVTaskPath(...)` gives a `VTaskPath`, both of which a controller can return.
~~~

~~~admonish tip title="You can ship now"
`Path.vresultDefer` for a call that answers with an `Either`, `via` to chain and `unsafeRun()` at the edge are enough to call another system and keep its failures typed. Add `withTimeout` and `withCircuitBreaker`, each with the error it should become. The rest of the page lists the other operations.
~~~

~~~admonish question title="Checkpoint: where does the timeout go?" id="check-vresultpath-timeout"
The gateway does not answer within the limit. A caller wraps `pay(...).unsafeRun()` in a `try`, and catches `RuntimeException` to handle the timeout. Does the catch block run?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-vresultpath-timeout-answer"
**No.** `withTimeout(limit, onTimeout)` puts the error `onTimeout` gives on the typed track, so `unsafeRun()` returns a `Left` holding `PaymentUnavailable` and throws nothing. The caller handles it where it handles a declined card: in a `switch` over the `Left`. `VResultPathBookTest` holds this. Where this lives: [In use](#in-use).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vresult/VResultPathBookTest.java:time_limit}}
```
~~~

~~~admonish question title="Checkpoint: a retry around a declined card" id="check-vresultpath-one-attempt"
A colleague adds `.withRetry(RetryPolicy.fixed(3, ...))` to the charge. The gateway declines the card. How many times is it asked?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-vresultpath-one-attempt-answer"
**Once.** A retry repeats a call that threw. A `Left` is a decision the step reached, and asking again would get the same one, so the path ends with it at the first attempt. `VResultPathBookTest` counts one charge. The retry is still a mistake on a charge, and the test marks it as one. Where this lives: [Resilience](#resilience).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vresult/VResultPathBookTest.java:one_attempt}}
```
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

The first failure cancels the other call. A `Left` becomes the result, and a thrown exception fails the path. `zipWith` and `zipWith3` run their paths one after the other instead, and stop at the first `Left`. `VTaskPath.zipWith` runs both at once. To call a path once for each element of a list, return `VResultPath.allSucceed` from a `from` step. [ForPath Parallel Composition](forpath_comprehension.md#vresultpath-typed-errors-run-at-once) has the details.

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

~~~admonish info title="Hands-On Learning"
Practise charging a card with a time limit, in Exercise 5 of [Tutorial 02: Effect Path Advanced](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial02_EffectPathAdvanced.java) (8 exercises).
~~~

~~~admonish tip title="See Also"
- [VTaskPath](path_vtask.md) - The async half
- [EitherPath](path_either.md) - The typed-error half and the shared vocabulary
- [The Railway](effect_path_overview.md) - The railway model every Path follows
~~~

---

**Previous:** [VTaskPath](path_vtask.md)
**Next:** [Capstone: Placing an Order](capstone.md)
