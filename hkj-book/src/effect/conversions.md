# Type Conversions

_Look up the call that takes one Path type to another, and what it drops or runs on the way._

## Every conversion {#conversion-overview}

The table lists every `to…` and `lift…` method that gives another Path type, grouped by the Path you start from. An argument supplies what the target needs and the source lacks, such as the error an empty value stands for, or a [semigroup](../functional/semigroup_and_monoid.md) to combine errors. Where the source is [deferred](capabilities.md#deferred) and the target is not, the conversion runs the source at the call.

| To | Call | Note |
|---|---|---|
| **From `MaybePath`** | | |
| `EitherPath` | `toEitherPath(error)` | |
| `EitherPath` | `toEitherPath(() -> error)` | Builds the error only when empty |
| `TryPath` | `toTryPath(() -> exception)` | |
| `ValidationPath` | `toValidationPath(error, semigroup)` | |
| `ValidationPath` | `toValidationPathGet(() -> error, semigroup)` | Builds the error only when empty |
| `OptionalPath` | `toOptionalPath()` | |
| `IdPath` | `toIdPath(() -> exception)` | Throws the exception at the call when empty |
| `IOPath` | `liftIO()` | An `IOPath` of the `Maybe` |
| `CompletableFuturePath` | `liftFuture()` | A completed future of the `Maybe` |
| **From `EitherPath`** | | |
| `MaybePath` | `toMaybePath()` | Drops the error |
| `OptionalPath` | `toOptionalPath()` | Drops the error |
| `TryPath` | `toTryPath(error -> exception)` | |
| `ValidationPath` | `toValidationPath(semigroup)` | |
| `IOPath` | `liftIO()` | An `IOPath` of the `Either` |
| `CompletableFuturePath` | `liftFuture()` | A completed future of the `Either` |
| **From `TryPath`** | | |
| `EitherPath` | `toEitherPath(exception -> error)` | Drops the exception, unless your error holds it |
| `ValidationPath` | `toValidationPath(exception -> error, semigroup)` | Drops the exception, unless your error holds it |
| `MaybePath` | `toMaybePath()` | Drops the exception |
| `OptionalPath` | `toOptionalPath()` | Drops the exception |
| **From `ValidationPath`** | | |
| `EitherPath` | `toEitherPath()` | |
| `TryPath` | `toTryPath(error -> exception)` | |
| `MaybePath` | `toMaybePath()` | Drops the errors |
| `OptionalPath` | `toOptionalPath()` | Drops the errors |
| **From `EitherOrBothPath`** | | |
| `EitherPath` | `toEitherPathDroppingWarnings()` | Drops the warnings: a success with warnings becomes a `Right` |
| `EitherPath` | `toEitherPathFailingOnWarnings()` | Fails on warnings: a success with warnings becomes a `Left` |
| `ValidationPath` | `toValidationPath()` | Drops the warnings |
| `TryPath` | `toTryPath(error -> exception)` | Drops the warnings |
| `MaybePath` | `toMaybePath()` | Drops the error and the warnings |
| `OptionalPath` | `toOptionalPath()` | Drops the error and the warnings |
| **From `OptionalPath`** | | |
| `MaybePath` | `toMaybePath()` | |
| `EitherPath` | `toEitherPath(error)` | |
| `EitherPath` | `toEitherPath(() -> error)` | Builds the error only when empty |
| `ValidationPath` | `toValidationPath(error, semigroup)` | |
| `ValidationPath` | `toValidationPathGet(() -> error, semigroup)` | Builds the error only when empty |
| **From `IdPath`** | | |
| `MaybePath` | `toMaybePath()` | |
| `EitherPath` | `toEitherPath()` | Always a `Right` |
| **From `IOPath`** | | |
| `TryPath` | `toTryPath()` | Runs the IO at the call |
| **From `VTaskPath`** | | |
| `TryPath` | `toTryPath()` | Runs the task at the call |
| `IOPath` | `toIOPath()` | Stays deferred |
| **From `VResultPath`** | | |
| `EitherPath` | `toEitherPath()` | Runs the task at the call, blocking until it ends; throws if the task throws |
| `VTaskPath` | `toVTaskPath(error -> exception)` | Stays deferred |
| **From `CompletableFuturePath`** | | |
| `TryPath` | `toTryPath()` | Waits for the future at the call |
| `EitherPath` | `toEitherPath()` | Waits for the future at the call; the error is the `Exception` |
| `MaybePath` | `toMaybePath()` | Waits for the future at the call, and drops a failure |
| `IOPath` | `toIOPath()` | Waits for the future when the IO runs |
| **From `LazyPath`** | | |
| `TryPath` | `toTryPath()` | Forces the value at the call. An exception becomes a `Failure` |
| `MaybePath` | `toMaybePath()` | Forces the value at the call, and throws any exception from it |
| `IdPath` | `toIdPath()` | Forces the value at the call, and throws any exception from it |
| `IOPath` | `toIOPath()` | Stays deferred |
| **From `ReaderPath`** | | |
| `MaybePath` | `toMaybePath(environment)` | Runs the Reader at the call |
| `IdPath` | `toIdPath(environment)` | Runs the Reader at the call |
| `IOPath` | `toIOPath(environment)` | Stays deferred |
| **From `WithStatePath`** | | |
| `MaybePath` | `toMaybePath(initialState)` | Runs the state function at the call, and drops the final state |
| `IdPath` | `toIdPath(initialState)` | Runs the state function at the call, and drops the final state |
| `IOPath` | `toIOPath(initialState)` | Stays deferred, and drops the final state |
| **From `WriterPath`** | | |
| `MaybePath` | `toMaybePath()` | Drops the log |
| `EitherPath` | `toEitherPath()` | Drops the log |
| `IdPath` | `toIdPath()` | Drops the log |
| `IOPath` | `toIOPath()` | Drops the log |
| **From `ListPath`** | | |
| `MaybePath` | `toMaybePath()` | Keeps the first element |
| `StreamPath` | `toStreamPath()` | |
| `NonDetPath` | `toNonDetPath()` | |
| `IOPath` | `toIOPath()` | An `IOPath` of the list |
| **From `NonDetPath`** | | |
| `MaybePath` | `toMaybePath()` | Keeps the first element |
| `ListPath` | `toListPath()` | |
| `StreamPath` | `toStreamPath()` | |
| `IOPath` | `toIOPath()` | An `IOPath` of the list |
| **From `StreamPath`** | | |
| `MaybePath` | `toMaybePath()` | Runs the stream to its first element at the call |
| `ListPath` | `toListPath()` | Runs the stream at the call |
| `NonDetPath` | `toNonDetPath()` | Runs the stream at the call |
| `IOPath` | `toIOPath()` | Stays deferred: an `IOPath` of the list |
| **From `VStreamPath`** | | |
| `VTaskPath` | `toList()` | Stays deferred: a `VTaskPath` of the list |
| `StreamPath` | `toStreamPath()` | Runs the stream at the call |
| `ListPath` | `toListPath()` | Runs the stream at the call |
| `NonDetPath` | `toNonDetPath()` | Runs the stream at the call |
| **From `TrampolinePath`** | | |
| `IOPath` | `toIOPath()` | Stays deferred |
| `LazyPath` | `toLazyPath()` | Stays deferred |
| **From `GenericPath`** | | |
| `MaybePath` | `toMaybePath(narrower)` | `narrower` reads the wrapped `Kind` as a `Maybe` |
| `EitherPath` | `toEitherPath(narrower)` | `narrower` reads the wrapped `Kind` as an `Either` |

Some other methods give another Path type as part of their own job:

- **`mapError`** on a `MaybePath`, a `TryPath` or a `CompletableFuturePath`, as [Capability Interfaces](capabilities.md#recoverable-monaderror) shows.
- **`focus`** on an `IdPath` gives a `MaybePath` when the focus may be missing.
- **A method that ends a `VStreamPath`**, such as `count`, `fold` or `find`, gives a [`VTaskPath`](path_vstream.md) of the answer.
- **`deferIO`**, a static method of `MaybePath` and of `EitherPath`, takes a supplier of a `Maybe` or an `Either` and gives an `IOPath` of it.
- **`foldMap`** on a `FreePath` or a `FreeApPath` gives a `GenericPath` of the target monad, as [Effect Handlers](effect_handlers.md) shows. These two have no conversions of their own.

No `to…` method gives a `VResultPath`. [EitherPath or VTaskPath → VResultPath](#to-a-vresultpath) shows how to make one.

To make a Path from a plain value, see [Creating Paths](path_types.md#creating-paths), and the Creation section of the Path's own page. To take the value out again, see [Leaving the railway](effect_path_overview.md#leaving-the-railway).

---

## Conversions worth a second look {#conversions-worth-a-second-look}

<!-- source: Lost in Translation (2003), written and directed by Sofia Coppola: Bob Harris at the whisky commercial; wording checked in two transcripts -->
> *"Is that everything? It seemed like he said quite a bit more than that."*
>
> — Bob Harris, *Lost in Translation*

Bob Harris has just heard a long speech from the director, and his interpreter passed it on as "Right side. And with intensity." A conversion can leave things out too. Most do what their row says. The ones in this section hide something: which overload the compiler picks, when work runs, what is dropped, or what is thrown. The examples come from an order service, and use these imports:

<!-- verify -->
```java
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.IdPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.FieldError;
```

### MaybePath → EitherPath {#maybepath--eitherpath}

`toEitherPath` turns an empty `MaybePath` into an error you choose. Pass the error, or a supplier of it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:maybe_to_either}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:maybe_to_either_outcomes}}
```

The argument decides which overload runs:

| You pass | What happens |
|---|---|
| A value | The error is built at the call, needed or not |
| A lambda, a method reference, or anything else of type `Supplier` | The error is built only when the `MaybePath` is empty |
| A lambda with no parameters, for an error that is itself a functional interface | javac takes it for a `Supplier` and rejects it. Name the error type: `path.<MyError>toEitherPath(() -> "boom")` |
| `null` | A `NullPointerException`. For a bare `null` it reads `errorSupplier must not be null` |
| A supplier that gives `null` | A `NullPointerException` when the `MaybePath` is empty, and nothing otherwise |

Pass a supplier when building the error takes work, such as formatting a message or capturing a stack trace. For a plain record, the value reads better. Where the caller needs no detail, pass `Unit.INSTANCE` as the error, never `null`.

### TryPath → EitherPath {#trypath--eitherpath}

`toEitherPath` takes a function from the exception to your error. The exception and its stack trace are then lost, so `peekFailure` hands the exception to a log first:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:try_to_either}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:try_to_either_outcomes}}
```

The function must not give null, because a `Left` always holds an error. `Throwable::getMessage` gives null for an exception built without a message, and `Throwable::toString` never does.

### IOPath → TryPath {#iopath--trypath}

`toTryPath()` runs the IO at the call, and the `TryPath` holds the answer. To stay deferred, keep the `IOPath` and call `runSafe()` at the edge, which gives a `Try` each time it is called:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/conversions/ConversionsBookTest.java:io_to_try}}
```

`VTaskPath`, `CompletableFuturePath` and `VResultPath` run or wait at the call in the same way, as their rows say.

### EitherPath ↔ ValidationPath {#eitherpath--validationpath}

Convert to a `ValidationPath` to combine independent checks and keep every error. Convert back to an `EitherPath` when the next step needs the value, so that the first failure ends the chain:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:either_to_validation}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:either_to_validation_outcomes}}
```

A typed error, such as `OrderError`, has no way to join another. Put each error in a list first, and let the lists join:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:typed_errors}}
```

A new check is better written as a `ValidationPath` from the start, with each error under its field, as the [ValidationPath](path_validation.md) page does.

### MaybePath → ValidationPath {#maybepath--validationpath}

`toValidationPath` takes the error, and the `Semigroup` that joins it to the errors of other checks:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:maybe_to_validation}}
```

`toValidationPathGet` takes a supplier of the error instead, and calls it only when there is nothing. It has its own name because, with a `Semigroup` as the second argument, javac could not tell which overload a lambda meant. `OptionalPath` has both methods too.

### MaybePath → IdPath {#maybepath--idpath}

An `IdPath` always holds a value, so it cannot stand for an empty `MaybePath`. `toIdPath` takes a supplier of the unchecked exception to throw. It does not take a default value:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/conversions/ConversionsBookTest.java:maybe_to_id}}
```

To use a default instead, take the value out first: `Path.id(maybe.getOrElse(fallback))`.

### EitherPath or VTaskPath → VResultPath {#to-a-vresultpath}

Make a `VResultPath` from what the other Path holds. `catching` turns an exception from the task into an error, so the result has a typed error:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:to_vresult}}
```

---

## One chain from three kinds of failure {#conversion-chains}

A service method often starts from three kinds of failure: an `Optional` with nothing in it, a call that throws, and another service's `Either`. Convert each to an `EitherPath` as it arrives, and the rest of the chain has one error type:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:chain}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:chain_outcomes}}
```

`goods(order)` adds up the order's lines. It is worked out before the `TryPath` starts, so a mistake in it is thrown, and is not reported as a payment that failed. `CheckoutError` is a part of `OrderError`, and its factories return `OrderError`. A factory that returned its own type would narrow the chain, as [a chain typed on one variant](compiler_errors.md#a-chain-typed-on-one-variant) shows.

---

## Convert at boundaries {#convert-at-boundaries}

Convert once, where a value enters the layer that needs the new type, as `find` does under [MaybePath → EitherPath](#maybepath--eitherpath). This version converts to an `EitherPath`, back to a `MaybePath`, and to an `EitherPath` again, for the same answer:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java:long_way_round}}
```

Each layer has the type that suits its caller:

| Layer | Gives | Because |
|---|---|---|
| Repository | `Optional<Order>` | Nothing found is an ordinary answer, and only the caller knows what it means |
| Service | `EitherPath<OrderError, Order>` | The caller must know which rule refused, as a value it can switch on |
| Edge | a response with a status | The Spring Boot starter writes a `Right` as the body and gives each `OrderError` its status, as [the capstone's Spring section](capstone.md#spring-boundary) shows |

~~~admonish example title="See Example Code"
**The code on this page is [ConversionsBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/conversions/ConversionsBook.java) and its [ConversionsBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/conversions/ConversionsBookTest.java).** A test compares the table with the library's own methods.
~~~

~~~admonish tip title="See Also"
- [Natural Transformation](../functional/natural_transformation.md): The concept behind converting between type constructors
- [Common Compiler Errors](compiler_errors.md#2-a-step-that-returns-the-wrong-kind-of-path): What javac says when a step returns another kind of Path
~~~

---

**Previous:** [Capability Interfaces](capabilities.md)
**Next:** [Common Compiler Errors](compiler_errors.md)
