# Effect Path Patterns Reference

Practical patterns for Higher-Kinded-J Effect Paths in production code.

---

## 1. Validation Pipelines

### Single Field Validation

Each field gets its own function returning `EitherPath`. The success track carries the cleaned value.

<!-- verify -->
```java
private EitherPath<String, String> validateEmail(String email) {
    return switch (email) {
        case null -> Path.left("Email is required");
        case String e when e.isBlank() -> Path.left("Email is required");
        case String e when !e.contains("@") -> Path.left("Email must contain @");
        case String e -> Path.right(e.toLowerCase().trim());
    };
}
```

### Combining Validations: First Error vs Every Error

<!-- verify -->
```java
// The first error only
EitherPath<String, User> firstFault(UserInput in) {
    return checkName(in.name())                  // each gives EitherPath<String, …>
        .zipWith3(checkEmail(in.email()), checkAge(in.age()), User::new);
}

// Every error, each under its field: use this for a form
ValidationPath<NonEmptyList<FieldError>, User> everyFault(UserInput in) {
    return Path.fields()
        .field("name", nameField(in.name()))      // each gives ValidationPath<NonEmptyList<FieldError>, …>
        .field("email", emailField(in.email()))
        .field("age", ageField(in.age()))
        .apply(User::new);
}
```

Take the answer out with `everyFault(in).run().fold(errors -> refuse(errors), user -> accept(user))`,
where both functions return a value of one type. Nest by validating sub-objects independently:
`.field("address", address(in.address()))` puts `address` at the front of the path of every error from
inside it, as `address.postcode: is required`.

| You want | Method | What runs |
|----------|--------|-----------|
| The first error, from independent checks | `zipWith` / `zipWith3` | On an `EitherPath` or `ValidationPath`, every check, before `zipWith` compares them. An `IOPath` or `VResultPath` stops at the first failure |
| Every error | `Path.fields()`, `zipWithAccum` / `zipWith3Accum` | Every check |
| A failure to stop the next call | `via`, or `ForPath` | Only the steps up to the first failure |

Never put calls with side effects, such as a payment, in an `EitherPath` `zipWith`: a failure in the
first does not stop the second.

---

## 2. Service Layer Patterns

### Repository Pattern (Optional to a Typed Error at the Boundary)

Leave the repository returning `Optional`, as Spring Data does: nothing found is an ordinary answer
there. The service knows whether it is an error, so it converts.

<!-- verify -->
```java
public EitherPath<UserError, User> getById(String id) {
    return Path.maybe(repository.findById(id))     // Optional<User>
        .toEitherPath(new UserError.NotFound(id));
}
```

`toEitherPath` takes either the error **value** or a `Supplier` of one. A lambda, a method
reference, or a variable of a `Supplier` type picks the deferred overload; anything else picks the
eager one. An error whose own type is a functional interface, written as a lambda, needs the error
type named to reach the eager overload (`path.<MyError>toEitherPath(() -> "boom")`). Neither
overload takes a null error. Use the deferred form when building the error is not free - it formats
a message, reads a `MessageSource`, or captures a stack trace - because the supplier never runs on
the `Just` branch:

<!-- verify -->
```java
public EitherPath<UserError, User> getById(String id) {
    return Path.maybe(repository.findById(id))
        .toEitherPath(() -> new UserError.NotFound(id));
}
```

For a `ValidationPath`, `toValidationPathGet(errorSupplier, semigroup)` defers the error the same
way; a `Semigroup` typed to the parent error settles the error type, so the supplier may build a
subtype.

### Chained Service Calls with ForPath

Use `ForPath` when each step depends on previous results. Use `.mapError()` to unify error types.

<!-- verify -->
```java
public EitherPath<OrderError, Order> placeOrder(String userId, List<Item> items) {
    return ForPath.from(users.getById(userId).mapError(OrderError::fromUserError))
        .from(user -> inventory.reserve(items).mapError(OrderError::fromInventoryError))
        .from(t -> payments.charge(t._1(), t._2().total()).mapError(OrderError::fromPaymentError))
        .yield((user, reservation, payment) -> createOrder(user, items, payment));
}
```

### Service with Fallback Chain

<!-- verify -->
```java
public EitherPath<ConfigError, Config> loadConfig() {
    return Path.either(loadFromFile())
        .recoverWith(e -> { log.warn("File unavailable: {}", e); return Path.either(loadFromEnv()); })
        .recoverWith(e -> { log.warn("Env unavailable: {}", e); return Path.right(Config.defaults()); });
}
```

---

## 3. IO Effect Patterns

### Resource Management

`withResource` closes an `AutoCloseable` resource after use, even if the use fails.

<!-- verify -->
```java
public IOPath<Result> withConnection(Function<Connection, Result> action) {
    return IOPath.withResource(dataSource::getConnection, action);
}
```

The acquire is a `Callable`. If `getConnection()` throws a `SQLException`, the
path keeps the original exception. For a checked call in the use, return
`Path.ioCallable` from the use function of `withResourceIO`. `IOPath.bracket`
and `IOPath.bracketIO` take the same kind of acquire and a custom release.

### Composing Deferred Pipelines

Nothing executes until the terminal call. Use `then` to sequence, `via` to chain dependent steps.

<!-- verify -->
```java
public IOPath<Report> generateReport(ReportRequest req) {
    return Path.io(() -> fetchData(req))
        .via(data -> Path.io(() -> transform(data)))
        .via(transformed -> Path.io(() -> format(transformed)))
        .peek(report -> log.info("Ready: {} rows", report.rowCount()));
}
Report r = pipeline.generateReport(req).unsafeRun(); // executes here
```

### Two Paths at Once

`zipWith` on IOPath declares independence and runs its paths in order:
`users.zipWith3(products, orders, CombinedData::new)`. `parZipWith` and `PathOps.parZip3` run them
at once, each on a virtual thread.

| Method | Returns | Behaviour |
|--------|---------|----------|
| `.unsafeRun()` | `A` | Executes, throws on failure |
| `.runSafe()` | `Try<A>` | Executes, captures exceptions in `Try` |

---

## 4. Error Handling Strategies

### Error Enrichment with mapError

<!-- verify -->
```java
public <A> EitherPath<DetailedError, A> withContext(
        EitherPath<AppError, A> path, String op, Map<String, Object> ctx) {
    return path.mapError(e -> new DetailedError(e, op, ctx, Instant.now()));
}
```

### Recovery with Logging

<!-- verify -->
```java
path.recover(error -> { log.warn("Failed: {}. Using fallback.", error); return fallback; });
```

`recover` answers for every error the path can carry. Use a default only where a wrong answer does
little harm: a missing recommendation can become an empty list, and a missing price should stay an
error.

### Circuit Breaker

Use the library's `CircuitBreaker`, one per service, shared by every call to it. Do not count failures
by hand in an `AtomicInteger`: once such a counter passes its limit, no call is made. So no success can
ever reset it, and the service stays cut off after it has recovered.

<!-- verify -->
```java
IOPath<Response> guarded = Path.io(() -> httpClient.get(url))
    .withCircuitBreaker(serviceBreaker)          // inside the retry, so it counts each attempt
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofMillis(200)));
```

`reference/resilience.md` has its settings, and the order to chain the `with*` methods in.

### Retry with Backoff

<!-- verify -->
```java
// Policies
RetryPolicy.fixed(3, Duration.ofMillis(100));
RetryPolicy.exponentialBackoff(5, Duration.ofSeconds(1));
RetryPolicy.exponentialBackoffWithJitter(5, Duration.ofSeconds(1));

// Apply
IOPath<Response> resilient = Path.io(() -> httpClient.get(url))
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)));

// Configure
RetryPolicy policy = RetryPolicy.exponentialBackoff(5, Duration.ofMillis(100))
    .withMaxDelay(Duration.ofSeconds(30))
    .retryOn(IOException.class);        // or .retryIf(predicate): the later of the two replaces the earlier

// Retry + fallback
IOPath<Data> robust = fetchFromPrimary()
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)))
    .handleErrorWith(e -> fetchFromBackup().withRetry(RetryPolicy.fixed(2, Duration.ofMillis(100))))
    .handleError(e -> Data.empty());
```

`retryOn` matches the class that is thrown, not its cause, so a policy can quietly retry nothing:

| The call | What `withRetry` sees | A policy that retries it |
|----------|-----------------------|--------------------------|
| `Path.io`, whose supplier cannot throw a checked exception | `UncheckedIOException` | `.retryOn(UncheckedIOException.class)` |
| `Path.ioCallable`, with nothing between it and the retry | `IOException` | `.retryOn(IOException.class)` |
| `Path.ioCallable`, with a breaker, bulkhead, timeout or `parZipWith` between | A wrapper, with the `IOException` as its cause | `.retryIf(e -> e.getCause() instanceof IOException)` |
| `Path.vtask`, with or without a breaker between | `IOException` | `.retryOn(IOException.class)` |

`IOPath`'s failure channel is a thrown exception, so its recovery pair is
`handleError` / `handleErrorWith`; it has no `recover`. The last `handleError` here answers for every
exception but an interrupt, a bug included.

| Strategy | Factory | Use Case |
|----------|---------|----------|
| Fixed delay | `RetryPolicy.fixed(n, delay)` | Known recovery time |
| Exponential | `RetryPolicy.exponentialBackoff(n, initial)` | Unknown recovery time |
| Jittered | `RetryPolicy.exponentialBackoffWithJitter(n, initial)` | Multiple clients retrying: the first wait is fixed, and the later ones are random |
| Cap delay | `.withMaxDelay(duration)` | Prevent unbounded waits |
| Server's wait | `.delayFrom(RetryAfterHint::read)` | Honour a `Retry-After` or an open circuit's time left |
| Filter | `.retryOn(Class)` / `.retryIf(pred)` | Selective retry |

### Error Handling Summary

| Pattern | Key Method | When To Use |
|---------|------------|-------------|
| Enrichment | `mapError` | Add context at layer boundaries |
| Recovery | `recover` (`handleError` on `IOPath` and `VTaskPath`) | Provide a default value |
| Fallback chain | `recoverWith` (`handleErrorWith` on `IOPath` and `VTaskPath`) | Try alternative sources |
| Circuit breaker | `withCircuitBreaker` + `CircuitBreaker` | Stop calling a service that is down |
| Retry | `withRetry` + `RetryPolicy` | Transient failures |

---

## 5. Testing Patterns

A failure is a value, so testing one needs no mocks: stub the dependency and compare. A lambda will do
where the service takes a function or an interface with one method. A Spring Data repository has many,
so give the service the one lookup it needs, as `repository::findById`. The assertions are from `hkj-test`; suggest `/hkj-test` for the rest of them.

### Testing Success and Failure Paths

<!-- verify -->
```java
@Test
void findsAUser() {
    assertThatEither(service.getById("u-1").run()).hasRight(ada);
}

@Test
void saysWhichUserIsMissing() {
    assertThatEither(service.getById("u-9").run()).hasLeft(new UserError.NotFound("u-9"));
}
```

`hasLeft` compares the whole error, so the test also checks which user was missing.

### Testing That a Failure Stops the Chain

The outcome alone does not show that later steps were skipped. Count the calls:

<!-- verify -->
```java
@Test
void chargesNothingForAMissingUser() {
    AtomicInteger charges = new AtomicInteger();
    Function<User, EitherPath<UserError, Payment>> charge = user -> {
        charges.incrementAndGet();
        return Path.right(new Payment("p-1"));
    };

    EitherPath<UserError, Payment> paid = service.getById("u-9").via(charge);

    assertThatEither(paid.run()).hasLeft(new UserError.NotFound("u-9"));
    assertThat(charges).hasValue(0);
}
```

### Testing Deferred Effects (IOPath)

<!-- verify -->
```java
@Test
void waitsUntilItIsRun() {
    AtomicInteger count = new AtomicInteger();
    IOPath<Integer> io = Path.io(count::incrementAndGet);
    assertThat(count).hasValue(0);  // not yet

    io.unsafeRun();
    io.unsafeRun();
    assertThat(count).hasValue(2);  // each run does the work again
}

@Test
void givesTheExceptionAsAValue() {
    IOPath<String> failing = Path.io(() -> { throw new IllegalStateException("boom"); });

    assertThatTry(failing.runSafe()).hasExceptionOfType(IllegalStateException.class);
}
```

### Property-Based Testing (jqwik)

State a rule of your own code over many inputs, such as "a form has one error for each blank field".
The library's own build already checks the functor and monad laws of its paths.

---

## 6. Integration Patterns

### Wrapping Exception-Throwing APIs

<!-- verify -->
```java
// As TryPath
public TryPath<Data> fetchData(String id) {
    return Path.tryOf(() -> legacy.fetchData(id));
}
// As typed EitherPath
public EitherPath<ServiceError, Data> fetchDataSafe(String id) {
    return Path.tryOf(() -> legacy.fetchData(id))
        .toEitherPath(ex -> new ServiceError("Fetch failed", ex));
}
```

### Wrapping Optional-Returning APIs

<!-- verify -->
```java
public MaybePath<User> findUser(String id) {
    return Path.maybe(modern.findUser(id));
}
```

### Exposing to Non-Path Consumers

<!-- verify -->
```java
// A caller that expects an Optional: the reason is dropped here, on purpose
public Optional<User> findOptional(String id) {
    return service.getById(id).toOptionalPath().run();
}

// A caller that expects an exception: it carries the error, not only its text
public User getOrThrow(String id) {
    return service.getById(id).run().fold(
        error -> { throw new UserRefused(error); },
        user -> user);
}
```

---

## Common Pitfalls

| Pitfall | Wrong | Right |
|---------|-------|-------|
| Excessive conversion | `.toEitherPath().toMaybePath().toEitherPath()` | Convert once at the boundary |
| Side effects in `map` | `.map(u -> { audit.record(u); return u; })` | `.peek(u -> audit.record(u))` |
| Dropping a deferred path | `sendReceipt(order);` where it returns an `IOPath`: nothing is sent, and the HKJ checker refuses it | Return it to the caller, or run it once at the edge: `sendReceipt(order).unsafeRun();` |
| `run()` on a deferred path | `ioPath.run();` gives an `IO` that has not run | `ioPath.unsafeRun();` or `ioPath.runSafe()` |
| Dropping an `EitherPath` | `process(req);`: the work is done, and any error is lost | `process(req).run().fold(onError, onSuccess)` |
| A default for every failure | `.recover(e -> DEFAULT)` on a `TryPath` | `.recoverWith(...)` that answers for the exception you expect, and fails with the rest |
| Flattening errors | `.mapError(e -> "An error occurred")` | `.mapError(e -> new DomainError(e.code(), e.msg(), e))` |

---

## Quick Reference

| Pattern | Key Methods |
|---------|-------------|
| Single validation | `Path.right` / `Path.left` |
| Combined validation (first error) | `zipWith` / `zipWith3` |
| Combined validation (every error) | `Path.fields()`, `zipWithAccum` / `zipWith3Accum` |
| Repository wrapping | `Path.maybe(...)` + `toEitherPath` |
| Service chaining | `ForPath.from(...)`, `via`, `mapError` |
| Fallback chain | `recoverWith` |
| Resource management | `IOPath.withResource`, `IOPath.bracket`, `guarantee` |
| Deferred pipeline | `via`, `then`, `unsafeRun` |
| Error enrichment | `mapError` |
| Retry | `withRetry` + `RetryPolicy` |
| Circuit breaker | `withCircuitBreaker` + `CircuitBreaker` |
| Legacy wrapping | `Path.tryOf`, `toEitherPath` |
| Optional bridging | `Path.maybe(optional)` |
