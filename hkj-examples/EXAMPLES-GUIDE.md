# Higher-Kinded-J Examples Guide

This guide provides an overview of all runnable examples in the `hkj-examples` module, organised by functionality. Each example demonstrates specific concepts from the Higher-Kinded-J library.

## Table of Contents

- [Getting Started](#getting-started)
- [Running Examples](#running-examples)
- [Basic HKT Examples](#basic-hkt-examples)
  - [Core Types](#core-types)
  - [Monad Transformers](#monad-transformers)
  - [Type Classes](#type-classes)
- [Effect Path API Examples](#effect-path-api-examples)
- [Optics Examples](#optics-examples)
  - [Core Optics](#core-optics)
  - [Traversals](#traversals)
  - [Extensions and Fluent API](#extensions-and-fluent-api)
  - [Cookbook Recipes](#cookbook-recipes)
- [Complete Application Examples](#complete-application-examples)
- [Tutorials](#tutorials)

---

## Getting Started

Before running examples, verify your setup is correctly configured:

```bash
./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.tutorials.TutorialGettingStarted
```

| Example | Description | Documentation |
|---------|-------------|---------------|
| [TutorialGettingStarted.java](src/main/java/org/higherkindedj/example/tutorials/TutorialGettingStarted.java) | Verifies your Higher-Kinded-J setup is configured correctly | [Tutorials Introduction](https://higher-kinded-j.github.io/latest/tutorials/tutorials_intro.html) |

---

## Running Examples

All examples can be run using Gradle with the following command pattern:

```bash
./gradlew :hkj-examples:run -PmainClass=<fully.qualified.ClassName>
```

For example:

```bash
./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.maybe.MaybeExample
```

---

## Basic HKT Examples

### Core Types

Examples demonstrating fundamental monadic types and their operations.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [MaybeExample.java](src/main/java/org/higherkindedj/example/basic/maybe/MaybeExample.java) | Demonstrates the Maybe monad for optional value handling | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.maybe.MaybeExample` | [Maybe Monad](https://higher-kinded-j.github.io/latest/monads/maybe_monad.html) |
| [EitherExample.java](src/main/java/org/higherkindedj/example/basic/either/EitherExample.java) | Shows Either for error handling with typed errors | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.either.EitherExample` | [Either Monad](https://higher-kinded-j.github.io/latest/monads/either_monad.html) |
| [EitherOrBothExample.java](src/main/java/org/higherkindedj/example/basic/eitherorboth/EitherOrBothExample.java) | Demonstrates EitherOrBoth (inclusive-or) for "success with warnings" | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.eitherorboth.EitherOrBothExample` | [EitherOrBoth](https://higher-kinded-j.github.io/latest/monads/either_or_both_monad.html) |
| [OptionalExample.java](src/main/java/org/higherkindedj/example/basic/optional/OptionalExample.java) | Demonstrates Optional monad integration | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.optional.OptionalExample` | [Optional Monad](https://higher-kinded-j.github.io/latest/monads/optional_monad.html) |
| [TryExample.java](src/main/java/org/higherkindedj/example/basic/trymonad/TryExample.java) | Shows Try monad for exception handling | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.trymonad.TryExample` | [Try Monad](https://higher-kinded-j.github.io/latest/monads/try_monad.html) |
| [ValidatedMonadExample.java](src/main/java/org/higherkindedj/example/basic/validated/ValidatedMonadExample.java) | Demonstrates Validated for accumulating errors | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.validated.ValidatedMonadExample` | [Validated Monad](https://higher-kinded-j.github.io/latest/monads/validated_monad.html) |
| [GeneratedAssemblyExample.java](src/main/java/org/higherkindedj/example/basic/validated/GeneratedAssemblyExample.java) | @GenerateAssembly per-record companions: auto-labelled, order-enforcing, no arity ceiling | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.validated.GeneratedAssemblyExample` | [Accumulating Assembly](https://higher-kinded-j.github.io/latest/monads/validated_assembly.html) |
| [ValidatedAssemblyExample.java](src/main/java/org/higherkindedj/example/basic/validated/ValidatedAssemblyExample.java) | Open-arity accumulating assembly: fields()/accumulate() with located errors | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.validated.ValidatedAssemblyExample` | [Accumulating Assembly](https://higher-kinded-j.github.io/latest/monads/validated_assembly.html) |
| [IdExample.java](src/main/java/org/higherkindedj/example/basic/id/IdExample.java) | Shows the Identity monad | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.id.IdExample` | [Identity](https://higher-kinded-j.github.io/latest/monads/identity.html) |
| [IOExample.java](src/main/java/org/higherkindedj/example/basic/io/IOExample.java) | Demonstrates IO monad for side effect management | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.io.IOExample` | [IO Monad](https://higher-kinded-j.github.io/latest/monads/io_monad.html) |
| [LazyExample.java](src/main/java/org/higherkindedj/example/basic/lazy/LazyExample.java) | Shows deferred computation with Lazy | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.lazy.LazyExample` | [Lazy Monad](https://higher-kinded-j.github.io/latest/monads/lazy_monad.html) |
| [ListMonadExample.java](src/main/java/org/higherkindedj/example/basic/list/ListMonadExample.java) | Demonstrates List monad operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.list.ListMonadExample` | [List Monad](https://higher-kinded-j.github.io/latest/monads/list_monad.html) |
| [StreamExample.java](src/main/java/org/higherkindedj/example/basic/StreamExample.java) | Shows Stream monad operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.StreamExample` | [Stream Monad](https://higher-kinded-j.github.io/latest/monads/stream_monad.html) |
| [ReaderExample.java](src/main/java/org/higherkindedj/example/basic/reader/ReaderExample.java) | Demonstrates Reader monad for dependency injection | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.reader.ReaderExample` | [Reader Monad](https://higher-kinded-j.github.io/latest/monads/reader_monad.html) |
| [WriterExample.java](src/main/java/org/higherkindedj/example/basic/writer/WriterExample.java) | Shows Writer monad for logging | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.writer.WriterExample` | [Writer Monad](https://higher-kinded-j.github.io/latest/monads/writer_monad.html) |
| [StateExample.java](src/main/java/org/higherkindedj/example/basic/state/StateExample.java) | Demonstrates State monad for stateful computations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.state.StateExample` | [State Monad](https://higher-kinded-j.github.io/latest/monads/state_monad.html) |
| [CompletableFutureExample.java](src/main/java/org/higherkindedj/example/basic/future/CompletableFutureExample.java) | Shows asynchronous operations with CompletableFuture | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.future.CompletableFutureExample` | [CompletableFuture Monad](https://higher-kinded-j.github.io/latest/monads/cf_monad.html) |
| [TrampolineExample.java](src/main/java/org/higherkindedj/example/basic/trampoline/TrampolineExample.java) | Demonstrates stack-safe recursion | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.trampoline.TrampolineExample` | [Trampoline Monad](https://higher-kinded-j.github.io/latest/monads/trampoline_monad.html) |
| [ConstExample.java](src/main/java/org/higherkindedj/example/basic/constant/ConstExample.java) | Shows the Const type for phantom type patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.constant.ConstExample` | [Const Type](https://higher-kinded-j.github.io/latest/monads/const_type.html) |
| [VStreamBasicExample.java](src/main/java/org/higherkindedj/example/basic/vstream/VStreamBasicExample.java) | Basic VStream operations: create, transform, consume | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.vstream.VStreamBasicExample` | [VStream](https://higher-kinded-j.github.io/latest/monads/vstream.html) |
| [VStreamAdvancedExample.java](src/main/java/org/higherkindedj/example/basic/vstream/VStreamAdvancedExample.java) | Advanced VStream: windowing, merging, backpressure | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.vstream.VStreamAdvancedExample` | [VStream](https://higher-kinded-j.github.io/latest/monads/vstream.html) |
| [VStreamHKTExample.java](src/main/java/org/higherkindedj/example/basic/vstream/VStreamHKTExample.java) | VStream integration with HKT type classes | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.vstream.VStreamHKTExample` | [VStream](https://higher-kinded-j.github.io/latest/monads/vstream.html) |

### Monad Transformers

Examples demonstrating monad transformer stacks for combining effects.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [EitherTExample.java](src/main/java/org/higherkindedj/example/basic/either_t/EitherTExample.java) | Demonstrates EitherT for async error handling | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.either_t.EitherTExample` | [EitherT Transformer](https://higher-kinded-j.github.io/latest/transformers/eithert_transformer.html) |
| [MaybeTExample.java](src/main/java/org/higherkindedj/example/basic/maybe_t/MaybeTExample.java) | Shows MaybeT for optional values in effects | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.maybe_t.MaybeTExample` | [MaybeT Transformer](https://higher-kinded-j.github.io/latest/transformers/maybet_transformer.html) |
| [OptionalTExample.java](src/main/java/org/higherkindedj/example/basic/optional_t/OptionalTExample.java) | Demonstrates OptionalT transformer | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.optional_t.OptionalTExample` | [OptionalT Transformer](https://higher-kinded-j.github.io/latest/transformers/optionalt_transformer.html) |
| [ReaderTExample.java](src/main/java/org/higherkindedj/example/basic/reader_t/ReaderTExample.java) | Shows ReaderT for dependency injection with effects | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.reader_t.ReaderTExample` | [ReaderT Transformer](https://higher-kinded-j.github.io/latest/transformers/readert_transformer.html) |
| [ReaderTAsyncExample.java](src/main/java/org/higherkindedj/example/basic/reader_t/ReaderTAsyncExample.java) | Demonstrates ReaderT with async operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.reader_t.ReaderTAsyncExample` | [ReaderT Transformer](https://higher-kinded-j.github.io/latest/transformers/readert_transformer.html) |
| [ReaderTAsyncUnitExample.java](src/main/java/org/higherkindedj/example/basic/reader_t/ReaderTAsyncUnitExample.java) | Shows ReaderT with Unit return type | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.reader_t.ReaderTAsyncUnitExample` | [ReaderT Transformer](https://higher-kinded-j.github.io/latest/transformers/readert_transformer.html) |
| [StateTExample.java](src/main/java/org/higherkindedj/example/basic/state_t/StateTExample.java) | Demonstrates StateT for stateful effect combinations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.state_t.StateTExample` | [StateT Transformer](https://higher-kinded-j.github.io/latest/transformers/statet_transformer.html) |
| [StateTStackExample.java](src/main/java/org/higherkindedj/example/basic/state_t/StateTStackExample.java) | Shows complex StateT stacks | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.state_t.StateTStackExample` | [StateT Transformer](https://higher-kinded-j.github.io/latest/transformers/statet_transformer.html) |
| [WriterTExample.java](src/main/java/org/higherkindedj/example/basic/writer_t/WriterTExample.java) | Demonstrates WriterT for logging with effects | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.writer_t.WriterTExample` | [WriterT Transformer](https://higher-kinded-j.github.io/latest/transformers/writert_transformer.html) |

### Type Classes

Examples demonstrating type class abstractions.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [GenericExample.java](src/main/java/org/higherkindedj/example/basic/GenericExample.java) | Shows generic programming with type classes | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.GenericExample` | [How the Encoding Works](https://higher-kinded-j.github.io/latest/hkts/core-concepts.html) |
| [BifunctorExample.java](src/main/java/org/higherkindedj/example/basic/bifunctor/BifunctorExample.java) | Demonstrates Bifunctor operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.bifunctor.BifunctorExample` | [Bifunctor](https://higher-kinded-j.github.io/latest/functional/bifunctor.html) |
| [ProfunctorExample.java](src/main/java/org/higherkindedj/example/basic/profunctor/ProfunctorExample.java) | Shows Profunctor operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.profunctor.ProfunctorExample` | [Profunctor](https://higher-kinded-j.github.io/latest/functional/profunctor.html) |
| [FoldableExample.java](src/main/java/org/higherkindedj/example/basic/foldable/FoldableExample.java) | Demonstrates Foldable and Traverse | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.foldable.FoldableExample` | [Foldable and Traverse](https://higher-kinded-j.github.io/latest/functional/foldable_and_traverse.html) |
| [ForComprehensionExample.java](src/main/java/org/higherkindedj/example/basic/expression/ForComprehensionExample.java) | Shows For comprehension syntax | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.expression.ForComprehensionExample` | [For Comprehension](https://higher-kinded-j.github.io/latest/functional/for_comprehension.html) |
| [ForTraverseComprehensionExample.java](src/main/java/org/higherkindedj/example/basic/expression/ForTraverseComprehensionExample.java) | Demonstrates traverse(), sequence(), and flatTraverse() within For and ForPath comprehension chains | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.expression.ForTraverseComprehensionExample` | [For Comprehension](https://higher-kinded-j.github.io/latest/functional/for_comprehension.html) |
| [ForStateExample.java](src/main/java/org/higherkindedj/example/basic/expression/ForStateExample.java) | Shows ForState comprehension with lens-based state updates | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.expression.ForStateExample` | [ForState Comprehension](https://higher-kinded-j.github.io/latest/functional/forstate_comprehension.html) |
| [EnhancedOpticsIntegrationExample.java](src/main/java/org/higherkindedj/example/basic/expression/EnhancedOpticsIntegrationExample.java) | Demonstrates enhanced optics: traverseOver, modifyThrough, modifyVia, updateVia, through(Iso) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.expression.EnhancedOpticsIntegrationExample` | [Optics in Comprehensions](https://higher-kinded-j.github.io/latest/functional/for_optics.html) |
| [MTLCapabilitiesExample.java](src/main/java/org/higherkindedj/example/basic/expression/MTLCapabilitiesExample.java) | Demonstrates MTL capability interfaces (MonadReader, MonadState, MonadWriter) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.expression.MTLCapabilitiesExample` | [MTL Capabilities](https://higher-kinded-j.github.io/latest/transformers/mtl_capabilities.html) |
| [AlternativeConfigExample.java](src/main/java/org/higherkindedj/example/basic/alternative/AlternativeConfigExample.java) | Demonstrates Alternative type class | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.alternative.AlternativeConfigExample` | [Alternative](https://higher-kinded-j.github.io/latest/functional/alternative.html) |
| [OptionalMonoidExample.java](src/main/java/org/higherkindedj/example/basic/monoid/OptionalMonoidExample.java) | Shows Monoid operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.monoid.OptionalMonoidExample` | [Semigroup and Monoid](https://higher-kinded-j.github.io/latest/functional/semigroup_and_monoid.html) |
| [UpdateMonoidExample.java](src/main/java/org/higherkindedj/example/basic/monoid/UpdateMonoidExample.java) | Demonstrates Update and Monoids.update(): named, reusable transformations folded into pipelines, with identity slots for sparse updates | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.monoid.UpdateMonoidExample` | [Semigroup and Monoid](https://higher-kinded-j.github.io/latest/functional/semigroup_and_monoid.html) |

### Free Monad

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ConsoleProgram.java](src/main/java/org/higherkindedj/example/free/ConsoleProgram.java) | Demonstrates Free monad with a Console DSL | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.free.ConsoleProgram` | [Free Monad](https://higher-kinded-j.github.io/latest/monads/free_monad.html) |

### Free Applicative and Related Abstractions

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [NaturalTransformationExample.java](src/main/java/org/higherkindedj/example/basic/natural/NaturalTransformationExample.java) | Demonstrates natural transformations between type constructors | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.natural.NaturalTransformationExample` | [Natural Transformation](https://higher-kinded-j.github.io/latest/functional/natural_transformation.html) |
| [CoyonedaExample.java](src/main/java/org/higherkindedj/example/basic/coyoneda/CoyonedaExample.java) | Shows the free functor and map fusion | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.coyoneda.CoyonedaExample` | [Coyoneda](https://higher-kinded-j.github.io/latest/monads/coyoneda.html) |
| [FreeApplicativeExample.java](src/main/java/org/higherkindedj/example/basic/free_ap/FreeApplicativeExample.java) | Demonstrates Free Applicative for independent computations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.free_ap.FreeApplicativeExample` | [Free Applicative](https://higher-kinded-j.github.io/latest/monads/free_applicative.html) |
| [ParallelDataFetchExample.java](src/main/java/org/higherkindedj/example/basic/free_ap/ParallelDataFetchExample.java) | Extended example: parallel data fetching with Free Applicative | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.free_ap.ParallelDataFetchExample` | [Free Applicative](https://higher-kinded-j.github.io/latest/monads/free_applicative.html) |
| [StaticAnalysisExample.java](src/main/java/org/higherkindedj/example/basic/free_ap/StaticAnalysisExample.java) | Static analysis of Free Applicative programs before execution | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.free_ap.StaticAnalysisExample` | [Applicative, Selective or Monad?](https://higher-kinded-j.github.io/latest/functional/abstraction_levels.html) |
| [PermissionCheckingExample.java](src/main/java/org/higherkindedj/example/basic/free_ap/PermissionCheckingExample.java) | Pre-execution permission analysis with role-based access control | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.basic.free_ap.PermissionCheckingExample` | [Applicative, Selective or Monad?](https://higher-kinded-j.github.io/latest/functional/abstraction_levels.html) |

### Context and ScopedValue

Examples demonstrating Context patterns with Java's ScopedValue API for thread-safe context propagation.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ContextBasicExample.java](src/main/java/org/higherkindedj/example/context/ContextBasicExample.java) | Basic Context usage: ask, asks, map, flatMap with ScopedValue | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.context.ContextBasicExample` | [Effect Contexts](https://higher-kinded-j.github.io/latest/effect/effect_contexts.html) |
| [ContextScopeExample.java](src/main/java/org/higherkindedj/example/context/ContextScopeExample.java) | Context with Scope for structured concurrency | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.context.ContextScopeExample` | [Structured Concurrency](https://higher-kinded-j.github.io/latest/monads/vtask_scope.html) |
| [RequestContextExample.java](src/main/java/org/higherkindedj/example/context/RequestContextExample.java) | Request context propagation across service layers | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.context.RequestContextExample` | [Effect Contexts](https://higher-kinded-j.github.io/latest/effect/effect_contexts.html) |
| [SecurityContextExample.java](src/main/java/org/higherkindedj/example/context/SecurityContextExample.java) | Security context for authentication and authorisation | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.context.SecurityContextExample` | [Effect Contexts](https://higher-kinded-j.github.io/latest/effect/effect_contexts.html) |
| [DistributedTracingExample.java](src/main/java/org/higherkindedj/example/context/DistributedTracingExample.java) | Distributed tracing across microservice boundaries | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.context.DistributedTracingExample` | [Effect Contexts](https://higher-kinded-j.github.io/latest/effect/effect_contexts.html) |

---

## Effect Path API Examples

The Effect Path API provides a fluent, type-safe approach to composing effect types with minimal boilerplate. It offers an alternative to traditional HKT patterns, making functional programming more accessible while preserving the full power of monadic composition.

### Core Path Types

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [BasicPathExample.java](src/main/java/org/higherkindedj/example/effect/BasicPathExample.java) | Demonstrates creating paths, map/via operations, and conversions between types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.BasicPathExample` | [Effect Path Overview](https://higher-kinded-j.github.io/latest/effect/effect_path_overview.html) |
| [ChainedComputationsExample.java](src/main/java/org/higherkindedj/example/effect/ChainedComputationsExample.java) | Shows fluent chaining patterns with via, then, and zipWith | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ChainedComputationsExample` | [Composition Patterns](https://higher-kinded-j.github.io/latest/effect/composition.html) |
| [ErrorHandlingExample.java](src/main/java/org/higherkindedj/example/effect/ErrorHandlingExample.java) | Demonstrates error handling with recover, mapError, and handleError | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ErrorHandlingExample` | [Cookbook](https://higher-kinded-j.github.io/latest/effect/patterns.html) |
| [ValidationPipelineExample.java](src/main/java/org/higherkindedj/example/effect/ValidationPipelineExample.java) | Shows validation pipelines combining independent validations with zipWith | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ValidationPipelineExample` | [Composition Patterns](https://higher-kinded-j.github.io/latest/effect/composition.html#independent-combination-all-together-now) |
| [AccumulatingValidationExample.java](src/main/java/org/higherkindedj/example/effect/AccumulatingValidationExample.java) | Error-accumulating validation with ValidationPath and Semigroup | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.AccumulatingValidationExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [EitherOrBothPathExample.java](src/main/java/org/higherkindedj/example/effect/EitherOrBothPathExample.java) | Success-with-warnings railway: via accumulation, zipWithAccum, recovery | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.EitherOrBothPathExample` | [EitherOrBothPath](https://higher-kinded-j.github.io/latest/effect/path_either_or_both.html) |
| [ServiceLayerExample.java](src/main/java/org/higherkindedj/example/effect/ServiceLayerExample.java) | Real-world service layer patterns with EitherPath and IOPath | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ServiceLayerExample` | [Cookbook](https://higher-kinded-j.github.io/latest/effect/patterns.html#repository-pattern) |
| [PathOpsExample.java](src/main/java/org/higherkindedj/example/effect/PathOpsExample.java) | PathOps utilities: sequence, traverse, and firstSuccess | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.PathOpsExample` | [Composition Patterns](https://higher-kinded-j.github.io/latest/effect/composition.html) |
| [CrossPathConversionsExample.java](src/main/java/org/higherkindedj/example/effect/CrossPathConversionsExample.java) | Converting between different Path types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.CrossPathConversionsExample` | [Type Conversions](https://higher-kinded-j.github.io/latest/effect/conversions.html) |
| [ForPathExample.java](src/main/java/org/higherkindedj/example/effect/ForPathExample.java) | For-comprehensions that work directly with Path types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ForPathExample` | [ForPath Comprehension](https://higher-kinded-j.github.io/latest/effect/forpath_comprehension.html) |

### Advanced Effects

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [EffectContextExample.java](src/main/java/org/higherkindedj/example/effect/EffectContextExample.java) | Demonstrates Effect Contexts: ErrorContext, OptionalContext, JavaOptionalContext, ConfigContext, MutableContext | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.EffectContextExample` | [Effect Context](https://higher-kinded-j.github.io/latest/effect/effect_contexts.html) |
| [AdvancedEffectsExample.java](src/main/java/org/higherkindedj/example/effect/AdvancedEffectsExample.java) | ReaderPath for DI, WithStatePath for state, WriterPath for logging | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.AdvancedEffectsExample` | [Advanced Effects](https://higher-kinded-j.github.io/latest/effect/advanced_effects.html) |
| [MagnifyServiceLayerExample.java](src/main/java/org/higherkindedj/example/effect/MagnifyServiceLayerExample.java) | ReaderPath.magnify(FocusPath) for service-layer Reader-as-DI: lifts narrowly-typed sub-services into a larger AppEnv via @GenerateFocus paths | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.MagnifyServiceLayerExample` | [Axes of Transformer Transformation](https://higher-kinded-j.github.io/latest/transformers/transformer_axes.html) |
| [LazyPathExample.java](src/main/java/org/higherkindedj/example/effect/LazyPathExample.java) | Deferred, memoised computations with LazyPath | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.LazyPathExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [CompletableFuturePathExample.java](src/main/java/org/higherkindedj/example/effect/CompletableFuturePathExample.java) | Async computations with CompletableFuturePath | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.CompletableFuturePathExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [VTaskPathExample.java](src/main/java/org/higherkindedj/example/effect/VTaskPathExample.java) | Virtual thread concurrency with VTaskPath: parallel execution, timeouts, Par combinators | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.VTaskPathExample` | [VTaskPath](https://higher-kinded-j.github.io/latest/effect/path_vtask.html) |
| [ScopeExample.java](src/main/java/org/higherkindedj/example/effect/ScopeExample.java) | Structured concurrency with Scope: allSucceed, anySucceed, firstComplete, accumulating joiners | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ScopeExample` | [Structured Concurrency](https://higher-kinded-j.github.io/latest/monads/vtask_scope.html) |
| [VTaskResourceExample.java](src/main/java/org/higherkindedj/example/effect/VTaskResourceExample.java) | Resource management with bracket pattern: fromAutoCloseable, make, and, withFinalizer | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.VTaskResourceExample` | [Resource Management](https://higher-kinded-j.github.io/latest/monads/vtask_resource.html) |
| [CollectionPathsExample.java](src/main/java/org/higherkindedj/example/effect/CollectionPathsExample.java) | ListPath and StreamPath for collection effects | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.CollectionPathsExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [VStreamPathExample.java](src/main/java/org/higherkindedj/example/effect/VStreamPathExample.java) | VStream integration with Effect Path API | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.VStreamPathExample` | [VStream](https://higher-kinded-j.github.io/latest/monads/vstream.html) |
| [VStreamParallelExample.java](src/main/java/org/higherkindedj/example/effect/VStreamParallelExample.java) | Parallel VStream operations with VStreamPar | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.VStreamParallelExample` | [VStream](https://higher-kinded-j.github.io/latest/monads/vstream.html) |

### Stack-Safety, Resources, Parallelism & Resilience

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [TrampolinePathExample.java](src/main/java/org/higherkindedj/example/effect/TrampolinePathExample.java) | Stack-safe recursion with TrampolinePath: factorial, fibonacci, mutual recursion | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.TrampolinePathExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [FreePathExample.java](src/main/java/org/higherkindedj/example/effect/FreePathExample.java) | Building DSLs with FreePath and FreeApPath: Console DSL, Key-Value Store DSL | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.FreePathExample` | [Path Types](https://higher-kinded-j.github.io/latest/effect/path_types.html) |
| [ResourceManagementExample.java](src/main/java/org/higherkindedj/example/effect/ResourceManagementExample.java) | Safe resource handling with bracket, withResource, and guarantee | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ResourceManagementExample` | [IOPath](https://higher-kinded-j.github.io/latest/effect/path_io.html#resource-management) |
| [ParallelExecutionExample.java](src/main/java/org/higherkindedj/example/effect/ParallelExecutionExample.java) | Parallel execution with parZipWith, parSequence, race | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ParallelExecutionExample` | [Composition Patterns](https://higher-kinded-j.github.io/latest/effect/composition.html) |
| [ResilienceExample.java](src/main/java/org/higherkindedj/example/effect/ResilienceExample.java) | Retry patterns with RetryPolicy: fixed delay, exponential backoff, jitter | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.effect.ResilienceExample` | [Retry](https://higher-kinded-j.github.io/latest/resilience/retry.html) |

### Path Types Overview

- **MaybePath\<A\>**: Represents computations that may produce a value (Just) or nothing
- **EitherPath\<E, A\>**: Represents computations with typed error handling (Left/Right)
- **TryPath\<A\>**: Represents computations that may throw exceptions
- **IOPath\<A\>**: Represents deferred side-effectful computations with resource management, parallel execution, and retry support
- **VTaskPath\<A\>**: Represents virtual thread-based concurrent computations with Par combinators for parallel execution
- **ValidationPath\<E, A\>**: Represents validations that accumulate errors
- **ReaderPath\<R, A\>**: Represents computations that read from an environment (dependency injection)
- **WithStatePath\<S, A\>**: Represents stateful computations that thread state
- **WriterPath\<W, A\>**: Represents computations that accumulate output (logging, audit)
- **LazyPath\<A\>**: Represents deferred, memoised computations
- **CompletableFuturePath\<A\>**: Represents async computations with parallel execution and retry support
- **ListPath\<A\>**: Represents list effects with positional zipping
- **StreamPath\<A\>**: Represents lazy stream effects
- **TrampolinePath\<A\>**: Represents stack-safe recursive computations
- **FreePath\<F, A\>**: Represents Free monad computations for building interpretable DSLs
- **FreeApPath\<F, A\>**: Represents Free Applicative computations for parallel-friendly DSLs

---

## Optics Examples

### Core Optics

Examples demonstrating fundamental optic types: Lens, Prism, Iso, and Traversal.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [LensUsageExample.java](src/main/java/org/higherkindedj/example/optics/LensUsageExample.java) | Demonstrates Lens composition and generated helpers | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.LensUsageExample` | [Lenses](https://higher-kinded-j.github.io/latest/optics/lenses.html) |
| [PairedLensExample.java](src/main/java/org/higherkindedj/example/optics/PairedLensExample.java) | Atomic updates of coupled fields with paired lenses | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PairedLensExample` | [Coupled Fields](https://higher-kinded-j.github.io/latest/optics/coupled_fields.html) |
| [PrismUsageExample.java](src/main/java/org/higherkindedj/example/optics/PrismUsageExample.java) | Shows Prism for sum type handling | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PrismUsageExample` | [Prisms](https://higher-kinded-j.github.io/latest/optics/prisms.html) |
| [IsoUsageExample.java](src/main/java/org/higherkindedj/example/optics/IsoUsageExample.java) | Demonstrates Iso for isomorphic transformations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.IsoUsageExample` | [Iso](https://higher-kinded-j.github.io/latest/optics/iso.html) |
| [TraversalUsageExample.java](src/main/java/org/higherkindedj/example/optics/TraversalUsageExample.java) | Shows Traversal for multiple focus points | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.TraversalUsageExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [AffineUsageExample.java](src/main/java/org/higherkindedj/example/optics/AffineUsageExample.java) | Demonstrates Affine for zero-or-one focus (Optional fields) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.AffineUsageExample` | [Affines](https://higher-kinded-j.github.io/latest/optics/affine.html) |
| [GetterUsageExample.java](src/main/java/org/higherkindedj/example/optics/GetterUsageExample.java) | Demonstrates read-only Getter optic | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.GetterUsageExample` | [Getters](https://higher-kinded-j.github.io/latest/optics/getters.html) |
| [SetterUsageExample.java](src/main/java/org/higherkindedj/example/optics/SetterUsageExample.java) | Shows write-only Setter optic | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.SetterUsageExample` | [Setters](https://higher-kinded-j.github.io/latest/optics/setters.html) |
| [FoldUsageExample.java](src/main/java/org/higherkindedj/example/optics/FoldUsageExample.java) | Demonstrates Fold for read-only aggregation | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.FoldUsageExample` | [Folds](https://higher-kinded-j.github.io/latest/optics/folds.html) |
| [CrossOpticCompositionExample.java](src/main/java/org/higherkindedj/example/optics/CrossOpticCompositionExample.java) | Shows cross-optic composition patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.CrossOpticCompositionExample` | [Optic Composition Rules](https://higher-kinded-j.github.io/latest/optics/composition_rules.html) |
| [NearlyPrismExample.java](src/main/java/org/higherkindedj/example/optics/NearlyPrismExample.java) | Demonstrates the `nearly` Prism constructor | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.NearlyPrismExample` | [Advanced Prism Patterns](https://higher-kinded-j.github.io/latest/optics/advanced_prism_patterns.html) |
| [DoesNotMatchExample.java](src/main/java/org/higherkindedj/example/optics/DoesNotMatchExample.java) | Shows the `doesNotMatch` Prism method | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.DoesNotMatchExample` | [Advanced Prism Patterns](https://higher-kinded-j.github.io/latest/optics/advanced_prism_patterns.html) |
| [PrismConvenienceMethodsExample.java](src/main/java/org/higherkindedj/example/optics/PrismConvenienceMethodsExample.java) | Demonstrates Prism convenience methods | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PrismConvenienceMethodsExample` | [Prisms](https://higher-kinded-j.github.io/latest/optics/prisms.html) |
| [PrismsUtilityExample.java](src/main/java/org/higherkindedj/example/optics/PrismsUtilityExample.java) | Shows Prisms utility class usage | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PrismsUtilityExample` | [Prisms](https://higher-kinded-j.github.io/latest/optics/prisms.html) |
| [CoreTypePrismsExample.java](src/main/java/org/higherkindedj/example/optics/CoreTypePrismsExample.java) | Demonstrates core type Prisms (Either, Maybe, etc.) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.CoreTypePrismsExample` | [Core Type Integration](https://higher-kinded-j.github.io/latest/optics/core_type_integration.html) |
| [AtUsageExample.java](src/main/java/org/higherkindedj/example/optics/AtUsageExample.java) | Shows At type class for indexed access | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.AtUsageExample` | [Indexed Access](https://higher-kinded-j.github.io/latest/optics/indexed_access.html) |
| [IxedUsageExample.java](src/main/java/org/higherkindedj/example/optics/IxedUsageExample.java) | Demonstrates Ixed type class | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.IxedUsageExample` | [Indexed Access](https://higher-kinded-j.github.io/latest/optics/indexed_access.html) |
| [IndexedOpticsExample.java](src/main/java/org/higherkindedj/example/optics/IndexedOpticsExample.java) | Shows indexed optics usage | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.IndexedOpticsExample` | [Indexed Optics](https://higher-kinded-j.github.io/latest/optics/indexed_optics.html) |
| [EachInstancesExample.java](src/main/java/org/higherkindedj/example/optics/EachInstancesExample.java) | Demonstrates Each typeclass for canonical element-wise traversal | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.EachInstancesExample` | [Each Typeclass](https://higher-kinded-j.github.io/latest/optics/each_typeclass.html) |
| [ListDecompositionExample.java](src/main/java/org/higherkindedj/example/optics/ListDecompositionExample.java) | Demonstrates cons/snoc patterns for list decomposition | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ListDecompositionExample` | [List Decomposition](https://higher-kinded-j.github.io/latest/optics/list_decomposition.html) |

### Traversals

Examples demonstrating various traversal patterns over collections and data structures.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ListTraversalsExample.java](src/main/java/org/higherkindedj/example/optics/ListTraversalsExample.java) | Demonstrates List traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ListTraversalsExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [StringTraversalsExample.java](src/main/java/org/higherkindedj/example/optics/StringTraversalsExample.java) | Shows String character traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.StringTraversalsExample` | [String Traversals](https://higher-kinded-j.github.io/latest/optics/string_traversals.html) |
| [TupleTraversalsExample.java](src/main/java/org/higherkindedj/example/optics/TupleTraversalsExample.java) | Demonstrates Tuple traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.TupleTraversalsExample` | [Common Data Structure Traversals](https://higher-kinded-j.github.io/latest/optics/common_data_structure_traversals.html) |
| [OptionalMapTraversalsExample.java](src/main/java/org/higherkindedj/example/optics/OptionalMapTraversalsExample.java) | Shows Optional and Map traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.OptionalMapTraversalsExample` | [Common Data Structure Traversals](https://higher-kinded-j.github.io/latest/optics/common_data_structure_traversals.html) |
| [FilteredTraversalExample.java](src/main/java/org/higherkindedj/example/optics/FilteredTraversalExample.java) | Demonstrates filtered traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.FilteredTraversalExample` | [Filtered Optics](https://higher-kinded-j.github.io/latest/optics/filtered_optics.html) |
| [PredicateListTraversalsExample.java](src/main/java/org/higherkindedj/example/optics/PredicateListTraversalsExample.java) | Shows predicate-based list traversals | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PredicateListTraversalsExample` | [Limiting Traversals](https://higher-kinded-j.github.io/latest/optics/limiting_traversals.html) |
| [PartsOfTraversalExample.java](src/main/java/org/higherkindedj/example/optics/PartsOfTraversalExample.java) | Demonstrates partsOf for list rewriting | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PartsOfTraversalExample` | [Traversals: partsOf](https://higher-kinded-j.github.io/latest/optics/traversals.html#list-manipulation-with-partsof) |
| [ValidatedTraversalExample.java](src/main/java/org/higherkindedj/example/optics/ValidatedTraversalExample.java) | Shows validated traversals with error accumulation | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ValidatedTraversalExample` | [Composing Optics](https://higher-kinded-j.github.io/latest/optics/composing_optics.html) |

#### Collection-Specific Traversals

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ListTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/list/ListTraversalExample.java) | List traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.list.ListTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [SetTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/set/SetTraversalExample.java) | Set traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.set.SetTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [MapValueTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/map/MapValueTraversalExample.java) | Map value traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.map.MapValueTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [ArrayTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/array/ArrayTraversalExample.java) | Array traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.array.ArrayTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [OptionalTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/optional/OptionalTraversalExample.java) | Optional traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.optional.OptionalTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [MaybeTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/maybe/MaybeTraversalExample.java) | Maybe traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.maybe.MaybeTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [EitherTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/either/EitherTraversalExample.java) | Either traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.either.EitherTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |
| [TryTraversalExample.java](src/main/java/org/higherkindedj/example/optics/traversal/trymonad/TryTraversalExample.java) | Try traversal patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.traversal.trymonad.TryTraversalExample` | [Traversals](https://higher-kinded-j.github.io/latest/optics/traversals.html) |

### Extensions and Fluent API

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [LensExtensionsExample.java](src/main/java/org/higherkindedj/example/optics/LensExtensionsExample.java) | Demonstrates Lens extension methods | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.LensExtensionsExample` | [Optics Extensions](https://higher-kinded-j.github.io/latest/optics/optics_extensions.html) |
| [TraversalExtensionsExample.java](src/main/java/org/higherkindedj/example/optics/TraversalExtensionsExample.java) | Shows Traversal extension methods | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.TraversalExtensionsExample` | [Optics Extensions](https://higher-kinded-j.github.io/latest/optics/optics_extensions.html) |
| [GetterExtensionsExample.java](src/main/java/org/higherkindedj/example/optics/extensions/GetterExtensionsExample.java) | Demonstrates Getter extensions | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.extensions.GetterExtensionsExample` | [Getters](https://higher-kinded-j.github.io/latest/optics/getters.html) |
| [FoldExtensionsExample.java](src/main/java/org/higherkindedj/example/optics/extensions/FoldExtensionsExample.java) | Shows Fold extension methods | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.extensions.FoldExtensionsExample` | [Folds](https://higher-kinded-j.github.io/latest/optics/folds.html) |
| [FluentApiExample.java](src/main/java/org/higherkindedj/example/optics/fluent/FluentApiExample.java) | Demonstrates fluent optic API | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.FluentApiExample` | [Fluent API](https://higher-kinded-j.github.io/latest/optics/fluent_api.html) |
| [FluentOpticOpsExample.java](src/main/java/org/higherkindedj/example/optics/fluent/FluentOpticOpsExample.java) | Shows fluent optic operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.FluentOpticOpsExample` | [Fluent API](https://higher-kinded-j.github.io/latest/optics/fluent_api.html) |
| [AdvancedFluentPatternsExample.java](src/main/java/org/higherkindedj/example/optics/fluent/AdvancedFluentPatternsExample.java) | Advanced fluent API patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.AdvancedFluentPatternsExample` | [Fluent API](https://higher-kinded-j.github.io/latest/optics/fluent_api.html) |
| [FluentValidationExample.java](src/main/java/org/higherkindedj/example/optics/fluent/FluentValidationExample.java) | Shows fluent validation patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.FluentValidationExample` | [Fluent API](https://higher-kinded-j.github.io/latest/optics/fluent_api.html) |
| [FreeDslExample.java](src/main/java/org/higherkindedj/example/optics/fluent/FreeDslExample.java) | Demonstrates Free monad DSL for optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.FreeDslExample` | [Free Monad DSL](https://higher-kinded-j.github.io/latest/optics/free_monad_dsl.html) |
| [FreeMonadOpticDSLExample.java](src/main/java/org/higherkindedj/example/optics/fluent/FreeMonadOpticDSLExample.java) | Free monad optic DSL patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.FreeMonadOpticDSLExample` | [Free Monad DSL](https://higher-kinded-j.github.io/latest/optics/free_monad_dsl.html) |
| [OpticInterpretersExample.java](src/main/java/org/higherkindedj/example/optics/fluent/OpticInterpretersExample.java) | Shows optic interpreter patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.fluent.OpticInterpretersExample` | [Interpreters](https://higher-kinded-j.github.io/latest/optics/interpreters.html) |
| [OpticProfunctorExample.java](src/main/java/org/higherkindedj/example/optics/profunctor/OpticProfunctorExample.java) | Demonstrates profunctor optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.profunctor.OpticProfunctorExample` | [Profunctor Optics](https://higher-kinded-j.github.io/latest/optics/profunctor_optics.html) |

### Cookbook Recipes

Ready-to-use patterns for common optics use cases.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [DeepUpdateRecipes.java](src/main/java/org/higherkindedj/example/optics/cookbook/DeepUpdateRecipes.java) | Recipes for deep immutable updates | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.cookbook.DeepUpdateRecipes` | [Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [CollectionRecipes.java](src/main/java/org/higherkindedj/example/optics/cookbook/CollectionRecipes.java) | Recipes for collection operations | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.cookbook.CollectionRecipes` | [Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [CompositionRecipes.java](src/main/java/org/higherkindedj/example/optics/cookbook/CompositionRecipes.java) | Recipes for optic composition | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.cookbook.CompositionRecipes` | [Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [ConditionalUpdateRecipes.java](src/main/java/org/higherkindedj/example/optics/cookbook/ConditionalUpdateRecipes.java) | Recipes for conditional updates | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.cookbook.ConditionalUpdateRecipes` | [Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |

### Importing External Optics

Examples demonstrating the `@ImportOptics` annotation for generating optics for external types you don't own.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ImportOpticsBasicExample.java](src/main/java/org/higherkindedj/example/optics/importoptics/ImportOpticsBasicExample.java) | Basic usage with java.time types (LocalDate, LocalTime) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.importoptics.ImportOpticsBasicExample` | [Importing Optics](https://higher-kinded-j.github.io/latest/optics/importing_optics.html) |
| [ImportOpticsCompositionExample.java](src/main/java/org/higherkindedj/example/optics/importoptics/ImportOpticsCompositionExample.java) | Composing imported optics with local optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.importoptics.ImportOpticsCompositionExample` | [Importing Optics](https://higher-kinded-j.github.io/latest/optics/importing_optics.html) |
| [ImportOpticsRecordExample.java](src/main/java/org/higherkindedj/example/optics/importoptics/ImportOpticsRecordExample.java) | Generating lenses for external record types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.importoptics.ImportOpticsRecordExample` | [Importing Optics](https://higher-kinded-j.github.io/latest/optics/importing_optics.html) |
| [ImportOpticsSealedExample.java](src/main/java/org/higherkindedj/example/optics/importoptics/ImportOpticsSealedExample.java) | Generating prisms for sealed interfaces, enums, and JDK types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.importoptics.ImportOpticsSealedExample` | [Importing Optics](https://higher-kinded-j.github.io/latest/optics/importing_optics.html) |

### Spec Interfaces for External Types

Examples demonstrating spec interfaces with copy strategy annotations for complex external types like Jackson JsonNode and JOOQ records.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [JsonNodeOpticsSpec.java](src/main/java/org/higherkindedj/example/optics/external/JsonNodeOpticsSpec.java) | Spec interface for Jackson JsonNode with predicate-based prisms | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.external.SpecInterfaceUsageExample` | [Taming JSON with Jackson](https://higher-kinded-j.github.io/latest/optics/optics_spec_interfaces.html) |
| [JooqStyleRecordOpticsSpec.java](src/main/java/org/higherkindedj/example/optics/external/JooqStyleRecordOpticsSpec.java) | Spec interface for JOOQ-style records with @ViaBuilder | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.external.SpecInterfaceUsageExample` | [Database Records with JOOQ](https://higher-kinded-j.github.io/latest/optics/copy_strategies.html) |
| [LocalDateOpticsSpec.java](src/main/java/org/higherkindedj/example/optics/external/LocalDateOpticsSpec.java) | Spec interface for java.time.LocalDate with @Wither | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.external.SpecInterfaceUsageExample` | [Copy Strategies](https://higher-kinded-j.github.io/latest/optics/copy_strategies.html) |
| [SpecInterfaceUsageExample.java](src/main/java/org/higherkindedj/example/optics/external/SpecInterfaceUsageExample.java) | Complete example using spec interface optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.external.SpecInterfaceUsageExample` | [Optics Spec Interfaces](https://higher-kinded-j.github.io/latest/optics/optics_spec_interfaces.html) |

### Focus DSL

Examples demonstrating the Focus DSL for fluent, type-safe navigation through nested data structures.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [NavigatorExample.java](src/main/java/org/higherkindedj/example/optics/focus/NavigatorExample.java) | Fluent cross-type navigation with generated navigators | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.NavigatorExample` | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |
| [KindFieldFocusExample.java](src/main/java/org/higherkindedj/example/optics/focus/KindFieldFocusExample.java) | Automatic Kind field support with TraversalPath and AffinePath | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.KindFieldFocusExample` | [Kind Field Support](https://higher-kinded-j.github.io/latest/optics/kind_field_support.html) |
| [TraverseIntegrationExample.java](src/main/java/org/higherkindedj/example/optics/focus/TraverseIntegrationExample.java) | Focus DSL integration with Traverse type class | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.TraverseIntegrationExample` | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |
| [ValidationPipelineExample.java](src/main/java/org/higherkindedj/example/optics/focus/ValidationPipelineExample.java) | Building validation pipelines with Focus DSL | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.ValidationPipelineExample` | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |
| [AsyncFetchExample.java](src/main/java/org/higherkindedj/example/optics/focus/AsyncFetchExample.java) | Async data fetching with Focus DSL and effects | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.AsyncFetchExample` | [Focus-Effect Integration](https://higher-kinded-j.github.io/latest/effect/focus_integration.html) |
| [ContainerNavigationExample.java](src/main/java/org/higherkindedj/example/optics/focus/ContainerNavigationExample.java) | Custom container navigation with Either, Try, Validated using some(Affine) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.ContainerNavigationExample` | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |
| [PortfolioRiskExample.java](src/main/java/org/higherkindedj/example/optics/focus/PortfolioRiskExample.java) | Cross-ecosystem portfolio risk analysis — Eclipse Collections, HKJ Either/Try/Validated, JDK Optional/Map in a single navigator chain | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.focus.PortfolioRiskExample` | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |

### Focus DSL Bridging

Examples demonstrating how to bridge Focus DSL navigation into external library types like Immutables, Lombok, and AutoValue.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [CompanyBridge.java](src/main/java/org/higherkindedj/example/optics/bridge/CompanyBridge.java) | Bridge utilities connecting Focus DSL to Immutables-style types | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.bridge.FocusBridgingExample` | [Focus DSL with External Libraries](https://higher-kinded-j.github.io/latest/optics/focus_external_bridging.html) |
| [FocusBridgingExample.java](src/main/java/org/higherkindedj/example/optics/bridge/FocusBridgingExample.java) | Complete example of cross-boundary Focus navigation | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.bridge.FocusBridgingExample` | [Focus DSL with External Libraries](https://higher-kinded-j.github.io/latest/optics/focus_external_bridging.html) |
| [AddressOpticsSpec.java](src/main/java/org/higherkindedj/example/optics/bridge/external/AddressOpticsSpec.java) | Spec interface for Immutables-style Address type | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.bridge.FocusBridgingExample` | [Focus DSL with External Libraries](https://higher-kinded-j.github.io/latest/optics/focus_external_bridging.html) |
| [ContactDetailsOpticsSpec.java](src/main/java/org/higherkindedj/example/optics/bridge/external/ContactDetailsOpticsSpec.java) | Spec interface for Immutables-style ContactDetails type | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.bridge.FocusBridgingExample` | [Focus DSL with External Libraries](https://higher-kinded-j.github.io/latest/optics/focus_external_bridging.html) |

### Real-World Optics Scenarios

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ApiResponseHandlingExample.java](src/main/java/org/higherkindedj/example/optics/ApiResponseHandlingExample.java) | Handling API responses with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ApiResponseHandlingExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [BatchProcessingExample.java](src/main/java/org/higherkindedj/example/optics/BatchProcessingExample.java) | Batch data processing with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.BatchProcessingExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [ConfigurationManagementExample.java](src/main/java/org/higherkindedj/example/optics/ConfigurationManagementExample.java) | Configuration management with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ConfigurationManagementExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [CustomerAnalyticsExample.java](src/main/java/org/higherkindedj/example/optics/CustomerAnalyticsExample.java) | Customer analytics with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.CustomerAnalyticsExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [DataValidationPipelineExample.java](src/main/java/org/higherkindedj/example/optics/DataValidationPipelineExample.java) | Data validation pipelines | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.DataValidationPipelineExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [EventProcessingExample.java](src/main/java/org/higherkindedj/example/optics/EventProcessingExample.java) | Event processing with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.EventProcessingExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [IntegrationPatternsExample.java](src/main/java/org/higherkindedj/example/optics/IntegrationPatternsExample.java) | Integration patterns with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.IntegrationPatternsExample` | [Core Type Integration](https://higher-kinded-j.github.io/latest/optics/core_type_integration.html) |
| [EditsExample.java](src/main/java/org/higherkindedj/example/optics/EditsExample.java) | Edits builder: sparse, accumulating multi-edit over optics (validated PATCH with all errors at once) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.EditsExample` | [Multi-Edit and Sparse Updates](https://higher-kinded-j.github.io/latest/optics/multi_edit.html) |
| [ValidatedPrismExample.java](src/main/java/org/higherkindedj/example/optics/ValidatedPrismExample.java) | ValidatedPrism: the parse-don't-validate optic (located reasons, total build, short-circuit nesting, sibling accumulation) | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.ValidatedPrismExample` | [Validated Prisms](https://higher-kinded-j.github.io/latest/optics/validated_prism.html) |
| [GenerateMappingExample.java](src/main/java/org/higherkindedj/example/optics/GenerateMappingExample.java) | @GenerateMapping Step-0: bidirectional record mapping with total build, located accumulating parse, renames and asIso | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.GenerateMappingExample` | [Release History](https://higher-kinded-j.github.io/latest/release-history.html) |
| [GenerateMergeExample.java](src/main/java/org/higherkindedj/example/optics/GenerateMergeExample.java) | @GenerateMerge: one target assembled from N sources via a typed spec method - identity fills, fallible leaves, nested fills through sibling mapping specs | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.GenerateMergeExample` | [Release History](https://higher-kinded-j.github.io/latest/release-history.html) |
| [PaginationExample.java](src/main/java/org/higherkindedj/example/optics/PaginationExample.java) | Pagination handling with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PaginationExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [PluginSystemExample.java](src/main/java/org/higherkindedj/example/optics/PluginSystemExample.java) | Plugin system with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.PluginSystemExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [SelectiveOpticsExample.java](src/main/java/org/higherkindedj/example/optics/SelectiveOpticsExample.java) | Selective optics patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.SelectiveOpticsExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [SelectivePerformanceExample.java](src/main/java/org/higherkindedj/example/optics/SelectivePerformanceExample.java) | Performance optimisation with selective | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.SelectivePerformanceExample` | [Selective](https://higher-kinded-j.github.io/latest/functional/selective.html) |
| [StateMachineExample.java](src/main/java/org/higherkindedj/example/optics/StateMachineExample.java) | State machines with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.StateMachineExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [TimeSeriesWindowingExample.java](src/main/java/org/higherkindedj/example/optics/TimeSeriesWindowingExample.java) | Time series windowing with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.TimeSeriesWindowingExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |
| [VStreamOpticsExample.java](src/main/java/org/higherkindedj/example/optics/VStreamOpticsExample.java) | VStream integration with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.optics.VStreamOpticsExample` | [Optics Cookbook](https://higher-kinded-j.github.io/latest/optics/cookbook.html) |

### Resilience

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [CircuitBreakerExample.java](src/main/java/org/higherkindedj/example/resilience/CircuitBreakerExample.java) | Circuit breaker pattern for fault tolerance | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.resilience.CircuitBreakerExample` | [Circuit Breaker](https://higher-kinded-j.github.io/latest/resilience/circuit_breaker.html) |
| [ResilientServiceExample.java](src/main/java/org/higherkindedj/example/resilience/ResilientServiceExample.java) | Resilient service patterns with retry and fallback | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.resilience.ResilientServiceExample` | [Combined Patterns](https://higher-kinded-j.github.io/latest/resilience/combined.html) |
| [SagaOrderExample.java](src/main/java/org/higherkindedj/example/resilience/SagaOrderExample.java) | Saga pattern for distributed transaction compensation | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.resilience.SagaOrderExample` | [Saga](https://higher-kinded-j.github.io/latest/resilience/saga.html) |

---

## Complete Application Examples

### Order Processing Workflow

A comprehensive example demonstrating the Effect Path API and ForPath comprehensions for building production-ready business workflows with typed error handling.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [OrderWorkflowDemo.java](src/main/java/org/higherkindedj/example/order/runner/OrderWorkflowDemo.java) | Main demo showing ForPath workflow composition | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.order.runner.OrderWorkflowDemo` | [Order Walkthrough](https://higher-kinded-j.github.io/latest/hkts/order-walkthrough.html) |
| [EnhancedOrderWorkflowDemo.java](src/main/java/org/higherkindedj/example/order/runner/EnhancedOrderWorkflowDemo.java) | Demo with concurrency and resilience patterns | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.order.runner.EnhancedOrderWorkflowDemo` | [Concurrency and Scale](https://higher-kinded-j.github.io/latest/hkts/order-concurrency.html) |
| [OrderWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/OrderWorkflow.java) | Core workflow implementation with ForPath | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.order.runner.OrderWorkflowDemo` | [Effect Composition](https://higher-kinded-j.github.io/latest/hkts/order-composition.html) |
| [ConfigurableOrderWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/ConfigurableOrderWorkflow.java) | Workflow with feature flags and resilience | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.order.runner.EnhancedOrderWorkflowDemo` | [Production Patterns](https://higher-kinded-j.github.io/latest/hkts/order-production.html) |
| [EnhancedOrderWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/EnhancedOrderWorkflow.java) | Concurrency patterns with VTask and Scope | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.order.runner.EnhancedOrderWorkflowDemo` | [Concurrency and Scale](https://higher-kinded-j.github.io/latest/hkts/order-concurrency.html) |
| [PartialFulfilmentWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/PartialFulfilmentWorkflow.java) | Handling partial inventory fulfilment | View source | [Order Walkthrough](https://higher-kinded-j.github.io/latest/hkts/order-walkthrough.html) |
| [SplitShipmentWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/SplitShipmentWorkflow.java) | Multi-warehouse split shipment logic | View source | [Order Walkthrough](https://higher-kinded-j.github.io/latest/hkts/order-walkthrough.html) |
| [OrderCancellationWorkflow.java](src/main/java/org/higherkindedj/example/order/workflow/OrderCancellationWorkflow.java) | Order cancellation with rollback handling | View source | [Order Walkthrough](https://higher-kinded-j.github.io/latest/hkts/order-walkthrough.html) |
| [FocusDSLExamples.java](src/main/java/org/higherkindedj/example/order/workflow/FocusDSLExamples.java) | Focus DSL for immutable state updates | View source | [Focus DSL](https://higher-kinded-j.github.io/latest/optics/focus_dsl.html) |

### Draughts (Checkers) Game

An interactive draughts game demonstrating IO monad, State monad, and For comprehensions.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [Draughts.java](src/main/java/org/higherkindedj/example/draughts/Draughts.java) | Interactive draughts game | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.draughts.Draughts` | [Draughts Example](https://higher-kinded-j.github.io/latest/hkts/draughts.html) |

### Market Data Pipeline

A virtual threads capstone demonstrating a complete concurrent data pipeline with VStream.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [MarketDataDemo.java](src/main/java/org/higherkindedj/example/market/runner/MarketDataDemo.java) | Complete market data pipeline with VStream, Par, and CircuitBreaker | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.market.runner.MarketDataDemo` | [Market Data Pipeline](https://higher-kinded-j.github.io/latest/examples/examples_market_data.html) |

### Payment Processing

Demonstrates algebraic effect handlers: same program, four interpretations (production, testing, quoting, high-risk decline).

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [PaymentProcessingExample.java](src/main/java/org/higherkindedj/example/payment/PaymentProcessingExample.java) | Payment processing with Free monad effect handlers | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.payment.PaymentProcessingExample` | [Payment Processing](https://higher-kinded-j.github.io/latest/examples/payment_processing.html) |

### Configuration Audit

Demonstrates optics for auditing and transforming complex configuration structures.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [ConfigAuditExample.java](src/main/java/org/higherkindedj/example/configaudit/ConfigAuditExample.java) | Configuration auditing with optics | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.configaudit.ConfigAuditExample` | [Auditing Complex Data Example](https://higher-kinded-j.github.io/latest/optics/auditing_complex_data_example.html) |

---

## Tutorials

Interactive tutorial examples for learning Higher-Kinded-J concepts.

| Example | Description | Run Command | Documentation |
|---------|-------------|-------------|---------------|
| [TutorialGettingStarted.java](src/main/java/org/higherkindedj/example/tutorials/TutorialGettingStarted.java) | Setup verification | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.tutorials.TutorialGettingStarted` | [Tutorials Introduction](https://higher-kinded-j.github.io/latest/tutorials/tutorials_intro.html) |
| [ApplicativeValidation.java](src/main/java/org/higherkindedj/example/tutorials/ApplicativeValidation.java) | Applicative validation tutorial | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.tutorials.ApplicativeValidation` | [Applicative](https://higher-kinded-j.github.io/latest/functional/applicative.html) |
| [LensDeepUpdate.java](src/main/java/org/higherkindedj/example/tutorials/LensDeepUpdate.java) | Deep update with lenses tutorial | `./gradlew :hkj-examples:run -PmainClass=org.higherkindedj.example.tutorials.LensDeepUpdate` | [Lenses](https://higher-kinded-j.github.io/latest/optics/lenses.html) |
| [Tutorial16_OpticsSpecInterfaces.java](src/test/java/org/higherkindedj/tutorial/optics/Tutorial16_OpticsSpecInterfaces.java) | Spec interfaces for external types (Jackson, JOOQ, Immutables) | Run via test runner | [Optics Spec Interfaces](https://higher-kinded-j.github.io/latest/optics/optics_spec_interfaces.html) |
| [Tutorial01_ForStateBasics.java](src/test/java/org/higherkindedj/tutorial/expression/Tutorial01_ForStateBasics.java) | ForState comprehension basics with lens-based state | Run via test runner | [ForState Comprehension](https://higher-kinded-j.github.io/latest/functional/forstate_comprehension.html) |
| [Tutorial04_EnhancedOpticsIntegration.java](src/test/java/org/higherkindedj/tutorial/expression/Tutorial04_EnhancedOpticsIntegration.java) | Enhanced optics: traverseOver, modifyThrough, modifyVia, updateVia, through(Iso) | Run via test runner | [Optics in Comprehensions](https://higher-kinded-j.github.io/latest/functional/for_optics.html) |
| [Tutorial04_PolymorphicCapabilities.java](src/test/java/org/higherkindedj/tutorial/transformers/Tutorial04_PolymorphicCapabilities.java) | Polymorphic capabilities: MonadReader, MonadState, MonadWriter | Run via test runner | [MTL Capabilities](https://higher-kinded-j.github.io/latest/transformers/mtl_capabilities.html) |

---

## Additional Resources

- [Higher-Kinded-J Documentation](https://higher-kinded-j.github.io/latest/)
- [How the Encoding Works](https://higher-kinded-j.github.io/latest/hkts/core-concepts.html)
- [Quick Reference](https://higher-kinded-j.github.io/latest/hkts/quick_reference.html)
- [Troubleshooting](https://higher-kinded-j.github.io/latest/tutorials/troubleshooting.html)
