# Capability Interfaces

_Look up what a Path type can do, and what the compiler will not let you ask of it._

## Which capabilities each Path type has {#which-capabilities-each-path-type-has}

A tick means the Path has the methods [the hierarchy](#the-hierarchy) lists for that capability. `Deferred` has no methods, and a tick there means the work waits until the Path is run.

{{#include ../../../hkj-examples/src/test/resources/golden/effect-capabilities.md.golden:paths}}

Every Path is `Composable` and `Combinable`, and every Path but `FreeApPath` is `Chainable`, so the table leaves those three out.

This table says why a Path lacks a capability you might expect, and what to use instead:

| Path | Lacks | Because | Instead |
|------|-------|---------|---------|
| `IdPath` | `Recoverable` | It cannot fail | Nothing: it always holds a value |
| `IOPath`, `VTaskPath` | `Recoverable` | Their failure is any `Throwable` | `handleError` and `handleErrorWith` from `Effectful`, or `catching`; `VTaskPath` also has `mapError` |
| `OptionalPath` | `Recoverable` | An empty value is not an error | `orElsePath` for a value, `orElsePathGet` for another `OptionalPath` |
| `FreeApPath` | `Chainable` | Its steps are independent | `zipWith` |
| `GenericPath` | `Recoverable` | Whether it fails depends on the type it wraps | Its own `recover`, `recoverWith` and `mapError`, which throw `UnsupportedOperationException` unless it was built with a `MonadError` |

---

## The Hierarchy {#the-hierarchy}

<!-- source: Vladimir Nabokov to his students, quoted in John Updike's introduction to Lectures on Literature (1980); wording checked in the Christian Science Monitor's review, 12 January 1981 -->
> *"Caress the details, the divine details."*
>
> — Vladimir Nabokov, *Lectures on Literature* (introduction)

Nabokov was speaking of prose, but the principle applies to API design. The
Effect Path API doesn't give every Path type every operation. Instead, it
builds a hierarchy of **capabilities**, interfaces that add specific powers
to types that genuinely possess them. A `MaybePath` can recover from absence;
an `IdPath` cannot fail in the first place, so recovery would be meaningless.

```mermaid
flowchart TD
    accTitle: The capability hierarchy
    accDescr: Composable extends no other capability. Combinable extends Composable. Chainable extends Combinable. Recoverable extends Chainable. Effectful extends Chainable. Accumulating extends Composable. Deferred extends Composable. Each box also lists the methods its capability adds.
    Composable["Composable<br/>(Functor)<br/>map, peek"]
    Combinable["Combinable<br/>(Applicative)<br/>zipWith"]
    Chainable["Chainable<br/>(Monad)<br/>via, flatMap,<br/>then"]
    Recoverable["Recoverable<br/>(MonadError)<br/>recover, recoverWith,<br/>orElse, mapError"]
    Effectful["Effectful<br/>(IO)<br/>unsafeRun, runSafe,<br/>handleError, handleErrorWith,<br/>guarantee"]
    Accumulating["Accumulating<br/>(Validated)<br/>zipWithAccum, zipWith3Accum,<br/>andAlso, andThen"]
    Deferred["Deferred<br/>(a marker,<br/>no methods)"]
    Composable --> Combinable
    Combinable --> Chainable
    Chainable --> Recoverable
    Chainable --> Effectful
    Composable --> Accumulating
    Composable --> Deferred
    classDef capability fill:#8caaee,stroke:#1e66f5,color:#232634
    class Composable,Combinable,Chainable,Recoverable,Effectful,Accumulating,Deferred capability
```

Each arrow points from a capability to one that extends it. A `Chainable` type
can do everything a `Combinable` can, plus sequential chaining. `Recoverable`
and `Effectful` add to `Chainable`. `Accumulating` and `Deferred`
extend `Composable` alone: collecting every error needs no chaining, and
`Deferred` only marks the Paths whose work waits until they are run.

Every capability except `Composable` and `Combinable` is sealed, so only the
library's Path types implement it.

A call to `recover()` on a type that never fails, or to `unsafeRun()` on a
type with nothing to run, does not compile.

---

## The Family Parameter {#the-family-parameter}

Every capability from `Combinable` down, and `Accumulating`, takes the implementing Path's
**family** as its first type parameter, `P`. The family is the Path's own
class with its value type left open: `MaybePath<?>`, or
`EitherPath<? extends E, ?>`. It works like `String implements Comparable<String>`,
where the interface names its implementer so that `compareTo` accepts only
another `String`. Here it means a step passed to `via`, `then`, `zipWith`,
`recoverWith` or `orElse` must be a Path of the same family, while its value
type is free to change.

So a step that returns another kind of Path, or the same Path with another
error type, does not compile. [Common Compiler Errors](compiler_errors.md)
shows the messages and how to read them.

Each Path chooses how its fixed type parameter may vary in a step:

| Path | Its family | A step may |
|------|------------|------------|
| `EitherPath<E, A>`, `ValidationPath<E, A>`, `VResultPath<E, A>` | `XPath<? extends E, ?>` | fail with `E` or a subtype, such as one variant of a sealed error |
| `EitherOrBothPath<L, A>` | `EitherOrBothPath<? extends L, ?>` | warn with `L` or a subtype |
| `ReaderPath<R, A>` | `ReaderPath<? super R, ?>` | need `R` or a supertype, that is, less of the environment |
| `WithStatePath<S, A>`, `WriterPath<W, A>` | the same `S` or `W` | use exactly the same state or log type |
| `FreePath<F, A>`, `FreeApPath<F, A>`, `GenericPath<F, A>` | the same witness `F` | use exactly the same witness |
| Any other Path, such as `MaybePath<A>` | `MaybePath<?>` | be the same kind of Path |

`ValidationPath` and `EitherOrBothPath` accumulate with a `Semigroup`. A step
typed on a subtype carries a semigroup for that subtype only, so the result of
`via`, `then`, `recoverWith` and `orElse` keeps the receiver's semigroup.

The variant rule applies to the error type itself. A chain typed on a container
of errors, such as `NonEmptyList<AppError>`, does not accept a step typed on
`NonEmptyList<NotFound>`, because a `NonEmptyList<NotFound>` is not a
`NonEmptyList<AppError>`.

`Effectful.handleErrorWith` is the one operation that leaves the family open:
an `IOPath` may recover into a `VTaskPath`, and the other way round.

### Code written over several Paths

Most code names a concrete Path, such as `EitherPath<AppError, User>`, and
never writes `P`. Code that names a capability type writes the family in one of
two ways:

- **Leave it open to map, recover and run.** `Effectful<?, A>` accepts either
  effect, and `map`, `handleError`, `handleErrorWith`, `guarantee` and
  `unsafeRun` are available on it. No step fits an open family, so `via`,
  `then`, `zipWith`, `recoverWith`, `orElse` and the accumulating methods are
  not.
- **Declare it as a type parameter to chain and combine.** A step must be of
  the same family, so a helper that chains names it:

<!-- verify -->
```java
// Runs a step twice, for any Path whose step has the same family
static <P, A> Chainable<P, A> twice(
        Chainable<P, A> path, Function<? super A, ? extends Chainable<? extends P, A>> step) {
    return path.via(step).via(step);
}
```

A `PathProvider` returns `Chainable<?, A>`, so the caller of `Path.from` can map
the result but not chain or combine it. A provider should declare its concrete
Path type as the return type of `createPath`, so that code holding the provider
can chain. An `instanceof` pattern to a concrete Path, such as
`case MaybePath<String> m`, does not compile from a `Chainable<?, String>`;
match from `Composable<String>` instead.

The `org.higherkindedj.openrewrite.AddPathFamily` recipe rewrites
`Chainable<A>` to `Chainable<?, A>`, and likewise for the other capability
types, in code written for an earlier release. See the
[OpenRewrite recipes](../tooling/openrewrite.md).

---

## Composable (Functor)

**What it means:** You can transform the value inside without changing the
surrounding structure.

**The analogy:** A translator. The message changes; the envelope stays sealed.

<!-- verify -->
```java
// public interface Composable<A>
<B> Composable<B> map(Function<? super A, ? extends B> mapper);
Composable<A> peek(Consumer<? super A> consumer);
```

Every Path type is Composable. It's the minimum viable capability.

<!-- verify -->
```java
MaybePath<String> name = Path.just("alice");
MaybePath<Integer> length = name.map(String::length);  // Just(5)

MaybePath<String> empty = Path.nothing();
MaybePath<Integer> stillEmpty = empty.map(String::length);  // Nothing
```

The function passed to `map` only runs if there's a value to transform.
Failures, absences, and pending effects pass through unchanged. This is why
you don't need defensive null checks inside `map`; the structure handles it.

[The functor laws](../functional/functor.md#two-laws) say when two `map` calls in a row can become one. A function that gives `null` breaks that on a `MaybePath`, where the first `map` ends in `Nothing`.

---

## Combinable (Applicative) {#combinable-applicative}

**What it means:** You can merge the results of independent computations.

**The analogy:** A meeting coordinator. Everyone works separately, then results
are combined at the end. If someone fails to deliver, there's nothing to combine.

<!-- verify -->
```java
// public interface Combinable<P, A> extends Composable<A>
<B, C> Combinable<P, C> zipWith(
    Combinable<? extends P, B> other, BiFunction<? super A, ? super B, ? extends C> combiner);
```

~~~admonish note title="`zipWith3` is not on the capability"
The capability declares the two-way combine only. `zipWith3` is declared on each concrete path type, over `Function3`, because its return type is that path type rather than `Combinable`. That is why the example below calls `zipWith3` on an `EitherPath` and not through the interface. Three is where the arity stops; past it, use `ForPath` or `Path.accumulate()`.
~~~

The key property is **independence**. Neither computation depends on the
other's result:

<!-- verify -->
```java
// These validations don't affect each other
EitherPath<String, String> name = validateName(input.name());
EitherPath<String, String> email = validateEmail(input.email());
EitherPath<String, Integer> age = validateAge(input.age());

// Combine all three
EitherPath<String, User> user = name.zipWith3(email, age, User::new);
```

If all three succeed, `User::new` receives the three values. If any fails,
the first failure propagates. (For collecting *all* failures, you need
`Accumulating`; patience.)

### `zipWith` vs `via`

A common source of confusion, worth addressing directly:

| Operation | Relationship Between Computations |
|-----------|-----------------------------------|
| `zipWith` | Independent: neither needs the other's result |
| `via` | Dependent: the second needs the first's result |

If you're validating a form, the fields are independent: use `zipWith`. If
you're fetching a user then loading their preferences, the second needs the
first: use `via`.

---

## Chainable (Monad)

**What it means:** You can sequence computations where each step depends on
the previous result.

**The analogy:** A relay race. Each runner receives the baton from the previous
and decides what to do next. If someone drops the baton, the race ends there.

<!-- verify -->
```java
// public sealed interface Chainable<P, A> extends Combinable<P, A>
<B> Chainable<P, B> via(Function<? super A, ? extends Chainable<? extends P, B>> mapper);
<B> Chainable<P, B> then(Supplier<? extends Chainable<? extends P, B>> supplier);
```

The `via` method is the workhorse:

<!-- verify -->
```java
EitherPath<AppError, Invoice> invoice =
    Path.either(findUser(userId))
        .via(user -> Path.either(getCart(user)))      // needs user
        .via(cart -> Path.either(calculateTotal(cart))) // needs cart
        .via(total -> Path.either(createInvoice(total))); // needs total
```

Each step receives the previous result and returns a new Path. The railway
metaphor applies: success continues forward, failure short-circuits to the end.

`flatMap` is a default method that calls `via`: the same operation under its
traditional name. Use whichever reads better in context.

`then` is for sequencing when you don't need the previous value:

<!-- verify -->
```java
IOPath<Unit> workflow =
    Path.ioRunnable(() -> log.info("Starting"))
        .then(() -> Path.ioRunnable(() -> initialise()))
        .then(() -> Path.ioRunnable(() -> process()));
```

[The monad laws](../functional/monad.md#three-laws) are why part of a chain can move into a helper method and give the same answer. [Laws and Where HKJ Bends Them](../hkts/laws.md#where-an-instance-bends-a-law) lists the types that bend one.

---

## Recoverable (MonadError) {#recoverable-monaderror}

**What it means:** You can handle failures and potentially continue on the
success track.

**The analogy:** A safety net. If you fall, something catches you. You might
climb back up, or you might stay down, but the fall doesn't have to be fatal.

<!-- verify -->
```java
// public sealed interface Recoverable<P, E, A> extends Chainable<P, A>
Recoverable<P, E, A> recover(Function<? super E, ? extends A> recovery);
Recoverable<P, E, A> recoverWith(
    Function<? super E, ? extends Recoverable<? extends P, ? extends E, A>> recovery);
Recoverable<P, E, A> orElse(
    Supplier<? extends Recoverable<? extends P, ? extends E, A>> alternative);
<E2> Recoverable<?, E2, A> mapError(Function<? super E, ? extends E2> mapper);
```

Different Path types have different notions of "error":

<!-- verify -->
```java
// MaybePath: "error" is absence
MaybePath<User> user = Path.maybe(lookupUser(id))
    .orElse(() -> Path.just(User.guest()));

// EitherPath: "error" is a typed value
EitherPath<ConfigError, Config> config = Path.either(loadConfig())
    .mapError(e -> new ConfigError("Load failed", e))
    .recover(error -> Config.defaults());

// TryPath: "error" is an exception
TryPath<Integer> parsed = Path.tryOf(() -> Integer.parseInt(rawAge))
    .recover(ex -> 0);
```

`MaybePath`, `TryPath` and `CompletableFuturePath` each keep a fixed error.
`mapError` on `MaybePath` and `TryPath` returns an `EitherPath` that carries
the mapped error, so a later `recover` reads that error.
`CompletableFuturePath.mapError` returns a `VResultPath`.
`TryPath.mapException` stays a `TryPath`.

`Recoverable` is perhaps the most frequently used capability after `Chainable`,
which tells you something about the general state of affairs in software.

---

## Effectful (IO) {#effectful-io}

**What it means:** The Path runs side effects when you ask it to, and can
recover from any `Throwable` they throw.

**The analogy:** A circuit with a breaker. You switch it on when you are ready,
and a fault trips the breaker instead of burning the house down.

<!-- verify -->
```java
// public sealed interface Effectful<P, A> extends Chainable<P, A> permits IOPath, VTaskPath
A unsafeRun();
Effectful<P, A> handleError(Function<? super Throwable, ? extends A> recovery);
Effectful<P, A> handleErrorWith(Function<? super Throwable, ? extends Effectful<?, A>> recovery);
Effectful<P, A> guarantee(Runnable finalizer);
```

`runSafe()` runs the Path and returns the outcome as a `Try`. `IOPath` keeps the
default method, which calls `unsafeRun()`. `VTaskPath` runs its task directly,
so a checked exception is held as itself rather than wrapped. On both, a null
result becomes a `Failure` holding a `NullPointerException`, because a `Success`
always holds a value, and an `Error` is thrown rather than held.

`IOPath` and `VTaskPath` implement `Effectful`, and both are also
[Deferred](#deferred). With `IOPath`, nothing happens until you call
`unsafeRun()` or `runSafe()`:

<!-- verify -->
```java
IOPath<String> readFile = Path.io(() -> {
    System.out.println("Reading file...");  // Not printed yet
    return contentsOf(path);
});

// Still nothing happens
IOPath<Integer> lineCount = readFile.map(s -> s.split("\n").length);

// NOW it executes
Integer count = lineCount.unsafeRun();  // "Reading file..." printed
```

All five methods are defined at the capability level, so code written against
`Effectful<?, A>` can recover from errors and run cleanup regardless of which
concrete implementation it holds:

<!-- verify -->
```java
// Works whether `effect` is an IOPath or a VTaskPath
public static <A> Effectful<?, A> safeOrDefault(Effectful<?, A> effect, A fallback) {
    return effect.handleError(t -> fallback);
}

IOPath<String> contents = Path.io(() -> contentsOf(path))
    .guarantee(() -> log.info("Finished reading"));  // after a success or a failure
```

A `guarantee` is not given the value, so it cannot close a resource the Path opened. Use [`bracket`](path_io.md#resource-management) for that.

`withRetry`, `withTimeout` and `parZipWith` are on `IOPath` and `VTaskPath` themselves, and not on the capability. [Resilience Patterns](../resilience/ch_intro.md) covers the first two.

`handleErrorWith` accepts any `Effectful<?, A>` from its recovery function, so an
`IOPath` can recover into a `VTaskPath` fallback (or vice versa); the returned
value keeps the concrete type of the receiver. The concrete `IOPath` /
`VTaskPath` classes still narrow the return type to their own type, so direct
callers never lose type information.

The name `unsafeRun` is deliberate. It's a warning: side effects are about to
happen, referential transparency ends here. Call it at the edge of your system,
not scattered throughout.

---

## Accumulating (Validated) {#accumulating-validated}

**What it means:** You can combine independent computations while collecting
*all* errors, not just the first.

**The analogy:** A code review. The reviewer notes every problem, then hands
back the full list. They don't stop at the first issue and declare the review
complete.

<!-- verify -->
```java
// public sealed interface Accumulating<P, E, A> extends Composable<A>
<B, C> Accumulating<P, E, C> zipWithAccum(
    Accumulating<? extends P, ? extends E, B> other,
    BiFunction<? super A, ? super B, ? extends C> combiner);
<B, C, D> Accumulating<P, E, D> zipWith3Accum(
    Accumulating<? extends P, ? extends E, B> second,
    Accumulating<? extends P, ? extends E, C> third,
    Function3<? super A, ? super B, ? super C, ? extends D> combiner);
Accumulating<P, E, A> andAlso(Accumulating<? extends P, ? extends E, ?> other);
<B> Accumulating<P, E, B> andThen(Accumulating<? extends P, ? extends E, B> other);
```

`ValidationPath` and `EitherOrBothPath` implement `Accumulating`, each
accumulating only with its own kind. The key difference from
`Combinable.zipWith`:

| Operation | On Multiple Failures |
|-----------|---------------------|
| `zipWith` | Returns first error (short-circuits) |
| `zipWithAccum` | Combines all errors using Semigroup |

<!-- verify -->
```java
ValidationPath<List<String>, String> name = validateName(input);
ValidationPath<List<String>, String> email = validateEmail(input);
ValidationPath<List<String>, Integer> age = validateAge(input);

// Accumulate ALL errors
ValidationPath<List<String>, User> user = name.zipWith3Accum(
    email,
    age,
    User::new
);

// If name and email both fail: Invalid(["Name too short", "Invalid email"])
// Not just: Invalid(["Name too short"])
```

Error accumulation requires a `Semigroup` to define how errors combine. For
`List<String>`, errors concatenate. For `String`, they might join with `;`.
The Semigroup is provided when creating the `ValidationPath`.

Use `Accumulating` for user-facing validation where showing all problems at
once is kinder than making users fix them one by one.

---

## Deferred {#deferred}

**What it means:** Building the Path describes work, and nothing happens until
the Path is run.

**The analogy:** A recipe card. Adding a step to it cooks nothing.

`Deferred<A>` extends `Composable<A>` and declares no methods. It is a marker
the [HKJ checker](../tooling/compile_checks.md) reads to tell a deferred Path
from an eager one. The last column of [the capability table](#which-capabilities-each-path-type-has)
marks the deferred Paths.

Most of the other Paths, such as `MaybePath`, `EitherPath` and `ListPath`, are
eager. They hold a value that already exists, so `map` and `via` run their
function at once:

<!-- verify -->
```java
MaybePath<Integer> eager = Path.just(1).map(v -> audit(v));      // audit has already run
IOPath<Integer> deferred = Path.io(() -> 1).map(v -> audit(v));  // audit has not run
```

Two Paths are neither marked `Deferred` nor eager in that simple way.
`CompletableFuturePath` is not deferred, because its future is already running
when the Path is made. Its `map` and `via` run their function once the future
completes: at once on a completed future, later on one still running.
`GenericPath` defers or not according to the type it wraps.

### A deferred Path built and dropped {#discarded-effect}

<!-- The HKJ checker's discarded-effect error links to this section: keep its id. -->

A deferred Path, or a `VTask`, written as a statement on its own does nothing.
It describes work, and the description is thrown away:

<!-- verify:rejects "This IOPath is built but never used" -->
```java
Path.ioRunnable(() -> log.info("Order placed"));  // built and dropped: nothing is logged
```

With the build plugin, the HKJ checker's `discarded-effect` check stops the
build here: "This IOPath is built but never used: it describes work that has not
run." A call such as `ref.set(7)`, which builds a `VTask`, draws the same error.

An expression-bodied `void` lambda or method reference whose target interface
declares no `throws` clause, such as `ids.forEach(ref::set)`, drops the effect
in the same way. When the dropped effect is an anonymous `VTask`, the message
names its interface or superclass.

The usual fix is to make the work part of the Path you return, so it runs when
that Path runs:

<!-- verify -->
```java
IOPath<Invoice> issued =
    Path.ioRunnable(() -> log.info("Issuing an invoice"))
        .then(() -> Path.io(() -> issueInvoice()));  // the log runs when issued runs
```

Where the program meets the outside world, run it instead:

<!-- verify -->
```java
Path.ioRunnable(() -> log.info("Order placed")).unsafeRun();  // logged now
```

Assigning the Path to a variable also quiets the check, but the work still
waits for something to run it. So does `run()` on an `IOPath`, which returns
the underlying `IO` without running it.

Each deferred Path runs this way:

| Path | Runs with |
|------|-----------|
| `IOPath`, `VTaskPath` | `unsafeRun()` or `runSafe()` |
| `VResultPath` | `unsafeRun()`, which returns an `Either` |
| `VStreamPath` | `toList()`, then `unsafeRun()` on the `VTaskPath` it returns |
| `StreamPath` | `toList()`; `run()` returns a Java `Stream`, which runs at its terminal operation |
| `LazyPath` | `get()` |
| `ReaderPath` | `run(environment)` |
| `WithStatePath` | `run(initialState)` |
| `TrampolinePath` | `run()` |
| `FreePath` | `foldMap(interpreter, monad)`, then the target monad's own run, if it has one |
| `FreeApPath` | `foldMap(interpreter, monad)` or `foldMapKind(interpreter, applicative)`, then the target's own run, if it has one |
| `VTask` | `run()` or `runSafe()` |

`foldMap` interprets a `FreePath` or `FreeApPath` into the target monad and goes no further.
Into an eager monad such as `Id`, the work happens as it interprets. Into `IO`,
the `GenericPath` it returns holds an `IO` that has not run:
`IOKindHelper.IO_OP.unsafeRunSync(interpreted.runKind())` runs it, as
[Running Programs](path_free.md#running-programs) shows.

An eager Path dropped the same way has already done its work and loses only its
result, so the check leaves it alone.

The checker cannot tell from a signature alone whether a method runs, reads or
builds a task. Its type-based heuristic skips calls whose declared return type
is a type parameter of the enclosing class or interface, such as `VTask.run()`,
`VTask.execute()`, `Effectful.unsafeRun()`, `CompletableFuture.join()`,
`Supplier.get()` or `Function.apply()`. `Map.put`, `List.set` and
`AtomicReference.getAndSet` return one too, so a task built in the call that
stores it is not reported. Because it checks only declared return
types, a `Supplier.get()` or `Function.apply()` call can still construct a task
and go unreported, and so can a task handed to a call that does not keep it, as
in `optional.orElse(task())`. By contrast, `VTaskPath.run()` directly declares `VTask` as
its return type, so dropping its result is still detected. A test helper of your
own that takes a `Runnable`, such as `assertRefused(() -> ref.set(null))`, is
reported, because the check cannot tell it from `CompletableFuture.runAsync`.
Have the helper take a functional interface whose method declares
`throws Throwable`, as AssertJ's `assertThatThrownBy` does via
`ThrowingCallable`, or put `@SuppressWarnings("discarded-effect")` on the
enclosing test method.

~~~admonish tip title="See Also"
- [Functor](../functional/functor.md) - The type class behind Composable
- [Applicative](../functional/applicative.md) - The type class behind Combinable
- [Monad](../functional/monad.md) - The type class behind Chainable
- [MonadError](../functional/monad_error.md) - The type class behind Recoverable
- [Validated](../monads/validated_monad.md) - The type behind Accumulating
~~~

~~~admonish tip title="Further Reading"
- **Mateusz Kubuszok**: [The F-words: Functors and Friends](https://kubuszok.com/2018/the-f-words-functors-and-friends/#functor) - An accessible introduction to Functor, Applicative, and Monad with practical examples
~~~

---

**Previous:** [Look It Up](look_it_up.md)
**Next:** [Type Conversions](conversions.md)
