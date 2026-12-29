<!-- description: Write a program as data with FreePath and run it with an interpreter you choose: one program, a live interpreter and a test interpreter, with no mocking library. -->

# FreePath

_A program written as data, which an interpreter you choose then runs._

~~~admonish abstract title="FreePath at a glance"
| | |
|---|---|
| **Holds** | a `Free<F, A>`: a program built from the instructions of your own set `F` |
| **Replaces** | an interface with a production and a mock implementation, where the code under test calls the mock |
| **Fails with** | nothing of its own: an interpreter decides what a failed instruction does |
| **Runs when** | when `foldMap` hands it to an interpreter and the `GenericPath` that comes back is run |
| **Type page** | [Free Monad](../monads/free_monad.md) |
| **Choose it when** | one program must run more than one way, such as live, under test and as a dry run. For steps that do not depend on each other, choose [FreeApPath](path_freeap.md); [Path Types Overview](path_types.md) compares the rest |
~~~

This page builds a small console language, since it shows the machinery with nothing else in the way. [Effect Handlers](effect_handlers_intro.md) builds the same idea for the order service, with the instruction set and its plumbing generated. This page calls an instruction set an *algebra*, and an interpreter is a [natural transformation](../functional/natural_transformation.md), written as a `Natural`.

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `FreePath` as it is, and the starter interprets it through the registered `EffectBoundary`.
~~~

~~~admonish info title="What You'll Learn"
- Creating FreePath instances
- Building DSL operations
- Writing interpreters
- When to use (and when not to)
~~~

---

## The Idea {#the-idea}

Free monads let you:
1. **Describe** operations as data structures
2. **Compose** descriptions into programs
3. **Interpret** programs with different strategies

This enables testing with mock interpreters, swapping implementations, and
reasoning about programs as data.

---

## Defining a DSL {#defining-a-dsl}

First, define your operations as a sum type (algebra):

<!-- verify -->
```java
// Console operations. Extending Kind gives the algebra a witness, which is what
// FreePath is parameterised by.
sealed interface ConsoleOp<A> extends Kind<ConsoleOp.Witness, A> permits Ask, Tell {
    interface Witness extends WitnessArity<TypeArity.Unary> {}
}

record Ask<A>(String prompt, Function<String, A> next) implements ConsoleOp<A> {}
record Tell<A>(String message, A next) implements ConsoleOp<A> {}
```

Every algebra also needs a `Functor`, so `FreePath` can map over whatever an
operation carries next:

<!-- verify -->
```java
Functor<ConsoleOp.Witness> consoleFunctor = new Functor<>() {
    @Override
    public <A, B> Kind<ConsoleOp.Witness, B> map(
            Function<? super A, ? extends B> f, Kind<ConsoleOp.Witness, A> fa) {
        return switch ((ConsoleOp<A>) fa) {
            case Ask<A>(String prompt, Function<String, A> next) ->
                new Ask<B>(prompt, s -> f.apply(next.apply(s)));
            case Tell<A>(String message, A next) ->
                new Tell<B>(message, f.apply(next));
        };
    }
};
```

~~~admonish tip title="Don't want to write one?"
The [Coyoneda](../monads/coyoneda.md) lemma derives a `Functor` for any
instruction set, at the cost of an extra wrapper.
~~~

---

## Creating Programs {#creating-programs}

Lift operations into `FreePath`:

<!-- verify -->
```java
FreePath<ConsoleOp.Witness, String> ask(String prompt) {
    return Path.freeLift(new Ask<>(prompt, Function.identity()), consoleFunctor);
}

FreePath<ConsoleOp.Witness, Unit> tell(String message) {
    return Path.freeLift(new Tell<>(message, Unit.INSTANCE), consoleFunctor);
}
```

Compose into programs:

<!-- verify -->
```java
FreePath<ConsoleOp.Witness, String> greetUser =
    ask("What is your name?").via(name ->
        tell("Hello, " + name + "!").map(v -> name));
```

---

## Core Operations

<!-- verify -->
```java
// Pure value (no operations)
FreePath<ConsoleOp.Witness, Integer> pure = Path.freePure(42, consoleFunctor);

// Transform results
FreePath<ConsoleOp.Witness, String> asString = pure.map(n -> "Value: " + n);

// Chain operations
FreePath<ConsoleOp.Witness, Integer> chained = pure.via(n ->
    ask("Continue?").map(s -> n + s.length()));
```

---

## Interpreters {#interpreters}

An interpreter is a natural transformation from your algebra to a target monad:

<!-- verify -->
```java
// Real console interpreter
Natural<ConsoleOp.Witness, IO.Witness> realInterpreter =
    new Natural<>() {
        @Override
        public <A> Kind<IO.Witness, A> apply(Kind<ConsoleOp.Witness, A> fa) {
            return switch ((ConsoleOp<A>) fa) {
                case Ask<A> a -> IO.delay(() -> {
                    System.out.print(a.prompt() + " ");
                    return a.next().apply(scanner.nextLine());
                });
                case Tell<A> t -> IO.delay(() -> {
                    System.out.println(t.message());
                    return t.next();
                });
            };
        }
    };

// Test interpreter: the same algebra, answered from canned input
Natural<ConsoleOp.Witness, IO.Witness> testInterpreter =
    new Natural<>() {
        @Override
        public <A> Kind<IO.Witness, A> apply(Kind<ConsoleOp.Witness, A> fa) {
            return switch ((ConsoleOp<A>) fa) {
                case Ask<A> a -> IO.delay(() -> a.next().apply("Alice"));
                case Tell<A> t -> IO.delay(t::next);
            };
        }
    };
```

---

## Running Programs

<!-- verify -->
```java
FreePath<ConsoleOp.Witness, String> program = greetUser;

// Interpret the whole path in one step
GenericPath<IO.Witness, String> interpreted =
    program.foldMap(realInterpreter, ioMonad);

// Execute
String result = IOKindHelper.IO_OP.narrow(interpreted.runKind()).unsafeRunSync();

// Or take the Free structure out first, if you want to fold it yourself
Free<ConsoleOp.Witness, String> free = program.toFree();
```

---

~~~admonish example title="Testing with Mock Interpreter"
<!-- verify -->
```java
// One program, two interpreters. Nothing about `greetUser` changes.
GenericPath<IO.Witness, String> live = greetUser.foldMap(realInterpreter, ioMonad);
GenericPath<IO.Witness, String> underTest = greetUser.foldMap(testInterpreter, ioMonad);

String answered = IOKindHelper.IO_OP.narrow(underTest.runKind()).unsafeRunSync();
```
~~~

## When to use it, and when another Path fits better {#when-to-use}

A Free structure earns its interpreter when one program must run more than one way:

| Scenario | Recommendation |
|----------|----------------|
| Testing with mock interpreters | FreePath or FreeApPath |
| Multiple interpretation strategies | FreePath or FreeApPath |
| Sequential operations with dependencies | FreePath |
| Independent steps, to list or batch before running | FreeApPath |
| Static analysis or optimisation | FreeApPath |

- When the work runs one way only: [IOPath](path_io.md) or [VTaskPath](path_vtask.md), which have no interpreter to write.
- When the steps do not depend on each other and could be inspected or batched: [FreeApPath](path_freeap.md).

## The fine print {#the-fine-print}

- **An interpreter is a class, not a lambda.** Its `apply` is generic over the instruction's result type, which a lambda cannot be.
- **Interpreting costs more than calling.** Each instruction is an object the interpreter visits, so keep a `FreePath` for the code that needs more than one interpreter, not for a tight loop.
- **Dropping a `FreePath` runs nothing.** The [HKJ checker](../tooling/compile_checks.md) reports one built and left as a bare statement.

~~~admonish tip title="See Also"
- [Free Monad](../monads/free_monad.md) - Underlying type for FreePath
- [FreeApPath](path_freeap.md) - Applicative variant for parallel operations
~~~

---

**Previous:** [VStreamPath](path_vstream.md)
**Next:** [FreeApPath](path_freeap.md)
