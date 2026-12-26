<!-- description: Return a typed error from a chain of Java steps with EitherPath: the first error stops the chain, and mapError turns another system's error into your own. -->

# EitherPath

_A chain of steps that stops at the first typed error._

~~~admonish abstract title="EitherPath at a glance"
| | |
|---|---|
| **Holds** | an `Either<E, A>`: a `Right` with the value, or a `Left` with an error of type `E` |
| **Replaces** | a method that throws a checked exception, and the `try`/`catch` its caller writes |
| **Fails with** | the first error a step gives; the steps after it are skipped |
| **Runs when** | at once, on the thread that builds the chain: see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [Either](../monads/either_monad.md) |
| **Choose it when** | a caller must know which error stopped the work. For every error at once, choose [ValidationPath](path_validation.md); [Path Types Overview](path_types.md) compares the rest |
~~~

~~~admonish info title="What You'll Learn"
- Chain steps that can each fail with a typed error
- Turn another system's error into your own with `mapError`
- Recover from an error with a value, or with another Path
- Say when an `EitherPath`'s steps run
- Wrap an `Either` in an `EitherPath`, and take it back
~~~

~~~admonish example title="See Example Code"
**The code on this page is [EitherPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java) and its [EitherPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/either/EitherPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. Longer programs: [ErrorHandlingExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ErrorHandlingExample.java), [EitherPathBimapExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EitherPathBimapExample.java) and [ServiceLayerExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ServiceLayerExample.java).
~~~

## In use: paying for an order {#in-use}

The order service's pay step finds the order, refuses one that has shipped, and charges the payment gateway.

The page's code needs three imports from the library:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
```

Three things can go wrong, and the caller needs to know which:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:pay}}
```

`OrderError` is the service's sealed error type, and every step of `pay` fails with it. The gateway does not know that type. It answers with an `Either<GatewayDeclined, PaymentReceipt>`, so `charge` wraps the answer with `Path.either`, and `mapError` turns the gateway's refusal into the service's `PaymentDeclined`. That is the place for `mapError`: at the edge, where another system's error enters your code.

~~~admonish note title="`OrderError` so far"
`NotFound` and `AlreadyShipped` came with the Quickstart. This page adds `PaymentDeclined` here and `PaymentUnavailable` under [the fine print](#the-fine-print), grouped as `CheckoutError`, so a `switch` that does not care which can handle both in one arm.
~~~

Here is the step for an order that can be paid, a card the gateway refuses, and an order that has shipped:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:outcomes}}
```

A test draws the third run by running `pay`'s three steps on the shipped order. Each line is a step with the track its value left on: a double line for success, a single line for failure.

<pre class="hkj-railway-diagram" role="img" aria-label="The pay step for an order that has shipped. Find leaves the order on the success track as a Right. requireNotShipped moves to the failure track with a Left holding AlreadyShipped. Charge is skipped.">
{{#include ../../../hkj-examples/src/test/resources/golden/effect-eitherpath-railway.html.golden}}</pre>

In words: the rule refused the order, so the gateway was never asked.

`EitherPath` is an *eager* carrier: by the time you hold one, its steps have run. `run()` hands over the `Either` and runs nothing:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/either/EitherPathBookTest.java:eager}}
```

[When Does It Run, and Where?](path_types.md#when-does-it-run) sets this beside the Paths that wait to be run.

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `EitherPath` as it is: a `Right` becomes the response body, and a `Left` becomes an error response with the status its error type maps to.
~~~

~~~admonish tip title="You can ship now"
`Path.either` to wrap a result, `via` to chain a step that can fail, and `mapError` at each edge are enough to write a service method whose caller can tell every failure apart. The rest of the page lists the other operations, then the fine print.
~~~

~~~admonish question title="Checkpoint: when is the card charged?" id="check-eitherpath-charged-when"
A method builds `Path.either(gateway.charge(order, amount))` and returns the path. Nothing has called `run()` on it yet. Has the card been charged?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-eitherpath-charged-when-answer"
**Yes, once.** An `EitherPath` is eager: it holds a result that already exists, so the charge had to happen to build it. Calling `run()` twice charges nothing more. `EitherPathBookTest` holds this. Where this lives: [In use](#in-use).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/either/EitherPathBookTest.java:charged_at_once}}
```
~~~

~~~admonish question title="Checkpoint: which error, and what ran?" id="check-eitherpath-first-error"
`pay` is called with an id that no order has. Which error does `run()` give? How many times do `requireNotShipped` and the gateway run?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-eitherpath-first-error-answer"
**`NotFound`, and neither runs.** The first step gave the error, so both `via` steps were skipped: the error is the first one a step gives, never a later one. `EitherPathBookTest` counts no call of the rule and no charge. Where this lives: [In use](#in-use).
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.right`, `Path.left`, `Path.either` | make an `EitherPath` from a value, an error or an `Either` | [Creation](#creation) |
| `map`, `via`, `zipWith` | change the value, chain a step that can fail, join two results | [Core Operations](#core-operations) |
| `recover`, `recoverWith`, `orElse`, `mapError`, `ensure` | replace an error, change its type, or turn a success into one | [Error Handling](#error-handling) |
| `bimap` | change both sides in one call | [Bifunctor Operations](#bifunctor-operations) |
| `run`, `fold`, `getOrElse` | take the result out | [Extraction](#extraction) |
| `peek`, `peekLeft` | act on a side and hand the path on | [Either or EitherPath](#either-or-eitherpath) |

Each section's code runs in one program, so a value made in one section, such as `found` or `missing`, is used in the next.

### When another Path fits better {#when-to-use}

- To collect *all* the errors, not the first: [ValidationPath](path_validation.md).
- When absence is not an error: [MaybePath](path_maybe.md).
- When the steps call other services and should wait to be run: [VResultPath](path_vresult.md), which is this Path's typed error on virtual threads.

## Creation {#creation}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:creation}}
```

## Core Operations {#core-operations}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:core}}
```

`zipWith` keeps one error. To report every invalid field of a request, use [ValidationPath](path_validation.md).

## Error Handling {#error-handling}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:errors}}
```

`mapError` changes `E` for every step after it. So it usually sits on the step whose error it translates, as `charge` does, and not on the whole chain.

## Bifunctor Operations {#bifunctor-operations}

An `EitherPath` has two sides to change, which is what "bifunctor" means. `bimap(errorFn, successFn)` is `mapError(errorFn)` and `map(successFn)` in one call, and only the function for the side that is present runs:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:bimap}}
```

## Extraction {#extraction}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:extraction}}
```

`describe` is the `fold` in that listing:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:describe}}
```

## Either or EitherPath {#either-or-eitherpath}

An `Either` holds a result. Return it from a method, store it, or pass it on. To run steps along it, wrap it in an `EitherPath` with `Path.either`, chain the steps, and take the `Either` back with `run()`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:lift}}
```

`Either`'s own `ifRight` and `ifLeft` return nothing, so a chain ends at them. `peek` and `peekLeft` run the same action and hand the path on.

## The fine print {#the-fine-print}

### Resilience: the static step combinators {#resilience-step-combinators}

A retry or a time limit has to wrap work that has not run yet, and an `EitherPath` has already run. So on `EitherPath` the `with*` methods are static, and take the step as a `Supplier` that builds the path:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/either/EitherPathBook.java:resilience}}
```

A time limit that runs out gives the error you name, as a `Left`. The gateway was still asked, so the charge may have been taken:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/either/EitherPathBookTest.java:time_limit}}
```

`withRetry` tries again after a thrown failure. A `Left` is an answer, not a fault, so it comes back after one attempt:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/either/EitherPathBookTest.java:left_not_retried}}
```

That is why the retry here is on the courier's quote and not on the charge: a payment is never retried without a key that makes the second charge safe. `withRetry` also takes a predicate that names which `Left`s to try again, and `withCircuitBreaker` and `withBulkhead` follow the same shape. [Resilience Patterns](../resilience/ch_intro.md) covers all four, and the order to combine them in.

~~~admonish info title="Hands-On Learning"
Practise chaining an `EitherPath` and recovering from its errors in [Tutorial 01: Effect Path Basics](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial01_EffectPathBasics.java) (9 exercises).
~~~

~~~admonish tip title="See Also"
- [Either](../monads/either_monad.md): the type this Path holds
- [ValidationPath](path_validation.md): every error, where this Path keeps the first
- [VResultPath](path_vresult.md): the same typed error for work that waits to be run
- [Resilience Patterns](../resilience/ch_intro.md): retry, timeout, circuit breaker and bulkhead across the Path family
~~~

---

**Previous:** [The Railway](effect_path_overview.md)
**Next:** [ValidationPath](path_validation.md)
