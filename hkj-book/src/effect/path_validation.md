<!-- description: Check a request with ValidationPath and report every fault at once, each under its field, then join the EitherPath railway with toEitherPath. -->

# ValidationPath

_Independent checks that report every fault at once._

~~~admonish abstract title="ValidationPath at a glance"
| | |
|---|---|
| **Holds** | a `Validated<E, A>`: a `Valid` with the value, or an `Invalid` with every error found |
| **Replaces** | a `List<String> errors` that each `if` adds to, and the `if (!errors.isEmpty())` after them |
| **Fails with** | all the errors of the checks it joins, in the order the checks were written |
| **Runs when** | at once, on the thread that builds it: see [When Does It Run, and Where?](path_types.md#when-does-it-run) |
| **Type page** | [Validated](../monads/validated_monad.md) |
| **Choose it when** | the checks do not depend on each other, and whoever sent the input should see every fault. When one check needs another's result, choose [EitherPath](path_either.md) |
~~~

~~~admonish info title="What You'll Learn"
- Check the parts of a request independently, and report every fault in one reply
- Label each error with the field it belongs to, a line in a list included
- Say when a `ValidationPath` keeps every error and when it keeps the first
- Join the `EitherPath` railway once the request is valid
~~~

~~~admonish example title="See Example Code"
**The code on this page is [ValidationPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java) and its [ValidationPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/validation/ValidationPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. Longer programs: [AccumulatingValidationExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/AccumulatingValidationExample.java).
~~~

## In use: checking a request {#in-use}

Before the order service can find, price or charge anything, it has a request to check. A request is text and numbers that a customer typed, and the validate step turns it into a `NewOrder` whose parts have each passed a check:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:request}}
```

A customer who has mistyped an email address and a quantity wants to hear about both, not about one now and the other after the next submit. So the step runs every check, whatever the others found:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:validate}}
```

`Path.fields()` opens an assembly. Each `field` adds one checked part under a label, and `apply` builds the result from the parts when all of them are valid. The checks are ordinary methods that return a `ValidationPath`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:checks}}
```

A check does not say which field it is checking. `FieldError.of` makes an error with a message and no location, and `field("email", ...)` adds the label, so the same `email` check can serve any field that holds an address.

Here is the step for a request with nothing wrong, and for one with a blank name, a mistyped email address and a second line that asks for none of its item:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:outcomes}}
```

All three faults came back, each under its field, in the order of the `field` calls. The third is located twice over, in the list and in the line.

### Locating a line {#locating-a-line}

A list has no label for each element, so `lines` gives each line its position. `PathOps.traverseValidated` runs a check on every element and keeps every error, and `at` puts the position in front of whatever the line's own check reported:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:lines}}
```

A line is itself an assembly of two fields, so labels nest: `quantity` inside line `1` inside `lines` reads `lines.1.quantity`. [Accumulating Assembly](../monads/validated_assembly.md) has the rest of the builder, including a record whose constructor can refuse its fields.

### Joining the railway {#joining-the-railway}

The steps after validation each need the one before, so they belong on an `EitherPath`. `toEitherPath()` moves the result across, with every error kept as the `Left`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:join}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:joined}}
```

~~~admonish note title="`OrderError` so far"
`NotFound`, `AlreadyShipped`, and `CheckoutError` with `PaymentDeclined` and `PaymentUnavailable`. This page adds none: a refused request is a list of `FieldError`s, which says more to whoever sent it than one case of the service's error could.
~~~

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `ValidationPath` as it is. A `Valid` becomes the response body, and `FieldError`s become one HTTP 422 that names each field: see [the 422 leg](../spring/spring_boot_integration.md#the-422-leg).
~~~

~~~admonish tip title="You can ship now"
`Path.fields()`, a `field` for each part and `apply` at the end are enough to check a request and report every fault under its field. Write each check with `Path.validNel` and `Path.invalidNel(FieldError.of(...))`, and call `toEitherPath()` when the steps that follow depend on each other. The rest of the page lists the other operations, then the fine print.
~~~

~~~admonish question title="Checkpoint: the same checks with zipWith3" id="check-validationpath-zipwith3"
A colleague joins the same three checks with `zipWith3`, which other Paths have too:

`name(...).zipWith3(email(...), lines(...), ...)`

The request has the three faults shown above. How many errors does `run()` give?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-validationpath-zipwith3-answer"
**One: the name's, with no label.** `zipWith3` is the joining step every Path has, and on every Path it stops at the first failure. Only the methods that say so keep every error: `zipWithAccum`, `zipWith3Accum`, `andAlso`, and the `fields()` and `accumulate()` builders, which use them. The label is gone as well, because `field` added it. `ValidationPathBookTest` holds this. Where this lives: [Error accumulation](#error-accumulation-the-point-of-it-all).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/validation/ValidationPathBookTest.java:zip_first}}
```
~~~

~~~admonish question title="Checkpoint: which error comes first?" id="check-validationpath-field-order"
A request arrives with a blank SKU in its last line, an email address with no `@`, and no name. `validate` runs. In what order do the three errors come back?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-validationpath-field-order-answer"
**`name`, `email`, then `lines.1.sku`.** The errors come back in the order of the `field` calls, whatever order the faults have in the request and whichever check ran first. A reply built from them lists the same fields in the same order every time. `ValidationPathBookTest` holds this. Where this lives: [In use](#in-use).
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.validNel`, `Path.invalidNel`, `Path.valid`, `Path.invalid`, `Path.validated` | make a `ValidationPath` from a value, an error or a `Validated` | [Creation](#creation) |
| `map`, `via` | change the value, chain a step that needs it | [Core operations](#core-operations) |
| `zipWithAccum`, `zipWith3Accum`, `zipWith`, `zipWith3` | join independent checks, keeping every error or the first | [Error accumulation](#error-accumulation-the-point-of-it-all) |
| `Path.fields()`, `Path.accumulate()` | join any number of checks, keeping every error | [Open-arity assembly](#open-arity-assembly-fields-and-accumulate) |
| `andAlso` | run a second check on the same value | [Combining validations](#combining-validations) |
| `run`, `fold`, `toEitherPath` | take the result out, or move it to another railway | [Extraction](#extraction) |

Each section's code runs in one program, so a value made in one section, such as `named` or `none`, is used in the next.

### When another Path fits better {#when-to-use}

- When only the first error is wanted, or a check needs an earlier one to have passed: [EitherPath](path_either.md), chained with `via`.
- When a value should go through *with* its warnings: [EitherOrBothPath](path_either_or_both.md).

## Creation {#creation}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:creation}}
```

A `ValidationPath` has to join two errors into one whenever two checks fail, and a `Semigroup<E>` says how. `validNel` and `invalidNel` need none, because their errors are a [`NonEmptyList`](../monads/nonemptylist_monad.md), which joins by appending. That list also cannot be empty, which suits an `Invalid`: there is always a first error to read. Prefer it unless an API already hands you another error type.

## Core operations {#core-operations}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:core}}
```

`via` is for a check that needs an earlier value, such as looking up a SKU that has first to be well formed. It cannot keep both errors, because the second check never ran.

## Error accumulation {#error-accumulation-the-point-of-it-all}

`zipWithAccum` and `zipWith3Accum` join independent checks and keep every error. `zipWith` and `zipWith3`, which every Path has, stop at the first:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:accumulation}}
```

Neither adds a label, so the errors carry only what the checks gave them: the line's position, and no field name.

## Open-arity assembly: `fields()` and `accumulate()` {#open-arity-assembly-fields-and-accumulate}

`zipWith3Accum` stops at three checks. `Path.fields()`, which [In use](#in-use) shows, takes up to sixteen, labels each error and ends in a `ValidationPath`. `Path.accumulate()` is the same builder for an error type other than `FieldError`: it joins with `and(value)` and adds no labels. Where the result's own constructor may refuse the fields, `Path.fields()` ends in [`construct`](../monads/validated_assembly.md#construct) rather than `apply`.

[Accumulating Assembly](../monads/validated_assembly.md) covers both builders in full.

## Combining validations {#combining-validations}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:combining}}
```

## Extraction {#extraction}

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/validation/ValidationPathBook.java:extraction}}
```

## The fine print {#the-fine-print}

### mapError needs a Semigroup {#maperror-needs-a-semigroup}

Changing the error type leaves the path without a way to join two errors of the new type. `mapError` therefore throws an `UnsupportedOperationException` for an invalid path. `mapErrorWith` takes the new `Semigroup` and works for both:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/validation/ValidationPathBookTest.java:map_error}}
```

To change the errors once, at the end, `toEitherPath().mapError(...)` needs no `Semigroup`, because an `EitherPath` never joins two errors.

~~~admonish tip title="See Also"
- [Validated](../monads/validated_monad.md): the type a `ValidationPath` holds
- [Accumulating Assembly](../monads/validated_assembly.md): `fields()` and `accumulate()` in full, with nesting and `construct`
- [Semigroup and Monoid](../functional/semigroup_and_monoid.md): how two errors become one
- [Validated Prisms](../optics/validated_prism.md): `parsePath` lands a parse-don't-validate boundary directly on this railway
~~~

---

**Previous:** [EitherPath](path_either.md)
**Next:** [ForPath Comprehension](forpath_comprehension.md)
