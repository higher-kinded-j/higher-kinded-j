<!-- description: Handle absence, exceptions, typed errors, validation and async work in Java with one composable API: MaybePath, EitherPath, TryPath, ValidationPath and more. -->

# Effect Path API
## _One Railway for Everything That Can Go Wrong_

<!-- source: Patricia Highsmith, Strangers on a Train (1950), the opening sentence; wording as Highsmith quotes it in Plotting and Writing Suspense Fiction -->
> *"The train tore along with an angry, irregular rhythm."*
>
> — Patricia Highsmith, *Strangers on a Train*

---

A Java service can run like that train. It carries a value along, and jolts wherever something goes wrong. A database connection refuses to connect. A user ID points to nobody. A file that was there yesterday is gone. A validation rule turns up that nobody told you about.

Traditional Java handles each jolt its own way: a null here, an exception there, an `Optional` where someone remembered, a raw boolean where they didn't. None compose cleanly with the others.

The Effect Path API puts them all on one railway.

Rather than learning separate idioms for absence (`Optional`), failure (`try-catch`), typed errors (`Either`), and deferred effects (`CompletableFuture`), you work with **Path types**: thin, composable wrappers that share a common vocabulary. The same `map`, `via`, and `recover` operations work regardless of what kind of effect you're handling. The underlying complexity remains (it must), but the Path contains it.

Every Path keeps its value on one of two tracks, and every figure in this chapter draws them the same way:

<pre class="hkj-railway-diagram" role="img" aria-label="The key to the chapter's railway figures. A double line is the success track, which carries the value so far. A single line is the failure track, which carries the error. A dotted line carries warnings. A dot on a track is a step.">
<span class="hkj-rail-ok"><b>Success</b>  ════●════▶  the value so far</span>
<span class="hkj-rail-err"><b>Failure</b>  ────●────▶  the error</span>
<span class="hkj-rail-warn"><b>Warnings</b> ┄┄┄┄●┄┄┄┄▶  warnings kept beside it</span>
</pre>

A dot is a step. A step that fails moves the value to the Failure track, and the steps after it are skipped until one recovers. Most Paths have the first two tracks; [EitherOrBothPath](path_either_or_both.md) adds the third, for a result that succeeds with warnings.

---

## How to Read This Chapter

The chapter has three lanes. Read the first in order, from the Quickstart to the capstone and its self-check, then stop: it is enough to write a service method with typed errors. Open a page from the other two lanes when a task sends you there.

| You want to | Go to |
|---|---|
| See working code first | [Quickstart](quickstart.md) |
| Replace `try`/`catch`, null checks or `Optional` chains | [The Railway](effect_path_overview.md), then [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md) |
| Handle a value that may be absent | [MaybePath](path_maybe.md) |
| Return a typed error from a service method | [EitherPath](path_either.md) |
| Report every invalid field of a request at once | [ValidationPath](path_validation.md) |
| Use step one's result in step three, without nested lambdas | [ForPath Comprehension](forpath_comprehension.md) |
| Call other services on virtual threads, with typed errors | [VTaskPath](path_vtask.md), then [VResultPath](path_vresult.md) |
| Test what you took from the pages read in order | [Check Your Understanding](self_check.md) |
| Pick a Path type for a job | [Path Types Overview](path_types.md) |
| Add a retry, a timeout or a circuit breaker | [Resilience Patterns](../resilience/ch_intro.md) |
| Carry a request id or the signed-in user without passing parameters | [RequestContext](context_request.md) and [SecurityContext](context_security.md) |
| Read a compiler message a Path chain gave you | [Common Compiler Errors](compiler_errors.md) |

~~~admonish note title="Compile-Time Safety"
javac rejects a chained step that returns another kind of Path, or fails
with an error the chain does not carry. The HKJ Gradle plugin adds a line
beside javac's message that names the fix, and reports mistakes javac
accepts. See [Compile-Time Checks](../tooling/compile_checks.md) for setup.
~~~

~~~admonish example title="See Example Code"
**For the pages you read in order:**
- [BasicPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/BasicPathExample.java) - Creating and transforming paths
- [ChainedComputationsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ChainedComputationsExample.java) - Fluent chaining patterns
- [ErrorHandlingExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ErrorHandlingExample.java) - Recovery and error handling
- [ServiceLayerExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ServiceLayerExample.java) - Real-world service patterns
- [PathOpsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/PathOpsExample.java) - Operator reference across path types
- [AccumulatingValidationExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/AccumulatingValidationExample.java) - ValidationPath error accumulation
- [ValidationPipelineExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ValidationPipelineExample.java) - End-to-end validation pipelines
- [EitherPathBimapExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/EitherPathBimapExample.java) - Bifunctor operations on EitherPath
- [VTaskPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VTaskPathExample.java) - Virtual-thread concurrency basics
- [ForPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ForPathExample.java) - ForPath comprehensions across path types

**For the pages you open on demand:**
- [LazyPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/LazyPathExample.java) - Deferred, memoised computations
- [CollectionPathsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CollectionPathsExample.java) - List and Stream effects
- [CompletableFuturePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CompletableFuturePathExample.java) - Async operations with CompletableFuturePath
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
- [CrossPathConversionsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/CrossPathConversionsExample.java) - Converting between Path types
~~~

~~~admonish tip title="Hands-On Tutorial"
For a guided, exercise-driven walkthrough of the Effect Path API, see the [Effect API Tutorial](../tutorials/effect/effect_journey.md). Each section pairs a chapter concept with a runnable Java exercise and a worked solution.
~~~

## Chapter Contents

**Ship**, read in order:

1. [Quickstart](quickstart.md): One service method with a typed error, and what it returns
2. [The Railway](effect_path_overview.md): The railway model, with `map`, `via` and `recover`
3. [EitherPath](path_either.md): A typed error that stops the chain
4. [ValidationPath](path_validation.md): Errors that accumulate
5. [ForPath Comprehension](forpath_comprehension.md): Several steps, every earlier value in scope
6. [VTaskPath](path_vtask.md): Work on virtual threads
7. [VResultPath](path_vresult.md): Virtual threads with a typed error
8. [Capstone: Placing an Order](capstone.md): All six steps of the order service in one method
9. [Check Your Understanding](self_check.md): Twelve questions on those pages

**On demand**, when a task calls for it:

10. [Path Types Overview](path_types.md): Choosing a Path type, and a page for each of the others: MaybePath with OptionalPath, TryPath, EitherOrBothPath, IOPath, VStreamPath, FreePath, FreeApPath, and `@PathSource` with GenericPath
11. [Composition Patterns](composition.md): Combining steps, with [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md) and the [Cookbook](patterns.md)
12. [Effects with Optics](focus_integration.md): Effect Paths with the Focus DSL, and a worked example
13. [Advanced Paths](advanced_topics.md): Reader, State and Writer paths, request context, effect handlers and resilience

**Look it up**, when you hold a question:

14. [Look It Up](look_it_up.md): Capability interfaces, type conversions, compiler errors, and production readiness

---

**Next:** [Quickstart](quickstart.md)
