<!-- description: Chain Java steps that may find nothing with MaybePath: a missing value skips the later steps, with no null check and no Optional chain. -->

# MaybePath

_A chain of steps that may find nothing, where nothing needs no reason._

~~~admonish abstract title="MaybePath at a glance"
| | |
|---|---|
| **Holds** | a `Maybe<A>`: a `Just` with the value, or `Nothing` |
| **Replaces** | a chain of null checks, and an `Optional` unwrapped by hand to join a chain with typed errors |
| **Fails with** | `Nothing`, which carries no reason; the steps after it are skipped |
| **Runs when** | at once, on the thread that builds the chain: see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [Maybe](../monads/maybe_monad.md) |
| **Choose it when** | a missing value is an ordinary answer and no caller asks why. When a caller must know why, choose [EitherPath](path_either.md); [Path Types Overview](path_types.md) compares the rest |
~~~

~~~admonish info title="What You'll Learn"
- Chain steps that may each find nothing
- Wrap an `Optional`, a nullable value or a `Maybe`
- Fall back to another search, or keep a value only if it passes a test
- Name an error for "nothing there" once a caller needs one
- Use `OptionalPath`, the same over Java's `Optional`
~~~

~~~admonish example title="See Example Code"
**The code on this page is [MaybePathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java) and its [MaybePathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/maybe/MaybePathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. Longer programs: [BasicPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/BasicPathExample.java) and [ChainedComputationsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ChainedComputationsExample.java).
~~~

## In use: how many are on the order? {#in-use}

A screen in the order service shows how many of one item an order holds. The order may not exist, and the order may have no line for that item. Neither is an error to this screen: it shows "none".

The page's code needs these imports from the library:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.maybe.Maybe;
```

The lookup is a chain of three steps:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:quantity}}
```

The repository's `findById` gives an `Optional<Order>`, as a Spring Data repository does, and `Path.maybe` wraps it. `via` runs the search for the line, which may itself find nothing. `map` reads the quantity. A step that finds nothing ends the chain, and the steps after it are skipped, as in an `Optional` chain.

Here is the question asked of an order that holds two lamps, for an item it does not hold, and for an order that does not exist:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:outcomes}}
```

The last two answers are the same `Nothing`. That is the point of this Path, and its limit: it cannot say which search came back empty. A test holds that a step after `Nothing` does not run:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/maybe/MaybePathBookTest.java:skipped}}
```

`MaybePath` is an *eager* carrier: by the time you hold one, its steps have run. `run()` hands over the `Maybe` and runs nothing:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/maybe/MaybePathBookTest.java:eager}}
```

~~~admonish tip title="Plain Java wins here"
For one lookup that ends where it starts, `Optional`'s own `flatMap` and `map` read the same. `MaybePath` earns its place when the lookup joins other Paths: `toEitherPath` names the error once a caller asks why, `zipWith` joins two lookups, and a controller returns it as it is.
~~~

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `MaybePath` as it is: a `Just` becomes the response body, and `Nothing` becomes a 404.
~~~

~~~admonish tip title="You can ship now"
`Path.maybe` to wrap a search, `via` to chain a step that may find nothing, and `getOrElse` for the value at the end are enough for a lookup whose caller does not ask why. The rest of the page lists the other operations, then `OptionalPath`, then the fine print.
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.just`, `Path.nothing`, `Path.maybe` | make a `MaybePath` from a value, from nothing, or from an `Optional`, a nullable value or a `Maybe` | [Creation](#creation) |
| `map`, `via`, `zipWith` | change the value, chain a step that may find nothing, join two values | [Core Operations](#core-operations) |
| `orElse`, `filter`, `toEitherPath` | try another search, keep a value that passes a test, name an error for nothing | [Recovery](#recovery) |
| `run`, `getOrElse`, `fold` | take the result out | [Extraction](#extraction) |

Each section's code runs in one program, so a value made in one section, such as `found` or `missing`, is used in the next.

### When another Path fits better {#when-to-use}

- When a caller must know why the value is missing: [EitherPath](path_either.md).
- When the code you wrap throws: [TryPath](path_try.md).
- When a method must hand a Java `Optional` on: [OptionalPath](#optionalpath), on this page.

## Creation {#creation}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:creation}}
```

`Path.maybe` takes whichever of the three you hold. Given a repository's `Optional<Order>`, it gives a `MaybePath<Order>`, not a path of an `Optional`.

## Core Operations

Each operation acts on the value when there is one, and passes `Nothing` on untouched:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:core}}
```

## Recovery

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:recovery}}
```

`toEitherPath` is how a `MaybePath` joins a chain with typed errors: `Nothing` becomes a `Left` of the error you name, and a `Just` becomes a `Right`. The Quickstart's first line is this call. `mapError` does the same from a function.

## Extraction

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:extraction}}
```

`fold` takes one function for each case:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:describe}}
```

[Leaving the railway](effect_path_overview.md#leaving-the-railway) sets these beside the ways out of the other Paths.

## OptionalPath: The Same over `java.util.Optional` {#optionalpath}

`OptionalPath<A>` wraps a Java `Optional<A>`, and `run()` gives the `Optional` back. Choose it where a method must return an `Optional` to code you do not own. Otherwise wrap the `Optional` with `Path.maybe`: `MaybePath` adds `orElse`, `recover` and `mapError`, which `OptionalPath` lacks, and `toMaybePath()` crosses to it.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/maybe/MaybePathBook.java:optional}}
```

`Path.optional` wraps an `Optional`, `Path.present` a value and `Path.absent` nothing. `map`, `via`, `getOrElse` and `fold` work as they do on a `MaybePath`. The type's own page is [Optional](../monads/optional_monad.md).

## The fine print {#the-fine-print}

- **`Path.just(null)` throws**, since a `Just` always holds a value. For a value that may be null, use `Path.maybe`.
- **A `map` whose function returns null gives `Nothing`**, so a getter that may return null needs no extra step:

  ```java
  {{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/maybe/MaybePathBookTest.java:null_from_map}}
  ```

- **`getOrElse(null)` throws.** A null is not a default; to leave with a nullable value, use `fold`.
- **`Nothing` says nothing about why.** Two searches in one chain give the same `Nothing`, as the [first example](#in-use) shows. Name the error at the step that knows it, with `toEitherPath`.

~~~admonish info title="Hands-On Learning"
Practise creating, changing and combining a `MaybePath` in [Tutorial 01: Effect Path Basics](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial01_EffectPathBasics.java) (9 exercises).
~~~

~~~admonish tip title="See Also"
- [Maybe](../monads/maybe_monad.md): the type a `MaybePath` holds
- [EitherPath](path_either.md): the same chain when absence needs a reason
- [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md): an `Optional` chain rewritten step by step
~~~

---

**Previous:** [Path Types Overview](path_types.md)
**Next:** [TryPath](path_try.md)
