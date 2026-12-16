# Reference

## _Capability Interfaces_

> *"Caress the detail, the divine detail."*
>
> — Vladimir Nabokov

Nabokov was speaking of prose, but the principle applies to API design. The
Effect Path API doesn't give every Path type every operation. Instead, it
builds a hierarchy of **capabilities**, interfaces that add specific powers
to types that genuinely possess them. A `MaybePath` can recover from absence;
an `IdPath` cannot fail in the first place, so recovery would be meaningless.
The type system prevents you from reaching for tools that don't apply.

This isn't bureaucratic fastidiousness. It's how the library stays honest
about what each type can do.

~~~admonish info title="In this section"
The **Reference** sub-chapter is lookup material rather than narrative: the typeclass foundations, the conversion rules, and the gotchas you'll hit at the keyboard.

- **This page** - the capability interface hierarchy that determines which operations each Path type supports.
- **[Type Conversions](conversions.md)** - the rules for converting between Path types as your needs change.
- **[Common Compiler Errors](compiler_errors.md)** - the most common mistakes, with full messages and minimal fixes.
- **[Production Readiness](production_readiness.md)** - stack traces, allocation overhead, and stack safety. Honest answers for senior engineers.
~~~

~~~admonish info title="What You'll Learn"
- The capability interface hierarchy: Composable, Combinable, Chainable, Recoverable, Effectful, Accumulating and Deferred
- How each capability maps to functional programming concepts (Functor, Applicative, Monad, MonadError)
- Which operations each capability provides
- Which Path types implement which capabilities, and which wait until you run them
- How the family parameter lets the compiler check what each chained step returns
- Why the layering matters for code that composes correctly
~~~

---

## The Hierarchy

```mermaid
flowchart TD
    accTitle: The capability hierarchy
    accDescr: Composable is the root. Combinable extends Composable, and Chainable extends Combinable. Recoverable and Effectful extend Chainable. Accumulating and Deferred extend Composable directly.
    COMP["Composable<br/>(Functor)<br/>map, peek"]
    COMB["Combinable<br/>(Applicative)<br/>zipWith"]
    CHAIN["Chainable<br/>(Monad)<br/>via, flatMap, then"]
    REC["Recoverable<br/>(MonadError)<br/>recover, recoverWith,<br/>orElse, mapError"]
    EFF["Effectful<br/>(IO)<br/>unsafeRun, runSafe,<br/>handleError, guarantee"]
    ACC["Accumulating<br/>(Validated)<br/>zipWithAccum,<br/>andAlso"]
    DEF["Deferred<br/>a marker,<br/>no methods"]

    COMP --> COMB --> CHAIN
    CHAIN --> REC
    CHAIN --> EFF
    COMP --> ACC
    COMP --> DEF

    classDef capability fill:#8caaee,stroke:#1e66f5,color:#232634
    class COMP,COMB,CHAIN,REC,EFF,ACC,DEF capability
```

Each arrow points from a capability to one that extends it. A `Chainable` type
can do everything a `Combinable` can, plus sequential chaining. `Recoverable`
and `Effectful` add to `Chainable`. `Accumulating` and `Deferred`
extend `Composable` alone: collecting every error needs no chaining, and
`Deferred` only marks the Paths whose work waits until they are run.

Every capability except `Composable` and `Combinable` is sealed, so only the
library's Path types implement it.

This isn't arbitrary taxonomy. It's how you avoid calling `recover()` on a
type that never fails, or `unsafeRun()` on a type with no side effects to run.
The compiler catches category errors before they become runtime surprises.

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

### The Functor Laws

All Path types satisfy these laws, which is what makes composition predictable:

1. **Identity:** `path.map(x -> x)` equals `path`
2. **Composition:** `path.map(f).map(g)` equals `path.map(f.andThen(g))`

The first law says mapping with the identity function changes nothing. The
second says you can fuse consecutive maps into one. These aren't aspirational
guidelines; they're guarantees the implementation must honour.

---

## Combinable (Applicative)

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

### The Monad Laws

1. **Left Identity:** `Path.just(a).via(f)` equals `f.apply(a)`
2. **Right Identity:** `path.via(Path::just)` equals `path`
3. **Associativity:** `path.via(f).via(g)` equals `path.via(x -> f.apply(x).via(g))`

These ensure that chaining behaves predictably regardless of how you group
operations. Refactoring a chain into helper methods won't change its behaviour.

---

## Recoverable (MonadError)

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
    .recover(error -> Config.defaults())
    .mapError(e -> new ConfigError("Load failed", e));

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

## Effectful (IO)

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

IOPath<Data> withCleanup = Path.io(() -> acquireResource())
    .via(resource -> Path.io(() -> useResource(resource)))
    .guarantee(() -> releaseResource());
```

`handleErrorWith` accepts any `Effectful<?, A>` from its recovery function, so an
`IOPath` can recover into a `VTaskPath` fallback (or vice versa); the returned
value keeps the concrete type of the receiver. The concrete `IOPath` /
`VTaskPath` classes still narrow the return type to their own type, so direct
callers never lose type information.

The name `unsafeRun` is deliberate. It's a warning: side effects are about to
happen, referential transparency ends here. Call it at the edge of your system,
not scattered throughout.

---

## Accumulating (Validated)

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
from an eager one. These Paths are deferred: `IOPath`, `VTaskPath`,
`VResultPath`, `VStreamPath`, `LazyPath`, `ReaderPath`, `WithStatePath`,
`StreamPath`, `TrampolinePath`, `FreePath` and `FreeApPath`.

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

<!-- verify -->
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
waits for something to run it. So does `run()` on an `IOPath` or a
`VTaskPath`, which returns the underlying `IO` or `VTask` without running it.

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
`Supplier.get()` or `Function.apply()`. Because it checks only declared return
types, a `Supplier.get()` or `Function.apply()` call can still construct a task
and go unreported. By contrast, `VTaskPath.run()` directly declares `VTask` as
its return type, so dropping its result is still detected. A test helper of your
own that takes a `Runnable`, such as `assertRefused(() -> ref.set(null))`, is
reported, because the check cannot tell it from `CompletableFuture.runAsync`.
Have the helper take a functional interface whose method declares
`throws Throwable`, as AssertJ's `assertThatThrownBy` does via
`ThrowingCallable`, or put `@SuppressWarnings("discarded-effect")` on the
enclosing test method.

---

## Which Capabilities Each Path Type Has

Every Path is `Composable` and `Combinable`, and every Path but `FreeApPath` is
`Chainable`. The rest vary:

| Path | Recoverable | Effectful | Accumulating | Deferred |
|------|:-----------:|:---------:|:------------:|:--------:|
| `MaybePath` | ✓ | · | · | · |
| `EitherPath` | ✓ | · | · | · |
| `TryPath` | ✓ | · | · | · |
| `ValidationPath` | ✓ | · | ✓ | · |
| `EitherOrBothPath` | ✓ | · | ✓ | · |
| `IOPath` | · | ✓ | · | ✓ |
| `VTaskPath` | · | ✓ | · | ✓ |
| `VResultPath` | ✓ | · | · | ✓ |
| `CompletableFuturePath` | ✓ | · | · | · |
| `IdPath` | · | · | · | · |
| `OptionalPath` | · | · | · | · |
| `LazyPath` | · | · | · | ✓ |
| `ReaderPath` | · | · | · | ✓ |
| `WithStatePath` | · | · | · | ✓ |
| `WriterPath` | · | · | · | · |
| `ListPath` | · | · | · | · |
| `NonDetPath` | · | · | · | · |
| `StreamPath` | · | · | · | ✓ |
| `VStreamPath` | · | · | · | ✓ |
| `TrampolinePath` | · | · | · | ✓ |
| `FreePath` | · | · | · | ✓ |
| `FreeApPath` | · | · | · | ✓ |
| `GenericPath` | · | · | · | · |

Where a Path lacks a capability you might expect, it has a reason and a way
round:

| Path | Lacks | Because | Instead |
|------|-------|---------|---------|
| `IdPath` | `Recoverable` | It cannot fail | Nothing to recover from |
| `IOPath`, `VTaskPath` | `Recoverable` | Their failure is any `Throwable` | `Effectful`'s `handleError` and `handleErrorWith`; `VTaskPath` also has `mapError` and `catching` |
| `OptionalPath` | `Recoverable` | An empty value is not an error | `orElsePath` |
| `FreeApPath` | `Chainable` | Its steps are independent | `zipWith` |
| `GenericPath` | `Recoverable` | Whether it fails depends on the type it wraps | Its own `recover`, `recoverWith` and `mapError`, which throw `UnsupportedOperationException` unless it was built with a `MonadError` |

These aren't omissions; they're the type system being honest
about what makes sense.

---

## Summary

| Capability | What It Adds | Key Operations |
|------------|--------------|----------------|
| **Composable** | Transform values | `map`, `peek` |
| **Combinable** | Merge independent work | `zipWith` |
| **Chainable** | Sequence dependent work | `via`, `flatMap`, `then` |
| **Recoverable** | Handle failure | `recover`, `recoverWith`, `mapError`, `orElse` |
| **Effectful** | Run side effects, recover from any `Throwable` | `unsafeRun`, `runSafe`, `handleError`, `guarantee` |
| **Accumulating** | Collect all errors | `zipWithAccum`, `andAlso` |
| **Deferred** | Wait until run | None: a marker |

The hierarchy is designed so you can write code at the appropriate level of
abstraction. If `map` suffices, use `map`. Reach for `via` only when you need
sequencing. The capabilities tell you what's available; the types ensure you
don't ask for more than a Path can deliver.

Continue to [Path Types](path_types.md) for detailed coverage of each type.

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

**Previous:** [Combined Patterns](../resilience/combined.md)
**Next:** [Type Conversions](conversions.md)
