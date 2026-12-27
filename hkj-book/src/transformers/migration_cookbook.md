# Migration Cookbook

Side-by-side translations from imperative Java and the Effect Path API into raw monad transformers. Use this page when you have a working solution in one form and need to express it as a transformer stack, typically because you need a different outer monad or because you are writing polymorphic library code.

~~~admonish info title="What You'll Learn"
- Recipes for moving from nested `thenCompose` chains to `EitherT`, `OptionalT`, and `MaybeT`
- How to migrate manual configuration threading to `ReaderT`
- How to migrate manual log threading to `WriterT`
- How to migrate manual state threading to `StateT`
- When the Effect Path API is the better destination and when the raw transformer is unavoidable
~~~

~~~admonish note title="Path First, Stack Later"
Most readers should migrate to the [Effect Path API](../effect/ch_intro.md) first. Most Path types carry one effect with no outer monad, so there are no witness types and no `Kind` widening. The [Effect Contexts](../effect/effect_contexts.md) wrap the transformers themselves. Reach for the raw transformer only when you need a different outer monad (`CompletableFuture`, custom) or when you are writing polymorphic code that names an MTL capability.
~~~

---

## Imperative to Transformer

### Recipe 1: Nested `thenCompose` with `Either`

**The problem:** an async pipeline whose steps can fail with typed domain errors. Without a transformer, every step needs a manual `Either.fold` to propagate the error.

**Before:**

<!-- verify -->
```java
CompletableFuture<Either<DomainError, Receipt>> processOrder(OrderData data) {
    return validateOrderFuture(data).thenCompose(eitherValidated ->
        eitherValidated.fold(
            error -> CompletableFuture.completedFuture(Either.left(error)),
            validated -> checkInventoryFuture(validated).thenCompose(eitherInventory ->
                eitherInventory.fold(
                    error -> CompletableFuture.completedFuture(Either.left(error)),
                    inventory -> processPaymentFuture(inventory)))));
}
```

**After (Effect Path API):**

<!-- verify -->
```java
EitherPath<DomainError, Receipt> processOrder(OrderData data) {
    return Path.either(validateOrder(data))
        .via(validated -> Path.either(checkInventory(validated)))
        .via(inventory -> Path.either(processPayment(inventory)));
}
```

**After (raw `EitherT`, when you must keep `CompletableFuture` as the outer monad):**

<!-- verify -->
```java
var eitherTMonad =
    Instances.<CompletableFutureKind.Witness, DomainError>eitherT(futureMonad);

var workflow = For.from(eitherTMonad, EitherT.fromKind(validateOrderAsync(data)))
    .from(validated -> EitherT.fromKind(checkInventoryAsync(validated)))
    // past the first binding, `from` sees the accumulated tuple; only `yield` unpacks it
    .from(t -> EitherT.fromKind(processPaymentAsync(t._2())))
    .yield((v, i, r) -> r);
```

**Why this works:** `EitherT` runs each `flatMap` inside the outer monad and routes on the inner `Either`. A `Left` short-circuits the rest of the comprehension; a `Right` feeds into the next step.

---

### Recipe 2: Nested `Optional` lookups

**The problem:** chained lookups where any step might return nothing. Manual nesting forces an `orElse(CompletableFuture.completedFuture(Optional.empty()))` at every level.

**Before:**

<!-- verify -->
```java
CompletableFuture<Optional<UserPreferences>> getPreferences(String userId) {
    return fetchUserFuture(userId).thenCompose(optUser ->
        optUser.map(user ->
            fetchProfileFuture(user.id()).thenCompose(optProfile ->
                optProfile.map(profile ->
                    fetchPrefsFuture(profile.userId())
                ).orElse(CompletableFuture.completedFuture(Optional.empty()))
            )
        ).orElse(CompletableFuture.completedFuture(Optional.empty())));
}
```

**After (Effect Path API):**

<!-- verify -->
```java
OptionalPath<UserPreferences> getPreferences(String userId) {
    return Path.optional(lookupUser(userId))
        .via(user -> Path.optional(lookupProfile(user.id())))
        .via(profile -> Path.optional(lookupPrefs(profile.userId())));
}
```

**After (raw `OptionalT`):**

<!-- verify -->
```java
var optionalTMonad = Instances.optionalT(futureMonad);

var prefsLookup = For.from(optionalTMonad, OptionalT.fromKind(fetchUserAsync(userId)))
    .from(user -> OptionalT.fromKind(fetchProfileAsync(user.id())))
    .from(t -> OptionalT.fromKind(fetchPrefsAsync(t._2().userId())))
    .yield((user, profile, prefs) -> prefs);
```

**Why this works:** an empty `Optional` short-circuits the rest of the chain. The transformer hides the per-step fallback wiring.

---

### Recipe 3: Threading configuration through every signature

**The problem:** every function in a chain needs the same `AppConfig`. The parameter clutters every signature and every call site.

**Before:**

<!-- verify -->
```java
CompletableFuture<ServiceData> fetchData(AppConfig config, String itemId) {
    return CompletableFuture.supplyAsync(() -> callApi(config.apiKey(), itemId));
}
CompletableFuture<ProcessedData> processData(AppConfig config, ServiceData data) {
    return CompletableFuture.supplyAsync(() -> transform(data, config));
}

CompletableFuture<ProcessedData> workflow(AppConfig config) {
    return fetchData(config, "item-123")
        .thenCompose(data -> processData(config, data));
}
```

**After (Effect Path API):**

<!-- verify -->
```java
ReaderPath<AppConfig, ProcessedData> workflow() {
    return Path.<AppConfig, ServiceData>asks(config -> callApi(config.apiKey(), "item-123"))
        .via(data -> Path.<AppConfig, ProcessedData>asks(config -> transform(data, config)));
}
```

**After (raw `ReaderT`, when you must combine the environment with `CompletableFuture`):**

<!-- verify -->
```java
var readerT =
    Instances.<CompletableFutureKind.Witness, AppConfig>readerT(futureMonad);

ReaderT<CompletableFutureKind.Witness, AppConfig, ServiceData>
    fetchDataRT(String itemId) {
  return ReaderT.of(config -> FUTURE.widen(
      CompletableFuture.supplyAsync(() -> callApi(config.apiKey(), itemId))));
}

ReaderT<CompletableFutureKind.Witness, AppConfig, ProcessedData>
    processDataRT(ServiceData data) {
  return ReaderT.reader(futureMonad, config -> transform(data, config));
}
```

**Why this works:** `ReaderT` wraps the function `R -> Kind<F, A>`. The environment threads through `flatMap` automatically, and you supply it once when you call `.run().apply(config)`.

---

### Recipe 4: Manual log threading

**The problem:** every step in a pipeline must record an audit entry. Without a transformer the log either lives as a mutable side channel (easy to forget) or threads through every signature alongside the value.

**Before:**

<!-- verify -->
```java
Pair<BigDecimal, List<String>> applyDiscount(BigDecimal price, List<String> log) {
    var newLog = new ArrayList<>(log);
    newLog.add("Applied 10% discount");
    return Pair.of(price.multiply(new BigDecimal("0.9")), newLog);
}

Pair<BigDecimal, List<String>> addShipping(BigDecimal price, List<String> log) {
    var newLog = new ArrayList<>(log);
    newLog.add("Added shipping");
    return Pair.of(price.add(new BigDecimal("5.00")), newLog);
}
```

**After (Effect Path API):**

<!-- verify -->
```java
WriterPath<List<AuditEntry>, BigDecimal> workflow(BigDecimal price) {
    return WriterPath.<List<AuditEntry>, BigDecimal>writer(
            price.multiply(new BigDecimal("0.9")),
            List.of(new AuditEntry("Applied 10% discount")),
            auditMonoid)
        .via(discounted -> WriterPath.writer(
            discounted.add(new BigDecimal("5.00")),
            List.of(new AuditEntry("Added shipping")),
            auditMonoid));
}
```

**After (raw `WriterT`):**

<!-- verify -->
```java
var listMonoid  = Monoids.list();
var writerMonad = Instances.writerT(Instances.monad(id()), listMonoid);

var workflow = For.from(writerMonad, writerMonad.tell(List.of("Applied 10% discount")))
    .from(_ -> writerMonad.of(new BigDecimal("90.00")))
    .from(p -> writerMonad.tell(List.of("Added shipping")))
    .yield((_, price, _) -> price.add(new BigDecimal("5.00")));
```

**Why this works:** the `Monoid` combines successive logs automatically; `flatMap` does the rest. No step can forget to thread the log forward.

---

### Recipe 5: Manual state threading

**The problem:** stateful operations where the state is also wrapped in another effect. Manual threading makes it easy to use stale state and easy to forget the optionality / error layer.

**Before:**

<!-- verify -->
```java
Optional<StateTuple<List<Integer>, Integer>> workflow(List<Integer> initial) {
    var afterPush1 = push(initial, 10);
    var afterPush2 = push(afterPush1.state(), 20);
    var pop1 = pop(afterPush2.state());
    if (pop1.isEmpty()) return Optional.empty();
    var pop2 = pop(pop1.get().state());
    if (pop2.isEmpty()) return Optional.empty();
    int sum = pop1.get().value() + pop2.get().value();
    return Optional.of(StateTuple.of(pop2.get().state(), sum));
}
```

**After (Effect Path API, when no other effect is required):**

<!-- verify -->
```java
WithStatePath<List<Integer>, Integer> workflow() {
    return WithStatePath.<List<Integer>>modify(s -> prepend(s, 10))
        .then(() -> WithStatePath.<List<Integer>>modify(s -> prepend(s, 20)))
        .then(() -> WithStatePath.<List<Integer>>get())
        .map(state -> state.get(0) + state.get(1));
}
```

**After (raw `StateT`, when state must combine with another effect):**

<!-- verify -->
```java
var stateTMonad =
    Instances.<List<Integer>, OptionalKind.Witness>stateT(Instances.monadError(optional()));

var workflow = For.from(stateTMonad, push(10))
    .from(_ -> push(20))
    .from(_ -> pop())
    .from(_ -> pop())
    .yield((_, _, p1, p2) -> p1 + p2);
```

**Why this works:** `StateT` threads the updated state into the next step automatically. The outer `Optional` short-circuits the whole computation when `pop` fails.

---

## From Effect Path API to Transformer

The Path types are the recommended starting point. You only drop down to a raw transformer when one of these signals applies:

- **No Path or context holds your combination.** `VResultPath` holds typed errors on a `VTask`, and `ErrorContext` holds them on an `IO`. `CompletableFuturePath` holds a future with no typed error. For an `Either` inside a `CompletableFuture`, or inside a third-party monad, the transformer gives you that choice.
- **You are writing a polymorphic library.** Code that names an MTL capability (`MonadReader`, `MonadState`, `MonadWriter`) works with any stack the caller provides. Path types are concrete and do not abstract over the outer monad.
- **You need to interoperate with `Kind<F, ...>` directly.** If a downstream API or type class instance already exposes `Kind`, the transformer's `Kind` form is the natural meeting point.

If none of these apply, stay with the Path type.

### Path-to-Transformer Translation Table

| Path Operation | Transformer Equivalent |
|----------------|------------------------|
| `Path.right(value)`              | `EitherT.right(monad, value)` |
| `Path.left(error)`               | `EitherT.left(monad, error)` |
| `Path.maybe(value)` (`Just`)     | `MaybeT.just(monad, value)` |
| `Path.maybe(value)` (`Nothing`)  | `MaybeT.nothing(monad)` |
| `Path.optional(opt)`             | `OptionalT.fromOptional(monad, opt)` |
| `Path.<R>ask()`                  | `ReaderT.ask(monad)` |
| `path.via(f)`                    | `monad.flatMap(f, kind)` (typically inside `For`) |
| `path.map(f)`                    | `monad.map(f, kind)` |
| `path.recoverWith(f)`            | `monad.handleErrorWith(kind, f)` |
| `WithStatePath.modify(f)`        | `StateT.create(s -> ...)` |
| `WriterPath.writer(v, w, mon)`   | `WriterT.writer(monad, v, w)` |

---

## Migration Decision Tree

```
                   ┌────────────────────────────────────┐
                   │  Does one Path, or one context,    │
                   │  hold every effect you need?       │
                   └──────────┬─────────────────────────┘
                              │
                  ┌───────────┴───────────┐
                  │                       │
                 Yes                      No
                  │                       │
                  ▼                       ▼
           Use the Path or       ┌────────────────────────┐
           context directly.     │  Are you writing       │
                                 │  polymorphic library   │
                                 │  code?                 │
                                 └──────────┬─────────────┘
                                            │
                                ┌───────────┴───────────┐
                                │                       │
                               Yes                      No
                                │                       │
                                ▼                       ▼
                         Use the matching        Use the raw
                         MTL capability          transformer with
                         (MonadReader, ...).     For comprehension.
```

---

~~~admonish tip title="See Also"
- [Quickstart](quickstart.md) - three runnable examples in 150 lines
- [Stack Archetypes](archetypes.md) - named patterns for common composition problems
- [Coming from try/catch, Optional and CompletableFuture](../effect/migration_cookbook.md) - imperative-to-Path migrations (read this first)
- [MTL Capabilities](mtl_capabilities.md) - when to write polymorphic code instead of using a concrete transformer
~~~

---

**Previous:** [Transformers at a Glance](transformers_at_a_glance.md)
**Next:** [Stack Archetypes](archetypes.md)
