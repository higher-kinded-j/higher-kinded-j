<!-- description: Join Higher-Kinded-J Path steps three ways: one after another with via and then, side by side with zipWith, and at the same time with parZipWith and race. -->

# Composition Patterns

<!-- source: William Golding, Lord of the Flies (1954), Chapter 5, "Beast from Water" -->
> *"The world, that understandable and lawful world, was slipping away."*
>
> — William Golding, *Lord of the Flies*

Golding's boys lost their grip on order gradually, one compromised rule at a
time. Code works the same way. A null check here, an uncaught exception there,
a boolean flag that means three different things depending on context, and
suddenly your "understandable and lawful" service layer has become something
you approach with trepidation.

Composition is how you hold the line. The pages you read in order introduced `via`,
`map`, `recover` and `zipWith` one Path at a time. This page is where you look up
how to join steps: one after another, side by side, or at the same time. It is
also the home of two topics the other pages link to, running steps at once and
the mistakes a chain invites.

~~~admonish info title="What You'll Learn"
- Tell a step that depends on another from one that does not, and join each the right way
- Run two, three or a list of calls at the same time
- Take the first answer from two sources
- Try one source after another, falling back to a default
- Spot four mistakes in a chain, three of which the build can catch
~~~

~~~admonish example title="See Example Code"
**The code on this page is [CompositionBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java) and its [CompositionBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/composition/CompositionBookTest.java)** - the page includes them directly, so they are compiled and tested with the library.
~~~

## Find your pattern {#summary}

| You want to | Use | Shown in |
|---|---|---|
| Run a step that needs the last step's value | `via` | [Sequential Composition](#sequential-composition-one-thing-after-another) |
| Run a step that ignores the last step's value | `then` | [`then`](#then-sequencing-without-the-value) |
| Keep every earlier value in scope, for up to twelve steps | `ForPath` | [ForPath Comprehension](forpath_comprehension.md) |
| Join two or three results that do not depend on each other | `zipWith`, `zipWith3` | [Independent Combination](#independent-combination-all-together-now) |
| Collect every error, not the first | `zipWithAccum`, `Path.fields()` | [ValidationPath](path_validation.md) |
| Make two calls at the same time | `parZipWith` | [Parallel Composition](#parallel-composition) |
| Make three or four at the same time | `PathOps.parZip3`, `parZip4` | [N-ary](#n-ary-parallel-composition) |
| Make a list of calls at the same time | `PathOps.parSequenceIO` | [List Parallelism](#list-parallelism-with-parsequenceio) |
| Take the first answer of two | `race` | [Racing](#racing-computations) |
| Take the first answer of a list | `PathOps.raceIO` | [Racing More Than Two](#racing-more-than-two) |
| Watch a value go by | `peek` | [Debugging with `peek`](#debugging-with-peek) |
| Fall back from one source to the next | `recoverWith` | [Error Handling Strategies](#error-handling-strategies) |
| Change to another Path type | `toEitherPath` and others | [Type Conversions](conversions.md) |

## Sequential Composition: _One Thing After Another_

`via` chains a step that needs the value of the step before it, and the first failure skips the rest. [The Railway](effect_path_overview.md#via) teaches it, and [the capstone](capstone.md#the-method) is a whole method written that way.

### `then`: Sequencing Without the Value

Sometimes a step must come after another and needs nothing from it. `then` takes a supplier, not a function of the earlier value:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:then}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:then_outcome}}
```

The log holds "asking the courier", then "quoted 3.50". Nothing was logged until the path ran, since an `IOPath` waits to be run.

## Independent Combination: _All Together Now_

`zipWith` joins two results where neither needs the other. Here two orders are looked up, and their totals added:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:independent}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:independent_outcomes}}
```

If both succeed, the function receives both values. If either fails, the result is that failure, and the first one when both have failed.

### The Difference Matters

| Operation | What It Expresses |
|-----------|-------------------|
| `via` | "Do this, **then** use the result to decide what's next" |
| `zipWith` | "Do these **independently**, then combine the results" |

The same total can be written with `via`. It gives the same answer, and it misleads the next reader into looking for a dependency that is not there:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:misleading}}
```

The choice is not only one of style. `zipWith` takes a Path as its argument, and Java builds an argument before it makes the call.

~~~admonish question title="Checkpoint: is the card charged?" id="check-composition-zip-charges"
`find(orders, id).zipWith(charge(gateway, order), (found, receipt) -> receipt)` is called with an id that no order has, where `order` is an order the caller already holds. `find` and `charge` each return an `EitherPath`. What does `run()` give, and has the card been charged?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-composition-zip-charges-answer"
**`NotFound`, and yes, once.** `charge(gateway, order)` is an argument, so it ran before `zipWith` was called, and an `EitherPath` is eager: building it charged the card. `zipWith` then kept the first failure. `CompositionBookTest` holds both this and the `via` form, which charges nothing. Where this lives: [The Difference Matters](#the-difference-matters).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/composition/CompositionBookTest.java:zip_runs_both}}
```

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/composition/CompositionBookTest.java:via_skips}}
```
~~~

So on an eager Path, such as `EitherPath`, both sides of a `zipWith` have run before it is called, whatever the first one gave. A deferred Path, such as `IOPath`, has only been built by then, and [does its work when you run it](path_types.md#when-does-it-run). On either kind, a step that must not run after a failure depends on that step, and takes `via`.

### Variants

`zipWith` joins two results and `zipWith3` three. Three is where the Path types stop. Beyond that, reach for [`ForPath`](forpath_comprehension.md), which carries up to twelve values, or [`Path.accumulate()`](../monads/validated_assembly.md) when the values are independent and every error matters.

## Parallel Composition {#parallel-composition}

<!-- source: Jorge Luis Borges, "The Garden of Forking Paths", trans. Donald A. Yates, in Labyrinths (New Directions, 1962); wording checked in Everything and Nothing (New Directions), which reprints the translation -->
> *"He creates, in this way, diverse futures, diverse times which themselves
> also proliferate and fork."*
>
> — Jorge Luis Borges, "The Garden of Forking Paths", trans. Donald A. Yates

Borges's novelist follows every fork at once. `zipWith` only says that two steps are independent, and on an `IOPath` it still runs them one after the other. When the steps are calls to other services, running them at the same time takes as long as the slower one, not as long as both. The two meet only where the function joins their results.

### Expressing Parallelism with parZipWith {#expressing-parallelism-with-parzipwith}

`parZipWith` is `zipWith` that runs both sides at once. The order service prices delivery from an exchange rate and a courier's quote, which come from two services:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:par_two}}
```

A test holds that the calls overlap. Each service waits until the other has been asked, so the test could not pass if one ran after the other:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/composition/CompositionBookTest.java:at_once}}
```

Each side runs on a virtual thread of its own, which sees the [registered context keys](../monads/context_scoped.md#a-key-of-your-own)
and holds the [registered thread-locals](../monads/context_scoped.md#a-thread-local-of-your-own),
but no other plain `ThreadLocal`, and the first failure cancels the other.

`VTaskPath` has the same method, as [VTaskPath](path_vtask.md) shows on this pair of calls, and `VResultPath` runs calls with typed errors at once through [`ForPath.par`](forpath_comprehension.md#forpath-parallel-composition).

### N-ary Parallel Composition {#n-ary-parallel-composition}

For three or four `IOPath`s, use `PathOps.parZip3` and `parZip4`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:par_three}}
```

### List Parallelism with parSequenceIO {#list-parallelism-with-parsequenceio}

For a number of calls known only when the code runs:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:par_list}}
```

`PathOps` has no sequential `sequenceIO`: an `IOPath` is a description, so running a list one after another is a fold over `via`.

`PathOps.parSequenceFuture` gathers a list of `CompletableFuturePath`s into one. They are already running, so a failure cancels none of the others, and the result waits for every one of them before it fails:

<!-- verify -->
```java
CompletableFuturePath<List<Data>> all = PathOps.parSequenceFuture(futures);
```

### Racing Computations {#racing-computations}

`race` starts both and gives the first to succeed:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:race}}
```

Here are all four, run:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:par_outcomes}}
```

In the last line the first courier cannot be reached, and the race still has an answer.

~~~admonish warning title="Race Caveats"
A failure does not end the race, so a timer path that throws sets no time
limit: the race waits for the other path. Use `withTimeout` for a limit. If both
fail, the first failure is thrown. To take the first to finish, even a failure,
use [`Scope.firstComplete()`](../monads/vtask_scope.md#choosing-a-joiner). The
loser is interrupted, and the race returns once it has stopped, so a loser that
ignores interrupts holds the race until it finishes. It holds up `withTimeout`
in the same way, unless you put `detachOnCancel()` before it, as
[Timeouts](path_vtask.md#timeouts) on the VTaskPath page explains.
~~~

~~~admonish question title="Checkpoint: one side of a race fails first" id="check-composition-race-failure"
To give a slow courier a time limit, a path that throws after a delay is raced against its quote. The timer throws first, and the courier answers later with 3.50. What does `unsafeRun()` give?
~~~

~~~admonish success title="Answer and why" collapsible=true id="check-composition-race-failure-answer"
**3.50, whenever it arrives.** A race is for the first *success*: a failure leaves the race to the other side, and the race fails only when both have. So the timer limits nothing; `withTimeout` is the time limit. `CompositionBookTest` holds it, with a second courier that answers only once the first is failing. Where this lives: [Racing Computations](#racing-computations).

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/composition/CompositionBookTest.java:race_failure}}
```
~~~


### Racing More Than Two with raceIO {#racing-more-than-two}

`PathOps.raceIO` races a list of paths, and gives the first to succeed:

<!-- verify -->
```java
List<IOPath<Response>> sources = List.of(
    fetchFromRegionA(),
    fetchFromRegionB(),
    fetchFromRegionC()
);

IOPath<Response> fastest = PathOps.raceIO(sources);
```

Given an empty `List`, `raceIO` throws an `IllegalArgumentException`. When you
name the competitors in the code, pass a
[`NonEmptyList`](../monads/nonemptylist_monad.md) instead. It cannot be empty,
so there is nothing to catch.

<!-- verify -->
```java
NonEmptyList<IOPath<Response>> sources =
    NonEmptyList.of(fetchFromRegionA(), List.of(fetchFromRegionB(), fetchFromRegionC()));

IOPath<Response> fastest = PathOps.raceIO(sources);
```

The other race methods on `PathOps` take a `NonEmptyList` too: `firstSuccess`,
`raceVTask`, `firstVTaskSuccess` and `firstCompletedSuccess`. For a list built
when the code runs, `NonEmptyList.fromList(list).map(PathOps::raceIO)` races it
only when it has an element.

### Sequential vs Parallel: The Decision {#sequential-vs-parallel-the-decision}

[Find your pattern](#summary) says which of these fits. In `parZipWith`, `parZip3`, `parZip4`
and `parSequenceIO`, the first failure interrupts the others partway through and
stops any not yet started; in a race, a failure leaves the race to the others. When in doubt, prefer
sequential; parallelise when profiling shows it matters.

## Debugging with `peek`

`peek` runs an action on the value and hands the Path on unchanged. It acts on the success track only, so a failure passes it by. [Watching a value pass](effect_path_overview.md#debugging-with-peek) on The Railway teaches it.

### A Debugging Helper

To see how far a chain got, wrap each step:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:traced}}
```

When the gateway refuses the card, the log holds "find: ok" and nothing for the charge, which is the step that failed.

## Error Handling Strategies

Each of these is taught on the page of the Path it belongs to:

| Strategy | Method | Taught on |
|---|---|---|
| Put a value in place of the error | `recover`, `orElse` | [The Railway](effect_path_overview.md#recover) |
| Change the error at a boundary | `mapError` | [EitherPath](path_either.md#in-use) |
| Try one source after another | `recoverWith` | this page |
| Collect every error | `zipWithAccum`, `Path.fields()` | [ValidationPath](path_validation.md) |
| Add what the step was doing to the error | `mapError` | [Error enrichment](patterns.md#error-enrichment) |

The fallback chain is the one that joins steps. The order service asks one courier, then another, and charges the standard rate if neither answers:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:fallback}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:fallback_outcomes}}
```

Each `recoverWith` runs only if everything before it failed, and the first success ends the chain.

## Conversion Between Paths

A chain holds one kind of Path, so a step of another kind is converted first: `toEitherPath` names the error for a `MaybePath`'s nothing or a `TryPath`'s exception. [Type Conversions](conversions.md) lists every conversion, and says which of them run a deferred Path at the call.

## Common mistakes {#common-mistakes}

### Mistake 1: _Side Effects in `map`_ {#mistake-2-side-effects-in-map}

<!-- verify -->
```java
// Wrong: side effect hidden in map
userPath.map(user -> {
    database.save(user);  // Side effect!
    return user;
});

// Right for observing only, such as a log line: peek
userPath.peek(user -> log.info("Loaded {}", user.name()));

// Right for a write: a step whose failure stays on the railway
EitherPath<AppError, User> saved =
    userPath.via(user -> Path.tryOf(() -> {
            database.save(user);
            return user;
        })
        .toEitherPath(e -> new AppError(e.toString())));

// Or, in a chain that is an IOPath, make the save a deferred step
IOPath<User> savedLater =
    Path.io(() -> userService.get(id))
        .via(user -> Path.io(() -> {
            database.save(user);
            return user;
        }));
```

`peek` is for watching a value go by. On an `EitherPath`, an exception thrown inside it escapes the
chain rather than landing on the failure track. A write can fail, so it belongs in a step of its own.

### Mistake 2: _A Step of the Wrong Kind_ {#mistake-a-step-of-the-wrong-kind}

A step must return the same kind of Path as the chain it extends, so on `userPath`, an `EitherPath`,
a step that returns an `IOPath` does not compile. javac reports a `Chainable` mismatch, which
[A step that returns the wrong kind of Path](compiler_errors.md#2-a-step-that-returns-the-wrong-kind-of-path)
explains. That is why the write in Mistake 1 catches its exception with `Path.tryOf`, then
converts with `toEitherPath`.

### Mistake 3: _Forgetting to Run_

<!-- verify:rejects "This IOPath is built but never used" -->
```java
// Bug: nothing happens. An IOPath describes the save; nothing runs it
void saveUser(User user) {
    Path.io(() -> {
        database.save(user);
        return user;
    });
}
```

javac accepts this. With the build plugin, the HKJ checker's
[`discarded-effect`](capabilities.md#discarded-effect) check stops the build:
"This IOPath is built but never used: it describes work that has not run."

<!-- verify -->
```java
// Fixed: return it, and run it once at the edge of the program
IOPath<User> saveUserLater(User user) {
    return Path.io(() -> {
        database.save(user);
        return user;
    });
}

User signUp(User user) {
    return saveUserLater(user).unsafeRun();  // the edge: the one place it runs
}
```

A Spring controller can return the `IOPath` itself, and the
[Spring Boot starter](../spring/spring_boot_integration.md) runs it.

Only a deferred Path, such as `IOPath` or `VTaskPath`, waits to be run. A `MaybePath`, `EitherPath`
or `TryPath` runs each step as you chain it, so dropping one loses only its result, and the
[HKJ checker](../tooling/compile_checks.md) lets it pass.

### Mistake 4: _A `map` That Returns a Path_ {#mistake-a-map-that-returns-a-path}

<!-- verify:reports "map() here nests the effect" -->
```java
// The step returns a Path, so map wraps it in another: a Path of a Path
var checked = validateName(input).map(name -> validateEmail(input));
```

javac accepts this too, and `var` hides the type it gave: an `EitherPath` holding an `EitherPath`. The outer one is a success even when the check inside it failed. The HKJ checker reports "map() here nests the effect", as [map nests the effect](compiler_errors.md#map-nests-effect) explains. The step is a `via`.

~~~admonish info title="Hands-On Learning"
Practise `via`, `map`, `zipWith` and the recovery methods in [Tutorial 01: Effect Path Basics](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial01_EffectPathBasics.java) (9 exercises).
~~~

~~~admonish tip title="See Also"
- [The Railway](effect_path_overview.md): `map`, `via` and `recover`, taught in order
- [ForPath Comprehension](forpath_comprehension.md): many steps with every earlier value in scope
- [Type Conversions](conversions.md): moving between Path types
- [Common Compiler Errors](compiler_errors.md): each message a chain can draw, with its fix
~~~

---

**Previous:** [Custom Paths with @PathSource](path_source.md)
**Next:** [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md)
