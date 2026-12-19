<!-- description: Handle absence, exceptions, typed errors, validation and async work in Java with one composable API: MaybePath, EitherPath, TryPath, ValidationPath and more. -->

# Effect Path API
## _Navigating Computational Territory_

> *"A map is not the territory it represents, but, if correct, it has a similar
> structure to the territory, which accounts for its usefulness."*
>
> — Alfred Korzybski, *Science and Sanity*

---

Every Java application navigates territory that doesn't appear on any class diagram: the landscape of *what might go wrong*. A database connection that refuses to connect. A user ID that points to nobody. A file that was there yesterday. A validation rule that nobody told you about.

Traditional Java handles this territory with a patchwork of approaches: nulls here, exceptions there, `Optional` when someone remembered, raw booleans when they didn't. Each approach speaks a different dialect. None compose cleanly with the others.

The Effect Path API provides a unified map for this territory.

Rather than learning separate idioms for absence (`Optional`), failure (`try-catch`), typed errors (`Either`), and deferred effects (`CompletableFuture`), you work with **Path types**: thin, composable wrappers that share a common vocabulary. The same `map`, `via`, and `recover` operations work regardless of what kind of effect you're handling. The underlying complexity remains (it must), but the Path contains it.

If you've used the Focus DSL from the optics chapters, the patterns will feel familiar. Where FocusPath navigates through *data structures*, EffectPath navigates through *computational effects*. Both use `via` for composition. Both provide fluent, chainable operations. The territory differs; the cartography rhymes. And when you need to cross between territories, extracting structured data into effect pipelines or drilling into effect results with optics, the bridge API connects both worlds seamlessly.

---

## How to Read This Chapter

The chapter has three lanes. Read the first in order, then stop: it is enough to write a service method with typed errors. Open a page from the other two when a task sends you there.

| You want to | Go to |
|---|---|
| See working code in ten minutes | [Quickstart](quickstart.md) |
| Replace `try`/`catch`, null checks or `Optional` chains | [Core Paths](effect_path_overview.md), then [Migration Cookbook](migration_cookbook.md) |
| Return a typed error from a service method | [EitherPath](path_either.md) |
| Report every invalid field of a request at once | [ValidationPath](path_validation.md) |
| Keep several earlier results in scope across steps | [ForPath Comprehension](forpath_comprehension.md) |
| Call other services on virtual threads, with typed errors | [VTaskPath](path_vtask.md), then [VResultPath](path_vresult.md) |
| Pick a Path type for a job | [Path Types Overview](path_types.md) |
| Add a retry, a timeout or a circuit breaker | [Resilience Patterns](../resilience/ch_intro.md) |
| Carry a request id or the signed-in user without passing parameters | [RequestContext](context_request.md) |
| Read a compiler message a Path chain gave you | [Common Compiler Errors](compiler_errors.md) |

~~~admonish info title="In This Chapter"
**Read in order**, the pages that take you to a service method:
- **[Quickstart](quickstart.md)** - Three runnable examples showing `MaybePath`, `EitherPath`, and `ForPath` in about 150 lines.
- **[Core Paths](effect_path_overview.md)** - The problem that Path types solve, the railway model of effect composition, and your first taste of the API.
- **[EitherPath](path_either.md)** and **[ValidationPath](path_validation.md)** - A typed error that stops the chain, and errors that accumulate.
- **[ForPath Comprehension](forpath_comprehension.md)** - The for-comprehension for Path types, with its Examples, Parallel Composition and Traverse pages.
- **[VTaskPath](path_vtask.md)** and **[VResultPath](path_vresult.md)** - Work on virtual threads, and the same with a typed error.

**Read on demand**, one page when a task needs it:
- **[Path Types Overview](path_types.md)** - A decision tree across the path types, and one page for each of the others: MaybePath, OptionalPath, TryPath, EitherOrBothPath, IOPath, VStreamPath, FreePath, FreeApPath, TrampolinePath, IdPath, GenericPath and custom paths with `@PathSource`.
- **[Composition Patterns](composition.md)** - Sequential chains, independent combination, parallel execution, debugging with `peek`. With the **[Migration Cookbook](migration_cookbook.md)**, which translates imperative Java pattern by pattern, and **[Patterns and Recipes](patterns.md)**.
- **[Optics Integration](focus_integration.md)** - Converting between Focus paths and Effect Paths, with a **[capstone](capstone_focus_effect.md)** that combines them in one pipeline.
- **[Advanced Paths](advanced_topics.md)** - Stack-safe recursion, DSL building with Free structures, resource management, parallel execution. Under it:
  - **[Advanced Effects](advanced_effects.md)** - Reader, State, and Writer paths.
  - **[Effect Contexts](effect_contexts.md)** - ErrorContext, ConfigContext and the other transformer wrappers, and RequestContext and SecurityContext for request data.
  - **[Effect Handlers](effect_handlers_intro.md)** - Programs as data, run by interpreters.
  - **[Resilience Patterns](../resilience/ch_intro.md)** - Retry, circuit breaker, bulkhead, saga, and the `ResilienceBuilder`.

**Look it up**, when you hold a question:
- **[Capability Interfaces](capabilities.md)** - What each Path type can do: Composable, Combinable, Chainable, Recoverable, Effectful, and Accumulating.
- **[Type Conversions](conversions.md)** - Moving between Path types as your needs change.
- **[Common Compiler Errors](compiler_errors.md)** - The messages a Path chain gives, with minimal triggers and fixes.
- **[Production Readiness](production_readiness.md)** - Stack traces, allocation overhead, and stack safety.
~~~

~~~admonish note title="Compile-Time Safety"
javac rejects a chained step that returns another kind of Path, or fails
with an error the chain does not carry. The HKJ Gradle plugin adds a line
beside javac's message that names the fix, and reports mistakes javac
accepts. See [Compile-Time Checks](../tooling/compile_checks.md) for setup.
~~~

~~~admonish example title="See Example Code"
**Core Paths:**
- [BasicPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/BasicPathExample.java) - Creating and transforming paths
- [ChainedComputationsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ChainedComputationsExample.java) - Fluent chaining patterns
- [ErrorHandlingExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ErrorHandlingExample.java) - Recovery and error handling
- [ServiceLayerExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ServiceLayerExample.java) - Real-world service patterns
- [PathOpsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/PathOpsExample.java) - Operator reference across path types
- [LazyPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/LazyPathExample.java) - Deferred, memoised computations
- [CollectionPathsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CollectionPathsExample.java) - List and Stream effects
- [AccumulatingValidationExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/AccumulatingValidationExample.java) - ValidationPath error accumulation
- [ValidationPipelineExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ValidationPipelineExample.java) - End-to-end validation pipelines
- [EitherPathBimapExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EitherPathBimapExample.java) - Bifunctor operations on EitherPath
- [VTaskPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VTaskPathExample.java) - Virtual-thread concurrency basics
- [CompletableFuturePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CompletableFuturePathExample.java) - Async operations with CompletableFuturePath
- [ForPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ForPathExample.java) - ForPath comprehensions across path types

**Advanced Paths:**
- [AdvancedEffectsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/AdvancedEffectsExample.java) - Reader, State, and Writer paths
- [TrampolinePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/TrampolinePathExample.java) - Stack-safe recursion
- [FreePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/FreePathExample.java) - DSL building and interpretation
- [VStreamPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VStreamPathExample.java) - Lazy, pull-based streaming of effectful elements
- [VStreamParallelExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VStreamParallelExample.java) - Parallel VStream operations
- [VTaskResourceExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VTaskResourceExample.java) - Bracket pattern for VTask-managed resources
- [ResourceManagementExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ResourceManagementExample.java) - bracket, withResource, guarantee
- [ScopeExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ScopeExample.java) - Structured concurrency scopes
- [ParallelExecutionExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ParallelExecutionExample.java) - parZipWith, parSequence, race
- [EffectContextExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EffectContextExample.java) - Context-scoped effects
- [EffectfulPolymorphismExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EffectfulPolymorphismExample.java) - Capability-based polymorphism across path types
- [ArchetypeExamples.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ArchetypeExamples.java) - Named transformer stack archetypes
- [ResilienceExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ResilienceExample.java) - RetryPolicy and backoff patterns

**Reference:**
- [CrossPathConversionsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CrossPathConversionsExample.java) - Converting between Path types
~~~

~~~admonish tip title="Hands-On Tutorial"
For a guided, exercise-driven walkthrough of the Effect Path API, see the [Effect API Tutorial](../tutorials/effect/effect_journey.md). Each section pairs a chapter concept with a runnable Java exercise and a worked solution.
~~~

## Chapter Contents

**Read in order:**

1. [Quickstart](quickstart.md) - Your first three runnable Effect Path examples
2. [Core Paths](effect_path_overview.md) - The railway model, and `map`, `via`, `recover` and `run`
3. [EitherPath](path_either.md) - A typed error that stops the chain
4. [ValidationPath](path_validation.md) - Errors that accumulate
5. [ForPath Comprehension](forpath_comprehension.md) - Several steps with every earlier value in scope
6. [VTaskPath](path_vtask.md) - Work on virtual threads
7. [VResultPath](path_vresult.md) - Virtual threads with a typed error

**Read on demand:**

8. [Path Types Overview](path_types.md) - Choosing a Path type, and the other Path pages
9. [Composition Patterns](composition.md) - Combining steps, the Migration Cookbook, and Patterns and Recipes
10. [Optics Integration](focus_integration.md) - Bridging the Effect Path API with the Optics chapter
11. [Advanced Paths](advanced_topics.md) - Advanced effects, contexts, effect handlers and resilience

**Look it up:**

12. [Reference](capabilities.md) - Capability interfaces, type conversions, compiler errors, and production readiness

---

**Next:** [Quickstart](quickstart.md)
