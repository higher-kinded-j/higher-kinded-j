# TryPath

`TryPath<A>` wraps `Try<A>` for computations that might throw exceptions.
It bridges the gap between Java's exception-based world and functional
composition.

~~~admonish info title="What You'll Learn"
- Creating TryPath instances
- Core operations
- Exception-based error handling
- Extraction patterns
- When to use (and when not to)
~~~

---

## Creation

<!-- verify -->
```java
// Successful value
TryPath<Integer> success = Path.success(42);

// Failed value
TryPath<Integer> failure = Path.failure(new RuntimeException("oops"));

// From computation that may throw
TryPath<Integer> parsed = Path.tryOf(() -> Integer.parseInt(input));

// From existing Try
TryPath<Config> config = Path.tryPath(loadConfigTry());
```

A `TryPath` that succeeds always holds a value. `Path.success(null)` throws at the call. A `Path.tryOf` supplier that returns null gives a `Failure` holding a `NullPointerException`. So does a `map` function that returns null. [Values, never null](../hkts/core-concepts.md#values-never-null) has the rule for every type.

---

## Core Operations

<!-- verify -->
```java
// `Path.tryOf` takes a Supplier, which may not throw a checked exception.
// `Try.attempt` takes one that may, which is the route for a call like this.
TryPath<String> content = Path.tryPath(Try.attempt(() -> Files.readString(path)));

// Transform
TryPath<Integer> lineCount = content.map(s -> s.split("\n").length);

// Chain
TryPath<Data> data = content.via(c -> Path.tryOf(() -> parseJson(c)));

// Combine
TryPath<String> file1 = Path.tryPath(Try.attempt(() -> readFile("a.txt")));
TryPath<String> file2 = Path.tryPath(Try.attempt(() -> readFile("b.txt")));
TryPath<String> combined = file1.zipWith(file2, (a, b) -> a + "\n" + b);
```

---

## Error Handling

Each example uses one recovery method on its own:

<!-- verify -->
```java
// Recover with a value from any exception
TryPath<Integer> orZero = Path.tryOf(() -> Integer.parseInt(input))
    .recover(ex -> 0);

// A missing file reads as empty; any other failure stays a failure
TryPath<String> orEmpty = Path.tryPath(Try.attempt(() -> Files.readString(path)))
    .recoverWith(ex -> {
        if (ex instanceof NoSuchFileException) {
            return Path.success("");
        }
        return Path.failure(ex);
    });

// Fall back to another computation, which runs only on a failure
TryPath<Integer> orFallback = Path.tryOf(() -> Integer.parseInt(input))
    .orElse(() -> Path.tryOf(() -> Integer.parseInt(fallbackInput)));
```

To use more than one, chain the narrowest first. `recover` gives a success for every failure, so a `recoverWith` or `orElse` after it sees only a failure of the recovery function itself.

`mapError` returns an `EitherPath` with the mapped error.
`mapException` changes the exception and stays a `TryPath`.

---

## Extraction

<!-- verify -->
```java
TryPath<Integer> path = Path.success(42);
Try<Integer> tryValue = path.run();

Integer value = path.getOrElse(-1);

String message = tryValue.fold(
    cause -> "Error: " + cause.getMessage(),
    ok    -> "Value: " + ok);
```

---

## When to Use

`TryPath` is right when:
- You're wrapping APIs that throw exceptions
- The specific exception type matters for recovery
- You want exception-safe composition without try-catch blocks
- Interoperating with legacy code

`TryPath` is wrong when:
- You want typed errors (not just `Throwable`) → use [EitherPath](path_either.md)
- The code doesn't throw → use [MaybePath](path_maybe.md) or [EitherPath](path_either.md)

~~~admonish tip title="See Also"
- [Try](../monads/try_monad.md) - Underlying type for TryPath
- [EitherPath](path_either.md) - For typed errors
~~~

---

**Previous:** [OptionalPath](path_optional.md)
**Next:** [EitherOrBothPath](path_either_or_both.md)
