# ForPath: For-Comprehensions with Effect Paths

> *"Though this be madness, yet there is method in't."*
>
> — William Shakespeare, *Hamlet*

And so it is with for-comprehensions: what appears to be arcane syntax hides a
deeply methodical approach to composing sequential operations.

~~~admonish info title="What You'll Learn"
- How ForPath bridges the For comprehension system and the Effect Path API
- Creating comprehensions directly with Path types (no manual `Kind` extraction)
- Using generators (`.from()`), bindings (`.let()`), guards (`.when()`), and projections (`.yield()`)
- Worked examples for each major Path type, independent steps with `par()`, and traversing a list inside a comprehension
- Choosing between ForPath and the standard For class
~~~

~~~ admonish example title="See Example Code:"
[ForPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ForPathExample.java)
~~~

---

## The Problem: Bridging Two Worlds

The standard [For](../functional/for_comprehension.md) class provides powerful for-comprehension
syntax, but it operates on raw `Kind<M, A>` values and requires explicit `Monad` instances.
When working with the Effect Path API, this creates friction:

<!-- verify -->
```java
// Using standard For with Path types requires extraction and rewrapping
Kind<MaybeKind.Witness, Integer> kindResult = For.from(maybeMonad, MAYBE.widen(path1.run()))
    .from(a -> MAYBE.widen(path2.run()))
    .yield((a, b) -> a + b);

MaybePath<Integer> result = Path.maybe(MAYBE.narrow(kindResult));
```

The intent is clear, but the ceremony obscures it. `ForPath` eliminates this friction:

<!-- verify -->
```java
// ForPath works directly with Path types
MaybePath<Integer> result = ForPath.from(path1)
    .from(a -> path2)
    .yield((a, b) -> a + b);
```

The comprehension accepts Path types and returns Path types. No manual extraction,
no rewrapping, no boilerplate.

---

## Entry Points

`ForPath` provides entry points for each supported Path type:

| Path Type | Entry Point | Supports `when()` |
|-----------|-------------|-------------------|
| `MaybePath<A>` | `ForPath.from(maybePath)` | Yes |
| `OptionalPath<A>` | `ForPath.from(optionalPath)` | Yes |
| `EitherPath<E, A>` | `ForPath.from(eitherPath)` | No |
| `TryPath<A>` | `ForPath.from(tryPath)` | No |
| `IOPath<A>` | `ForPath.from(ioPath)` | No |
| `VTaskPath<A>` | `ForPath.from(vtaskPath)` | No |
| `VResultPath<E, A>` | `ForPath.from(vresultPath)` | No |
| `IdPath<A>` | `ForPath.from(idPath)` | No |
| `NonDetPath<A>` | `ForPath.from(nonDetPath)` | Yes |
| `FreePath<F, A>` | `ForPath.from(freePath)` | No |
| `GenericPath<F, A>` | `ForPath.from(genericPath)` | Optional |

Every path type in the table supports up to **12 chained bindings**. The `when()` guard operation
is only available for Path types backed by `MonadZero`, which can represent emptiness
or failure.

---

## Core Operations

### Generators: `.from()`

The `.from()` operation extracts a value from the current step and chains to a new
Path-producing computation. This is the monadic bind (`flatMap`) in disguise.

<!-- verify -->
```java
MaybePath<String> result = ForPath.from(Path.just("Alice"))
    .from(name -> Path.just(name.length()))         // a = "Alice", b = 5
    .from(t -> Path.just(t._1() + ":" + t._2()))    // t is Tuple2<String, Integer>
    .yield((name, len, combined) -> combined);      // "Alice:5"
```

Each `.from()` adds a new value to the accumulating tuple, making all previous
values available to subsequent steps.

### Value Bindings: `.let()`

The `.let()` operation computes a pure value from accumulated results without
introducing a new effect. It's equivalent to `map` that carries the value forward.

<!-- verify -->
```java
MaybePath<String> result = ForPath.from(Path.just(10))
    .let(a -> a * 2)                    // b = 20 (pure calculation)
    .let(t -> t._1() + t._2())          // c = 30 (can access tuple)
    .yield((a, b, c) -> "Sum: " + c);   // "Sum: 30"
```

### Guards: `.when()`

For Path types with [`MonadZero`](../functional/monad_zero.md) (MaybePath, OptionalPath, NonDetPath), the `.when()`
operation filters results. When the predicate returns false, the computation
short-circuits to the monad's zero value (Nothing, empty, etc.).

<!-- verify -->
```java
MaybePath<Integer> evenOnly = ForPath.from(Path.just(4))
    .when(n -> n % 2 == 0)              // passes: 4 is even
    .yield(n -> n * 10);                // Just(40)

MaybePath<Integer> filtered = ForPath.from(Path.just(3))
    .when(n -> n % 2 == 0)              // fails: 3 is odd
    .yield(n -> n * 10);                // Nothing
```

### Projection: `.yield()`

Every comprehension ends with `.yield()`, which maps the accumulated values to a
final result. You can access values individually or as a tuple:

<!-- verify -->
```java
// Individual parameters
MaybePath<Integer> byParameter = ForPath.from(Path.just(1))
    .let(a -> a + 1)
    .let(t -> t._1() + t._2())
    .yield((a, b, c) -> a + b + c);

// Or as a tuple for many values
MaybePath<Integer> byTuple = ForPath.from(Path.just(1))
    .let(a -> a + 1)
    .let(t -> t._1() + t._2())
    .yield(t -> t._1() + t._2() + t._3());
```

---

## Optics Integration

ForPath integrates with the [Focus DSL](../optics/focus_dsl.md) for structural
navigation within comprehensions.

### Extracting with `.focus()`

The `.focus()` operation uses a `FocusPath` to extract a nested value:

<!-- verify -->
```java
record User(String id, String name, Address address) {}
record Address(String city) {}

// Create lenses for each field
Lens<User, Address> addressLens = Lens.of(
    User::address, (u, a) -> new User(u.id(), u.name(), a));
Lens<Address, String> cityLens = Lens.of(
    Address::city, (a, c) -> new Address(c));

// Compose paths with via() for nested access
FocusPath<User, Address> addressPath = FocusPath.of(addressLens);
FocusPath<User, String> userCityPath = addressPath.via(FocusPath.of(cityLens));

MaybePath<String> result = ForPath.from(Path.just(user))
    .focus(userCityPath)                        // extract city directly
    .yield((user, city) -> city.toUpperCase());
```

Alternatively, chain focus operations where the second takes a function:

<!-- verify -->
```java
FocusPath<User, Address> addressPath = FocusPath.of(addressLens);

MaybePath<String> result = ForPath.from(Path.just(user))
    .focus(addressPath)                         // extract address -> Steps2
    .focus(t -> t._2().city())                  // extract city from tuple
    .yield((user, address, city) -> city.toUpperCase());
```

### Pattern Matching with `.match()`

The `.match()` operation uses an `AffinePath` for optional extraction. When the
focus is absent, the comprehension short-circuits for `MonadZero` types:

<!-- verify -->
```java
sealed interface Result permits Success, Failure {}
record Success(String value) implements Result {}
record Failure(String error) implements Result {}

AffinePath<Result, Success> successPath = AffinePath.of(
    Affine.of(
        r -> r instanceof Success s ? Optional.of(s) : Optional.empty(),
        (r, s) -> s
    )
);

MaybePath<String> result = ForPath.from(Path.just((Result) new Success("data")))
    .match(successPath)                         // extract Success
    .yield((r, success) -> success.value().toUpperCase());
// Just("DATA")

MaybePath<String> empty = ForPath.from(Path.just((Result) new Failure("error")))
    .match(successPath)                         // fails to match
    .yield((r, success) -> success.value());
// Nothing
```

---

## Examples by Path Type {#forpath-examples}

These worked examples take each major Path type in turn, showing how its effect shapes the comprehension.

### EitherPath: Railway-Oriented Error Handling

Real-world workflows often chain operations where any step can fail. Writing explicit error checks after every call obscures the happy path. EitherPath comprehensions give you *railway-oriented programming*: the happy path reads top-to-bottom, and any failure automatically short-circuits to a `Left` without additional boilerplate.

<!-- verify -->
```java
record Address(String city) {}
record User(String id, String name, Address address) {}
record Order(String orderId, User user) {}

Function<String, EitherPath<String, User>> findUser = id ->
    id.equals("user-1")
        ? Path.right(new User("user-1", "Alice", new Address("London")))
        : Path.left("User not found: " + id);

Function<User, EitherPath<String, Order>> createOrder = user ->
    Path.right(new Order("order-123", user));

EitherPath<String, String> result = ForPath.from(findUser.apply("user-1"))
    .from(user -> createOrder.apply(user))
    .yield((user, order) -> "Created " + order.orderId() + " for " + user.name());
// Right("Created order-123 for Alice")

EitherPath<String, String> failed = ForPath.from(findUser.apply("unknown"))
    .from(user -> createOrder.apply(user))
    .yield((user, order) -> "Created " + order.orderId());
// Left("User not found: unknown")
```

The second comprehension never reaches `createOrder`; the `Left` from `findUser` propagates immediately.

### IOPath: Deferred Side Effects

Not every computation should run immediately. IOPath wraps side-effectful operations (reading files, calling APIs, writing logs) as *descriptions* of work rather than executing them eagerly. The comprehension builds a pipeline that only runs when you explicitly ask for the result, giving you full control over when effects happen.

<!-- verify -->
```java
IOPath<String> readConfig = Path.io(() -> "production");
IOPath<Integer> readPort = Path.io(() -> 8080);

IOPath<String> serverInfo = ForPath.from(readConfig)
    .from(env -> readPort)
    .let(t -> t._1().toUpperCase())
    .yield((env, port, upperEnv) -> upperEnv + " server on port " + port);

// Nothing executes until:
String result = serverInfo.unsafeRun();  // "PRODUCTION server on port 8080"
```

This separation of *description* from *execution* makes IO pipelines easy to test, compose, and reason about.

### VTaskPath: Virtual Thread Concurrency

When your workflow involves I/O-bound service calls, you want those calls running on virtual threads so the JVM can handle thousands of them concurrently. VTaskPath wraps each step as a virtual-thread task, and the comprehension orchestrates them sequentially (each step can depend on the previous result) or in parallel with [`par()`](#forpath-parallel-composition).

<!-- verify -->
```java
VTaskPath<User> fetchUser = Path.vtask(() -> userService.fetch(userId));
VTaskPath<Profile> fetchProfile = Path.vtask(() -> profileService.fetch(profileId));

VTaskPath<String> greeting = ForPath.from(fetchUser)
    .from(user -> fetchProfile)
    .let(t -> t._1().name().toUpperCase())
    .yield((user, profile, upperName) ->
        "Hello " + upperName + " from " + profile.city());

// Nothing executes until:
String result = greeting.unsafeRun();  // "Hello ALICE from London"
```

VTaskPath comprehensions are particularly well-suited for orchestrating multi-step service workflows where each step depends on the previous:

<!-- verify -->
```java
VTaskPath<OrderSummary> orderWorkflow = ForPath.from(Path.vtask(() -> validateOrder(order)))
    .from(validated -> Path.vtask(() -> reserveInventory(validated)))
    .from(t -> Path.vtask(() -> processPayment(t._2())))
    .from(t -> Path.vtask(() -> sendConfirmation(t._3())))
    .yield((validated, reserved, payment, confirmation) ->
        new OrderSummary(validated.id(), payment.transactionId(), confirmation.sentAt()));

// Execute the entire workflow
Try<OrderSummary> result = orderWorkflow.runSafe();
```

### NonDetPath: Nondeterministic Choice

The name *NonDet* comes from *nondeterministic computation*, a model where a computation can produce multiple results simultaneously, as if it were exploring every possible choice in parallel. This concept originates from nondeterministic automata in theoretical computer science, where a machine can be "in multiple states at once."

In practice, NonDetPath is backed by `List`, and a for-comprehension over it generates the *cartesian product* of all choices. Combined with `when()` guards, this makes it a natural fit for search problems, constraint satisfaction, and combinatorial generation.

<!-- verify -->
```java
NonDetPath<String> combinations = ForPath.from(Path.list("red", "blue"))
    .from(c -> Path.list("S", "M", "L"))
    .when(t -> !t._1().equals("blue") || !t._2().equals("S"))  // filter out blue-S
    .yield((colour, size) -> colour + "-" + size);

List<String> result = combinations.run();
// ["red-S", "red-M", "red-L", "blue-M", "blue-L"]
```

Each `.from()` introduces a new "dimension" of choice, and `when()` prunes branches that don't satisfy constraints, much like a `SELECT ... WHERE` over multiple tables.

### Extended Arity (6+ Bindings)

Step 1 is hand-written; steps 2-12 are generated by the `hkj-processor` annotation processor:

<!-- verify -->
```java
// A 6-step MaybePath comprehension. From the second binding onwards every
// operation but `yield` receives the accumulated tuple.
MaybePath<String> profile = ForPath.from(Path.just("user-42"))
    .from(id -> Path.just(
        new User(id, "Alice", new Address("London"))))  // b = User
    .focus(t -> t._2().address())                // c = Address
    .focus(t -> t._3().city())                   // d = city name
    .let(t -> t._4().toUpperCase())              // e = uppercased city
    .let(t -> t._2().name() + " from " + t._5()) // f = summary
    .yield((id, user, addr, city, upper, summary) -> summary);

// Result: Just("Alice from LONDON")
```

At higher arities, the tuple-style `yield` can be more readable:

<!-- verify -->
```java
MaybePath<String> byPosition = ForPath.from(Path.just("user-42"))
    .from(id -> Path.just(new User(id, "Alice", new Address("London"))))
    .focus(t -> t._2().address())
    .focus(t -> t._3().city())
    .let(t -> t._4().toUpperCase())
    .let(t -> t._2().name() + " from " + t._5())
    .yield(t -> t._6());  // access the summary directly by position
```

---

## Parallel Composition with `par()` {#forpath-parallel-composition}

Sequential comprehensions with `.from()` force each step to wait for the previous one, even when two computations don't depend on each other. If you're fetching a user profile and loading application config, there's no reason the config call should wait for the profile to finish. The `par()` combinator lets you declare this independence explicitly, and for `VTaskPath` and `VResultPath`, that declaration translates into genuine concurrent execution on virtual threads.

### Combining Independent Values

`ForPath.par()` accepts two or three independent Path values and combines them using applicative semantics. The key difference from `.from()` is that `par()` does not thread values sequentially; it evaluates all branches and merges the results:

<!-- verify -->
```java
// Two independent MaybePaths
MaybePath<String> result =
    ForPath.par(Path.just("Alice"), Path.just(42))
        .yield((name, age) -> name + " is " + age);
// Just("Alice is 42")

// Three independent EitherPaths
EitherPath<String, String> profile =
    ForPath.par(
            Path.<String, String>right("Alice"),
            Path.<String, Integer>right(42),
            Path.<String, String>right("admin"))
        .yield((name, age, role) -> name + " (" + age + ") [" + role + "]");
// Right("Alice (42) [admin]")
```

Short-circuiting works as expected for types with failure semantics; if any branch fails, the whole computation fails:

<!-- verify -->
```java
MaybePath<String> result =
    ForPath.par(Path.just("Bob"), Path.<Integer>nothing())
        .yield((name, age) -> name + " is " + age);
// Nothing: the second computation failed
```

### VTaskPath: True Parallel Execution

This is where `par()` really shines. For `VTaskPath`, it runs through [`Par`](../monads/vtask_monad.md#parallel-composition-with-par), which forks each onto a virtual thread. Independent computations genuinely execute concurrently, so the total time is the *maximum* of the individual times rather than the *sum*:

<!-- verify -->
```java
VTaskPath<String> result =
    ForPath.par(
            Path.vtask(() -> fetchUserData(userId)),    // virtual thread 1
            Path.vtask(() -> fetchConfigData()))        // virtual thread 2
        .yield((user, config) -> buildResponse(user, config));

// Both fetches run concurrently; total time ≈ max(fetch1, fetch2)
String response = result.run().run();
```

For two 50ms API calls, this means ~50ms total instead of ~100ms sequential.

The first failure cancels the other paths, and `par()` ends once they have stopped. A forked path sees the caller's bindings of [registered `ScopedValue` keys](../monads/context_scoped.md#a-key-of-your-own), and holds its values of [registered thread-locals](../monads/context_scoped.md#a-thread-local-of-your-own), but no other plain `ThreadLocal`. Bind a path that needs the calling thread with `.from()`.

### VResultPath: Typed Errors, Run at Once {#vresultpath-typed-errors-run-at-once}

`VResultPath` runs `par()` the same way, and keeps its typed errors. The first failure to arrive cancels the other paths. A `Left` becomes the result; a thrown exception fails the path, and `unsafeRun()` throws it:

<!-- verify -->
```java
VResultPath<String, String> response =
    ForPath.par(
            Path.vresultDefer(() -> fetchUser(userId)),   // virtual thread 1
            Path.vresultDefer(() -> fetchConfig()))       // virtual thread 2
        .yield((user, config) -> buildResponse(user, config));

// the combined response, or the first Left a fetch returned;
// a thrown exception escapes unsafeRun()
Either<String, String> result = response.unsafeRun();
```

When both fail, which failure arrives first depends on timing. `zipWith` runs the same two paths one after the other, and stops at the first `Left`.

### IOPath and IdPath

IO computations can also be combined with `par()`, which runs them one after the other:

<!-- verify -->
```java
IOPath<String> result =
    ForPath.par(Path.io(() -> "hello"), Path.io(() -> "world"))
        .yield((a, b) -> a + " " + b);

String value = result.unsafeRun();  // "hello world"
```

To run `IOPath`s at once, use [`parZipWith`](advanced_topics.md#parzipwith-binary-parallelism) or `PathOps.parZip3`.

IdPath uses `Id.of()` to wrap pure values; there is no effect to parallelise, but `par()` still expresses structural independence:

<!-- verify -->
```java
IdPath<Integer> sum =
    ForPath.par(Path.idPath(Id.of(10)), Path.idPath(Id.of(20)), Path.idPath(Id.of(30)))
        .yield((a, b, c) -> a + b + c);
// Id(60)
```

### Chaining After `par()`

The result of `par()` is a regular step, so you can continue the comprehension with `.from()`, `.let()`, `.when()`, or another `.par()`:

<!-- verify -->
```java
MaybePath<String> result =
    ForPath.par(Path.just("Alice"), Path.just(5))
        .let(t -> t._1() + " has " + t._2() + " letters")
        .yield((name, len, sentence) -> sentence.toUpperCase());
// Just("ALICE HAS 5 LETTERS")
```

### When Is `par()` Actually Parallel?

| Path Type | Behaviour |
|-----------|-----------|
| `VTaskPath` | True concurrency on virtual threads, whether `par()` opens the comprehension or comes later; the first failure cancels the others |
| `VResultPath` | The same, with the first `Left` as the result |
| `IOPath` | Sequential (applicative, not parallel); `parZipWith` runs two at once |
| `MaybePath`, `OptionalPath` | Sequential; short-circuits on Nothing/empty |
| `EitherPath`, `TryPath` | Sequential; short-circuits on Left/Failure |
| `NonDetPath` | Cartesian product (applicative semantics) |
| `IdPath` | Immediate; no effect to parallelise |

Even when execution is sequential, `par()` documents the *intent* that the computations are independent, making the dependency structure of your workflow explicit.

For `par()` with raw `Kind` values (no Path wrappers), see [Independent steps with par](../functional/for_comprehension.md#independent-steps-with-par).

---

## Traverse, Sequence and FlatTraverse {#forpath-traverse}

Often a comprehension holds a collection, and each item must go through an effect: validating every field in a form, fetching details for every ID in a list, or parsing every line in a file. Without `traverse`, you'd break out of the comprehension, process the collection separately, and thread the result back in. The `traverse()`, `sequence()`, and `flatTraverse()` methods let you do this *inline*, keeping the entire pipeline in one fluent chain.

### Traverse: Apply an Effect to Every Element

`traverse()` takes a collection from the accumulated value, applies an effectful function to each element, and collects the results. The function hands back a `Kind` rather than a `Path`, which is why these snippets reach for `MAYBE.just` and `EITHER.widen` where the rest of this page reaches for `Path`. If any element's effect fails, the entire computation short-circuits according to the Path type's semantics.

#### MaybePath with Traverse

Here every positive number is scaled by 10. If any element were non-positive, the whole result would be `Nothing`:

<!-- verify -->
```java
var listTraverse = ListTraverse.INSTANCE;

MaybePath<Kind<ListKind.Witness, Integer>> result =
    ForPath.from(Path.just(LIST.widen(List.of(1, 2, 3))))
        .traverse(listTraverse,
            numbers -> numbers,        // the accumulated value is not a tuple yet
            n -> n > 0 ? MAYBE.just(n * 10) : MAYBE.<Integer>nothing())
        .yield((original, transformed) -> transformed);

// Result: Just([10, 20, 30])
// If any element fails the check, the entire result is Nothing.
```

#### EitherPath with Traverse

The same all-or-nothing pattern works with `EitherPath`, where failure carries a descriptive error message:

<!-- verify -->
```java
EitherPath<String, Kind<ListKind.Witness, String>> result =
    ForPath.from(Path.<String, Kind<ListKind.Witness, String>>right(
            LIST.widen(List.of("alice", "bob"))))
        .traverse(listTraverse,
            names -> names,
            name -> name.length() > 2
                ? EITHER.<String, String>widen(Either.right(name.toUpperCase()))
                : EITHER.<String, String>widen(Either.left("Name too short: " + name)))
        .yield((original, uppercased) -> uppercased);

// Result: Right(["ALICE", "BOB"])
```

### Sequence: Flip the Nesting

Sometimes the collection already holds effects, say a `Kind<ListKind.Witness, Kind<MaybeKind.Witness, Integer>>`, and you need to turn it inside out into a single effect holding the collection, a `MaybePath<Kind<ListKind.Witness, Integer>>`. `sequence()` does exactly this; it's equivalent to `traverse` with the identity function. For a plain `List<MaybePath<Integer>>`, call `PathOps.sequenceMaybe` instead, which returns a `MaybePath<List<Integer>>`.

### FlatTraverse: Traverse and Flatten

When the mapping function itself returns a nested collection (e.g., each element produces a list), `flatTraverse()` traverses *and* flattens in one step, avoiding an intermediate nested structure.

<!-- verify -->
```java
// sequence: flip Structure<Effect<A>> to Effect<Structure<A>>
MaybePath<Kind<ListKind.Witness, Integer>> sequenced =
    ForPath.from(Path.just(LIST.widen(
            List.of(MAYBE.just(1), MAYBE.just(2), MAYBE.just(3)))))
        .sequence(listTraverse, maybes -> maybes)
        .yield((original, collected) -> collected);

// flatTraverse: traverse then flatten
MaybePath<Kind<ListKind.Witness, Integer>> flat =
    ForPath.from(Path.just(LIST.widen(List.of(1, 2, 3))))
        .flatTraverse(listTraverse, Instances.monadZero(list()),
            numbers -> numbers,
            n -> MAYBE.just(LIST.widen(List.of(n, n * 10))))
        .yield((original, flattened) -> flattened);

// Result: Just([1, 10, 2, 20, 3, 30])
```

### VResultPath: Return `allSucceed` from a Step {#vresultpath-allsucceed}

A `VResultPath` comprehension has no `traverse`, `sequence` or `flatTraverse`, since those take `Kind` values. To call a path once for each element, return `VResultPath.allSucceed` from a `from` step:

<!-- verify -->
```java
VResultPath<String, List<Integer>> reserved =
    ForPath.from(Path.<String, List<String>>vresultRight(List.of("sku-1", "sku-2")))
        .from(skus -> VResultPath.allSucceed(skus.stream().map(sku -> reserve(sku)).toList()))
        .yield((skus, quantities) -> quantities);
```

It runs the calls at once, and the first `Left` cancels the rest. `allSucceedAccumulating` runs them all and keeps every typed error, though a call that throws fails it and cancels the rest.

~~~admonish example title="See Example Code"
[ForTraverseComprehensionExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/basic/expression/ForTraverseComprehensionExample.java)
~~~

For the type-class-based traverse within `For` comprehensions, see [Traversing inside a chain](../functional/for_comprehension.md#traversing-inside-a-chain). For an introduction to `Traverse`, `Foldable`, and `sequenceA`, see [Foldable & Traverse](../functional/foldable_and_traverse.md).

---

## When to Use ForPath vs For

| Scenario | Use |
|----------|-----|
| Working with Effect Path API | `ForPath` |
| Need Path types as output | `ForPath` |
| Working with raw `Kind<M, A>` | `For` |
| Using monad transformers (StateT, EitherT) | `For` |
| Custom monads without Path wrappers | `For` with `GenericPath` adapter |

For monad transformer stacks, the standard `For` class remains the appropriate choice
as it works directly with the transformer's `Kind` representation.

---

~~~admonish info title="Key Takeaways"
* **ForPath eliminates boilerplate** when composing Path types in for-comprehension style
* **Entry points accept Path types directly** and return Path types
* **All For operations are supported**: `from()`, `let()`, `when()` (where applicable), `yield()`
* **`par()` expresses independent computations** with true concurrency for VTaskPath and VResultPath
* **Optics integration** via `focus()` and `match()` enables structural navigation
* **`traverse()`, `sequence()` and `flatTraverse()` run an effect over a collection** inside the comprehension; a `VResultPath` returns `allSucceed` from a `from` step
* **Type safety is preserved** throughout the comprehension
~~~

~~~admonish tip title="See Also"
- [For Comprehension](../functional/for_comprehension.md) - The underlying For class for raw `Kind` values
- [The Railway](effect_path_overview.md) - Introduction to the Effect Path API
- [VTaskPath](path_vtask.md) - Virtual thread-based Effect Path for concurrent workloads
- [Focus DSL](../optics/focus_dsl.md) - Optics integration for structural navigation
~~~

~~~admonish example title="Benchmarks"
ForPath has dedicated JMH benchmarks measuring for-comprehension overhead compared to direct chaining. Key expectations:

- **ForPath vs direct chaining:** 10-25% overhead (primarily from tuple allocation)
- **`let()` vs `from()`:** `let()` is ~20% faster as it avoids Path wrapping
- ForPath overhead > 50% is a warning sign indicating tuple handling inefficiency

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*ForPathVTaskBenchmark.*"
```
See [Benchmarks & Performance](../benchmarks.md) for full details and how to interpret results.
~~~

~~~admonish info title="Hands-On Learning"
Practise parallel composition with ForPath in [Tutorial 02: ForPath Parallel Composition](../tutorials/expression/forpath_parallel_journey.md) (9 exercises).
~~~

---

**Previous:** [ValidationPath](path_validation.md)
**Next:** [VTaskPath](path_vtask.md)
