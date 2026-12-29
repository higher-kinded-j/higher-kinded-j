<!-- description: Read shared configuration, carry state from step to step, and keep a log beside a result in Java with ReaderPath, WithStatePath and WriterPath. -->

# Reader, State and Writer Paths

<!-- source: J. G. Ballard, A User's Guide to the Millennium (1996); the ellipsis drops his list of institutions -->
> *"We are surrounded by huge institutions we can never penetrate... They've
> made themselves more user-friendly, but they define the tastes to which we
> conform. They're rather subtle, subservient tyrannies, but no less sinister for that."*
>
> — J. G. Ballard, *A User's Guide to the Millennium*

Ballard was describing the modern landscape of invisible systems: banks,
networks, bureaucracies that shape our choices while remaining opaque. Software
faces the same challenge. Configuration systems, database connections, logging
infrastructure. These are the "institutions" your code must navigate. They're
everywhere, they're necessary, and handling them explicitly at every call site
creates clutter that obscures your actual logic.

This page introduces three effect types that model these pervasive concerns:
**Reader** for environment access, **State** for threaded computation state, and
**Writer** for accumulated output. Each represents a different kind of
computational context that you'd otherwise pass explicitly through every
function signature.

~~~admonish info title="What You'll Learn"
- `ReaderPath` for dependency injection and environment access
- `WithStatePath` for computations with mutable state
- `WriterPath` for logging and accumulated output
- How to compose these effects with other Path types
- Patterns for real-world use: configuration, audit trails, and state machines
~~~

~~~admonish example title="See Example Code"
- [AdvancedEffectsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/AdvancedEffectsExample.java) - ReaderPath, WithStatePath, and WriterPath demonstrations
~~~

~~~admonish warning title="Advanced Feature"
The Reader, State, and Writer Path types are an advanced part of the Effect
Path API. They build on the core Path types covered earlier and require
familiarity with those foundations.
~~~

---

## ReaderPath: The Environment You Inherit

`ReaderPath<R, A>` wraps `Reader<R, A>`, representing a computation that
needs access to an environment of type `R` to produce a value of type `A`.

Think of it as **implicit parameter passing**. Instead of threading a
`Config` or `DatabaseConnection` through every method signature, you
describe computations that *assume* the environment exists, then provide
it once at the edge of your system.

### In use: a quote under two configurations {#readerpath-in-use}

The order service prices an order from a `PricingConfig`: the VAT rate, the delivery charge and the order value from which delivery is free. A quote gives the usual price and the members' price, and for a member delivery is always free. It reads the same configuration twice, once as it is and once changed for one reader alone:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/reader/ReaderBook.java:quote}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/reader/ReaderBook.java:quote_outcome}}
```

`quoted` is `"53.94, or 48.00 for members"`. `toPay` is the order's total as a `Reader`. The configuration is passed once, at `run`, and no pricing step takes it as a parameter. [On a `ReaderPath`](../monads/reader_monad.md#on-a-readerpath), on the Reader page, builds this example up from the type.

### Why Reader?

Consider a typical service method:

<!-- verify -->
```java
// Without Reader: environment threaded explicitly
public User getUser(String id, DbConnection db, Config config, Logger log) {
    log.debug("Fetching user: " + id);
    int timeout = config.getTimeout();
    return db.query("SELECT * FROM users WHERE id = ?", id);
}
```

Every function in the call chain needs these parameters. The signatures
become cluttered; the actual logic is buried.

With Reader:

<!-- verify -->
```java
// With Reader: environment is implicit
public ReaderPath<AppEnv, User> getUser(String id) {
    return ReaderPath.<AppEnv>ask()
        .via(env -> {
            env.logger().debug("Fetching user: " + id);
            return ReaderPath.pure(
                env.db().query("SELECT * FROM users WHERE id = ?", id)
            );
        });
}
```

The environment is accessed when needed but not passed explicitly. The
method signature shows what it *computes*, not what it *requires*.

### Creation

<!-- verify -->
```java
// Pure value (ignores environment)
ReaderPath<Config, String> pure = ReaderPath.pure("hello");

// Access the environment
ReaderPath<Config, Config> askAll = ReaderPath.ask();

// Project part of the environment
ReaderPath<Config, String> dbUrl = ReaderPath.asks(Config::databaseUrl);

// From a Reader function
ReaderPath<Config, Integer> timeout = ReaderPath.asks(config -> config.timeout());
```

### Core Operations

<!-- verify -->
```java
ReaderPath<Config, String> dbUrl = ReaderPath.asks(Config::databaseUrl);

// Transform
ReaderPath<Config, Integer> urlLength = dbUrl.map(String::length);

// Chain dependent computations
ReaderPath<Config, Connection> connection =
    dbUrl.via(url -> ReaderPath.<Config, Connection>asks(config -> {
        try {
            return DriverManager.getConnection(url, config.username(), config.password());
        } catch (SQLException e) {
            throw new IllegalStateException("Could not connect", e);
        }
    }));
```

### Running a Reader

Eventually you must provide the environment:

<!-- verify -->
```java
AppEnv env = loadEnv();

ReaderPath<AppEnv, User> userPath = getUser("123");
User user = userPath.run(env);  // Provide environment here
```

The Reader executes with the given environment. All `ask` and `asks` calls
within the computation receive this environment.

### Local Environment Modification

Sometimes a sub-computation needs a modified environment:

<!-- verify -->
```java
ReaderPath<Config, Result> withTestMode =
    computation.local(config -> config.withTestMode(true));
```

The inner computation sees the modified environment; the outer computation
is unaffected.

### When to Use ReaderPath

`ReaderPath` is right when:
- Multiple functions need the same "context" (config, connection, logger)
- You want dependency injection without frameworks
- Computations should be testable with different environments
- You're building a DSL where environment is implicit

`ReaderPath` is wrong when:
- The environment changes during computation: use `WithStatePath`
- You need to accumulate results: use `WriterPath`
- The environment is only needed in one place: just pass it directly

### ReaderPath vs Spring Dependency Injection

If you use Spring Boot, you already have a dependency injection mechanism.
`ReaderPath` solves a similar problem in a different way. Understanding
what each does well helps you choose the right tool.

| Aspect | Spring DI (`@Autowired` / constructor) | `ReaderPath<R, A>` |
|--------|----------------------------------------|---------------------|
| **Provide a dependency** | Container wires it at startup | `.run(environment)` at the call-site edge |
| **Access a dependency** | Field or constructor parameter | `ReaderPath.ask()` / `ReaderPath.asks(R::field)` |
| **Scope** | Container-managed (singleton, request, etc.) | Explicit; the caller decides what to pass |
| **Swapping for tests** | `@MockBean`, `@TestConfiguration`, or a test profile | Pass a different environment value |
| **Composition** | Inject service A into service B | `readerA.via(a -> readerB)` chains readers |
| **Runtime variation** | Profiles, `@ConditionalOnProperty` | `reader.local(env -> env.withFeatureFlag(true))` |

**When Spring DI is the better fit:**

- Application-scoped singletons (database pools, HTTP clients, caches)
- Framework-managed lifecycle (startup, shutdown hooks)
- Wiring that is fixed for the lifetime of the application

**When ReaderPath adds value:**

- Per-request or per-tenant context that varies at runtime (tenant ID,
  correlation ID, feature flags, auth principal)
- Pure computation pipelines where you want to defer the environment
  until the last moment
- Testing without a Spring context; just pass a record

**Example: per-request context**

With Spring DI alone, per-request context typically requires a
`@RequestScope` bean or `ThreadLocal`. With `ReaderPath`, the context
flows through the computation explicitly:

<!-- verify -->
```java
// Define the request-scoped environment
record RequestEnv(String tenantId, String correlationId, DataSource ds) {}

// Service method: no framework annotations needed
public ReaderPath<RequestEnv, List<Order>> ordersForTenant() {
    return ReaderPath.asks(RequestEnv::tenantId)
        .zipWith(ReaderPath.asks(RequestEnv::ds), (tenantId, ds) -> queryOrders(ds, tenantId));
}

// At the controller edge, provide the environment once
@GetMapping("/orders")
public List<Order> getOrders(HttpServletRequest request) {
    RequestEnv env = new RequestEnv(
        request.getHeader("X-Tenant-Id"),
        request.getHeader("X-Correlation-Id"),
        dataSource
    );
    return ordersForTenant().run(env);
}
```

The computation is pure and testable; the environment is assembled once
at the boundary.

~~~admonish tip title="See Also"
- [Spring Boot Integration](../spring/spring_boot_integration.md) - Using Effect Path types as controller return values
- [ReaderT Transformer](../transformers/readert_transformer.md) - The raw transformer behind ReaderPath
~~~

---

## WithStatePath: Computation with Memory

`WithStatePath<S, A>` wraps `State<S, A>`, representing a computation that
threads state through a sequence of operations. Each step can read the
current state, produce a value, and update the state for subsequent steps.

Unlike mutable state, `WithStatePath` keeps everything pure: the "mutation"
is actually a transformation that produces new state values.

### In use: a basket checked line by line {#withstatepath-in-use}

At checkout the order service adds each line to the basket only while the total stays within a limit. Each line is handed the basket the line before it left, which is state carried from step to step with no mutable variable:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/state/StateBook.java:checkout}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/state/StateBook.java:checkout_outcome}}
```

`receipt` is `"pay 50.00, refused [SOFA]"`. The sofa would take the basket over 100.00, so `addAll` refuses it, and the bulbs still go in. [On a `WithStatePath`](../monads/state_monad.md#on-a-withstatepath), on the State page, builds this example up from the type.

### Why State?

Consider tracking statistics through a pipeline:

<!-- verify -->
```java
// Without State: manual state threading
Stats stats1 = new Stats();
ResultA a = processA(batch, stats1);
Stats stats2 = stats1.incrementProcessed();
ResultB b = processB(a, stats2);
Stats stats3 = stats2.incrementProcessed();
// ... and so on
```

With State:

<!-- verify -->
```java
// With State: automatic threading
WithStatePath<Stats, ResultC> pipeline =
    WithStatePath.<Stats, ResultA>pure(processA(batch))
        .via(a -> WithStatePath.<Stats>modify(Stats::incrementProcessed)
            .then(() -> WithStatePath.<Stats, ResultB>pure(processB(a))))
        .via(b -> WithStatePath.<Stats>modify(Stats::incrementProcessed)
            .then(() -> WithStatePath.<Stats, ResultC>pure(processC(b))));

StateTuple<Stats, ResultC> result = pipeline.run(Stats.initial());
```

The state threads through automatically. Each step can read it, modify it,
or ignore it.

### Creation

<!-- verify -->
```java
// Pure value (state unchanged)
WithStatePath<Counter, String> pure = WithStatePath.pure("hello");

// Get current state
WithStatePath<Counter, Counter> current = WithStatePath.get();

// Set new state (discards old)
WithStatePath<Counter, Unit> reset = WithStatePath.set(Counter.zero());

// Modify state
WithStatePath<Counter, Unit> increment = WithStatePath.modify(Counter::increment);

// Read a projection of the state, leaving it alone
WithStatePath<Counter, Integer> value = WithStatePath.inspect(Counter::value);
```

### Core Operations

<!-- verify -->
```java
WithStatePath<Counter, Integer> current =
    WithStatePath.<Counter>get().map(Counter::value);

// Chain with state threading
WithStatePath<Counter, String> counted =
    WithStatePath.<Counter>modify(Counter::increment)
        .then(WithStatePath::<Counter>get)
        .map(c -> "Count: " + c.value());

// Combine independent state operations
WithStatePath<Counter, String> combined =
    operationA.zipWith(operationB, (a, b) -> a + b);
```

### Running State

<!-- verify -->
```java
Counter initial = Counter.zero();

WithStatePath<Counter, String> computation =
    WithStatePath.<Counter>modify(Counter::increment)
        .then(WithStatePath::<Counter>get)
        .map(c -> "Count: " + c.value());

// Get both final state and result
StateTuple<Counter, String> both = computation.run(initial);

// Get just the result
String result = computation.evalState(initial);

// Get just the final state
Counter finalState = computation.execState(initial);
```

### When to Use WithStatePath

`WithStatePath` is right when:
- You need to accumulate or track information through a computation
- Multiple operations must coordinate through shared state
- You're implementing state machines or interpreters
- You want mutable-like semantics with immutable guarantees

`WithStatePath` is wrong when:
- State never changes: use `ReaderPath`
- You're accumulating a log rather than replacing state: use `WriterPath`
- The state is external (database, file): use `IOPath`

---

## WriterPath: Accumulating Output

`WriterPath<W, A>` wraps `Writer<W, A>`, representing a computation that
produces both a value and accumulated output. Outputs (type `W`) are
joined by a [`Monoid`](../glossary/type-classes.md#monoid), which says how to
combine two and what an empty one is.

### In use: an order fulfilled, with its audit trail {#writerpath-in-use}

Fulfilling an order takes several steps, and the service keeps a line for the audit trail at each. A `WriterPath` carries the lines beside the result and joins them itself. `pay` and `ship` each return a `Writer` holding the order and one audit entry. `emailCustomer` has only an entry to add, so its `Writer` holds `Unit`, and the last `map` puts the shipped order back as the result. `AUDIT` is the `Monoid` that joins the entries:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/writer/WriterBook.java:path}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/writer/WriterBook.java:path_outcome}}
```

`fulfil` is the same three steps chained on a plain `Writer`, whose log reads `[paid, shipped, customer emailed]`, and the path gives the same `Writer`. `run()` gives that `Writer`, `value()` the result and `written()` the log. [On a `WriterPath`](../monads/writer_monad.md#on-a-writerpath), on the Writer page, builds this example up from the type.

### Why Writer?

Consider building an audit trail:

<!-- verify -->
```java
// Without Writer: manual log passing
public Tuple2<List<String>, User> createUser(UserInput input, List<String> log) {
    List<String> log2 = append(log, "Validating input");
    ValidatedInput validated = validate(input);
    List<String> log3 = append(log2, "Creating user record");
    User user = repository.save(validated);
    List<String> log4 = append(log3, "User created: " + user.id());
    return Tuple.of(log4, user);
}
```

With Writer:

<!-- verify -->
```java
// With Writer: automatic log accumulation
public WriterPath<List<String>, User> createUser(UserInput input) {
    Monoid<List<String>> log = Monoids.list();
    return WriterPath.tell(List.of("Validating input"), log)
        .then(() -> WriterPath.pure(validate(input), log))
        .via(validated -> WriterPath.tell(List.of("Creating user record"), log)
            .then(() -> WriterPath.pure(repository.save(validated), log)))
        .via(created -> WriterPath.tell(List.of("User created: " + created.id()), log)
            .map(unit -> created));
}
```

The log accumulates automatically. No explicit threading required.

### Creation

<!-- verify -->
```java
// Pure value (empty log)
WriterPath<List<String>, Integer> pure = WriterPath.pure(42, Monoids.list());

// Write to log (no value)
WriterPath<List<String>, Unit> logged =
    WriterPath.tell(List.of("Something happened"), Monoids.list());

// Create with both value and log
WriterPath<List<String>, User> withLog =
    WriterPath.writer(user, List.of("Created user"), Monoids.list());
```

The `Monoid<W>` parameter defines how log entries combine:
- `Monoids.list()`: concatenate lists
- `Monoids.string()`: concatenate strings
- Custom monoids for metrics, events, etc.

### Core Operations

<!-- verify -->
```java
WriterPath<List<String>, Integer> computation =
    WriterPath.pure(42, Monoids.list());

// Transform value (log unchanged)
WriterPath<List<String>, String> formatted = computation.map(n -> "Value: " + n);

// Add to log
WriterPath<List<String>, Integer> withExtra =
    computation.tell(List.of("Extra info"));

// Read the log beside the value (log unchanged)
WriterPath<List<String>, Pair<Integer, List<String>>> listened =
    withExtra.listen();

// Chain with log accumulation
WriterPath<List<String>, Result> pipeline =
    stepOne()
        .via(a -> stepTwo(a))
        .via(b -> stepThree(b));
// Logs from all three steps combine automatically
```

### Running Writer

<!-- verify -->
```java
WriterPath<List<String>, User> computation = createUser(input);

// Get both log and result
Writer<List<String>, User> both = computation.run();

// Get just the result
User user = computation.value();

// Get just the log
List<String> log = computation.written();
```

### When to Use WriterPath

`WriterPath` is right when:
- You're building audit trails or structured logs
- Accumulating metrics or statistics
- Collecting warnings or diagnostics alongside computation
- Any scenario where output should aggregate, not replace
- A later step needs the log so far: `listen()` pairs it with the value, and the next `via` reads the pair

`WriterPath` is wrong when:
- Output should replace previous output: use `WithStatePath`
- Output goes to external systems: use `IOPath`
- The computation can also fail and the warnings share that failure channel: use [`EitherOrBothPath`](path_either_or_both.md) (a `WriterPath` always succeeds; an `EitherOrBoth` can be `Left`, `Right`, or `Both`)

---

## Combining Advanced Effects

These effect types compose with each other and with the core Path types.

### Reader + Either: Environment with Errors

<!-- verify -->
```java
// A computation that needs config and might fail
ReaderPath<Config, EitherPath<AppError, User>> getUserOrError(String id) {
    return ReaderPath.asks(Config::database)
        .map(db -> Path.maybe(db.findUser(id))
            .toEitherPath(new AppError.NotFound(id)));
}
```

### State + Writer: State with Logging

<!-- verify -->
```java
// Track state and log what happens
public WithStatePath<GameState, WriterPath<List<Event>, Move>> makeMove(Position pos) {
    return WithStatePath.<GameState>get()
        .via(state -> {
            Move move = calculateMove(state, pos);
            GameState newState = state.apply(move);
            return WithStatePath.<GameState>set(newState)
                .map(unit -> WriterPath.writer(
                    move,
                    List.<Event>of(new Event.MoveMade(pos, move)),
                    Monoids.<Event>list()
                ));
        });
}
```

### Patterns: Configuration Service

<!-- verify -->
```java
public class ConfigurableService {
    public ReaderPath<ServiceConfig, EitherPath<AppError, Result>> process(Request req) {
        return ReaderPath.<ServiceConfig>ask()
            .via(config -> {
                if (!config.isEnabled()) {
                    return ReaderPath.<ServiceConfig, EitherPath<AppError, Result>>pure(
                        Path.left(new AppError.ServiceDisabled()));
                }
                return ReaderPath.<ServiceConfig, EitherPath<AppError, Result>>pure(
                    Path.tryOf(() -> doProcess(req, config))
                        .toEitherPath(AppError.ProcessingFailed::new)
                );
            });
    }

    private Result doProcess(Request req, ServiceConfig config) {
        return new Result(req.id());
    }
}
```

### Patterns: Audit Trail

<!-- verify -->
```java
public class AuditedRepository {
    private final UserRepository repository = new UserRepository();

    public WriterPath<List<AuditEvent>, EitherPath<AppError, User>> saveUser(User user) {
        Monoid<List<AuditEvent>> log = Monoids.list();
        return WriterPath.tell(List.<AuditEvent>of(new AuditEvent.AttemptSave(user.id())), log)
            .then(() -> {
                Either<AppError, User> result = repository.save(user);
                if (result.isRight()) {
                    return WriterPath.writer(
                        Path.<AppError, User>right(result.getRight()),
                        List.<AuditEvent>of(new AuditEvent.SaveSucceeded(user.id())),
                        log
                    );
                } else {
                    return WriterPath.writer(
                        Path.<AppError, User>left(result.getLeft()),
                        List.<AuditEvent>of(
                            new AuditEvent.SaveFailed(user.id(), result.getLeft())),
                        log
                    );
                }
            });
    }
}
```

---

## Summary

| Effect Type | Models | Key Operations | Use Case |
|-------------|--------|----------------|----------|
| `ReaderPath<R, A>` | Environment access | `ask`, `asks`, `local` | Config, DI |
| `WithStatePath<S, A>` | Threaded state | `get`, `set`, `modify` | Counters, state machines |
| `WriterPath<W, A>` | Accumulated output | `tell`, `written` | Logging, audit trails |

These effects handle the "invisible institutions" of software: the
configuration that's everywhere, the state that threads through, the
logs that accumulate. By making them explicit in the type system, you
gain the same composability and predictability that the core Path types
provide for error handling.

The systems remain subtle and pervasive, but no longer tyrannical.

~~~admonish tip title="See Also"
- [RequestContext](context_request.md), [SecurityContext](context_security.md) and [Context vs ConfigContext](context_vs_config.md) - A `ReaderPath` is given its environment once, where it runs. Request data that forked tasks must also see, such as a trace id or the signed-in user, travels in a `ScopedValue` instead. The library registers the keys in `RequestContext` and `SecurityContext`; [register a key of your own](../monads/context_scoped.md#a-key-of-your-own) so that forked tasks see it too
- [Reader Monad](../monads/reader_monad.md) - The underlying type for ReaderPath
- [State Monad](../monads/state_monad.md) - The underlying type for WithStatePath
- [Writer Monad](../monads/writer_monad.md) - The underlying type for WriterPath
- [Monad Transformers](../transformers/transformers.md) - Combining multiple effects
~~~

---

**Previous:** [Advanced Paths](advanced_topics.md)
**Next:** [RequestContext](context_request.md)
