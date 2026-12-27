# Monad Transformers Journey

**Tutorials**: 5 | **Exercises**: 33
<!-- exercises: transformers/Tutorial01_WhenPathIsNotEnough transformers/Tutorial02_AsyncWithAbsence transformers/Tutorial03_StackingTransformers transformers/Tutorial04_PolymorphicCapabilities transformers/Tutorial05_EffectContexts -->

~~~admonish info title="When to Take This Journey"
The Effect Path API ([Tutorial 01: Effect Path Basics](../effect/effect_journey.md)) covers most workflows we will write in Java. Take this journey when we have hit one of the corners that Path types do not reach: integrating with code that returns a different outer monad, or writing library code that should work against any caller's effect stack.
~~~

~~~admonish tip title="Where This Fits in the Bigger Picture"
Monad transformers compose two monads into a single layer (e.g. `CompletableFuture<Either<L, R>>` → `EitherT`). The `.toEitherPath()` token in [One Line, Six Layers](../../hkts/one_line_six_layers.md) is a special case of the same idea expressed as a [natural transformation](../../functional/natural_transformation.md). When the Path types do not reach, we drop down here.
~~~

## What We'll Learn

The Monad Transformers Journey builds on the Effect Path API to cover the cases where we need to drop down to the underlying transformer machinery.

**Tutorial 01: When Path Isn't Enough**
- Bridging an existing `CompletableFuture<Either<L, R>>` into `EitherT`
- Lifting synchronous `Either` values into the same workflow
- Composing async-and-typed-error steps with `For` comprehensions
- Recovering from typed errors with `handleErrorWith`
- Collapsing back to ordinary Java at the boundary

**Tutorial 02: Async with Absence**
- The same shape applied to `CompletableFuture<Optional<T>>`
- Chaining async lookups with `For`
- Providing defaults when a lookup yields nothing
- A short tour of `MaybeT` for codebases that prefer `Maybe`

**Tutorial 03: Stacking Transformers**
- Two effects in one workflow: `EitherT` over `Optional`
- Why `For` keeps stacked code readable
- When stacking gets uncomfortable, what to reach for instead

**Tutorial 04: Polymorphic Capabilities (MTL)**
- `MonadReader`: read-only access to a shared environment
- `MonadState`: read-write state threading
- `MonadWriter`: append-only output accumulation
- Writing polymorphic functions that accept capability interfaces, not concrete types

**Tutorial 05: Effect Contexts**
- `ErrorContext`: typed errors on work that waits to be run
- `ConfigContext`: configuration passed in when the workflow is run
- `MutableContext`: state that belongs to one workflow
- Building the whole workflow first, and running it once

Tutorial 05 needs only the Effect API journey, so we may take it first.

## Why Transformers Second?

The Effect Path API is designed to be the primary interface. Reach for raw transformers only when:

1. You need to integrate with code that already returns a different outer monad
2. You are writing a library and want callers to plug in their own effect stack
3. You need a combination of effects that no Path type or Effect Context holds

If none of those apply, stay on the Path API. Your code will be shorter and clearer.

## Getting Started

The tutorials are located in `hkj-examples/src/test/java/org/higherkindedj/tutorial/transformers/`:

### Tutorial 01: When Path Isn't Enough

**File**: `Tutorial01_WhenPathIsNotEnough.java` | **Exercises**: 6

<!-- verify -->
```java
// Bridge an existing Future<Either> into the transformer
var london = fetchWeather("London");
EitherT<CompletableFutureKind.Witness, WeatherError, WeatherReport> wrapped =
    EitherT.fromKind(london);

// Compose two steps with For
var workflow = For.from(eitherTMonad, EitherT.fromKind(fetchWeather("Berlin")))
    .yield(report -> new TravelAdvice(report.city(),
        report.temperature() < 10 ? "Pack a coat" : "Travel light"));
```

### Tutorial 02: Async with Absence

**File**: `Tutorial02_AsyncWithAbsence.java` | **Exercises**: 5

<!-- verify -->
```java
// Chain two async lookups
var workflow = For.from(optionalTMonad, OptionalT.fromKind(fetchUser("alice")))
    .from(user -> OptionalT.fromKind(fetchProfile(user.id())))
    .yield((user, profile) -> profile);
```

### Tutorial 03: Stacking Transformers

**File**: `Tutorial03_StackingTransformers.java` | **Exercises**: 4

<!-- verify -->
```java
// EitherT layered over Optional: a value that may be absent AND may have failed validation
var sum = For.from(eitherTOverOptional,
        EitherT.fromEither(optionalMonad, Either.<AppError, Integer>right(10)))
    .from(_ -> EitherT.fromEither(optionalMonad, Either.<AppError, Integer>right(32)))
    .yield((a, b) -> a + b);
```

### Tutorial 04: Polymorphic Capabilities (MTL)

**File**: `Tutorial04_PolymorphicCapabilities.java` | **Exercises**: 14

<!-- verify -->
```java
// A function that declares "I need to read an AppConfig" and nothing else
static <F extends WitnessArity<TypeArity.Unary>> Kind<F, String> buildUrl(
    MonadReader<F, AppConfig> env) {
  return For.from(env, env.ask())
      .yield(c -> c.dbUrl() + "?retries=" + c.maxRetries());
}
```

### Tutorial 05: Effect Contexts

**File**: `Tutorial05_EffectContexts.java` | **Exercises**: 4

An [Effect Context](../../effect/effect_contexts.md) puts a Path's `map` and `via` on a transformer. In a chain there is no witness type to write. A variable declared with `?` still takes `map`; to call `via` on it, declare `IOKind.Witness` in place of the `?`. The tutorial takes three:

| Context | Wraps | Use for |
|---------|-------|---------|
| `ErrorContext<?, E, A>` | `EitherT` (typed error + IO) | Work that waits to be run, and may fail with a domain error |
| `ConfigContext<?, R, A>` | `ReaderT` | Threading configuration through a workflow without DI |
| `MutableContext<?, S, A>` | `StateT` | Workflow-local state without `ThreadLocal` or mutable fields |

All three chain with `map` and `via`, as the Path API does, and `ErrorContext` also has `recover`. They differ in how we run the workflow at the boundary:

<!-- verify -->
```java
errorCtx.runIO().unsafeRun();         // -> Either<E, A>
configCtx.runWithSync(config);        // -> A
mutableCtx.runWith(initial)           // -> StateTuple<S, A>
         .unsafeRun();
```

## Prerequisites

Before starting this journey, you should:

1. Be comfortable with Java lambdas, generics, and `var`
2. Have completed the [Effect API Journey](../effect/effect_journey.md)

**Helpful background**: skim the [Monad Transformers Quickstart](../../transformers/quickstart.md) and [Stack Archetypes](../../transformers/archetypes.md) so you have the high-level picture before drilling into exercises.

## Running the Tutorials

```bash
# Run all transformer tutorials
./gradlew :hkj-examples:tutorialTest --tests "*tutorial.transformers.*"

# Run a specific tutorial
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial01_WhenPathIsNotEnough*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial02_AsyncWithAbsence*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial03_StackingTransformers*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial04_PolymorphicCapabilities*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial05_EffectContexts*"
```

`tutorialTest` reports a failing exercise but does not fail the build, so read its report at `hkj-examples/build/reports/tests/tutorialTest/index.html` after each run: the next run replaces it. The reference solutions are under `tutorial/solutions/transformers/`.

## Further Resources

After completing this journey, explore:

- [Monad Transformers Quickstart](../../transformers/quickstart.md), three runnable examples in 150 lines
- [Stack Archetypes](../../transformers/archetypes.md), seven named patterns
- [Migration Cookbook](../../transformers/migration_cookbook.md), imperative and Path translations
- [MTL Capabilities](../../transformers/mtl_capabilities.md), the conceptual reference for Tutorial 04
- [Effect Contexts](../../effect/effect_contexts.md), the pages behind Tutorial 05
- [EitherT](../../transformers/eithert_transformer.md), [OptionalT](../../transformers/optionalt_transformer.md), [MaybeT](../../transformers/maybet_transformer.md), [ReaderT](../../transformers/readert_transformer.md), [StateT](../../transformers/statet_transformer.md), [WriterT](../../transformers/writert_transformer.md), the per-transformer reference pages

## What's Next?

After completing the transformers journey:

- **Polymorphic library code**: study [MTL Combining Capabilities](../../transformers/mtl_combining.md) for multi-capability functions
- **Production patterns**: explore the order-workflow examples in `hkj-examples/src/main/java/org/higherkindedj/example/order/`

---

**Previous:** [Effect API Cheatsheet](../effect/effect_cheatsheet.md)
**Next:** [Concurrency](../concurrency/ch_intro.md)
