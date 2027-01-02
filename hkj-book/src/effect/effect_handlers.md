<!-- description: Reference for effect handlers in Higher-Kinded-J: define an instruction set with @EffectAlgebra, compose two with @ComposeEffects, write a program and run it with an interpreter. -->

# Effect Handler Reference

Algebraic-effect-style programming via Free monads and interpreters.

---

~~~admonish note title="Start Here"
New to effect handlers? Read the [introduction](effect_handlers_intro.md) first
for motivation, terminology, and how this fits alongside the Effect Path API and Optics.
~~~

~~~admonish example title="See It in Action"
The [Payment Processing example](../examples/payment_processing.md) demonstrates a complete
workflow with four interpretation modes: production, testing, quote, and high-risk decline.
~~~

~~~admonish info title="What You'll Learn"
- How to define effect algebras with `@EffectAlgebra`
- How to compose effects with `@ComposeEffects`
- How to write and interpret Free monad programs
- How error recovery works with `HandleError`
- How to chain steps that give an `Either`
- How `ProgramAnalyser` inspects programs before execution
~~~

## Overview

Effect handlers in higher-kinded-j follow the "programs as data" principle: a program describes **what** to do; interpreters decide **how**. This is built on three existing foundations:

**Free monad**
: Represents programs as data structures

**Natural transformations**
: Interpreters that transform effect instructions

**EitherF**
: Composes multiple effect types into one

## Defining Effects

An effect algebra is a sealed interface where each permitted record represents an operation.
Operations use continuation-passing style (CPS): a `Function` parameter maps the natural result
type to `A`, enabling proper type inference at call sites.

~~~admonish tip title="CPS in Java Terms"
Each record carries a `Function` that transforms the operation's result, just like
`CompletableFuture.thenApply` chains a transformation onto a value that does not exist yet.
See the [terminology bridge](effect_handlers_intro.md#terminology-bridge-fp-concepts-in-java-terms) for more.
~~~

The order service's instructions are one such set: price an item, and cancel an order.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/OrderOp.java:order_op}}
```

~~~admonish tip title="What Does mapK Do?"
The `mapK` method composes a transformation onto an operation's result, like `Stream.map` applied
to a single instruction rather than a collection. Without `mapK`, the processor derives the Functor.
Components independent of `A` are copied unchanged. A bare `A` is mapped with the supplied function.
A `Function<X, A>` continuation (where `X` does not reference `A`, such as `Function<String, A>`) is
composed with `.andThen(f)`. Declare `mapK` for custom mapping, or for other shapes referencing `A`
such as `List<A>`, `Function<A, String>`, arrays, or custom `Function` subtypes.
~~~

The `@EffectAlgebra` processor generates:

| Generated Class | Purpose |
|---|---|
| `OrderOpKind` | HKT marker + Witness |
| `OrderOpKindHelper` | widen/narrow conversions |
| `OrderOpFunctor` | Functor instance (delegates to `mapK`, or derived from record components) |
| `OrderOpOps` | Smart constructors + `Bound` class |
| `OrderOpInterpreter` | Abstract interpreter skeleton |

The interpreter dispatches with a pattern `switch`, which javac accepts from Java 21, so `@EffectAlgebra` refuses an algebra compiled at Java 17 to 20, and `@ComposeEffects` a field naming one. Compile at release 25 or later, as [Manual Setup](../tooling/manual_setup.md#maven-manual-setup) sets it.

## Composing Effects

For programs using more than one set, `@ComposeEffects` generates the plumbing: an `Inject` for each set, a composed functor and a `BoundSet`.

The service has a second set, `NoticeOp`, with one instruction that sends a customer a notice. `OrderEffects` names the two:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/OrderEffects.java:compose_effects}}
```

Each field must be a `Class<XOp<?>>` naming an `@EffectAlgebra`. That is what lets the generated
`OrderEffectsSupport` spell the composed witness, so its factories carry it. The generated
`injectOrders()` and `injectNotices()` return the same `Inject`s as these two, written by hand:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBook.java:by_hand}}
```

The composition fixes the witness, so `BoundSet` takes no type parameter and each of its
components is that algebra's `Bound` at the composed type.

## Writing Programs

A program is built from each set's generated constructors, bound to its side of the pair. Build each `Bound` from the generated `inject` method, the composed functor and the algebra's `boundTo`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBook.java:wiring}}
```

The generated `boundSet()` does this wiring for you, over the algebras' generated Functors. It gives a `BoundSet`, which holds the `Bound`s as one value:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBookTest.java:bound_set}}
```

The program then reads as the steps it takes. The `Function.identity()` continuation returns each instruction's natural result type directly:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBook.java:program}}
```

Nothing has run. `cancelAndTell` returns a description: price the item, and if it costs too much, cancel the order and send a notice.

## Interpreting Programs

Each interpreter is a *natural transformation*: a function that converts DSL instructions into
actions in a target monad. Interpreters extend the generated abstract skeleton and apply the
operation's continuation `op.k()` to the computed result:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBook.java:interpreters}}
```

These two run in memory: one prices from a catalogue and records each cancellation, the other keeps each notice in an outbox. Combine one interpreter for each algebra with `Interpreters.combine`, then fold the program with the result:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/eitherf/EitherFBook.java:run}}
```

A production interpreter extends the same generated class and targets `IO` or `VTask` in place of `Id`. An `IO<A>` already is a `Kind<IOKind.Witness, A>`, so a handler can declare it as its return type, with no widening. The program does not change, which is what makes the in-memory pair a test of it with no mocking library.

~~~admonish note title="What foldMap Keeps"
`foldMap` hands each instruction's whole value to the target monad: a `Writer`'s log, a `List`'s
other elements, an `EitherOrBoth`'s warnings. A deep program runs into `Id`, `Either`, `Writer`,
`EitherOrBoth`, `State` or `IO` without overflowing the stack.

Two things still deepen the stack. An instruction that gives several results, such as a `List` of
two, runs the rest of the program once for each. A `Reader` nests one call for each instruction when
you run it.
~~~

## Error Recovery

`Free.HandleError` wraps sub-programs with recovery strategies. It is a node of `Free`, which a `FreePath` gives with `toFree()`. Here `riskyOperation` is any `Free` program, over a console instruction set:

<!-- verify -->
```java
Free<ConsoleOpKind.Witness, String> safe = riskyOperation
    .handleError(Throwable.class, e -> Free.pure(defaultValue));
```

During interpretation:
- If the target monad is a `MonadError`, the handler is used on failure
- If the target monad is not a `MonadError`, the handler is silently ignored

~~~admonish warning title="Silent Ignore Behaviour"
When testing with an `Id` interpreter (which is not a `MonadError`), error recovery paths are never exercised. Verify recovery logic with error-capable interpreters like `IO` or `Try`.
~~~

`handleError` recovers from a failure of the target monad. A step that can fail with a domain error gives an `Either`, and its `Left` is an ordinary value, which `handleError` never sees. Chain such steps with `Free.bindEither`, which runs the next step only after a `Right`. Change the `Right` with `Free.mapRight`. Neither needs a `MonadError`. Here `findItem` and `reserve` are steps over a database instruction set:

<!-- verify -->
```java
Free<DbOpKind.Witness, Either<OrderError, Receipt>> placed =
    Free.bindEither(findItem("sku-1"), item -> reserve(item));

Free<DbOpKind.Witness, Either<OrderError, String>> number =
    Free.mapRight(placed, receipt -> receipt.number());
```

If `findItem` gives a `Left`, `reserve` never runs, and that `Left` is the program's result.

## Program Analysis

`ProgramAnalyser` traverses the program tree without executing it. Here `program` is any `Free` program:

<!-- verify -->
```java
ProgramAnalysis analysis = ProgramAnalyser.analyse(program);

analysis.suspendCount();    // Number of instructions
analysis.recoveryPoints();  // Number of HandleError nodes
analysis.parallelScopes();  // Number of Ap nodes
analysis.hasOpaqueRegions(); // FlatMapped continuations present
```

All counts are **lower bounds**: `FlatMapped` continuations are opaque functions that cannot be inspected without a value.

~~~admonish info title="Hands-On Learning"
Practise combining algebras and inspecting programs in the [Effect Handlers journey](../tutorials/effecthandlers/ch_intro.md) (19 exercises).
~~~

~~~admonish tip title="See Also"
- [Effect Handlers Introduction](effect_handlers_intro.md): motivation, terminology, and comparison with dependency injection
- [EitherF](../monads/eitherf.md): how effects are composed
- [FreePath](path_free.md): fluent API for Free monad programs
- [Payment Processing](../examples/payment_processing.md): complete worked example
~~~

---

**Previous:** [Effect Handlers](effect_handlers_intro.md)
**Next:** [Resilience Patterns](../resilience/ch_intro.md)
