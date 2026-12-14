# Optics: Fluent & Free DSL Journey

~~~admonish info title="What We'll Learn"
- The ergonomic fluent API for Java-friendly optic operations
- Advanced prism patterns including predicate-based matching
- Building composable optic programs with the Free Monad DSL
- Interpreting programs for logging, validation, and direct execution
~~~

**Tutorials**: 3 | **Exercises**: 22
<!-- exercises: optics/Tutorial09_FluentOpticsAPI optics/Tutorial10_AdvancedPrismPatterns optics/Tutorial11_AdvancedOpticsDSL -->

**Prerequisites**: [Optics: Traversals & Practice Journey](traversals_journey.md)

~~~admonish tip title="Where This Fits in the Bigger Picture"
This journey adds two ergonomic layers on top of the optic primitives from the previous two journeys: the fluent `OpticOps` API for source-first call shapes, and the Free Monad DSL for "describe a program as data, interpret it many ways". Each tutorial opens with a Pain → Promise header showing the imperative-Java pattern it replaces.
~~~

## Journey Overview

This journey covers advanced optics patterns: the fluent API for ergonomic usage, advanced prism techniques, and the powerful Free Monad DSL for building interpretable optic programs.

```
Fluent API (ergonomics) → Advanced Prisms → Free Monad DSL (programs as data)
```

---

## Tutorial 09: Fluent Optics API
**File**: `Tutorial09_FluentOpticsAPI.java` | **Exercises**: 7

Learn the ergonomic fluent API for Java-friendly optic operations.

**What you'll learn**:
- Source-first static methods: `OpticOps.get(source, lens)`
- Collection operations: `OpticOps.getAll`, `OpticOps.modifyAll`, `OpticOps.setAll`
- Query operations: `OpticOps.exists`, `OpticOps.count`, `OpticOps.find`
- Integration with `Either`, `Maybe`, `Validated` for effectful operations
- Real-world form validation with optics + Either

**Key insight**: The fluent API provides discoverable, readable syntax without sacrificing the power of optics.

**Before and After**:
<!-- verify -->
```java
// Traditional style
String name = lens.get(user);

// Fluent style: source first, more discoverable in an IDE
String fluentName = OpticOps.get(user, lens);

// Query a collection
boolean hasAdmin = OpticOps.exists(user, rolesTraversal, Role::isAdmin);
```

**Real-world application**: Form validation, data querying, conditional updates, batch processing.

**Links to documentation**: [Updates That Can Fail](../../optics/fluent_api.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial09_FluentOpticsAPI.java)

---

## Tutorial 10: Advanced Prism Patterns
**File**: `Tutorial10_AdvancedPrismPatterns.java` | **Exercises**: 8

Master advanced prism techniques including predicate-based matching and cross-optic composition.

**What you'll learn**:
- The `nearly` prism for predicate-based matching (complement to `only`)
- Using `doesNotMatch` for exclusion filtering
- Lens + Prism = Affine composition pattern
- Prism + Lens = Affine composition pattern
- Chaining compositions with `lens.asTraversal()`

**Key insight**: Cross-optic composition lets you navigate complex data structures that mix product types, sum types, and optional values.

**Composition patterns**:
```java
// Navigate through optional field
Lens<Config, Optional<Database>> dbLens = ...;
Prism<Optional<Database>, Database> somePrism = Prisms.some();
Affine<Config, Database> dbAffine = dbLens.andThen(somePrism);

// Access field within sum type variant
Prism<Response, Success> successPrism = ...;
Lens<Success, Data> dataLens = ...;
Affine<Response, Data> dataAffine = successPrism.andThen(dataLens);
```

**The `nearly` prism**:
<!-- verify -->
```java
// Match values that satisfy a predicate
Prism<Integer, Unit> positive = Prisms.nearly(0, n -> n > 0);
positive.getOptional(5);   // Optional.of(Unit.INSTANCE)
positive.getOptional(-3);  // Optional.empty()
```

**Real-world application**: API response processing, configuration with optional sections, validation pipelines.

**Links to documentation**: [Advanced Prism Patterns](../../optics/advanced_prism_patterns.md) | [Composition Rules](../../optics/composition_rules.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial10_AdvancedPrismPatterns.java)

---

## Tutorial 11: Free Monad DSL
**File**: `Tutorial11_AdvancedOpticsDSL.java` | **Exercises**: 7

Master the Free Monad DSL for building composable optic programs as data structures.

**What you'll learn**:
- Building programs as values with `OpticPrograms`
- Composing programs with `flatMap`
- Conditional workflows with `flatMap` branching
- Multi-step transformations
- Logging interpreter for audit trails
- Validation interpreter for dry-runs
- Real-world order processing pipeline

**Key insight**: The Free Monad DSL separates "what to do" (the program) from "how to do it" (the interpreter). Build the program once, run it many ways.

**Example**:
<!-- verify -->
```java
// Build a program
Free<OpticOpKind.Witness, Config> program = OpticPrograms
    .get(config, envLens)
    .flatMap(env ->
        env.equals("prod")
            ? OpticPrograms.set(config, debugLens, false)
            : OpticPrograms.pure(config)
    );

// Run with different interpreters
Config result = OpticInterpreters.direct().run(program);

LoggingOpticInterpreter logger = OpticInterpreters.logging();
Config logged = logger.run(program);
List<String> log = logger.getLog();

ValidationOpticInterpreter.ValidationResult validation =
    OpticInterpreters.validating().validate(program);
```

**Interpreters available**:
- **Direct**: Execute the program immediately
- **Logging**: Record every operation for audit trails
- **Validation**: Dry-run to check for potential issues

**Real-world application**: Auditable workflows, testable business logic, multi-stage data transformations, replayable operations.

**Links to documentation**: [Free Monad DSL](../../optics/free_monad_dsl.md) | [Optic Interpreters](../../optics/interpreters.md)

[Hands On Practice](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/optics/Tutorial11_AdvancedOpticsDSL.java)

---

## Running the Tutorials

```bash
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial09_FluentOpticsAPI*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial10_AdvancedPrismPatterns*"
./gradlew :hkj-examples:tutorialTest --tests "*Tutorial11_AdvancedOpticsDSL*"
```

`tutorialTest` reports a failing exercise but does not fail the build, so read its report at `hkj-examples/build/reports/tests/tutorialTest/index.html` after each run: the next run replaces it. The reference solutions are under `tutorial/solutions/optics/`.

---

## Common Pitfalls

### 1. Null Checks in Validation Interpreter
**Problem**: A `get` over a field that holds null fails. The direct and logging interpreters throw `NullPointerException`, and the validation interpreter records an error.

**Solution**: A Free program always gives a value, so an interpreter refuses a `get` that reads null, and the message names `OpticPrograms.preview`. Read a field that may be null with `preview`, passing a lens as `lens.asFold()`. It reads a null as absent and gives an `Optional`:
```java
.flatMap(maybeValue -> {
    if (maybeValue.isPresent() && maybeValue.get().equals("expected")) {
        // ...
    }
})
```

### 2. Overusing the Free Monad DSL
**Problem**: Using Free for simple operations where direct optics suffice.

**Solution**: Use Free Monad DSL when you need:
- Audit trails
- Dry-run validation
- Multiple interpretations of the same program
- Testable, mockable optic workflows

### 3. Forgetting to Run the Interpreter
**Problem**: Building a Free program but never interpreting it.

**Solution**: Free programs are lazy data. Call `interpreter.run(program)` to execute.

---

## What's Next?

After completing this journey:

1. **Continue to Focus DSL**: Learn the type-safe path navigation API
2. **Combine with Effect API**: Use optics with Effect paths for powerful workflows
3. **Study Production Examples**: See [Draughts Game](../../hkts/draughts.md) for complex optics usage

---

**Previous:** [Traversals & Practice](traversals_journey.md)
**Next:** [Focus DSL](focus_dsl_journey.md)
