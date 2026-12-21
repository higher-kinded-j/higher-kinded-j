# Composition Patterns

> *"The world, that understandable and lawful world, was slipping away."*
>
> — William Golding, *Lord of the Flies*

Golding's boys lost their grip on order gradually, one compromised rule at a
time. Code works the same way. A null check here, an uncaught exception there,
a boolean flag that means three different things depending on context, and
suddenly your "understandable and lawful" service layer has become something
you approach with trepidation.

Composition is how you hold the line. The previous pages introduced `via`,
`map`, `recover`, and `zipWith` one path type at a time. This page steps
back and looks at the shapes those operators form when you combine them
across real workflows: dependent chains, independent fan-outs, debugging
hooks, and fallback strategies. The vocabulary you've already met is the
vocabulary used throughout.

~~~admonish info title="What You'll Learn"
- Sequential composition with `via` and `then` for dependent computations
- Independent combination with `zipWith` for parallel-style composition
- Debugging techniques using `peek` and logging patterns
- Error handling strategies: recovery, transformation, and fallback chains
- When to mix composition styles, and how to do it cleanly
~~~

---

## Sequential Composition: _One Thing After Another_

The `via` method chains computations where each step depends on the previous
result. It's the workhorse of effect composition.

<!-- verify -->
```java
EitherPath<AppError, Invoice> pipeline =
    Path.either(findUser(userId))
        .via(user -> Path.either(getCart(user)))
        .via(cart -> Path.either(calculateTotal(cart)))
        .via(total -> Path.either(createInvoice(total)));
```

Each `via` receives the success value and returns a new Path. The railway
model applies: travel along the success track until something fails, then
skip to the end.

### Short-Circuiting

When a step fails, subsequent steps don't execute:

<!-- verify -->
```java
EitherPath<String, String> result =
    Path.<String, String>right("start")
        .via(s -> Path.<String, String>left("failed here"))  // Fails
        .via(s -> Path.<String, String>right(s + " never"))  // Skipped
        .via(s -> Path.<String, String>right(s + " reached")); // Skipped

// result.run() → Left("failed here")
```

This isn't just convenient; it's essential. Without short-circuiting, you'd
need defensive checks at every step. The Path handles it structurally.

### `then`: Sequencing Without the Value

Sometimes you need sequencing but don't care about the previous result:

<!-- verify -->
```java
IOPath<Result> workflow =
    Path.ioRunnable(() -> log.info("Starting"))
        .then(() -> Path.ioRunnable(() -> initialise()))
        .then(() -> Path.io(() -> process()))
        .peek(result -> log.info("Done"));
```

`then` discards the previous value and runs the next computation. Use it for
side effects that must happen in order but don't pass data forward.

---

## Independent Combination: _All Together Now_

`zipWith` combines computations that don't depend on each other. Neither
needs the other's result to proceed.

<!-- verify -->
```java
EitherPath<AppError, String> name = validateName(orderInput.name());
EitherPath<AppError, String> email = validateEmail(orderInput.email());
EitherPath<AppError, Address> address = validateAddress(orderInput.address());

EitherPath<AppError, CustomerInfo> customer = name.zipWith3(email, address, CustomerInfo::new);
```

If all three succeed, `User::new` receives the values. If any fails, the
first failure propagates.

### The Difference Matters

This distinction trips people up, so let's be explicit:

| Operation | What It Expresses |
|-----------|-------------------|
| `via` | "Do this, **then** use the result to decide what's next" |
| `zipWith` | "Do these **independently**, then combine the results" |

<!-- verify -->
```java
// WRONG: using via when computations are independent
EitherPath<AppError, Address> chained =
    validateName(orderInput.name())
        .via(name -> validateEmail(orderInput.email()))      // Doesn't use name!
        .via(email -> validateAddress(orderInput.address())); // Doesn't use email!

// RIGHT: using zipWith for independent computations
EitherPath<AppError, CustomerInfo> combined =
    validateName(orderInput.name())
        .zipWith3(
            validateEmail(orderInput.email()),
            validateAddress(orderInput.address()),
            CustomerInfo::new);
```

The first version works but misleads readers into thinking there's a
dependency. The second says what it means.

### Variants

<!-- verify -->
```java
// Two values
EitherPath<AppError, Result> two =
    pathA.zipWith(pathB, (a, b) -> combine(a, b));

// Three values
EitherPath<AppError, Result> three =
    pathA.zipWith3(pathB, pathC, (a, b, c) -> combine(a, b, c));
```

Three is where the concrete Path types stop. Beyond that, reach for
[`ForPath`](forpath_comprehension.md), which carries up to twelve bindings, or
[`Path.accumulate()`](../monads/validated_assembly.md) when the values are
independent and every error matters.

Beyond four, consider whether your design is asking too much of a single
expression.

---

## Mixed Composition: The Real World

Production code rarely uses just one pattern. You validate independently,
then sequence dependent operations, then combine more independent work.
The key is clarity about which pattern you're using where.

<!-- verify -->
```java
EitherPath<AppError, Order> createOrder(OrderInput input) {
    // Phase 1: Independent validation
    EitherPath<AppError, String> name = validateName(input.name());
    EitherPath<AppError, String> email = validateEmail(input.email());
    EitherPath<AppError, Address> address = validateAddress(input.address());

    EitherPath<AppError, CustomerInfo> customer =
        name.zipWith3(email, address, CustomerInfo::new);

    // Phase 2: Sequential operations that depend on customer
    return customer.via(info ->
        Path.either(checkInventory(input.items()))
            .via(inventory -> Path.either(calculatePricing(inventory)))
            .via(pricing -> Path.either(createOrder(info, pricing))));
}
```

The phases are distinct: independent validation first, then a sequential
pipeline that threads through the validated data. Readers can see the
structure at a glance.

---

## Parallel Composition

> *"The machine didn't think about one thing at a time. It thought about
> many things, all at once, in parallel streams that only converged when
> they had to."*
>
> — Neal Stephenson, *Cryptonomicon*

Sequential composition with `via` is appropriate when each step depends on
the previous. But when computations are genuinely independent, running them
in parallel can dramatically reduce total execution time.

### Expressing Parallelism with parZipWith

`parZipWith` is `zipWith` with explicit parallel execution:

<!-- verify -->
```java
IOPath<User> fetchUser = Path.io(() -> userService.get(id));
IOPath<Preferences> fetchPrefs = Path.io(() -> prefService.get(userId));

// Sequential: ~200ms (100ms + 100ms)
IOPath<Profile> sequential = fetchUser.zipWith(fetchPrefs, Profile::new);

// Parallel: ~100ms (max of both)
IOPath<Profile> parallel = fetchUser.parZipWith(fetchPrefs, Profile::new);
```

The values are the same; the execution strategy differs. Use `parZipWith`
when you want to make the parallel intent explicit. Each side runs on a virtual
thread of its own, which sees the [registered context keys](../monads/context_scoped.md#a-key-of-your-own)
and holds the [registered thread-locals](../monads/context_scoped.md#a-thread-local-of-your-own),
but no other plain `ThreadLocal`, and the first failure cancels the other.

### N-ary Parallel Composition

For three or four independent paths, use `PathOps` utilities:

<!-- verify -->
```java
IOPath<Dashboard> dashboard = PathOps.parZip3(
    fetchMetrics(),
    fetchAlerts(),
    fetchUsers(),
    Dashboard::new
);

IOPath<Report> report = PathOps.parZip4(
    fetchSales(),
    fetchInventory(),
    fetchCustomers(),
    fetchTrends(),
    Report::new
);
```

### List Parallelism with parSequenceIO

When you have a dynamic number of independent operations:

<!-- verify -->
```java
List<IOPath<Product>> fetches = productIds.stream()
    .map(id -> Path.io(() -> productService.get(id)))
    .toList();

// All fetches run concurrently
IOPath<List<Product>> products = PathOps.parSequenceIO(fetches);
```

### Racing Computations

Sometimes you want whichever succeeds first:

<!-- verify -->
```java
IOPath<Config> primary = Path.io(() -> fetchFromPrimary());
IOPath<Config> backup = Path.io(() -> fetchFromBackup());

// Returns the first config to arrive; if one fetch fails, the other can still win
IOPath<Config> fastest = primary.race(backup);
```

A failure does not end the race, so a timer path that throws sets no time limit:
use `withTimeout`. [race: First to Succeed](advanced_topics.md#race-first-to-succeed)
has the detail.

### Sequential vs Parallel: The Decision

| Scenario | Use |
|----------|-----|
| B needs A's result | `via` (sequential) |
| A and B independent, need both | `parZipWith` |
| 3-4 independent operations | `parZip3`, `parZip4` |
| List of independent operations | `parSequenceIO` |
| Want the first success of alternatives | `race` |

A forked step sees no plain `ThreadLocal` unless it is
[registered](../monads/context_scoped.md#a-thread-local-of-your-own). In `parZipWith`, `parZip3`, `parZip4`
and `parSequenceIO`, the first failure interrupts the others partway through and
stops any not yet started; in a race, a failure leaves the race to the others. When in doubt, prefer
sequential; parallelise when profiling shows it matters.

~~~admonish tip title="See Also"
See [Advanced Effect Topics](advanced_topics.md) for comprehensive coverage of
parallel execution patterns including `parSequenceFuture` and `raceIO`.
~~~

---

## Debugging with `peek`

Effect chains can frustrate debugging. When something fails mid-pipeline,
you know *that* it failed but not *where*. Traditional print debugging
would break the chain. Debugger breakpoints are awkward with lambdas.

`peek` solves this by letting you observe values without disrupting the flow:

<!-- verify -->
```java
EitherPath<AppError, String> result =
    Path.either(validateInput(input))
        .peek(valid -> log.debug("Validated: {}", valid))
        .via(valid -> Path.either(createUser(valid)))
        .peek(user -> log.info("Created user: {}", user.getId()))
        .via(user -> Path.either(sendWelcomeEmail(user)))
        .peek(email -> log.debug("Email sent"));
```

`peek` only executes on the success track. Failures pass through silently,
which is usually what you want when tracing the happy path.

### A Debugging Helper

For detailed tracing, wrap the pattern:

<!-- verify -->
```java
<A> EitherPath<AppError, A> traced(EitherPath<AppError, A> path, String step) {
    return path.peek(v -> log.debug("[{}] → {}", step, v));
}

EitherPath<AppError, Invoice> pipeline =
    traced(Path.either(findUser(id)), "findUser")
        .via(user -> traced(Path.either(getCart(user)), "getCart"))
        .via(cart -> traced(Path.either(checkout(cart)), "checkout"));
```

When something goes wrong, the logs show exactly how far you got.

---

## Error Handling Strategies

Not every error should halt processing. Sometimes you have a sensible
fallback. Sometimes you need to transform the error for the next layer.
Sometimes you want to try several approaches before giving up.

### Strategy 1: _Recover with a Default_

The operation might fail, but you have a reasonable fallback:

<!-- verify -->
```java
MaybePath<Config> config = Path.maybe(loadConfig())
    .orElse(() -> Path.just(Config.defaults()));

EitherPath<AppError, User> user = Path.either(findUser(id))
    .recover(error -> User.guest());
```

Use this when the fallback is genuinely acceptable, not when you're
papering over problems you should be handling properly.

### Strategy 2: _Transform the Error_

Low-level errors leak implementation details. Transform them at layer
boundaries:

<!-- verify -->
```java
EitherPath<ServiceError, Data> result =
    Path.either(externalApi.fetch())
        .mapError(apiError -> new ServiceError("API unavailable", apiError));
```

The original error is preserved as the cause; callers see a domain-appropriate
type.

### Strategy 3: _Fallback Chain_

Multiple sources for the same data, each with trade-offs:

<!-- verify -->
```java
EitherPath<AppError, Config> config =
    Path.either(loadFromFile())
        .recoverWith(e1 -> {
            log.warn("File config failed: {}", e1);
            return Path.either(loadFromEnvironment());
        })
        .recoverWith(e2 -> {
            log.warn("Env config failed: {}", e2);
            return Path.right(Config.defaults());
        });
```

Each `recoverWith` only triggers if the previous step failed. The first
success short-circuits the chain.

### Strategy 4: _Accumulate All Errors_

For validation where users should see everything wrong at once:

<!-- verify -->
```java
ValidationPath<List<String>, User> user =
    checkName(signup.name())
        .zipWith3Accum(
            checkEmail(signup.email()),
            checkAge(signup.age()),
            Fixture::buildUser
        );

// All three validations run; all errors collected
```

See [ValidationPath](path_validation.md) for the full API.

### Strategy 5: _Error Enrichment_

Add context as errors propagate:

<!-- verify -->
```java
EitherPath<DetailedError, Data> enriched =
    path.mapError(error -> new DetailedError(
        error,
        "During user lookup",
        Map.of("userId", userId, "timestamp", Instant.now())
    ));
```

When the error surfaces, you know not just *what* failed but *where* and
*with what context*.

---

## Conversion Between Paths

As requirements evolve, you may need to switch Path types:

### MaybePath → EitherPath

Absence becomes a typed error:

<!-- verify -->
```java
MaybePath<User> maybe = Path.maybe(lookupUser(id));
EitherPath<String, User> either = maybe.toEitherPath("User not found");
```

### TryPath → EitherPath

Exception becomes a typed error:

<!-- verify -->
```java
TryPath<Config> tried = Path.tryOf(() -> loadConfig());
EitherPath<String, Config> either = tried.toEitherPath(Throwable::toString);
```

### IOPath → TryPath

Execute the deferred effect and capture the result:

<!-- verify -->
```java
IOPath<Data> io = Path.io(() -> fetchData());
TryPath<Data> tried = io.toTryPath();  // Executes immediately!
```

~~~admonish warning title="IO Execution"
`toTryPath()` on an `IOPath` executes the effect. The result is no longer
deferred. Be intentional about when you cross this boundary.
~~~

### The Full Conversion Map

See [Type Conversions](conversions.md) for comprehensive coverage of all
conversion paths.

---

## A Realistic Example

Bringing the patterns together with a `ForPath` comprehension, where every
intermediate value stays in scope through the accumulated tuple:

<!-- verify -->
```java
public class OrderService {
    private static final Logger log = new Logger();

    private final UserRepository users;
    private final InventoryService inventory;
    private final PaymentService payments;

    public OrderService(UserRepository users, InventoryService inventory,
            PaymentService payments) {
        this.users = users;
        this.inventory = inventory;
        this.payments = payments;
    }

    public EitherPath<OrderError, Order> placeOrder(OrderRequest request) {
        return ForPath.from(validateRequest(request)
                .peek(v -> log.debug("Request validated")))

            // Get user (convert Maybe → Either)
            .from(valid -> Path.maybe(users.findById(valid.userId()))
                .<OrderError>toEitherPath(new OrderError.UserNotFound(valid.userId()))
                .peek(user -> log.debug("Found user: {}", user.getId())))

            // Check inventory
            .from(t -> Path.either(inventory.check(request.items()))
                .mapError(OrderError.InventoryError::new))

            // Process payment (user = t._2(), available = t._3())
            .from(t -> Path.tryOf(() ->
                    payments.charge(t._2(), t._3().total()))
                .<OrderError>toEitherPath(OrderError.PaymentFailed::new)
                .peek(payment -> log.info("Payment processed: {}", payment.getId())))

            // Create order
            .yield((valid, user, available, payment) ->
                createOrder(user, request.items(), payment));
    }

    private EitherPath<OrderError, ValidatedRequest> validateRequest(
            OrderRequest request) {
        if (request.items().isEmpty()) {
            return Path.left(new OrderError.EmptyCart());
        }
        return Path.right(new ValidatedRequest(request.userId(), request.items()));
    }

    private Order createOrder(User user, List<Item> items, Payment payment) {
        return new Order(payment.getId());
    }
}
```

The structure is visible: validate, fetch, check, charge, create. All
intermediate values are available in the `yield` by name. Errors propagate
with appropriate types. Each conversion (`toEitherPath`, `mapError`)
happens at a deliberate boundary.

---

## Common Mistakes

### Mistake 1: _Using `via` for Independent Operations_

<!-- verify -->
```java
// Misleading: suggests email validation depends on name
EitherPath<AppError, String> misleading =
    validateName(input)
        .via(name -> validateEmail(input));  // Doesn't use name!

// Clearer: shows independence
EitherPath<AppError, Result> clearer =
    validateName(input).zipWith(validateEmail(input), (n, e) -> combine(n, e));
```

### Mistake 2: _Side Effects in `map`_

<!-- verify -->
```java
// Wrong: side effect hidden in map
userPath.map(user -> {
    database.save(user);  // Side effect!
    return user;
});

// Right for observing only, such as a log line: peek
userPath.peek(user -> log.info("Loaded {}", user.name()));

// Right for a write: a step whose failure stays on the railway
EitherPath<AppError, User> saved =
    userPath.via(user -> Path.tryOf(() -> {
            database.save(user);
            return user;
        })
        .toEitherPath(e -> new AppError(e.toString())));

// Or, in a chain that is an IOPath, make the save a deferred step
IOPath<User> savedLater =
    Path.io(() -> userService.get(id))
        .via(user -> Path.io(() -> {
            database.save(user);
            return user;
        }));
```

`peek` is for watching a value go by. On an `EitherPath`, an exception thrown inside it escapes the
chain rather than landing on the failure track. A write can fail, so it belongs in a step of its own.

A step must return the same kind of Path as the chain it extends, so on `userPath`, an `EitherPath`,
a step that returns an `IOPath` does not compile. javac reports a `Chainable` mismatch, which
[A step that returns the wrong kind of Path](compiler_errors.md#2-a-step-that-returns-the-wrong-kind-of-path)
explains. That is why the write in the example catches its exception with `Path.tryOf`, then
converts with `toEitherPath`.

### Mistake 3: _Forgetting to Run_

<!-- verify:rejects "This IOPath is built but never used" -->
```java
// Bug: nothing happens. An IOPath describes the save; nothing runs it
void saveUser(User user) {
    Path.io(() -> {
        database.save(user);
        return user;
    });
}
```

javac accepts this. With the build plugin, the HKJ checker's
[`discarded-effect`](capabilities.md#discarded-effect) check stops the build:
"This IOPath is built but never used: it describes work that has not run."

<!-- verify -->
```java
// Fixed: return it, and run it once at the edge of the program
IOPath<User> saveUserLater(User user) {
    return Path.io(() -> {
        database.save(user);
        return user;
    });
}

User signUp(User user) {
    return saveUserLater(user).unsafeRun();  // the edge: the one place it runs
}
```

A Spring controller can return the `IOPath` itself, and the
[Spring Boot starter](../spring/spring_boot_integration.md) runs it.

Only a deferred Path, such as `IOPath` or `VTaskPath`, waits to be run. A `MaybePath`, `EitherPath`
or `TryPath` runs each step as you chain it, so dropping one loses only its result, and the
[HKJ checker](../tooling/compile_checks.md) lets it pass.

### Mistake 4: _Converting Back and Forth_

<!-- verify -->
```java
// Wasteful: converting repeatedly
Path.maybe(lookupUser(id))
    .toEitherPath(error)
    .toMaybePath()
    .toEitherPath(error);  // Why?

// Clean: convert once
Path.maybe(lookupUser(id))
    .toEitherPath(error);
```

---

## Summary

| Pattern | Method | When to Use |
|---------|--------|-------------|
| Sequential (flat) | `ForPath` | Multi-step pipelines needing previous values (up to 12 steps) |
| Sequential | `via` | One-off chaining, conditional branching |
| Sequential (ignore value) | `then` | Sequencing without data flow |
| Independent | `zipWith` | Combine unrelated computations |
| Parallel binary | `parZipWith` | Two independent computations |
| Parallel n-ary | `parZip3`, `parZip4` | 3-4 independent computations |
| Parallel list | `parSequenceIO` | Dynamic number of computations |
| First success | `race` | Redundant sources |
| Accumulate errors | `zipWithAccum` | Collect all validation failures |
| Debug | `peek` | Observe without disrupting |
| Default value | `recover` | Provide fallback on failure |
| Transform error | `mapError` | Change error type at boundaries |
| Fallback chain | `recoverWith` | Try alternatives in order |
| Type conversion | `toEitherPath`, etc. | Change Path type |

The world remains understandable and lawful when each operation has a clear
purpose and failures propagate predictably. Composition is the discipline
that makes this possible.

Continue to [ForPath Comprehension](forpath_comprehension.md) for detailed coverage of
moving between Path types.

~~~admonish tip title="See Also"
- [Monad](../functional/monad.md) - The type class behind `via`
- [Applicative](../functional/applicative.md) - The type class behind `zipWith`
- [For Comprehension](../functional/for_comprehension.md) - Alternative syntax for monadic composition
~~~

---

**Previous:** [Custom Paths with @PathSource](path_source.md)
**Next:** [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md)
