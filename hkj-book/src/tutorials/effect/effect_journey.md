# Effect API Journey

**Tutorials**: 2 | **Exercises**: 17 (15 graded + 2 diagnostic)
<!-- exercises: effect/Tutorial01_EffectPathBasics effect/Tutorial02_EffectPathAdvanced -->

~~~admonish info title="The Primary API"
The Effect Path API is the **recommended user-facing API** for Higher-Kinded-J. This journey teaches us to be productive with functional effects without needing deep HKT knowledge.
~~~

~~~admonish tip title="Where This Fits in the Bigger Picture"
The Path types in [One Line, Six Layers](../../hkts/one_line_six_layers.md), such as the `MaybePath` that `orders.find(id)` returns, are what this journey teaches. They are the fluent wrappers that let us write the rest of that expression without ever opening the [Foundations chapter](../../hkts/foundations_intro.md). When we want to know what is happening underneath, [Lifting the Hood](../../hkts/lifting_the_hood.md) traces a single `flatMap` call end-to-end.
~~~

~~~admonish note title="One-page Cheatsheet"
A single-page reference covering the Path factories, the core operations, the shape of ForPath, the `@GeneratePathBridge` pattern, and the boundary rule is at [Effect API Cheatsheet](effect_cheatsheet.md).
~~~

## What We'll Learn

Every exercise works on the [Effect Path chapter](../../effect/ch_intro.md)'s order service. Part 1 goes with the chapter's [Quickstart](../../effect/quickstart.md), [The Railway](../../effect/effect_path_overview.md) and [EitherPath](../../effect/path_either.md). Part 2 goes with the pages from [ValidationPath](../../effect/path_validation.md) to [VResultPath](../../effect/path_vresult.md), then with [Effects and Optics](../../effect/focus_integration.md).

### Part 1: Fundamentals {#part-1-fundamentals}
- **Creating Paths**: `Path.just()`, `Path.nothing()`, `Path.maybe()`, `Path.right()`, `Path.left()`, `Path.either()`, `Path.tryOf()`, `Path.io()`
- **Transforming Values**: `map`; errors pass through unchanged
- **Chaining Operations**: `via` (a.k.a. `flatMap`) for steps that can fail; an order we refuse is never charged
- **Error Recovery**: `recover`, `recoverWith`, `orElse`, `mapError`
- **Combining Paths**: `zipWith`
- **A whole service method**: find an order, check it, mark it as paid and save it
- **Diagnostic**: `via` vs `map` when the function returns a Path

### Part 2: Advanced {#part-2-advanced}
- **Every Fault at Once**: `ValidationPath`, with the name of its field on each fault
- **ForPath Comprehensions**: several values in hand at once
- **Calls That Block**: `VTaskPath` for two services asked at the same time, and `VResultPath` for a payment with a time limit
- **Service Integration**: the `@GeneratePathBridge` pattern, by hand
- **Focus-Effect Integration**: `focus(...)` to go into a record inside an Effect Path
- **Diagnostic**: build the workflow first, run once at the boundary

`ErrorContext`, `ConfigContext` and `MutableContext` have a tutorial of their own, [Tutorial 05 of the Monad Transformers journey](../transformers/transformers_journey.md#tutorial-05-effect-contexts).

## Why Effect API First?

Most code written with the library is written with Paths, and none of it needs the `Kind` encoding. `EitherPath`, `ValidationPath` and `VResultPath` say in their types how they can fail, and one Path turns into another where two of them meet.

## Tutorial 01: Effect Path Basics
**File**: `Tutorial01_EffectPathBasics.java` | **Exercises**: 9 (8 graded + 1 diagnostic)

The core operations, on the four Path types we meet first.

**Java idiom anchor**: `MaybePath` ↔ `Optional`, `EitherPath` ↔ `Result<E, A>`, `TryPath` ↔ try/catch as a value, `IOPath` ↔ `Supplier` with pipeline operations.

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial01_EffectPathBasics.java)

<!-- verify -->
```java
// Exercise 5: find, requireNotShipped and charge are given. Chain them.
Function<UUID, EitherPath<OrderError, PaymentReceipt>> pay = answerRequired();

assertThatEither(pay.apply(PLACED).run())
    .hasRightSatisfying(receipt -> assertThat(receipt.orderId()).isEqualTo(PLACED));
assertThat(gateway.charges()).isEqualTo(1);

// An order that has shipped stops at the rule, and the gateway is not asked again.
assertThatEither(pay.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
assertThat(gateway.charges()).isEqualTo(1);
```

---

## Tutorial 02: Effect Path Advanced
**File**: `Tutorial02_EffectPathAdvanced.java` | **Exercises**: 8 (7 graded + 1 diagnostic)

A request with several faults, a workflow that needs several values, calls that block, and optics inside a Path.

**Java idiom anchor**: `ValidationPath` ↔ Bean Validation's list of violations as a value, `VTaskPath` ↔ a `Callable` that waits to be run, and can run beside another, `VResultPath` ↔ `CompletableFuture<Either<Error, A>>`.

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/effect/Tutorial02_EffectPathAdvanced.java)

<!-- verify -->
```java
// Exercise 5: `slow` never answers. Give it a time limit, and a typed error.
VResultPath<OrderError, PaymentReceipt> guarded = answerRequired();

assertThatEither(guarded.unsafeRun()).hasLeft(CheckoutError.paymentUnavailable(PLACED));
```

---

## Path Types Quick Reference

| Factory Method | Returns | Description |
|----------------|---------|-------------|
| `Path.just(a)` | `MaybePath<A>` | Present value |
| `Path.nothing()` | `MaybePath<A>` | Absent value |
| `Path.maybe(nullable)` | `MaybePath<A>` | From nullable |
| `Path.maybe(optional)` | `MaybePath<A>` | From an `Optional` |
| `Path.right(a)` | `EitherPath<E, A>` | Success |
| `Path.left(e)` | `EitherPath<E, A>` | Failure |
| `Path.either(either)` | `EitherPath<E, A>` | From an existing Either |
| `Path.tryOf(supplier)` | `TryPath<A>` | From throwing code |
| `Path.io(supplier)` | `IOPath<A>` | Deferred effect |
| `Path.vtask(callable)` | `VTaskPath<A>` | A call that blocks, made when the path is run |
| `Path.vresultDefer(supplier)` | `VResultPath<E, A>` | The same, with a typed error |
| `Path.fields()` | `ValidationPath<NonEmptyList<FieldError>, A>`, from `apply` | Checks that report every fault |
| `Path.optional(opt)` | `OptionalPath<A>` | From Optional |

## Key Operations

| Operation | Description |
|-----------|-------------|
| `map(f)` | Transform success value (Functor) |
| `via(f)` / `flatMap(f)` | Chain a dependent step (Monad) |
| `zipWith(other, f)` | Combine two independent paths (Applicative) |
| `parZipWith(other, f)` | Combine two calls that block, at the same time (`VTaskPath`, `IOPath`, `CompletableFuturePath`) |
| `recover(f)` | Replace error with value |
| `recoverWith(f)` | Replace error with another path |
| `orElse(supplier)` | Alternative on failure |
| `mapError(f)` | Transform error type |
| `handleError(f)`, `handleErrorWith(f)` | Recovery on an `IOPath` or a `VTaskPath`, which have no `recover`, `recoverWith` or `orElse` |
| `withTimeout(limit, onTimeout)` | Give a `VResultPath` a time limit, and an error for passing it |
| `focus(focusPath)` | Navigate via an optic |

An `OptionalPath` has none of the recovery operations. Call `toMaybePath()` on it first.

For the full table see the [Cheatsheet](effect_cheatsheet.md).

## Prerequisites

- Comfortable with Java lambdas and method references
- Basic generics (type parameters)
- **Optional but helpful**: complete [Core Types: Foundations Journey](../coretypes/foundations_journey.md) for the HKT story underneath

## Running the Tutorials

```bash
# Run all Effect Path tutorials
./gradlew :hkj-examples:tutorialTest --tests "*tutorial.effect.*"

# Run a specific tutorial
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial01_EffectPathBasics*"

# Check solutions
./gradlew :hkj-examples:test --tests "*solutions.effect.*"

# See per-journey progress
./gradlew :hkj-examples:tutorialProgress
```

## Common Pitfalls

### 1. `via` vs `map` confusion
**Problem**: passing a Path-returning function to `.map`, producing nested `Path<Path<A>>`.

**Solution**: when the lambda body returns a Path, the call is `via`. The diagnostic exercise in Tutorial 01 makes this concrete.

### 2. Calling `unsafeRun()` mid-workflow
**Problem**: the work is done while the workflow is still being built, whether or not anything runs the rest.

**Solution**: build the entire workflow as a value, then call `unsafeRun()` once at the program edge. The diagnostic exercise in Tutorial 02 counts the lookups to show the difference.

### 3. Reaching into intermediate `from(...)` values without the tuple
**Problem**: assuming a later lambda receives the latest value.

**Solution**: while one value is bound, a lambda is given that value. Once two or more are bound, it is given a tuple of them all, read with `_1()`, `_2()` and so on. `.yield(...)` takes them one by one, by name.

## Further Resources

- [The Railway](../../effect/effect_path_overview.md) - chapter-level reference
- [Path Types](../../effect/path_types.md) - every Path type in one page
- [ForPath Comprehension](../../effect/forpath_comprehension.md) - full ForPath documentation
- [Capstone: Placing an Order](../../effect/capstone.md) - one order checked, priced, paid for and saved in one method, answered over HTTP
- [Concurrency: VTask Journey](../concurrency/vtask_journey.md) - VTaskPath for virtual-thread async
- [Optics: Focus DSL Journey](../optics/focus_dsl_journey.md) - Focus-Effect bridge in depth

## What's Next?

After completing the Effect API journey:

- **Explore Core Types**: understand the HKT foundations in [Core Types: Foundations](../coretypes/foundations_journey.md)
- **Master Optics**: learn data manipulation in [Optics: Lens & Prism](../optics/lens_prism_journey.md)
- **Tackle Concurrency**: apply the same Path API to virtual-thread async with [Concurrency: VTask](../concurrency/vtask_journey.md)
- **See Production Patterns**: explore `hkj-examples/src/main/java/org/higherkindedj/example/` for the order, market, payment domains in full

---

**Previous:** [Advanced Patterns](../coretypes/advanced_journey.md)
**Next:** [Effect API Cheatsheet](effect_cheatsheet.md)
