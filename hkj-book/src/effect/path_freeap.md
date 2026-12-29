<!-- description: Write independent steps as data with FreeApPath, list every step before any runs, and let an interpreter batch them or run them at the same time. -->

# FreeApPath

_Independent steps written as data, which can be listed before any of them runs._

~~~admonish abstract title="FreeApPath at a glance"
| | |
|---|---|
| **Holds** | a `FreeAp<F, A>`: steps from your own instruction set `F`, none of which uses another's result |
| **Replaces** | a loader that fetches settings one call after another, when none of the calls needs an earlier answer |
| **Fails with** | nothing of its own: an interpreter decides what a failed instruction does |
| **Runs when** | `foldMap` hands it to an interpreter, and what that gives is run |
| **Type page** | [Free Applicative](../monads/free_applicative.md) |
| **Choose it when** | you want to know every step before running any, to check, batch or run them at once. For a step that uses an earlier result, choose [FreePath](path_free.md); [Path Types Overview](path_types.md) compares the rest |
~~~

This page builds a small configuration language, since it shows the machinery with nothing else in the way. [Effect Handlers](effect_handlers_intro.md) is where an instruction set meets the order service. This page calls an instruction set an *algebra*, and an interpreter is a [natural transformation](../functional/natural_transformation.md), written as a `Natural`.

~~~admonish info title="What You'll Learn"
- Creating FreeApPath instances
- Difference from FreePath
- Static analysis of programs
- Parallel execution
- When to use (and when not to)
~~~

---

## The Key Difference {#the-key-difference}

`FreePath` (monadic): Each operation can depend on previous results.
`FreeApPath` (applicative): Operations are independent; results combine at the end.

<!-- verify -->
```java
// FreePath: the second operation depends on the first
FreePath<ConfigOp.Witness, String> monadic =
    readConfig("config.location").via(location ->
        readConfig(location));  // Sequential: must wait for the location

// FreeApPath: the operations are independent
FreeApPath<ConfigOp.Witness, DbConfig> applicative =
    getConfig("db.host").zipWith(
        getConfig("db.port").map(Integer::parseInt),
        DbConfig::new);  // Parallel-safe!
```

### FreePath vs FreeApPath {#freepath-vs-freeappath}

The two side by side:

| Feature | FreePath | FreeApPath |
|---------|----------|------------|
| Sequencing (`via`) | Yes | No |
| Combining (`zipWith`) | Yes | Yes |
| Static analysis | No (depends on runtime values) | Yes (structure fixed) |
| Parallel-friendly | No | Yes |
| Use case | Sequential DSLs | Validation, queries, parallel DSLs |

---

## Creation

<!-- verify -->
```java
// Pure value
FreeApPath<ConfigOp.Witness, String> pure =
    Path.freeApPure("default", configFunctor);

// Lift an operation
FreeApPath<ConfigOp.Witness, String> dbUrl =
    Path.freeApLift(new GetConfig<>("database.url", Function.identity()), configFunctor);
```

---

## Core Operations {#core-operations}

<!-- verify -->
```java
FreeApPath<ConfigOp.Witness, String> host = getConfig("host");
FreeApPath<ConfigOp.Witness, Integer> port = getConfig("db.port").map(Integer::parseInt);

// Combine independent operations
FreeApPath<ConfigOp.Witness, String> url =
    host.zipWith(port, (h, p) -> "http://" + h + ":" + p);

// Map over results
FreeApPath<ConfigOp.Witness, String> upper = host.map(String::toUpperCase);
```

---

## Static Analysis

Because operations are independent, you can analyse programs before running them:

<!-- verify -->
```java
// Every key the program will request, without running any of it
Set<String> getRequestedKeys(FreeAp<ConfigOp.Witness, ?> program) {
    return FreeApAnalyzer.collectOperations(program).stream()
        .map(op -> ((GetConfig<?>) op).key())
        .collect(Collectors.toSet());
}

FreeApPath<ConfigOp.Witness, DbConfig> program =
    getConfig("db.host")
        .zipWith(getConfig("db.port").map(Integer::parseInt), DbConfig::new);

Set<String> keys = getRequestedKeys(program.toFreeAp());
// Set.of("db.host", "db.port")
```

This enables:
- Validation before execution
- Optimisation (batching, caching)
- Documentation generation
- Dependency analysis

---

## Parallel Execution

Interpreters can exploit independence for parallelism:

<!-- verify -->
```java
// Sequential interpreter. `apply` is generic over the operation's result type,
// so an interpreter is an anonymous class rather than a lambda.
Natural<ConfigOp.Witness, IO.Witness> sequential =
    new Natural<>() {
        @Override
        public <A> Kind<IO.Witness, A> apply(Kind<ConfigOp.Witness, A> fa) {
            return switch ((ConfigOp<A>) fa) {
                case GetConfig<A>(String key, Function<String, A> next) ->
                    IO.delay(() -> next.apply(loadConfig(key)));
            };
        }
    };

// Parallel interpreter (batch all requests)
FreeApPath<ConfigOp.Witness, DbConfig> program =
    getConfig("db.host").zipWith(getConfig("db.port").map(Integer::parseInt), DbConfig::new);

Kind<IO.Witness, DbConfig> parallel = program.toFreeAp().foldMap(
    batchingInterpreter,
    ioApplicative
);
```

---

## Running Programs

<!-- verify -->
```java
FreeApPath<ConfigOp.Witness, DbConfig> program =
    getConfig("host").zipWith(getConfig("db.port").map(Integer::parseInt), DbConfig::new);

// Get the FreeAp structure
FreeAp<ConfigOp.Witness, DbConfig> freeAp = program.toFreeAp();

// Interpret
Kind<IO.Witness, DbConfig> io = freeAp.foldMap(interpreter, ioApplicative);

// Execute
DbConfig config = IOKindHelper.IO_OP.narrow(io).unsafeRunSync();
```

---

~~~admonish example title="Configuration Loading"
<!-- verify -->
```java
// Define config operations
FreeApPath<ConfigOp.Witness, String> dbHost = getConfig("db.host");
FreeApPath<ConfigOp.Witness, Integer> dbPort = getConfig("db.port").map(Integer::parseInt);
FreeApPath<ConfigOp.Witness, String> dbName = getConfig("db.name");

// Combine into complete settings (all three fetched independently)
FreeApPath<ConfigOp.Witness, DbSettings> settings =
    dbHost.zipWith3(dbPort, dbName, DbSettings::new);

// Analyse: what keys are needed?  {db.host, db.port, db.name}
Set<String> keys =
    FreeApAnalyzer.collectOperations(settings.toFreeAp()).stream()
        .map(op -> ((GetConfig<?>) op).key())
        .collect(Collectors.toSet());

// Execute: fetch all in parallel/batch
Kind<IO.Witness, DbSettings> loaded =
    settings.toFreeAp().foldMap(batchingInterpreter, ioApplicative);
DbSettings config = IOKindHelper.IO_OP.narrow(loaded).unsafeRunSync();
```
~~~

~~~admonish tip title="Applicative or Monad?"
An [`Applicative`](../glossary/type-classes.md#applicative) joins steps that
are independent. A [`Monad`](../glossary/type-classes.md#monad) also lets a
step use an earlier result, so nothing can list all its steps before they run. `FreeApPath`
gives that up, so an interpreter can list, batch or parallelise its steps.
~~~

## When another Path fits better {#when-to-use}

- When a step needs an earlier step's result: [FreePath](path_free.md).
- When nothing inspects or batches the steps: [IOPath](path_io.md) or [VTaskPath](path_vtask.md), whose `parZipWith` runs two calls at once with no interpreter to write.

## The fine print {#the-fine-print}

- **No step can use another's result.** `zipWith` joins results at the end; there is no `via`. That limit is what lets every step be known before any runs.
- **Running at once is the interpreter's choice.** A `FreeApPath` only says the steps are independent; an interpreter that runs them one after another is still correct.
- **Dropping a `FreeApPath` runs nothing.** The [HKJ checker](../tooling/compile_checks.md) reports one built and left as a bare statement.

~~~admonish tip title="See Also"
- [Free Applicative](../monads/free_applicative.md) - Underlying type for FreeApPath
- [FreePath](path_free.md) - Monadic variant for dependent operations
- [Applicative](../functional/applicative.md) - The Applicative type class
~~~

---

**Previous:** [FreePath](path_free.md)
**Next:** [Custom Paths with @PathSource](path_source.md)
