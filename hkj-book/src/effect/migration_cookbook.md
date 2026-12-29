# Coming from `try`/`catch`, `Optional` and `CompletableFuture`

_Find the Java you have, see the same method on a Path, and read what you gain._

## Which recipe do I need? {#quick-reference-which-recipe-do-i-need}

| You have | You want | Recipe |
|----------------|---------------|--------|
| A `try`/`catch` block | The failure as a value, and the fallback beside the call | [Recipe 1: TryPath](#recipe-1-trycatch-to-trypath) |
| An `Optional.flatMap` chain | The same chain, ready to say why nothing was found | [Recipe 2: MaybePath](#recipe-2-optional-chains-to-maybepath) |
| Nested `if (x != null)` | One flat chain | [Recipe 3: MaybePath](#recipe-3-nested-null-checks-to-maybepath) |
| Nested `CompletableFuture.thenCompose` | The same chain, and a `recover` that is given the real exception | [Recipe 4: CompletableFuturePath](#recipe-4-completablefuture-nesting-to-completablefuturepath) |
| A `List<String> errors` filled by hand | Every error collected for you | [Recipe 5: ValidationPath](#recipe-5-accumulating-validation-errors-to-validationpath) |
| A record rebuilt to change one field | The field named, and the rebuilding done for you | [Recipe 6: FocusPath](#recipe-6-deeply-nested-record-updates-to-focuspath) |

~~~admonish example title="See Example Code"
**The code on this page is [MigrationBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java) and its [MigrationBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/migration/MigrationBookTest.java).** The test runs every Before and After on the same inputs, and checks that they give the same answers.
~~~

Each recipe is one job from an order service, written both ways. The Afters use these imports:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
```

---

## Recipe 1: `try`/`catch` to `TryPath` {#recipe-1-trycatch-to-trypath}

Asking a courier for a quote may throw an `IOException`. When it does, the method uses the standard charge. `handling` works out a small extra charge, and throws on an order with no lines, which is a bug.

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:try_before}}
```

### After

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:try_after}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:try_outcomes}}
```

`courier.quote` throws a checked exception. A lambda passed to `Path.tryOf` cannot throw one. A lambda passed to [`Try.attempt`](../monads/try_monad.md) can, and `Path.tryPath` puts its result on a Path.

**What you gain:** the method returns its failure as a value, so a caller can add a step, or another fallback, without a second `try`. The After is no shorter, so a `try` that nobody builds on can stay as it is. To give the caller an error of your own in place of the exception, see [TryPath → EitherPath](conversions.md#trypath--eitherpath).

~~~admonish warning title="`recover` handles every exception"
The Before catches an `IOException` and lets anything else through. `recover` is given every exception, a bug in a later step included:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/migration/MigrationBookTest.java:recover_hides}}
```

So the After uses `recoverWith`, and returns any other exception as a failure.
~~~

A caller that needs the plain number has to say what a bug does. `getOrElse` would hide it behind the default. `fold` can throw it again:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:try_leave}}
```

---

## Recipe 2: `Optional` chains to `MaybePath` {#recipe-2-optional-chains-to-maybepath}

This method finds the price of an item on an order. There may be no such order, and the order may have no such line.

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:optional_before}}
```

### After

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:optional_after}}
```

**What you gain:** a chain this short gains little. `via` is `Optional.flatMap` under the name every Path uses. The gain comes when a caller asks which of the two was missing.

### When the chain needs a typed error {#when-the-chain-needs-a-typed-error}

An `Optional` has nowhere to put a reason. `toEitherPath` gives each empty step its own error, here a variant of the sealed `EditError`, and the steps stay where they are:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:optional_typed}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:optional_outcomes}}
```

---

## Recipe 3: nested null checks to `MaybePath` {#recipe-3-nested-null-checks-to-maybepath}

An older client returns an object. It may be null, and so may the depot and the address inside it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:null_types}}
```

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:null_before}}
```

### After

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:null_after}}
```

**What you gain:** the checks are gone, and so is the chance of missing one. `Path.maybe` makes a null into `Nothing`, a `map` whose function gives null does the same, and the steps after a `Nothing` are skipped. `Optional.ofNullable` and `Optional.map` do this too, so if the chain ends here, an `Optional` is enough. Use the Path when a later step needs [a typed error](#when-the-chain-needs-a-typed-error).

---

## Recipe 4: nested futures to `CompletableFuturePath` {#recipe-4-completablefuture-nesting-to-completablefuturepath}

A client library returns a future from every call:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_types}}
```

The order's total needs the order and the courier's quote, and uses the standard charge if the courier fails. `goods` adds up the order's lines.

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_before}}
```

### After

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_after}}
```

**What you gain:** the same method names as every other Path, and a `recover` that is given the exception itself. `exceptionally` is often given a `CompletionException` wrapped round it, depending on which stage failed. `run()` gives the `CompletableFuture` back to a caller that needs one. [CompletableFuture](../monads/cf_monad.md#on-a-completablefuturepath) shows `withTimeout`, `parZipWith` and `toEitherPath()`. To make two independent calls at the same time, see [Parallel Composition](composition.md#parallel-composition).

One answer differs. A Path takes a `null` answer as a failure, so if the courier answers `null` the After uses the standard charge. The Before throws a `NullPointerException`.

### When a later step needs two earlier answers {#when-a-later-step-needs-two-earlier-answers}

The charge needs the order and the quote, so each step nests inside the one before, and a `CompletableFuturePath` would nest in the same way:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_three_before}}
```

A [`ForPath`](forpath_comprehension.md) keeps every earlier answer in reach, so the steps stay level. It takes no `CompletableFuturePath`, so a [`VTaskPath`](path_vtask.md) waits for each future:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_three_after}}
```

The caller chooses the thread that waits. `pay(calls, id).runAsync()` waits on a virtual thread, which is cheap to block, and gives a future back. `unsafeRun()` waits on the thread that calls it. A failed call arrives as it does in the Before, because `waitFor` takes what the call threw out of the `ExecutionException` that `get()` throws.

A time limit then goes on the whole path:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:future_timeout}}
```

~~~admonish warning title="The limit ends the wait, not the call"
At the limit the path fails with a `TimeoutException`, and the call behind the future goes on. If that call is the charge, the card may still be charged. So do not [retry](../resilience/combined.md) a payment that timed out, unless it carries an idempotency key.
~~~

A future with nothing to return, such as a `CompletableFuture<Void>`, completes with `null`, and a Path refuses that. Turn the `null` into a `Unit` first, with `future.thenApply(done -> Unit.INSTANCE)`.

~~~admonish warning title="A future has already started, and a `VTaskPath` has not"
A method that returns a future has already begun its work. A `VTaskPath` does nothing until it is run, and does it again on each run:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/migration/MigrationBookTest.java:future_eager}}
```
~~~

---

## Recipe 5: a list of errors to `ValidationPath` {#recipe-5-accumulating-validation-errors-to-validationpath}

A form has three fields, and the customer should hear of every fault at once.

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:errors_before}}
```

### After

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:errors_after}}
```

**What you gain:** each check is a method you can test and use again, and no `if` can forget to add its error. The After builds the `Buyer` only when all three checks have passed.

The `Nel` in `validNel` and `invalidNel` is `NonEmptyList`, so a refused form always has a first error. The errors here are plain text, to match the Before. [ValidationPath](path_validation.md) puts each error under its field, for up to sixteen fields. To go on to steps that need the `Buyer`, [convert to an `EitherPath`](conversions.md#eitherpath--validationpath).

---

## Recipe 6: nested record updates to `FocusPath` {#recipe-6-deeply-nested-record-updates-to-focuspath}

This method corrects the email address on an order. The address sits two records down, and records are immutable, so every record round it is rebuilt.

### Before

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:record_before}}
```

### After

`@GenerateFocus` on each record generates `OrderFocus` and its paths:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:record_after}}
```

**What you gain:** the code names the field, and the path rebuilds the records round it. A field added to `Order` or `Customer` changes nothing here. [Focus DSL](../optics/focus_dsl.md) has the rest.

### Combining with an Effect Path {#combining-with-effect-path}

Where the order may be missing and the new address may be refused, set the field in the step that has both:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/migration/MigrationBook.java:record_effect}}
```

[Effects with Optics](focus_integration.md) reaches into a value that is already inside a Path.

~~~admonish tip title="See Also"
- [Path Types Overview](path_types.md): Which Path fits the job in front of you
- [Cookbook](patterns.md): Recipes for a service that already returns Paths
- [Cheat Sheet](../cheatsheet.md): Every Path type's operators on one page
~~~

---

**Previous:** [Composition Patterns](composition.md)
**Next:** [Cookbook](patterns.md)
