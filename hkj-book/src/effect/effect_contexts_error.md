# ErrorContext: Typed Errors in Effectful Code

> *"You wont never get the whole thing its too big in the nite of your head ther aint room."*
>
> — Russell Hoban, *Riddley Walker*

API calls fail. Database queries timeout. Files go missing. The "whole thing" of what can go wrong in effectful code is indeed too big to hold in your head at once. But you can give those failures *names*: typed errors that the compiler understands and your code can reason about. `ErrorContext` captures both the deferred nature of IO and the typed-error semantics of `Either` in a single, composable abstraction.

~~~admonish info title="What You'll Learn"
- Creating ErrorContexts that catch exceptions and map them to typed errors
- Chaining dependent computations with `via()` and `flatMap()`
- Recovering from errors with `recover()`, `recoverWith()`, and `orElse()`
- Transforming error types with `mapError()`
- Executing contexts with `runIO()`, `runIOOrThrow()`, and `runIOOrElse()`
~~~

~~~admonish note title="Not the error envelope's context"
This `ErrorContext` is an effect type: a deferred IO computation with typed-error semantics. It is distinct from the *typed context* an error value carries under [`@GenerateErrorEnvelope`](../mapping/merge_envelopes.md#generating-error-envelopes-generateerrorenvelope), which is diagnostic metadata (records-as-schema), not a way of running effects.
~~~

---

## The Problem

Traditional Java error handling fragments across styles:

<!-- verify -->
```java
// Style 1: Checked exceptions
public User loadUser(String id) throws UserNotFoundException {
    return userService.fetch(id);
}

// Style 2: Unchecked exceptions
public Order placeOrder(Cart cart) {
    return new Order(cart.id());  // might throw RuntimeException
}

// Style 3: Optional returns
public Optional<Profile> getProfile(User user) {
    return Optional.of(new Profile(user.profileId()));
}

// Style 4: Custom result types
public Result<ValidationError, Order> validateOrder(OrderRequest req) {
    return Result.ok(new Order("o-1"));
}
```

Composing across these styles requires constant translation. Each boundary demands explicit handling, cluttering your code with conversion logic.

---

## The Solution

`ErrorContext` unifies error handling for IO-based operations. Exceptions become typed errors. Optionality can be converted to errors. All computations compose through the same operations:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, OrderError, Order> orderPipeline =
    ErrorContext.<OrderError, User>io(
        () -> userService.fetch(userId),           // May throw
        OrderError::fromException)
    .via(user -> ErrorContext.io(
        () -> orderService.validate(user, request),
        OrderError::fromException))
    .via(validated -> ErrorContext.io(
        () -> orderService.create(validated),
        OrderError::fromException))
    .recover(error -> Order.placeholder(error.message()));
```

One unified API. One error type. The compiler tracks what can fail.

---

## Creating ErrorContexts

### From Throwing Computations

The most common factory method catches exceptions and maps them to your error type:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, User> user = ErrorContext.io(
    () -> parseUser(httpClient.get("/users/" + id).body()),  // May throw
    ApiError::fromException                                  // Throwable → ApiError
);
```

The computation is *deferred*; nothing executes until you call `runIO()`. Exceptions thrown during execution are caught and converted to the error type. An interrupt passes through, as [An interrupt is a stop](../monads/vtask_monad.md#an-interrupt-is-a-stop) explains.

### From Either-Returning Computations

When your code already returns `Either`:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ValidationError, Order> validated = ErrorContext.ioEither(
    () -> validator.validate(request)   // Returns Either<ValidationError, Order>
);
```

### Pure Values

For successful or failed values you already have:

<!-- verify -->
```java
// Known success
ErrorContext<IOKind.Witness, String, Integer> success = ErrorContext.success(42);

// Known failure
ErrorContext<IOKind.Witness, String, Integer> failure = ErrorContext.failure("Not found");

// From an existing Either
Either<ApiError, User> either = lookupUser(id);
ErrorContext<IOKind.Witness, ApiError, User> ctx = ErrorContext.fromEither(either);
```

---

## Transforming Values

### map: Transform the Success Value

`map` transforms the value inside a successful context:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, String> greeting = ErrorContext.success("world");

ErrorContext<IOKind.Witness, String, String> result = greeting.map(s -> "Hello, " + s);
// Success("Hello, world")

ErrorContext<IOKind.Witness, String, String> failed = ErrorContext.failure("oops");
ErrorContext<IOKind.Witness, String, String> stillFailed = failed.map(s -> "Hello, " + s);
// Failure("oops") -- map doesn't run on failures
```

The function only executes if the context is successful. Failures pass through unchanged.

---

## Chaining Computations

### via: Chain Dependent Operations

`via` is the workhorse for sequencing operations where each step depends on the previous:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, DbError, Invoice> invoice =
    ErrorContext.<DbError, Customer>io(
        () -> customerRepo.find(customerId),
        DbError::fromException)
    .via(customer -> ErrorContext.io(
        () -> orderRepo.findByCustomer(customer.id()),
        DbError::fromException))
    .via(orders -> ErrorContext.io(
        () -> invoiceService.generate(orders),
        DbError::fromException));
```

Each step receives the previous result. If any step fails, subsequent steps are skipped; the failure propagates to the end.

### flatMap: Another Name for via

`flatMap` is another name for `via`, for readers who know the monad vocabulary:

<!-- verify -->
```java
// Using flatMap instead of via
ErrorContext<IOKind.Witness, ApiError, Profile> profile =
    fetchUser(userId)
        .flatMap(user -> fetchProfile(user.profileId()))
        .flatMap(prof -> enrichProfile(prof));
```

The two are one method, so choose based on readability. Both short-circuit on failure, and javac checks their steps the same way.

### then: Sequence Without Using the Value

When you need to sequence but don't care about the previous value:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, Unit> workflow =
    ErrorContext.<String, Unit>success(Unit.INSTANCE)
        .then(() -> logAction("Starting"))
        .then(() -> performAction())
        .then(() -> logAction("Completed"));
```

### What a Step May Return {#what-a-step-may-return}

javac checks each step of `via`, `flatMap` and `then`. A step must be an `ErrorContext` over the same effect. It may fail with the chain's error type or a subtype of it. So a helper typed on one variant of a sealed error chains as it is:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, LookupError, Profile> lookedUp =
    ErrorContext.<LookupError, String>success(userId)
        .via(id -> findUser(id))              // fails with UserMissing
        .via(user -> loadProfile(user));      // fails with any LookupError
```

A chain's error type is its first context's, which is why that chain starts on `LookupError`. A chain started by `findUser(id)` stays on `UserMissing`, so it refuses `loadProfile`. Widen such a chain before its first step:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, LookupError, Profile> widened =
    findUser(userId)
        .<LookupError>mapError(e -> e)
        .via(user -> loadProfile(user));
```

A step with another error type does not compile. Here `fetchFromCache` fails with a `String`, in a chain whose error is `ApiError`:

<!-- verify:rejects "ApiError,B>" -->
```java
ErrorContext<IOKind.Witness, ApiError, User> cached =
    fetchUser(userId)
        .via(user -> fetchFromCache(user.id()));
```

javac reports the step's type and the type the chain needs:

```text
error: incompatible types: cannot infer type-variable(s) B
    (argument mismatch; bad return type in lambda expression
      ErrorContext<Witness,String,User> cannot be converted to ErrorContext<Witness,? extends ApiError,B>)
```

Map the step's error to the chain's with [`mapError`](#maperror-change-the-error-type) before returning it:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, User> cached =
    fetchUser(userId)
        .via(user -> fetchFromCache(user.id())
            .mapError(message -> new ApiError(404, message)));
```

Convert an `OptionalContext` step with `toErrorContext`, giving it the error an empty result fails with:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, User> known =
    ErrorContext.<ApiError, String>success(userId)
        .via(id -> findCachedUser(id).toErrorContext(new ApiError(404, "no user")));
```

A step that calls a method on a factory's result names the error type. javac infers it from the chain only when the factory call is the whole step:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, Integer> idLength =
    fetchUser(userId)
        .via(user -> ErrorContext.<ApiError, String>success(user.id()).map(String::length));
```

[`recoverWith`](#recoverwith-provide-a-fallback-computation) and [`orElse`](#orelse-alternative-without-inspecting-error) follow the same rule for the fallback they return.

---

## Recovering from Errors

### recover: Provide a Fallback Value

`recover` catches errors and produces a fallback value:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, Config> config =
    ErrorContext.<String, Config>io(
        () -> loadConfigFromServer(),
        Throwable::toString)
    .recover(error -> {
        log.warn("Using defaults: {}", error);
        return Config.defaults();
    });
```

If the original computation fails, the recovery function runs. If it succeeds, recovery is never invoked.

### recoverWith: Provide a Fallback Computation

When recovery itself might fail:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, Data> data =
    ErrorContext.<ApiError, Data>io(
        () -> primaryService.fetch(),
        ApiError::fromException)
    .recoverWith(error -> ErrorContext.io(
        () -> backupService.fetch(),
        ApiError::fromException));
```

The fallback is another `ErrorContext`. This enables fallback chains that can themselves fail.

### orElse: Alternative Without Inspecting Error

When you don't need the error details:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, User> user =
    fetchFromCache(userId)
        .orElse(() -> fetchFromDatabase(userId))
        .orElse(() -> ErrorContext.success(User.anonymous()));
```

---

## Transforming Errors

### mapError: Change the Error Type

`mapError` transforms the error without affecting success values:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, User> lowLevel = ErrorContext.failure("connection refused");

ErrorContext<IOKind.Witness, ApiError, User> highLevel =
    lowLevel.mapError(msg -> new ApiError(500, msg));
```

This is essential when composing code from different modules that use different error types.

---

## Execution

### runIO: Get an IOPath

`runIO()` extracts an `IOPath<Either<E, A>>` for deferred execution:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, ApiError, User> ctx = userContext;

// Get the IOPath (nothing runs yet)
IOPath<Either<ApiError, User>> ioPath = ctx.runIO();

// Execute when ready
Either<ApiError, User> result = ioPath.unsafeRun();
```

### runIOOrThrow: Success or Exception

For cases where failure should throw:

<!-- verify -->
```java
try {
    User user = userContext.runIOOrThrow();
    // Use the user
} catch (RuntimeException e) {
    // The error was wrapped: e.getMessage() contains error.toString()
}
```

### runIOOrElse: Success or Default

For cases where failure should use a default:

<!-- verify -->
```java
User user = userContext.runIOOrElse(User.guest());
```

### runIOOrElseGet: Success or Computed Default

When the default depends on the error:

<!-- verify -->
```java
User user = userContext.runIOOrElseGet(error -> {
    log.error("Failed with: {}", error);
    return User.guest();
});
```

---

## Real-World Patterns

### API Client with Error Handling

<!-- verify -->
```java
public class UserClient {
    private final HttpClient httpClient = new HttpClient();

    public ErrorContext<IOKind.Witness, ApiError, User> fetchUser(String id) {
        return ErrorContext.<ApiError, User>io(
            () -> {
                HttpResponse response = httpClient.get("/users/" + id);
                if (response.status() == 404) {
                    throw new NotFoundException("User not found: " + id);
                }
                return parseUser(response.body());
            },
            ApiError::fromException);
    }

    private User parseUser(String body) {
        return new User("u-1", "p-1");
    }

    private Profile parseProfile(String body) {
        return new Profile("p-1");
    }

    public ErrorContext<IOKind.Witness, ApiError, Profile> fetchProfile(User user) {
        return ErrorContext.<ApiError, Profile>io(
            () -> {
                HttpResponse response = httpClient.get("/profiles/" + user.profileId());
                return parseProfile(response.body());
            },
            ApiError::fromException);
    }
}

// Usage
ErrorContext<IOKind.Witness, ApiError, Profile> profile =
    client.fetchUser(userId)
        .via(client::fetchProfile)
        .recover(error -> Profile.empty());
```

### Multi-Step Transaction

<!-- verify -->
```java
public ErrorContext<IOKind.Witness, OrderError, Order> processOrder(OrderRequest request) {
    return validateRequest(request)
        .via(this::checkInventory)
        .via(this::reserveItems)
        .via(this::chargePayment)
        .via(this::createOrder)
        .recoverWith(error -> {
            // Compensating action
            return rollbackReservations()
                .then(() -> ErrorContext.failure(error));
        });
}
```

### Layered Error Types

<!-- verify -->
```java
// Low-level: database errors
ErrorContext<IOKind.Witness, DbError, User> dbUser =
    ErrorContext.io(() -> db.query("SELECT ..."), DbError::fromSql);

// Mid-level: repository errors
ErrorContext<IOKind.Witness, RepoError, User> repoUser =
    dbUser.mapError(RepoError::fromDbError);

// High-level: API errors
ErrorContext<IOKind.Witness, ApiError, User> apiUser =
    repoUser.mapError(ApiError::fromRepoError);
```

---

## Escape Hatch

When you need the raw transformer:

<!-- verify -->
```java
ErrorContext<IOKind.Witness, String, Integer> ctx = ErrorContext.success(42);

EitherT<IOKind.Witness, String, Integer> transformer = ctx.toEitherT();

// Now you have full EitherT capabilities
```

---

## Summary

| Operation | Purpose | Short-circuits on error? |
|-----------|---------|--------------------------|
| `io(supplier, errorMapper)` | Create from throwing computation | N/A |
| `success(value)` | Create successful context | N/A |
| `failure(error)` | Create failed context | N/A |
| `map(f)` | Transform success value | Yes |
| `via(f)` | Chain dependent computation | Yes |
| `recover(f)` | Provide fallback value | No |
| `recoverWith(f)` | Provide fallback computation | No |
| `mapError(f)` | Transform error type | No |
| `runIO()` | Extract IOPath for execution | N/A |

`ErrorContext` brings order to effectful error handling. Exceptions become data. Failures propagate predictably. Recovery is explicit. The shapes in the night become visible.

~~~admonish tip title="See Also"
- [EitherT Transformer](../transformers/eithert_transformer.md) - The underlying transformer
- [Either Monad](../monads/either_monad.md) - The Either type
- [MonadError](../functional/monad_error.md) - The type class powering recovery
~~~

---

**Previous:** [Effect Contexts](effect_contexts.md)
**Next:** [Optional Contexts](effect_contexts_optional.md)
