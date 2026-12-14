# Core Types: Error Handling Journey

~~~admonish info title="What We'll Learn"
- Making failures explicit and recoverable using MonadError
- When to use `Either`, `Maybe`, `Validated`, and `Try`
- Building real-world workflows that combine multiple patterns
- Assembling records from N validated fields with located, declaration-ordered errors
~~~

**Tutorials**: 4 | **Exercises**: 26
<!-- exercises: coretypes/Tutorial05_MonadErrorHandling coretypes/Tutorial06_ConcreteTypes coretypes/Tutorial07_RealWorld coretypes/Tutorial12_AccumulatingAssembly -->

**Prerequisites**: [Core Types: Foundations Journey](foundations_journey.md)

~~~admonish tip title="Where This Fits in the Bigger Picture"
This journey teaches the type-class layer that makes the **Either short-circuits** comment in [One Line, Six Layers](../../hkts/one_line_six_layers.md) work. It is the hands-on companion to [MonadError](../../functional/monad_error.md), [Either](../../monads/either_monad.md), [Maybe](../../monads/maybe_monad.md), and [Validated](../../monads/validated_monad.md).
~~~

## Journey Overview

Now that you understand Functor, Applicative, and Monad, it's time to handle the real world: errors happen. This journey teaches you to make errors explicit in your types and choose the right type for each situation.

```
MonadError (explicit failures) → Concrete Types (right tool for the job) → Real World (combine everything)
```

---

## Tutorial 05: MonadError Handling
**File**: `Tutorial05_MonadErrorHandling.java` | **Exercises**: 7

Learn to make failures explicit and recoverable using MonadError.

**What you'll learn**:
- Creating errors explicitly with `raiseError`
- Recovering from errors with `handleErrorWith` and `recover`
- Using `Try` to wrap exception-throwing code safely
- When to use `Either`, `Try`, or `Validated`

**Key insight**: MonadError makes error handling a first-class part of your type signatures. No more surprise exceptions!

**Real-world application**: API error handling, database failure recovery, validation with custom error types.

**Links to documentation**: [MonadError Guide](../../functional/monad_error.md) | [Either Monad](../../monads/either_monad.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/coretypes/Tutorial05_MonadErrorHandling.java)

---

## Tutorial 06: Concrete Types
**File**: `Tutorial06_ConcreteTypes.java` | **Exercises**: 7

Learn when to use each concrete type that implements the typeclasses you've learned.

**What you'll learn**:
- `Either<L, R>` for explicit, fail-fast error handling
- `Maybe<A>` for optional values without error details
- `List<A>` for working with multiple values
- `Validated<E, A>` for accumulating all errors
- How to convert between these types

**Key insight**: Each type makes different trade-offs. `Either` fails fast, `Validated` accumulates errors, `Maybe` discards error details.

**Decision tree**:
```
Need error message?
├── Yes → Need ALL errors?
│         ├── Yes → Validated
│         └── No  → Either
└── No  → Just optional?
          ├── Yes → Maybe
          └── Multiple values? → List
```

**Links to documentation**: [Either](../../monads/either_monad.md) | [Maybe](../../monads/maybe_monad.md) | [Validated](../../monads/validated_monad.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/coretypes/Tutorial06_ConcreteTypes.java)

---

## Tutorial 07: Real World
**File**: `Tutorial07_RealWorld.java` | **Exercises**: 6

Bring everything together by building realistic workflows that combine multiple patterns.

**What you'll learn**:
- Building validation pipelines with Applicative
- Processing data streams with Functor and Monad
- Using `Reader` monad for dependency injection
- Combining effects: validation + transformation + error handling

**Key insight**: Real applications rarely use just one pattern. They compose Functor, Applicative, and Monad to build robust systems.

**Real-world scenarios**:
- User registration with validation, database checks, and email sending
- Data import pipeline with parsing, validation, and transformation
- Configuration-driven workflow using Reader monad

**Links to documentation**: [Reader Monad](../../monads/reader_monad.md) | [For Comprehensions](../../functional/for_comprehension.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/coretypes/Tutorial07_RealWorld.java)

---

## Tutorial 12: Accumulating Assembly
**File**: `Tutorial12_AccumulatingAssembly.java` | **Exercises**: 6

Learn the staged assembly builder: build a record from N validated fields with every error reported at once, each carrying its field path.

**What you'll learn**:
- Assembling records with `Validated.fields()...apply(Ctor::new)`: no `Semigroup`, no `Kind`, no arity wall
- Located errors (`"email: not an address"`) and the field-declaration-order guarantee
- The generic `accumulate()` flavour for your own error payloads
- Nested assemblies whose paths compose (`address.zip`)
- Tolerant assembly with `EitherOrBoth.accumulate()`: warnings gather, the value keeps flowing

**Key insight**: Tutorial 03's `mapN` family stops at five fields and reports unlocated errors. The assembly builder is the everyday front door: open arity, located errors, and the same shape on `Validated`, `ValidationPath`, and `EitherOrBoth`.

**Real-world application**: request DTO to domain aggregate mapping, form validation with per-field messages, lenient configuration parsing. When the DTO pair is regular, [Record Mapping](../../mapping/ch_intro.md) generates this whole assembly; [Tutorial 26](../optics/boundary_mapping_journey.md) is the hands-on follow-on.

**Links to documentation**: [Accumulating Assembly](../../monads/validated_assembly.md) | [Validated Monad](../../monads/validated_monad.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/coretypes/Tutorial12_AccumulatingAssembly.java)

---

## Running the Tutorials

```bash
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial05_MonadErrorHandling*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial06_ConcreteTypes*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial07_RealWorld*"
```

`tutorialTest` reports a failing exercise but does not fail the build, so read its report at `hkj-examples/build/reports/tests/tutorialTest/index.html` after each run: the next run replaces it. The reference solutions are under `tutorial/solutions/coretypes/`.

---

## Common Pitfalls

### 1. Forgetting to Handle Errors
**Problem**: Assuming `Either.right()` everywhere without planning for `Either.left()`.

**Solution**: Always think about both paths. Tests check both success and failure cases!

### 2. Using Either When You Want All Errors
**Problem**: Validation stops at the first error when you want to show all errors.

**Solution**: Use `Validated` with Applicative (`map2`, etc.) to accumulate errors:
<!-- verify -->
```java
Validated<List<String>, User> result = VALIDATED.narrow(
    ValidatedMonad.<List<String>>instance(Semigroups.list()).map3(
        VALIDATED.widen(validateName(name)),
        VALIDATED.widen(validateEmail(email)),
        VALIDATED.widen(validateAge(age)),
        User::new));
```

### 3. Throwing Exceptions Instead of Returning Errors
**Problem**: Old habits die hard. You throw instead of returning `Either.left()`.

**Solution**: Wrap exception-throwing code with `Try`:
<!-- verify -->
```java
Try<Integer> result = Try.of(() -> Integer.parseInt(input));
```

---

## What's Next?

After completing this journey:

1. **Continue to Advanced Patterns**: Natural Transformations, Coyoneda, Free Applicative
2. **Jump to Effect API**: Start using the user-friendly Effect Path API (recommended for practical use)
3. **Explore Optics**: Apply your knowledge to immutable data manipulation

---

**Previous:** [Foundations Cheatsheet](foundations_cheatsheet.md)
**Next:** [Advanced Patterns](advanced_journey.md)
