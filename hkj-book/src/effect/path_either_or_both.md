<!-- description: Return a value together with non-fatal warnings from a chain of Java steps with EitherOrBothPath: a refusal stops the chain, and a warning travels with the value. -->

# EitherOrBothPath

_A chain of steps that can succeed, refuse, or succeed with warnings._

~~~admonish abstract title="EitherOrBothPath at a glance"
| | |
|---|---|
| **Holds** | an `EitherOrBoth<L, A>`: a `Right` with the value, a `Left` with what stopped it, or a `Both` with the value and its warnings |
| **Replaces** | a result object with a `List<String> warnings` field, and the logging that loses a warning nobody returned |
| **Fails with** | a `Left`, which skips the later steps; a `Both` is a success, and its warnings travel on |
| **Runs when** | at once, on the thread that builds the chain, as the eager Paths in [When Does It Run, and Where?](path_types.md#when-does-it-run) do |
| **Type page** | [EitherOrBoth](../monads/either_or_both_monad.md) |
| **Choose it when** | the work can finish and still have something to tell the caller. For errors alone, with no partial value, choose [ValidationPath](path_validation.md); [Path Types Overview](path_types.md) compares the rest |
~~~

~~~admonish info title="What You'll Learn"
- Return a value with a warning beside it
- Chain steps so that a refusal stops them and a warning travels on
- Collect every warning from results that do not depend on each other
- Recover from a refusal
- Decide what happens to warnings when you leave for another Path
~~~

~~~admonish example title="See Example Code"
**The code on this page is [EitherOrBothPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java) and its [EitherOrBothPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EitherOrBothPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. A longer program: [EitherOrBothPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EitherOrBothPathExample.java).
~~~

## In use: an item sent in place of another {#in-use}

The order service checks each line of an order against stock. Most lines are sent as ordered. A discontinued item is sent as its replacement, and the customer should be told. An item the service has never heard of cannot be sent at all.

The page's code needs these imports from the library:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
```

There are three outcomes, and the middle one is neither a clean success nor a failure:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:stocked}}
```

Here is one line of each kind:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:outcomes}}
```

The `Both` is a success: `map`, `via` and `getOrElse` see its value, and `warnings()` hands back what came with it. A step after it adds its own warnings to the ones it carries, and a step after a `Left` does not run:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EitherOrBothPathBookTest.java:via_stops}}
```

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `EitherOrBothPath` as it is. A `Right` becomes a 200 with the value as its body. A `Both` becomes the same 200, with its warnings in the `X-Hkj-Warnings` response header. A `Left` becomes an error response whose status is chosen by the starter's [error type to HTTP status mapping](../spring/spring_boot_integration.md#error-type-http-status-mapping).
~~~

~~~admonish tip title="You can ship now"
`Path.rightNel`, `Path.bothNel` and `Path.leftNel` to make the three outcomes, and `via` to chain them, are enough to return a value with its warnings. The rest of the page lists the other operations, then the fine print.
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.rightNel`, `Path.bothNel`, `Path.leftNel`, `Path.both` | make the three outcomes, with a `NonEmptyList` of warnings or a `Semigroup` of your own | [Creation](#creation) |
| `via`, `zipWith` | chain a step; a `Left` stops the chain | [Short-circuit](#short-circuit-via) |
| `zipWithAccum`, `andAlso`, `andThen` | join results that do not depend on each other, keeping every warning | [Accumulating](#accumulating-zipwithaccum) |
| `EitherOrBoth.accumulate()` | the same for any number of fields | [Open-arity assembly](#open-arity-assembly-eitherorbothaccumulate) |
| `recover`, `recoverWith`, `orElse`, `mapErrorWith` | replace a `Left`, or change the warning type | [Recovery](#recovery) |
| `toEitherPathDroppingWarnings` and the other conversions | leave for another Path | [Conversions](#conversions) |
| `run`, `getOrElse`, `warnings` | take the value out, and what came with it | [In use](#in-use) |

### When another Path fits better {#when-to-use-it}

| Need | Use |
|------|-----|
| Every error, and no partial value | [ValidationPath](path_validation.md) |
| Success or one failure, stopping at the first | [EitherPath](path_either.md) |

## Creation

The `rightNel`, `leftNel` and `bothNel` factories keep warnings in a [`NonEmptyList`](../monads/nonemptylist_monad.md), so the common case needs no `Semigroup`, the rule for joining two warnings:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:create}}
```

For a warning type of your own, give the `Semigroup` that combines two of them:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:custom_semigroup}}
```

## The Railway View

`via` runs its step on a `Right` or a `Both`. A step can succeed, succeed with a warning, or fail:

<pre class="hkj-railway-diagram" role="img" aria-label="Three tracks: Both, Right and Left. A value that passes every step without a warning stays on the Right track to the end, and comes out as a value. At a via that warns, it moves up to the Both track, passes later steps with its warnings, and comes out as a value and its warnings. At a via that fails, it drops to the Left track, and comes out as an error. From the Left track, recover leads back to the Right track.">
<span class="hkj-rail-warn"><b>Both</b>  ┄┄┄┄┄●┄┄┄┄●┄┄┄┄┄┄┄┄▶ value + warnings</span>
         <span class="hkj-rail-warn">╱ warns</span>
<span class="hkj-rail-ok"><b>Right</b> ══●═══════●═══════●═▶ value</span>
       <span class="hkj-rail-ok">via     via     ╱ recover</span>
                 <span class="hkj-rail-err">╲    ╱</span>
<span class="hkj-rail-err"><b>Left</b>  ────────────●──●────▶ error</span>
</pre>

In words: a `Both` keeps its warnings, and a later step can add to them. A `Left` skips every step until a `recover`. When a step after a `Both` fails, the `Left` holds the warnings and the error together. `recover` gives a plain `Right`, so its function is the last place to read the warnings.

## Two Modes of Composition

Like `ValidationPath`, `EitherOrBothPath` can stop at the first refusal or collect from every side.

### Short-circuit (`via`)

`via` chains steps where each needs the one before. A `Left` stops the chain, and a `Both` carries its warnings forward:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:via}}
```

### Accumulating (`zipWithAccum`)

`zipWithAccum` joins results that do not depend on each other, and keeps every warning, even when one side is a `Left`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:zip_accum}}
```

A test holds the case with a `Left`: the result is a `Left`, and it holds the swapped lamp's warning beside the refusal:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/EitherOrBothPathBookTest.java:accum_across_left}}
```

`andAlso` and `andThen` do the same and keep one side's value.

~~~admonish warning title="`via` and `zipWith` stop at a `Left`; `zipWithAccum` collects"
`via` and `zipWith` stop at the first `Left`, and the other side's warnings are dropped. `zipWithAccum` and `andAlso` collect every warning. Choose by what the steps need: `via` where one step uses another's result, `zipWithAccum` where they are independent.
~~~

### Open-arity assembly (`EitherOrBoth.accumulate()`)

For any number of independent fields, the staged assembly on the type itself does what `zipWithAccum` does for two. `Path.eitherOrBoth` wraps its result when the chain should go on.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:accumulate}}
```

See [Accumulating Assembly](../monads/validated_assembly.md).

## Recovery

`recover`, `recoverWith` and `orElse` act on a `Left` only. A `Both` is already a success, and passes through unchanged:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/EitherOrBothPathBook.java:recover}}
```

To change the warning type, use `mapErrorWith(mapper, newSemigroup)`, which takes the `Semigroup` for the new type.

## Conversions

| Method | Effect |
|--------|--------|
| `toEitherPathDroppingWarnings()` | `Both` becomes `Right` (warnings dropped) |
| `toEitherPathFailingOnWarnings()` | `Both` becomes `Left` (warnings fatal) |
| `toValidationPath()` | `Both` becomes `Valid` (warnings dropped) |
| `toMaybePath()` / `toOptionalPath()` | keep the success value, discard the left channel |
| `toTryPath(errorToException)` | `Left` becomes a failure; `Right`/`Both` a success |

## The fine print {#the-fine-print}

- **Only the two `toEitherPath` conversions say in their names what happens to warnings.** `toValidationPath`, `toMaybePath`, `toOptionalPath` and `toTryPath` keep a `Both`'s value and drop its warnings, as the [Conversions](#conversions) table lists.
- **`via` after a `Left` does not run its step**, so a warning that step would have given is never made. Where every warning matters, join the results with `zipWithAccum`.
- **The warning type needs a `Semigroup`**, which says how two warnings become one. The `Nel` factories use a `NonEmptyList`'s; [NonEmptyList](../monads/nonemptylist_monad.md) is its page.

~~~admonish tip title="See Also"
- [EitherOrBoth](../monads/either_or_both_monad.md): the type an `EitherOrBothPath` holds
- [ValidationPath](path_validation.md): every error, with no partial value
- [EitherPath](path_either.md): one error, stopping at the first
~~~

---

**Previous:** [TryPath](path_try.md)
**Next:** [IOPath](path_io.md)
