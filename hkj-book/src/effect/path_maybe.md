# MaybePath

`MaybePath<A>` wraps `Maybe<A>` for computations that might produce nothing.
It's the simplest failure mode: either you have a value, or you don't.

~~~admonish info title="What You'll Learn"
- Creating MaybePath instances
- Core operations: map, via, zipWith
- Recovery and filtering
- Extraction patterns
- When to use (and when not to)
- `OptionalPath`, the same over Java's `Optional`
~~~

~~~admonish example title="See Example Code"
- [BasicPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/BasicPathExample.java) - Creating and transforming MaybePath values
- [ChainedComputationsExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ChainedComputationsExample.java) - Chaining MaybePath with `via` and `map`
- [ErrorHandlingExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ErrorHandlingExample.java) - Recovery patterns and `toEitherPath`
~~~

---

## Creation

<!-- verify -->
```java
// From a value
MaybePath<String> greeting = Path.just("hello");

// Absence
MaybePath<String> nothing = Path.nothing();

// From existing Maybe
MaybePath<User> user = Path.maybe(repository.findById(id));

// From an Optional (empty becomes Nothing)
MaybePath<User> found = Path.maybe(jpaUsers.findById(id));

// From nullable (null becomes Nothing)
MaybePath<String> fromNullable = Path.maybe(possiblyNull);
```

---

## Core Operations

<!-- verify -->
```java
MaybePath<String> name = Path.just("Alice");

// Transform
MaybePath<Integer> length = name.map(String::length);  // Just(5)

// Chain
MaybePath<String> upper = name.via(s -> Path.just(s.toUpperCase()));

// Combine independent values
MaybePath<Integer> age = Path.just(25);
MaybePath<String> summary = name.zipWith(age, (n, a) -> n + " is " + a);
// Just("Alice is 25")
```

---

## Recovery

<!-- verify -->
```java
MaybePath<User> user = Path.maybe(findUser(id))
    .orElse(() -> Path.just(User.guest()));

// Filter (returns Nothing if predicate fails)
MaybePath<Integer> positive = Path.just(42).filter(n -> n > 0);  // Just(42)
MaybePath<Integer> rejected = Path.just(-1).filter(n -> n > 0);  // Nothing
```

`mapError` returns an `EitherPath`.
A `Nothing` becomes a `Left` of the mapped error, and a `Just` becomes a `Right`.

---

## Extraction

<!-- verify -->
```java
MaybePath<String> path = Path.just("hello");

Maybe<String> maybe = path.run();
String value = path.getOrElse("default");
String computed = path.getOrElseGet(() -> expensiveDefault());
String described = path.fold(() -> "nothing", s -> "got " + s);
```

---

## When to Use

`MaybePath` is right when:
- Absence is **normal**, not exceptional
- You don't need to explain *why* the value is missing
- You're modelling optional data (configuration, nullable fields, lookups)

`MaybePath` is wrong when:
- Callers need to know the reason for failure → use [EitherPath](path_either.md)
- You're wrapping code that throws → use [TryPath](path_try.md)

---

## OptionalPath: The Same over `java.util.Optional` {#optionalpath}

`OptionalPath<A>` wraps Java's `java.util.Optional<A>`, bridging the
standard library and the Path API.

### Creation {#optionalpath-creation}

<!-- verify -->
```java
OptionalPath<String> present = Path.present("hello");
OptionalPath<String> absent = Path.absent();
OptionalPath<User> user = Path.optional(jpaUsers.findById(id));
```

### Core Operations {#optionalpath-core-operations}

<!-- verify -->
```java
OptionalPath<String> name = Path.present("Alice");

OptionalPath<Integer> length = name.map(String::length);
OptionalPath<String> upper = name.via(s -> Path.present(s.toUpperCase()));
```

### Extraction and Conversion {#optionalpath-extraction-and-conversion}

<!-- verify -->
```java
OptionalPath<String> path = Path.present("hello");

Optional<String> optional = path.run();
String value = path.getOrElse("default");
String described = path.fold(() -> "nothing", s -> "got " + s);
boolean hasValue = path.isPresent();

// Convert to MaybePath for richer operations
MaybePath<String> maybe = path.toMaybePath();
```

### When to Use {#optionalpath-when-to-use}

`OptionalPath` is right when:
- You're integrating with Java APIs that return `Optional`
- You prefer staying close to standard library semantics
- Bridging between Higher-Kinded-J and existing codebases

`OptionalPath` is wrong when:
- You're not constrained by `Optional`: `MaybePath`, on this page, is slightly richer

---

~~~admonish tip title="See Also"
- [Maybe Monad](../monads/maybe_monad.md) - Underlying type for MaybePath
- [Optional Monad](../monads/optional_monad.md) - Underlying type for OptionalPath
~~~

---

**Previous:** [Path Types Overview](path_types.md)
**Next:** [TryPath](path_try.md)
