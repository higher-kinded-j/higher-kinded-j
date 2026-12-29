# Migration Recipes: Imperative Java -> Effect Paths

Quick-lookup reference for converting common imperative Java patterns to Higher-Kinded-J Effect Paths.

**Decision table:**

| Imperative Pattern | Target Path | Key Benefit |
|--------------------|-------------|-------------|
| `try/catch` | `TryPath` | Composable error recovery, no control-flow jumps |
| `Optional.flatMap` chains | `MaybePath` | Uniform vocabulary, easy upgrade to typed errors |
| Nested `if (x != null)` | `MaybePath` | Flat chain, auto short-circuit on null |
| `CompletableFuture.thenCompose` | `CompletableFuturePath`, or `ForPath` over `VTaskPath` when a step needs earlier answers | Recovery is given the exception itself; steps stay level |
| Manual `List<String> errors` | `ValidationPath` with `Path.fields()` | Every error is kept, under its field |
| Nested record reconstruction | `FocusPath` | Declarative path, immune to field additions |
| `if (!ok) return Either.left(...)` guards | `EitherPath` + `ensure` | One step per check, the value flows through unchanged |

---

## Recipe 1: try/catch -> TryPath

**Pattern replaced:** Exception handling interleaved with business logic.

### Before
<!-- verify -->
```java
String result;
try {
    String raw = readFile(path);
    result = transform(raw);
} catch (IOException e) {
    log.warn("Read failed", e);
    result = DEFAULT_VALUE;
}
```

### After
<!-- verify -->
```java
TryPath<String> read(String path) {
    return Path.tryPath(Try.attempt(() -> readFile(path)))
        .map(this::transform)
        .recoverWith(e -> {
            if (e instanceof IOException) {
                log.warn("Read failed", e);
                return Path.success(DEFAULT_VALUE);
            }
            return Path.failure(e);     // anything else is a bug, so it stays a failure
        });
}
```

`Path.tryOf(() -> ...)` takes a plain `Supplier`, so it can only wrap a computation that throws
*unchecked*. `readFile` throws `IOException`, so it goes through `Try.attempt`, which takes a
checked supplier; `Path.tryPath` lifts the resulting `Try` onto the railway. To leave the call until
the path is run, use `Path.ioCallable(() -> readFile(path))`.

**`recover` is wider than the `catch` it replaces.** The Before catches an `IOException` and lets a
bug in `transform` through. `recover(e -> DEFAULT_VALUE)` and `getOrElse(DEFAULT_VALUE)` answer for
every exception, so either would hide that bug. Use them only where any failure at all deserves the
default. To take the value out and still throw on a bug, use `run().fold(...)` with a failure branch
that throws. A null from `transform` is a failure here too, where the Before gives null back.

**Gain:** The failure is a value, so a caller can add a step or another fallback with no second `try`.
A `try` that nobody builds on can stay as it is.

---

## Recipe 2: Optional Chains -> MaybePath

**Pattern replaced:** `Optional.flatMap` chains that lack uniform composition vocabulary.

### Before
<!-- verify -->
```java
String city = findUser(id)
    .flatMap(user -> findAddress(user))
    .map(Address::city)
    .orElse("Unknown");
```

### After
<!-- verify -->
```java
String city = Path.maybe(findUser(id))
    .via(user -> Path.maybe(findAddress(user)))
    .map(Address::city)
    .getOrElse("Unknown");
```

`Path.maybe` takes the `Optional` itself: an empty one becomes `Nothing`. It also takes a `Maybe` or
a plain nullable value.

**Gain:** Little for a chain this short: `via` is `Optional.flatMap` under the name every Path uses. The gain comes when a caller asks which value was missing, since each step can then name its own error:

<!-- verify -->
```java
// MaybePath -> EitherPath upgrade
Path.maybe(findUser(id))
    .<AppError>toEitherPath(new AppError.UserNotFound(id))  // the chain's error type is AppError
    .via(user -> Path.maybe(findAddress(user))
        .toEitherPath(new AppError.NoAddress(user.id())))
    .map(Address::city)
    .run();
```

From there on a null is a fault, not an absence: a null `city` throws a `NullPointerException` here,
where the `MaybePath` gave "Unknown". A field that may be null needs a step and an error of its own.

---

## Recipe 3: Nested Null Checks -> MaybePath

**Pattern replaced:** Deeply nested `if (x != null)` pyramids for defensive navigation.

### Before
<!-- verify -->
```java
String postcodeOf(String id) {
    String postcode = null;
    Order order = findOrder(id);
    if (order != null) {
        Customer c = order.customer();
        if (c != null) {
            Address a = c.shippingAddress();
            if (a != null) postcode = a.postcode();
        }
    }
    return postcode != null ? postcode : "N/A";
}
```

### After
<!-- verify -->
```java
String postcode = Path.maybe(findOrder(id))
    .map(Order::customer)
    .map(Customer::shippingAddress)
    .map(Address::postcode)
    .getOrElse("N/A");
```

**Gain:** Nested `if` pyramid collapses to flat chain. Any step returning `null` short-circuits to `Nothing` automatically. No explicit null checks needed.

**Note:** `Path.maybe(value)` turns a null into `Nothing`, and so do `map` on a `MaybePath` and on an `OptionalPath`. A `GenericPath` does as its monad does. On any other path, a `map` whose function returns null throws a `NullPointerException`, or fails with one.

---

## Recipe 4: CompletableFuture Nesting -> CompletableFuturePath or ForPath

**Pattern replaced:** `thenCompose`/`thenApply` nesting with awkward error handling.

### One future after another: `CompletableFuturePath`

Before:
<!-- verify -->
```java
CompletableFuture<Money> total =
    userService.findUser(userId)
        .thenCompose(user -> inventoryService.checkStock(user.cartItems())
            .exceptionally(thrown -> Stock.none()))
        .thenApply(Stock::total);
```

After:
<!-- verify -->
```java
CompletableFuturePath<Money> total =
    Path.future(userService.findUser(userId))
        .via(user -> Path.future(inventoryService.checkStock(user.cartItems()))
            .recover(thrown -> Stock.none()))
        .map(Stock::total);
```

`recover` is given the exception itself, where `exceptionally` is often given a `CompletionException`
wrapped round it. `run()` gives the `CompletableFuture` back.

**Put `recover` on the one step it answers for.** At the end of a chain it turns every failure into a
success, a refused payment included. When the caller must know what failed, end the chain with
`mapError`, which gives a `VResultPath` that fails with an error type of your own.

### A step that needs two earlier answers: `ForPath` over `VTaskPath`

A `CompletableFuturePath` nests here exactly as `thenCompose` does. `ForPath` keeps every earlier
answer in reach, so the steps stay level. It takes no `CompletableFuturePath`, so a `VTaskPath` waits
for each future.

Before:
<!-- verify -->
```java
CompletableFuture<OrderConfirmation> result =
    userService.findUser(userId)
        .thenCompose(user -> inventoryService.checkStock(user.cartItems())
            .thenCompose(stock -> paymentService.charge(user, stock.total())
                .thenApply(receipt ->
                    new OrderConfirmation(user, stock, receipt))));
```

After:
<!-- verify -->
```java
VTaskPath<OrderConfirmation> confirm(String userId) {
    return ForPath.from(waitFor(() -> userService.findUser(userId)))
        .from(user -> waitFor(() -> inventoryService.checkStock(user.cartItems())))
        .from(t -> waitFor(() -> paymentService.charge(t._1(), t._2().total())))
        .yield(OrderConfirmation::new);
}

// get() can be interrupted, so a timeout on the path ends on time; join() cannot
static <A> VTaskPath<A> waitFor(Supplier<CompletableFuture<A>> call) {
    return Path.vtask(() -> {
        try {
            return call.get().get();
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof Exception thrown ? thrown : failed;
        }
    });
}
```

Run it with `confirm(userId).runAsync()`, which waits on a virtual thread and gives a future back.

**A future has started; a `VTaskPath` has not.** A method that returns a future has already begun its
work. A `VTaskPath` does nothing until it is run, and does it again on each run. A `withTimeout` on it
ends the wait, not the call behind the future, so never retry a payment that timed out unless it
carries an idempotency key.

A path refuses a null answer: a future that completes with null is a failure on the path, and
`recover` answers for it. A `CompletableFuture<Void>` completes with null, so map it first:
`future.thenApply(done -> Unit.INSTANCE)`.

### Parallel independent fetches
<!-- verify -->
```java
CompletableFuturePath<Dashboard> dashboard =
    Path.future(fetchMetrics())
        .parZipWith(Path.future(fetchAlerts()), Dashboard::new);
```

Both fetches run concurrently; result available when both complete.

---

## Recipe 5: Manual Error Accumulation -> ValidationPath

**Pattern replaced:** Manual `List<String> errors` collection with imperative if-checks.

### Before
<!-- verify -->
```java
Registration register(String name, String email, int age) {
    List<String> errors = new ArrayList<>();
    if (name == null || name.length() < 2)
        errors.add("Name must be >= 2 chars");
    if (email == null || !email.contains("@"))
        errors.add("Invalid email");
    if (age < 0 || age > 150)
        errors.add("Age out of range");
    if (!errors.isEmpty())
        throw new IllegalArgumentException(String.join("; ", errors));
    return new Registration(name, email, age);
}
```

### After
<!-- verify -->
```java
ValidationPath<NonEmptyList<FieldError>, Registration> register(String name, String email, int age) {
    return Path.fields()
        .field("name", check(name, name != null && name.length() >= 2, "must be >= 2 chars"))
        .field("email", check(email, email != null && email.contains("@"), "is not an email address"))
        .field("age", check(age, age >= 0 && age <= 150, "is out of range"))
        .apply(Registration::new);
}

static <A> ValidationPath<NonEmptyList<FieldError>, A> check(A value, boolean ok, String message) {
    return ok ? Path.validNel(value) : Path.invalidNel(FieldError.of(message));
}
```

**Gain:** Every check runs, and every error is kept under its field, as `email: is not an email
address`. The `Registration` is built only when all of them have passed. `Path.fields()` takes up to
16 fields. For errors that need no field, `Path.validNel`, `Path.invalidNel` and `zipWith3Accum` do
the same with an error type of your own.

### Switch to short-circuit after validation
<!-- verify -->
```java
EitherPath<NonEmptyList<FieldError>, Receipt> receipt =
    registration.toEitherPath()
        .via(reg -> processRegistration(reg));
```

---

## Recipe 6: Deeply Nested Record Updates -> FocusPath

**Pattern replaced:** Manual reconstruction of every intermediate record for a deeply nested field update.

### Before
<!-- verify -->
```java
Order updatePostcode(Order order, String newPostcode) {
    Address old = order.customer().shippingAddress();
    Address newAddr = new Address(old.street(), old.city(),
        newPostcode, old.country());
    Customer newCust = new Customer(order.customer().id(),
        order.customer().name(), newAddr);
    return new Order(order.id(), newCust, order.items(), order.status());
}
```

### After
<!-- verify -->
```java
// @GenerateFocus on Order, Customer and Address generates OrderFocus and its paths
Order updatePostcode(Order order, String newPostcode) {
    return OrderFocus.customer().shippingAddress().postcode().set(newPostcode, order);
}
```

**Gain:** The path names the field, and rebuilds the records round it. Adding fields to `Address` requires zero changes here. Fully type-safe.

`set` takes the **new value first, the source second** (`set(a, s)`), matching `modify(f, s)`.

### Combining a FocusPath with an Effect Path
<!-- verify -->
```java
EitherPath<AppError, Order> result =
    Path.<AppError, Order>right(order)
        .via(curr -> validatePostcode(curr.customer().shippingAddress().postcode())
            .map(valid -> updatePostcode(curr, valid)));
```

---

## Recipe 7: Guard Clauses -> EitherPath.ensure

**Pattern replaced:** A run of `if (!ok) return Either.left(...)` checks on one value, or a `via` step that only checks its value and hands it back unchanged.

### Before
<!-- verify -->
```java
Either<String, Integer> checkQuantity(int quantity) {
    if (quantity <= 0) {
        return Either.left("quantity must be positive, was " + quantity);
    }
    if (quantity > 100) {
        return Either.left("at most 100 per order, was " + quantity);
    }
    return Either.right(quantity);
}
```

### After
<!-- verify -->
```java
EitherPath<String, Integer> checkQuantity(int quantity) {
    return Path.<String, Integer>right(quantity)
        .ensure(n -> n > 0, n -> "quantity must be positive, was " + n)
        .ensure(n -> n <= 100, n -> "at most 100 per order, was " + n);
}
```

**Gain:** Each check is one step, and the value flows through unchanged. The first check that fails becomes the error, and the checks after it never run. `onFail` receives the failing value, so the message can name it.

Use `ensure` when the first failed check should stop the chain. When every failure should be reported, use Recipe 5's `ValidationPath` instead.

---

## Key Rules

- `map` = your function returns a plain value (`A -> B`)
- `via` = your function returns a Path (`A -> Path<B>`)
- `peek` = observe without changing (logging, metrics)
- `recover` = answer for every failure the path carries with a value; `recoverWith` = answer for the ones you choose
- `ensure` = keep a success only if it passes a check, otherwise switch to the error track
- `mapError` = transform error type (for unifying error types across `via` boundaries)
- Convert between Path types at a boundary, once. SKILL.md's "Type Conversions" has the table
