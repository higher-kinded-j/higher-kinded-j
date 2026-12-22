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

<!-- verify -->
```java
@EffectAlgebra
public sealed interface ConsoleOp<A>
    permits ConsoleOp.ReadLine, ConsoleOp.PrintLine {

  <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f);

  record ReadLine<A>(Function<String, A> k) implements ConsoleOp<A> {
    @Override
    public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
      return new ReadLine<>(k.andThen(f));
    }
  }

  record PrintLine<A>(String message, Function<Unit, A> k) implements ConsoleOp<A> {
    @Override
    public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
      return new PrintLine<>(message, k.andThen(f));
    }
  }
}
```

~~~admonish tip title="What Does mapK Do?"
The `mapK` method composes the continuation function with a new transformation. The generated
Functor delegates to `mapK` rather than using unsafe casts. Think of it as `Stream.map` applied
to a single instruction rather than a collection.
~~~

The `@EffectAlgebra` processor generates:

| Generated Class | Purpose |
|---|---|
| `ConsoleOpKind` | HKT marker + Witness |
| `ConsoleOpKindHelper` | widen/narrow conversions |
| `ConsoleOpFunctor` | Functor instance (delegates to `mapK`) |
| `ConsoleOpOps` | Smart constructors + `Bound` class |
| `ConsoleOpInterpreter` | Abstract interpreter skeleton |

The interpreter dispatches with a pattern `switch`, which javac accepts from Java 21, so `@EffectAlgebra` refuses an algebra compiled at Java 17 to 20, and `@ComposeEffects` a field naming one. Compile at release 25 or later, as [Manual Setup](../tooling/manual_setup.md#maven-manual-setup) sets it.

## Composing Effects

For programs using multiple effects, `@ComposeEffects` generates composition infrastructure —
inject instances, a composed functor, and a `BoundSet`:

<!-- verify -->
```java
@ComposeEffects
public record AppEffects(
    Class<ConsoleOp<?>> console,
    Class<DbOp<?>> db) {}
```

Each field must be a `Class<XOp<?>>` naming an `@EffectAlgebra`. That is what lets the generated
`AppEffectsSupport` spell the composed witness, so its factories carry it:

<!-- verify -->
```java
Inject<ConsoleOpKind.Witness,
        EitherFKind.Witness<ConsoleOpKind.Witness, DbOpKind.Witness>>
    injectConsole = AppEffectsSupport.injectConsole();
```

The composition fixes the witness, so `BoundSet` takes no type parameter and each of its
components is that algebra's `Bound` at the composed type.

## Writing Programs

Programs use `Bound` instances from the `BoundSet`. `@ComposeEffects` generates the `BoundSet`
record but no factory for it, so build one from the generated `inject` methods, the composed
functor and each algebra's `boundTo`. The `Function.identity()` continuation returns the natural
result type directly:

<!-- verify -->
```java
var functor = AppEffectsSupport.functor(ConsoleOpFunctor.instance(), DbOpFunctor.instance());
var bounds = new AppEffectsSupport.BoundSet(
    ConsoleOpOps.boundTo(AppEffectsSupport.injectConsole(), functor),
    DbOpOps.boundTo(AppEffectsSupport.injectDb(), functor));
var console = bounds.console();
var db = bounds.db();

Free<EitherFKind.Witness<ConsoleOpKind.Witness, DbOpKind.Witness>, String> program =
    console.readLine(Function.identity())
        .flatMap(name -> db.save(name, Function.identity()));
```

## Interpreting Programs

Each interpreter is a *natural transformation*: a function that converts DSL instructions into
actions in a target monad. Interpreters extend the generated abstract skeleton and apply the
operation's continuation `op.k()` to the computed result:

<!-- verify -->
```java
public class IOConsoleInterpreter extends ConsoleOpInterpreter<IOKind.Witness> {
  private final Scanner scanner = new Scanner(System.in);

  @Override
  protected <A> Kind<IOKind.Witness, A> handleReadLine(ConsoleOp.ReadLine<A> op) {
    return IOKindHelper.IO_OP.widen(
        IO.delay(() -> op.k().apply(scanner.nextLine())));
  }

  @Override
  protected <A> Kind<IOKind.Witness, A> handlePrintLine(ConsoleOp.PrintLine<A> op) {
    return IOKindHelper.IO_OP.widen(
        IO.delay(() -> {
          System.out.println(op.message());
          return op.k().apply(Unit.INSTANCE);
        }));
  }
}
```

With `consoleInterp` an `IOConsoleInterpreter` and `dbInterp` its database counterpart, combine
one interpreter for each algebra with `Interpreters.combine`, then fold the program with the
result:

<!-- verify -->
```java
var interpreter = Interpreters.combine(consoleInterp, dbInterp);
IO<String> result = IOKindHelper.IO_OP.narrow(
    program.foldMap(interpreter, Instances.monad(io())));
```

~~~admonish note title="What foldMap Keeps"
`foldMap` hands each instruction's whole value to the target monad: a `Writer`'s log, a `List`'s
other elements, an `EitherOrBoth`'s warnings. A deep program runs into `Id`, `Either`, `Writer`,
`EitherOrBoth`, `State` or `IO` without overflowing the stack.

Two things still deepen the stack. An instruction that gives several results, such as a `List` of
two, runs the rest of the program once for each. A `Reader` nests one call for each instruction when
you run it.
~~~

## Error Recovery

`Free.HandleError` wraps sub-programs with recovery strategies:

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

## Program Analysis

`ProgramAnalyser` traverses the program tree without executing it:

<!-- verify -->
```java
ProgramAnalysis analysis = ProgramAnalyser.analyse(program);

analysis.suspendCount();    // Number of instructions
analysis.recoveryPoints();  // Number of HandleError nodes
analysis.parallelScopes();  // Number of Ap nodes
analysis.hasOpaqueRegions(); // FlatMapped continuations present
```

All counts are **lower bounds**: `FlatMapped` continuations are opaque functions that cannot be inspected without a value.

~~~admonish tip title="See Also"
- [Effect Handlers Introduction](effect_handlers_intro.md): motivation, terminology, and comparison with dependency injection
- [EitherF](../monads/eitherf.md): how effects are composed
- [FreePath](path_free.md): fluent API for Free monad programs
- [Payment Processing](../examples/payment_processing.md): complete worked example
~~~

---

**Previous:** [Effect Handlers](effect_handlers_intro.md)
**Next:** [Resilience Patterns](../resilience/ch_intro.md)
