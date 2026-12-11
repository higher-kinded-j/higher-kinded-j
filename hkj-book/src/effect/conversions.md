# Type Conversions

> *"The system was invisible, as they had intended, until you looked."*
>
> — Don DeLillo, *Underworld*

DeLillo's observation captures the nature of type conversions in effect-oriented
code. The conversions exist invisibly, implicit in how the types relate to each
other. But once you see the system (the natural transformations between `Maybe`
and `Either`, the bridges from `Try` to `Validation`), the invisible becomes
navigable.

This chapter makes that system visible.

~~~admonish info title="What You'll Learn"
- Converting between Path types: `MaybePath` ↔ `EitherPath` ↔ `TryPath` ↔ `ValidationPath`
- Converting to and from `IdPath`, `OptionalPath`, and `GenericPath`
- Lifting values into Path types with factory methods
- Terminal operations for extracting results
- Best practices for conversion at service boundaries
~~~

## Conversion Overview

The table lists every conversion from one Path type to another, by the Path you
start from. An argument supplies what the target needs and the source lacks.
That is the error for an empty value, the exception for a typed error, a
semigroup to accumulate errors, or the environment or starting state to run with. Where the
source is [deferred](capabilities.md#deferred) and the target is not, the
conversion runs the source at the call.

| From | To | Call | Note |
|------|----|------|------|
| `MaybePath` | `EitherPath` | `toEitherPath(error)` |  |
| `MaybePath` | `EitherPath` | `toEitherPath(() -> error)` | Builds the error only when empty |
| `MaybePath` | `TryPath` | `toTryPath(() -> exception)` |  |
| `MaybePath` | `ValidationPath` | `toValidationPath(error, semigroup)` |  |
| `MaybePath` | `ValidationPath` | `toValidationPathGet(() -> error, semigroup)` | Builds the error only when empty |
| `MaybePath` | `OptionalPath` | `toOptionalPath()` |  |
| `MaybePath` | `IdPath` | `toIdPath(() -> exception)` | Throws the exception at the call when empty |
| `MaybePath` | `IOPath` | `liftIO()` | An `IOPath` of the `Maybe` |
| `MaybePath` | `CompletableFuturePath` | `liftFuture()` | A completed future of the `Maybe` |
| `EitherPath` | `MaybePath` | `toMaybePath()` | Drops the error |
| `EitherPath` | `OptionalPath` | `toOptionalPath()` | Drops the error |
| `EitherPath` | `TryPath` | `toTryPath(error -> exception)` |  |
| `EitherPath` | `ValidationPath` | `toValidationPath(semigroup)` |  |
| `EitherPath` | `IOPath` | `liftIO()` | An `IOPath` of the `Either` |
| `EitherPath` | `CompletableFuturePath` | `liftFuture()` | A completed future of the `Either` |
| `TryPath` | `EitherPath` | `toEitherPath(exception -> error)` |  |
| `TryPath` | `ValidationPath` | `toValidationPath(exception -> error, semigroup)` |  |
| `TryPath` | `MaybePath` | `toMaybePath()` | Drops the exception |
| `TryPath` | `OptionalPath` | `toOptionalPath()` | Drops the exception |
| `ValidationPath` | `EitherPath` | `toEitherPath()` |  |
| `ValidationPath` | `TryPath` | `toTryPath(error -> exception)` |  |
| `ValidationPath` | `MaybePath` | `toMaybePath()` | Drops the errors |
| `ValidationPath` | `OptionalPath` | `toOptionalPath()` | Drops the errors |
| `EitherOrBothPath` | `EitherPath` | `toEitherPathDroppingWarnings()` | Drops the warnings: a success with warnings becomes a `Right` |
| `EitherOrBothPath` | `EitherPath` | `toEitherPathFailingOnWarnings()` | Fails on warnings: a success with warnings becomes a `Left` |
| `EitherOrBothPath` | `ValidationPath` | `toValidationPath()` | Drops the warnings |
| `EitherOrBothPath` | `TryPath` | `toTryPath(error -> exception)` | Drops the warnings |
| `EitherOrBothPath` | `MaybePath` | `toMaybePath()` | Drops the error and the warnings |
| `EitherOrBothPath` | `OptionalPath` | `toOptionalPath()` | Drops the error and the warnings |
| `OptionalPath` | `MaybePath` | `toMaybePath()` |  |
| `OptionalPath` | `EitherPath` | `toEitherPath(error)` |  |
| `OptionalPath` | `EitherPath` | `toEitherPath(() -> error)` | Builds the error only when empty |
| `OptionalPath` | `ValidationPath` | `toValidationPath(error, semigroup)` |  |
| `OptionalPath` | `ValidationPath` | `toValidationPathGet(() -> error, semigroup)` | Builds the error only when empty |
| `IdPath` | `MaybePath` | `toMaybePath()` |  |
| `IdPath` | `EitherPath` | `toEitherPath()` | Always a `Right` |
| `IOPath` | `TryPath` | `toTryPath()` | Runs the IO at the call |
| `VTaskPath` | `TryPath` | `toTryPath()` | Runs the task at the call |
| `VTaskPath` | `IOPath` | `toIOPath()` | Stays deferred |
| `VResultPath` | `EitherPath` | `toEitherPath()` | Runs the task at the call, blocking until it ends |
| `VResultPath` | `VTaskPath` | `toVTaskPath(error -> exception)` | Stays deferred |
| `CompletableFuturePath` | `TryPath` | `toTryPath()` | Waits for the future at the call |
| `CompletableFuturePath` | `EitherPath` | `toEitherPath()` | Waits for the future at the call; the error is the `Exception` |
| `CompletableFuturePath` | `MaybePath` | `toMaybePath()` | Waits for the future at the call, and drops a failure |
| `CompletableFuturePath` | `IOPath` | `toIOPath()` | Waits for the future when the IO runs |
| `LazyPath` | `TryPath` | `toTryPath()` | Forces the value at the call, holding a failure |
| `LazyPath` | `MaybePath` | `toMaybePath()` | Forces the value at the call, throwing a failure |
| `LazyPath` | `IdPath` | `toIdPath()` | Forces the value at the call, throwing a failure |
| `LazyPath` | `IOPath` | `toIOPath()` | Stays deferred |
| `ReaderPath` | `MaybePath` | `toMaybePath(environment)` | Runs the Reader at the call |
| `ReaderPath` | `IdPath` | `toIdPath(environment)` | Runs the Reader at the call |
| `ReaderPath` | `IOPath` | `toIOPath(environment)` | Stays deferred |
| `WithStatePath` | `MaybePath` | `toMaybePath(initialState)` | Runs it at the call and drops the final state |
| `WithStatePath` | `IdPath` | `toIdPath(initialState)` | Runs it at the call and drops the final state |
| `WithStatePath` | `IOPath` | `toIOPath(initialState)` | Stays deferred, and drops the final state |
| `WriterPath` | `MaybePath` | `toMaybePath()` | Drops the log |
| `WriterPath` | `EitherPath` | `toEitherPath()` | Drops the log |
| `WriterPath` | `IdPath` | `toIdPath()` | Drops the log |
| `WriterPath` | `IOPath` | `toIOPath()` | Drops the log |
| `ListPath` | `MaybePath` | `toMaybePath()` | Keeps the first element |
| `ListPath` | `StreamPath` | `toStreamPath()` |  |
| `ListPath` | `NonDetPath` | `toNonDetPath()` |  |
| `ListPath` | `IOPath` | `toIOPath()` | An `IOPath` of the list |
| `NonDetPath` | `MaybePath` | `toMaybePath()` | Keeps the first element |
| `NonDetPath` | `ListPath` | `toListPath()` |  |
| `NonDetPath` | `StreamPath` | `toStreamPath()` |  |
| `NonDetPath` | `IOPath` | `toIOPath()` | An `IOPath` of the list |
| `StreamPath` | `MaybePath` | `toMaybePath()` | Runs the stream to its first element at the call |
| `StreamPath` | `ListPath` | `toListPath()` | Runs the stream at the call |
| `StreamPath` | `NonDetPath` | `toNonDetPath()` | Runs the stream at the call |
| `StreamPath` | `IOPath` | `toIOPath()` | Stays deferred: an `IOPath` of the list |
| `VStreamPath` | `VTaskPath` | `toList()` | Stays deferred: a `VTaskPath` of the list |
| `VStreamPath` | `StreamPath` | `toStreamPath()` | Runs the stream at the call |
| `VStreamPath` | `ListPath` | `toListPath()` | Runs the stream at the call |
| `VStreamPath` | `NonDetPath` | `toNonDetPath()` | Runs the stream at the call |
| `TrampolinePath` | `IOPath` | `toIOPath()` | Stays deferred |
| `TrampolinePath` | `LazyPath` | `toLazyPath()` | Stays deferred |
| `GenericPath` | `MaybePath` | `toMaybePath(narrower)` | `narrower` reads the wrapped `Kind` as a `Maybe` |
| `GenericPath` | `EitherPath` | `toEitherPath(narrower)` | `narrower` reads the wrapped `Kind` as an `Either` |

`mapError` on a `MaybePath`, a `TryPath` or a `CompletableFuturePath` also
changes the Path type, as [Capability Interfaces](capabilities.md#recoverable-monaderror)
shows. `FreePath` and `FreeApPath` have no conversions: a program becomes a
`GenericPath` of the target monad when `foldMap` interprets it, as
[Effect Handlers](effect_handlers.md) shows.


---

## MaybePath Conversions

### MaybePath → EitherPath

Convert absence to a typed error:

<!-- verify -->
```java
MaybePath<User> maybeUser = Path.maybe(findUser(id));

// Provide error for Nothing case
EitherPath<String, User> withError =
    maybeUser.toEitherPath("User not found");

// With lazy error: the supplier runs only on the Nothing branch
EitherPath<UserError, User> withLazyError =
    maybeUser.toEitherPath(() -> new UserError("User " + id + " not found"));

// Mid-chain nothing downstream settles E: name it when the supplier builds a subtype
EitherPath<ServiceError, String> named =
    maybeUser.<ServiceError>toEitherPath(() -> new ServiceError.UserNotFound()).map(User::name);
```

~~~admonish tip title="Which of the two overloads runs"
A lambda, a method reference, or a variable whose type is a `Supplier` picks the deferred overload; every other argument picks the eager one. Reach for the deferred form when building the error is not free - it formats a message, reads a `MessageSource`, or captures a stack trace - because on the `Just` branch the supplier is never called. For a plain record the eager form reads better and costs nothing.

An error whose own type is a functional interface is unaffected, since it is not a `Supplier`. The one shape that needs a hand is such an error written *as a lambda*, which reads as a supplier and fails to infer; name the error type to reach the eager overload: `maybeUser.<MyError>toEitherPath(() -> "boom")`.

Neither overload takes a null error. A null value or a null supplier is rejected with a `NullPointerException` where the conversion is written, and so is a supplier that returns null when the path is empty. A bare `null` picks the deferred overload, so its message reads `errorSupplier must not be null`. Where no detail is needed, pass a real error such as `Unit.INSTANCE`.
~~~

This is useful when:
- An optional value becomes a required value
- You need to propagate error information downstream

<!-- verify -->
```java
// Service that returns Maybe internally but Either externally
public EitherPath<AppError, User> getUserOrError(String id) {
    return Path.maybe(userRepository.findById(id))
        .toEitherPath(() -> AppError.notFound(id));
}
```

### EitherPath → MaybePath

Discard error information:

<!-- verify -->
```java
EitherPath<String, User> eitherUser = Path.either(validateUser(input));

// Errors become Nothing
MaybePath<User> maybeUser = eitherUser.toMaybePath();
```

This is useful when:
- You only care about success/failure, not the error details
- Integrating with APIs that expect Maybe

---

## TryPath Conversions

### TryPath → EitherPath

Convert exceptions to typed errors:

<!-- verify -->
```java
TryPath<Config> tryConfig = Path.tryOf(() -> loadConfig());

// Keep the exception as the error type
EitherPath<Throwable, Config> withException =
    tryConfig.toEitherPath(ex -> ex);

// Transform exception to your error type
EitherPath<ConfigError, Config> withTypedError =
    tryConfig.toEitherPath(ex -> new ConfigError("Failed to load: " + ex.getMessage()));

// Describe the exception: unlike getMessage(), toString() is never null
EitherPath<String, Config> withMessage =
    tryConfig.toEitherPath(Throwable::toString);
```

The function must not return null: a `Left` always holds an error, so a null is refused with a `NullPointerException`. `Throwable::getMessage` returns null for an exception built without a message, so describe the exception another way.

### TryPath → MaybePath

Failures become Nothing:

<!-- verify -->
```java
TryPath<Integer> parsed = Path.tryOf(() -> Integer.parseInt(input));

// Failure → Nothing, Success → Just
MaybePath<Integer> maybeParsed = parsed.toMaybePath();

// Use case: optional parsing
MaybePath<Integer> port = Path.tryOf(() -> Integer.parseInt(config.get("port")))
    .toMaybePath()
    .orElse(() -> Path.just(8080));  // Default port
```

### EitherPath → TryPath

Wrap error as exception:

<!-- verify -->
```java
EitherPath<String, User> eitherUser = Path.either(validateUser(input));

// The error becomes whatever exception you name for it
TryPath<User> tryUser = eitherUser.toTryPath(RuntimeException::new);
```

---

## IOPath Conversions

### IOPath → TryPath

Execute the IO and capture the result:

<!-- verify -->
```java
IOPath<Data> ioData = Path.io(() -> fetchFromNetwork());

// Execute and capture in Try
TryPath<Data> tryData = ioData.toTryPath();
// The IO has been executed at this point!
```

~~~admonish warning title="IO Execution"
`toTryPath()` executes the IO immediately. The result is no longer deferred.
~~~

### IOPath Safe Execution

For explicit control over execution:

<!-- verify -->
```java
IOPath<Data> io = Path.io(() -> fetchData());

// Execute safely (captures exceptions)
Try<Data> result = io.runSafe();

// Then convert to path if needed
TryPath<Data> tryPath = Path.tryPath(result);
```

---

## ValidationPath Conversions

### EitherPath → ValidationPath

Convert to accumulating validation mode:

<!-- verify -->
```java
EitherPath<String, Integer> eitherValue = Path.right(42);

// Convert to ValidationPath. The Semigroup says how errors combine.
ValidationPath<String, Integer> validationValue =
    eitherValue.toValidationPath(Semigroups.string("; "));

// Now can use accumulating operations
ValidationPath<String, Integer> other = Path.valid(10, Semigroups.string("; "));
ValidationPath<String, Integer> combined =
    validationValue.zipWithAccum(other, Integer::sum);
```

### ValidationPath → EitherPath

Convert back to short-circuiting mode:

<!-- verify -->
```java
ValidationPath<List<String>, User> validated = validateUserPath(input);

// Convert to EitherPath for chaining
EitherPath<List<String>, User> either = validated.toEitherPath();

// Now can use via() for dependent operations
EitherPath<List<String>, Order> order = either
    .via(user -> Path.<List<String>, Order>right(createOrder(user)));
```

### MaybePath → ValidationPath

`toValidationPath` takes the error and the `Semigroup` that combines errors, and `toValidationPathGet` takes a supplier of the error instead. `OptionalPath` has both.

<!-- verify -->
```java
MaybePath<User> maybeUser = Path.maybe(findUser(id));
Semigroup<ServiceError> firstError = Semigroups.first();

// The error is built whichever way the Maybe went
ValidationPath<ServiceError, User> checked =
    maybeUser.toValidationPath(new ServiceError.UserNotFound(), firstError);

// Deferred: the supplier runs only on the Nothing branch
ValidationPath<ServiceError, User> deferred =
    maybeUser.toValidationPathGet(() -> new ServiceError.UserNotFound(), firstError);
```

A `Semigroup` typed to the parent, such as `firstError`, settles the error type, so a supplier that builds one subtype of a sealed error needs no type witness. The deferred form has its own name because, beside a `Semigroup`, a lambda could not tell the compiler which form was meant.

### TryPath → ValidationPath

Convert exceptions to validation errors:

<!-- verify -->
```java
TryPath<Config> tryConfig = Path.tryOf(() -> loadConfig());

// Transform exception to error type
ValidationPath<String, Config> validConfig =
    tryConfig.toValidationPath(
        ex -> "Config error: " + ex.getMessage(), Semigroups.string("; "));
```

### When to Convert

Convert `EitherPath` to `ValidationPath` when:

- You need to combine multiple independent validations
- You want to accumulate all errors, not just the first

Convert `ValidationPath` to `EitherPath` when:

- You need to chain dependent operations with `via`
- You want fail-fast behaviour for the next step

---

## IdPath Conversions

`IdPath` wraps pure values with no failure case. Conversions are straightforward:

### IdPath → MaybePath

<!-- verify -->
```java
IdPath<String> idValue = Path.id("hello");

// Always becomes Just (IdPath cannot fail)
MaybePath<String> maybe = idValue.toMaybePath();
// → Just("hello")
```

### MaybePath → IdPath

<!-- verify -->
```java
MaybePath<String> maybe = Path.just("hello");

// An IdPath always holds a value, so absence has to go somewhere: it throws
IdPath<String> id = maybe.toIdPath(() -> new NoSuchElementException("no user"));
// → Id("hello")
```

~~~admonish warning title="This is not a defaulting conversion"
`toIdPath` takes a `Supplier<? extends RuntimeException>`, not a fallback value. `IdPath` is the identity path and cannot represent absence, so a `Nothing` cannot be carried across and the supplier's exception is thrown instead. To *default* rather than throw, extract first: `Path.id(maybe.getOrElse("default"))`.
~~~

### IdPath Use Cases

`IdPath` is useful when:

- Working with generic code that expects a path type
- You have a pure value but need path operations (`map`, `via`)
- Testing monadic code with known values

---

## OptionalPath Conversions

`OptionalPath` bridges Java's `java.util.Optional` with the Path API.

### OptionalPath ↔ MaybePath

<!-- verify -->
```java
// From Optional
Optional<String> javaOpt = Optional.of("hello");
OptionalPath<String> optPath = Path.optional(javaOpt);

// To MaybePath
MaybePath<String> maybe = optPath.toMaybePath();

// From MaybePath
MaybePath<String> maybe2 = Path.just("world");
OptionalPath<String> optPath2 = maybe2.toOptionalPath();

// To Optional
Optional<String> javaOpt2 = optPath2.run();
```

### OptionalPath → EitherPath

<!-- verify -->
```java
OptionalPath<User> optUser = Path.optional(findUserOptional(id));

// Provide error for empty case
EitherPath<String, User> either = optUser.toEitherPath("User not found");

// Or defer building it to the empty branch
EitherPath<AppError, User> lazy = optUser.toEitherPath(() -> AppError.notFound(id));
```

### When to Use OptionalPath

Use `OptionalPath` when:

- Integrating with Java APIs that return `Optional`
- You want path operations on Optional values
- Bridging between Java stdlib and higher-kinded-j

---

## GenericPath Conversions

`GenericPath` wraps any `Kind<F, A>` with a `Monad` instance, providing an escape hatch for custom types.

### Creating GenericPath

<!-- verify -->
```java
// Wrap any Kind with its Monad instance
Kind<MaybeKind.Witness, String> maybeKind = MAYBE.widen(Maybe.just("hello"));
GenericPath<MaybeKind.Witness, String> generic = Path.generic(
    maybeKind,
    Instances.monadError(maybe())
);
```

### Using GenericPath

<!-- verify -->
```java
// All standard path operations work
GenericPath<MaybeKind.Witness, Integer> mapped = generic.map(String::length);

GenericPath<MaybeKind.Witness, String> chained = generic.via(s ->
    Path.generic(MAYBE.widen(Maybe.just(s.toUpperCase())), Instances.monadError(maybe()))
);

// Extract the underlying Kind
Kind<MaybeKind.Witness, String> underlying = generic.runKind();
```

### When to Use GenericPath

Use `GenericPath` when:

- Working with custom monad types not covered by specific Path types
- Writing generic code that works with any monad
- You need path operations for a third-party `Kind` type

~~~admonish note title="GenericPath Limitations"
`GenericPath` provides `Chainable` operations but recovery operations depend on the underlying monad supporting error handling.
~~~

---

## Lifting Values

### Lifting to MaybePath

<!-- verify -->
```java
// From a value
MaybePath<String> just = Path.just("hello");

// From Nothing
MaybePath<String> nothing = Path.nothing();

// From nullable
String nullable = possiblyNullValue();
MaybePath<String> maybe = Path.maybe(nullable);

// Conditional lifting
MaybePath<Integer> validated = value > 0
    ? Path.just(value)
    : Path.nothing();
```

### Lifting to EitherPath

<!-- verify -->
```java
// Success
EitherPath<AppError, Integer> success = Path.right(42);

// Failure
EitherPath<AppError, Integer> failure = Path.left(new AppError("failed"));

// Conditional lifting
EitherPath<String, Integer> validated = value > 0
    ? Path.right(value)
    : Path.left("Value must be positive");
```

### Lifting to TryPath

<!-- verify -->
```java
// Success
TryPath<Integer> success = Path.success(42);

// Failure
TryPath<Integer> failure = Path.failure(new RuntimeException("error"));

// From computation
TryPath<Config> config = Path.tryOf(() -> loadConfig());
```

### Lifting to IOPath

<!-- verify -->
```java
// Pure value (no side effects)
IOPath<Integer> pure = Path.ioPure(42);

// Deferred computation
IOPath<String> deferred = Path.io(() -> readFile());
```

### Lifting to ValidationPath

<!-- verify -->
```java
// Valid value
ValidationPath<String, Integer> valid = Path.valid(42, Semigroups.first());

// Invalid value
ValidationPath<String, Integer> invalid =
    Path.invalid("Must be positive", Semigroups.first());

// From existing Validated
Validated<String, User> validated = validatedUser(input);
ValidationPath<String, User> path = Path.validated(validated, Semigroups.first());
```

### Lifting to IdPath

<!-- verify -->
```java
// Wrap a pure value
IdPath<String> id = Path.id("hello");

// From existing Id
Id<Integer> idValue = Id.of(42);
IdPath<Integer> idPath = Path.idPath(idValue);
```

### Lifting to OptionalPath

<!-- verify -->
```java
// From Optional
OptionalPath<String> present = Path.optional(Optional.of("hello"));
OptionalPath<String> empty = Path.optional(Optional.empty());

// From nullable value
OptionalPath<String> fromNullable = Path.optional(Optional.ofNullable(possiblyNull));
```

### Lifting to GenericPath

<!-- verify -->
```java
// Wrap any Kind with its Monad
Kind<ListKind.Witness, Integer> listKind = LIST.widen(List.of(1, 2, 3));
GenericPath<ListKind.Witness, Integer> genericList = Path.generic(listKind, Instances.monadZero(list()));
```

---

## Terminal Operations

### MaybePath Extraction

<!-- verify -->
```java
MaybePath<String> path = Path.just("hello");

// Get underlying Maybe
Maybe<String> maybe = path.run();

// Get or default
String value = path.getOrElse("default");

// Get or compute default
String computed = path.getOrElseGet(() -> computeDefault());

// Check presence
boolean hasValue = path.run().isJust();
```

### EitherPath Extraction

<!-- verify -->
```java
EitherPath<String, Integer> path = Path.right(42);

// Get underlying Either
Either<String, Integer> either = path.run();

// Pattern match with fold
String result = either.fold(
    error -> "AppError: " + error,
    value -> "Value: " + value
);

// Get success (throws if Left)
Integer value = either.getRight();

// Get error (throws if Right)
String error = either.getLeft();

// Check state
boolean isSuccess = either.isRight();
```

### TryPath Extraction

<!-- verify -->
```java
TryPath<Integer> path = Path.success(42);

// Get underlying Try
Try<Integer> tryValue = path.run();

// Get or default
Integer value = path.getOrElse(-1);

// Get or compute
Integer computed = path.getOrElseGet(() -> computeIntDefault());

// Check state
boolean succeeded = tryValue.isSuccess();

// Handle both sides, failure first
String message = tryValue.fold(
    cause -> "AppError: " + cause.getMessage(),
    ok -> "Value: " + ok);
```

### IOPath Extraction

<!-- verify -->
```java
IOPath<String> path = Path.io(() -> readFile());

// Execute (may throw)
String result = path.unsafeRun();

// Execute safely
Try<String> captured = path.runSafe();

// Convert to Try for further composition
TryPath<String> tryPath = path.toTryPath();
```

### ValidationPath Extraction

<!-- verify -->
```java
ValidationPath<List<String>, User> path = validateUserPath(input);

// Get underlying Validated
Validated<List<String>, User> validated = path.run();

// Pattern match with fold
String result = validated.fold(
    errors -> "Errors: " + errors,
    user -> "Valid: " + user.name()
);

// Check state
boolean isValid = validated.isValid();
boolean isInvalid = validated.isInvalid();
```

### IdPath Extraction

<!-- verify -->
```java
IdPath<String> path = Path.id("hello");

// Get underlying Id
Id<String> id = path.run();

// Get the value (always succeeds)
String value = id.value();
// or
String direct = path.get();
```

### OptionalPath Extraction

<!-- verify -->
```java
OptionalPath<String> path = Path.optional(Optional.of("hello"));

// Get underlying Optional
Optional<String> opt = path.run();

// Get or default
String value = opt.orElse("default");

// Get or throw
String required = opt.orElseThrow(() -> new NoSuchElementException());
```

### GenericPath Extraction

<!-- verify -->
```java
GenericPath<MaybeKind.Witness, String> path = Path.generic(
    MAYBE.widen(maybeValue), Instances.monadError(maybe()));

// Get underlying Kind
Kind<MaybeKind.Witness, String> kind = path.runKind();

// Narrow to concrete type
Maybe<String> narrowed = MAYBE.narrow(kind);
```

---

## Conversion Chains

Real code often chains multiple conversions:

<!-- verify -->
```java
// Start with Maybe, end with Either with error handling
EitherPath<ServiceError, Order> processOrder(String userId, OrderInput input) {
    return Path.maybe(userRepository.findById(userId))         // MaybePath<User>
        .<ServiceError>toEitherPath(new ServiceError.UserNotFound())
        .via(user -> Path.tryOf(() -> validateOrder(input))    // Chain TryPath
            .<ServiceError>toEitherPath(ServiceError.ValidationFailed::new)
            .via(validated -> Path.either(createOrder(user, validated))));
}
```

---

## Best Practices

### Convert at Boundaries

Convert at service boundaries, not throughout:

<!-- verify -->
```java
// Good: Convert once at the boundary
public EitherPath<AppError, User> getUser(String id) {
    return Path.maybe(repository.findById(id))  // Internal Maybe
        .toEitherPath(AppError.notFound(id));      // Convert at boundary
}

// Avoid: Converting back and forth
public EitherPath<AppError, User> getUserTheLongWayRound(String id) {
    return Path.maybe(repository.findById(id))
        .toEitherPath(AppError.notFound(id))
        .toMaybePath()  // Why convert back?
        .toEitherPath(AppError.notFound(id)); // And forth again?
}
```

### Match Error Granularity

Choose the right error type for the layer:

<!-- verify -->
```java
// Repository: Maybe (absence is normal)
public Maybe<User> findById(String id) {
    return repository.findById(id);
}

// Service: Either with domain errors
public EitherPath<UserError, User> getUserById(String id) {
    return Path.maybe(repository.findById(id))
        .toEitherPath(UserError.NOT_FOUND);
}

// Controller: Either with HTTP-friendly errors
public EitherPath<HttpError, UserDto> getUser(String id) {
    return userService.getUserById(id)
        .mapError(this::toHttpError)
        .map(UserDto::from);
}
```

---

## Summary

### Error-Handling Path Conversions

| From | To | Method | Notes |
|------|-----|--------|-------|
| MaybePath | EitherPath | `toEitherPath(error)`, `toEitherPath(errorSupplier)` | Nothing → Left |
| EitherPath | MaybePath | `toMaybePath()` | Left → Nothing |
| TryPath | EitherPath | `toEitherPath(mapper)` | Exception → Left |
| TryPath | MaybePath | `toMaybePath()` | Failure → Nothing |
| EitherPath | TryPath | `toTryPath(errorToException)` | Left → the exception the function builds |
| IOPath | TryPath | `toTryPath()` | Executes the IO |

### Validation Path Conversions

| From | To | Method | Notes |
|------|-----|--------|-------|
| MaybePath | ValidationPath | `toValidationPath(error, semigroup)`, `toValidationPathGet(errorSupplier, semigroup)` | Nothing → Invalid |
| OptionalPath | ValidationPath | `toValidationPath(error, semigroup)`, `toValidationPathGet(errorSupplier, semigroup)` | Empty → Invalid |
| EitherPath | ValidationPath | `toValidationPath(semigroup)` | Preserves success/failure |
| ValidationPath | EitherPath | `toEitherPath()` | Preserves valid/invalid |
| TryPath | ValidationPath | `toValidationPath(mapper, semigroup)` | Exception → Invalid |

### Utility Path Conversions

| From | To | Method | Notes |
|------|-----|--------|-------|
| IdPath | MaybePath | `toMaybePath()` | Always Just |
| MaybePath | IdPath | `toIdPath(exceptionSupplier)` | Nothing → throws the supplied exception |
| OptionalPath | MaybePath | `toMaybePath()` | Empty → Nothing |
| MaybePath | OptionalPath | `toOptionalPath()` | Nothing → Empty |
| OptionalPath | EitherPath | `toEitherPath(error)`, `toEitherPath(errorSupplier)` | Empty → Left |
| Any Kind | GenericPath | `Path.generic(kind, monad)` | Universal wrapper |

Continue to [Patterns and Recipes](patterns.md) for real-world usage patterns.

~~~admonish tip title="See Also"
- [Natural Transformation](../functional/natural_transformation.md) - The concept behind converting between type constructors
~~~

---

**Previous:** [Reference](capabilities.md)
**Next:** [Common Compiler Errors](compiler_errors.md)
