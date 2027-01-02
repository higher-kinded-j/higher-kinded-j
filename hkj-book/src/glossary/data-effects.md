# Glossary: Data & Core Effect Types

~~~admonish info title="What This Page Covers"
- Core data structures and the effect types built on them.
- Part of the [Glossary](../glossary.md); see it for the other categories.
~~~

## Choice

**Definition:** A type representing a choice between two alternatives, similar to `Either` but used specifically in the context of Selective functors. Can be `Left<A>` (needs processing) or `Right<B>` (already processed).

**Example:**
```java
// Helper methods in Selective interface
Choice<String, Integer> needsParsing = Selective.left("42");
Choice<String, Integer> alreadyParsed = Selective.right(42);

// In selective operations
Kind<F, Choice<String, Integer>> input = ...;
Kind<F, Function<String, Integer>> parser = ...;
Kind<F, Integer> result = selective.select(input, parser);
// Parser only applied if Choice is Left
```

**Related:** [Selective Documentation](../functional/selective.md)

---

## Cons

**Definition:** A list decomposition pattern that views a non-empty list as a pair of its first element (head) and the remaining elements (tail). The name comes from Lisp's `cons` function (construct), which builds a list by prepending an element to another list.

**Structure:** A list `[a, b, c, d, e]` is decomposed as `Pair.of(a, [b, c, d, e])`.

**Example:**
<!-- verify -->
```java
import org.higherkindedj.optics.util.ListPrisms;

// Cons prism decomposes list as (head, tail)
Prism<List<String>, Pair<String, List<String>>> cons = ListPrisms.cons();

List<String> names = List.of("Alice", "Bob", "Charlie");
Optional<Pair<String, List<String>>> decomposed = cons.getOptional(names);
// decomposed = Optional.of(Pair.of("Alice", ["Bob", "Charlie"]))

// Empty lists return Optional.empty()
Optional<Pair<String, List<String>>> empty = cons.getOptional(List.of());
// empty = Optional.empty()

// Build a list by prepending
List<String> built = cons.build(Pair.of("New", List.of("List")));
// built = ["New", "List"]
```

**When To Use:**
- Processing lists from front to back
- Implementing recursive algorithms that peel off the first element
- Pattern matching on list structure
- Building lists by prepending elements

**Relationship to Snoc:** Cons and Snoc are dual patterns. Cons works from the front (head/tail), Snoc works from the back (init/last).

**Related:** [Snoc](#snoc), [List Decomposition](../optics/list_decomposition.md)

---

## Const

**Definition:** A constant functor that wraps a value of type `C` whilst ignoring a phantom type parameter `A`. The second type parameter exists purely for type-level information and has no runtime representation.

**Structure:** `Const<C, A>` where `C` is the concrete value type and `A` is phantom.

**Example:**
<!-- verify -->
```java
// Store a String, phantom type is Integer
Const<String, Integer> stringConst = new Const<>("hello");

String value = stringConst.value(); // "hello"

// Mapping over the phantom type changes the signature but not the value
Const<String, Double> doubleConst = stringConst.mapSecond(i -> i * 2.0);
System.out.println(doubleConst.value()); // Still "hello" (unchanged!)

// Bifunctor allows transforming the actual value
Bifunctor<ConstKind2.Witness> bifunctor = ConstBifunctor.INSTANCE;
Const<Integer, Double> intConst = CONST.narrow2(bifunctor.bimap(
    String::length,
    i -> i * 2.0,
    CONST.widen2(stringConst)
));
System.out.println(intConst.value()); // 5
```

**When To Use:**
- Implementing van Laarhoven lenses and folds
- Accumulating values whilst traversing structures
- Teaching phantom types and their practical applications
- Building optics that extract rather than modify data

**Related:** [Phantom Type](type-system.md#phantom-type), [Bifunctor](type-classes.md#bifunctor), [Const Type Documentation](../monads/const_type.md)

---

## Either

**Definition:** A sum type representing one of two possible values: `Left<L>` (typically an error or alternative) or `Right<R>` (typically the success value). Either is right-biased, meaning operations like `map` and `flatMap` work on the `Right` value.

**Structure:** `Either<L, R>` where `L` is the left type (often error) and `R` is the right type (often success).

**Example:**
<!-- verify -->
```java
// Creating Either values
Either<String, Integer> success = Either.right(42);
Either<String, Integer> failure = Either.left("Not found");

// Pattern matching with fold
String message = success.fold(
    error -> "Error: " + error,
    value -> "Got: " + value
);  // "Got: 42"

// Chaining operations (right-biased)
Either<String, String> result = success
    .map(n -> n * 2)           // Right(84)
    .map(Object::toString);    // Right("84")

// AppError recovery: fold both arms into one value
Integer recovered = failure.fold(error -> 0, value -> value);  // 0
```

**When To Use:**
- Operations that can fail with typed, structured error information
- Domain errors that need to be handled explicitly
- When you need to preserve error details for later handling

**Effect Path Equivalent:** Use [EitherPath](effect-paths.md#effect-path) for fluent composition.

**Related:** [Either Documentation](../monads/either_monad.md), [EitherPath](../effect/path_either.md)

---

## EitherOrBoth

**Definition:** An *inclusive*-or (known elsewhere as `Ior` or `These`): a sealed type that is a `Left<L>`, a `Right<R>`, or `Both<L, R>` at once. Unlike `Either` and `Validated` (which are exclusive), it models a success that also carries accumulated, non-fatal warnings.

<!-- verify -->
```java
EitherOrBoth<String, Integer> ok      = EitherOrBoth.right(42);
EitherOrBoth<String, Integer> warned  = EitherOrBoth.both("deprecated key", 42);
EitherOrBoth<String, Integer> failed  = EitherOrBoth.left("fatal");
```

**Right-biased with total accessors:** `map`/`flatMap` operate on the right; `getLeft()`/`getRight()` return `Maybe` and never throw. `flatMap` short-circuits on `Left` and accumulates a `Both`'s warnings via a `Semigroup<L>` (default `NonEmptyList.semigroup()`). The monadic `ap` short-circuits; full `Validated`-style accumulation lives on `EitherOrBothPath` (`zipWithAccum`).

**Related:** [EitherOrBoth](../monads/either_or_both_monad.md), [EitherOrBothPath](../effect/path_either_or_both.md), [Either](#either), [Validated](#validated), [NonEmptyList](#nonemptylist)

---

## IO

**Definition:** A type representing a deferred side-effecting computation. The computation is described but not executed until explicitly run, enabling referential transparency and controlled effect execution.

**Structure:** `IO<A>` wraps a `Supplier<A>` that produces the side effect when executed.

**Example:**
<!-- verify -->
```java
// Describing side effects (nothing executes yet)
IO<String> readLine = IO.delay(() -> scanner.nextLine());
IO<Unit> printHello = IO.fromRunnable(() -> System.out.println("Hello"));

// Composing effects
IO<String> program = printHello
    .flatMap(_ -> readLine)
    .map(String::toUpperCase);

// Nothing has happened yet! Execute when ready:
String result = program.unsafeRunSync();  // NOW side effects occur

// Sequencing multiple effects
IO<List<String>> readThreeLines =
    readLine.flatMap(a -> readLine.flatMap(b -> readLine.map(c -> List.of(a, b, c))));
```

**When To Use:**
- Deferring side effects for controlled execution
- Building pure descriptions of effectful programs
- Testing side-effecting code (run different interpreters)
- Ensuring effects happen in a specific order

**Effect Path Equivalent:** Use [IOPath](effect-paths.md#effect-path) for fluent composition.

**Related:** [IO Documentation](../monads/io_monad.md), [IOPath](../effect/path_io.md), [TimeSource](#timesource)

---

## Maybe

**Definition:** A type representing an optional value that may or may not be present. Unlike Java's `Optional`, `Maybe` is designed for functional composition and integrates with Higher-Kinded-J's type class hierarchy.

**Structure:** `Maybe<A>` is either `Just<A>` (contains a value) or `Nothing` (empty).

**Example:**
<!-- verify -->
```java
// Creating Maybe values
Maybe<String> present = Maybe.just("hello");
Maybe<String> absent = Maybe.nothing();

// Safe operations
String upper = present
    .map(String::toUpperCase)
    .orElse("default");  // "HELLO"

// Chaining with flatMap
Maybe<Integer> result = Maybe.just("42")
    .flatMap(s -> {
        try {
            return Maybe.just(Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return Maybe.nothing();
        }
    });  // Just(42)

// Pattern matching: map the present case, default the absent one
String output = absent
    .map(value -> "Found: " + value)
    .orElse("Nothing here");  // "Nothing here"
```

**When To Use:**
- Values that may legitimately be absent (no error, just missing)
- Null-safe programming without null checks
- When absence is a normal case, not an error

**Effect Path Equivalent:** Use [MaybePath](effect-paths.md#effect-path) for fluent composition.

**Related:** [Maybe Documentation](../monads/maybe_monad.md), [MaybePath](../effect/path_maybe.md)

---

## NonEmptyList

**Definition:** An immutable list guaranteed by its type to contain at least one element: a `head` plus a (possibly empty) `tail`. Because non-emptiness is encoded in the type, `head`, `last`, `reduce`, `min`, and `max` are **total** (they never throw and return no `Optional`). It is the natural carrier for an accumulating validation error channel, where an *invalid* result always has one or more errors.

**Example:**
<!-- verify -->
```java
NonEmptyList<Integer> nel = NonEmptyList.of(1, 2, 3);
int head = nel.head();                       // 1 (total, never throws)
int sum  = nel.reduce((a, b) -> a + b);      // 6 (reduce without an identity)

// Checked construction from possibly-empty data returns Maybe (never throws):
Maybe<NonEmptyList<Integer>> maybe = NonEmptyList.fromList(List.of());   // Nothing

// As the validation error channel, no Semigroup argument, no List.of wrapping:
Validated<NonEmptyList<String>, Integer> bad = Validated.invalidNel("must be positive");
```

**No empty, by design:** there is no empty `NonEmptyList`, and therefore no `Monoid` instance and no `MonadZero`/`Alternative`; the absence of an empty value is the point. It is a `Functor`, `Applicative`, `Monad`, `Foldable`, `Traverse`, and `Semigroup` (concatenation via `NonEmptyList.semigroup()`).

**Related:** [NonEmptyList](../monads/nonemptylist_monad.md), [Validated](#validated), [Semigroup](type-classes.md#semigroup)

---

## Reader {#reader}

**Definition:** `Reader<R, A>` describes a computation that reads a shared, read-only environment of type `R` and produces a value of type `A`. `run(R)` supplies the environment and returns the result. This is functional dependency injection: composed steps share the environment without passing it through every call.

**Core Operations:**

| Operation | Purpose |
|---|---|
| `Reader.of(Function<R, A>)` | Wrap an environment-to-value function. |
| `run(R)` | Supply the environment and return the value. |
| `Reader.ask()` | Read the environment itself. |
| `Reader.constant(A)` | Return a fixed value, ignoring the environment. |
| `map(f)` | Transform the result value. |
| `flatMap(f)` | Sequence another `Reader` using the same environment. |

**Effect Path Equivalent:** Use [ReaderPath](../effect/advanced_effects.md#readerpath-the-environment-you-inherit) for fluent composition.

**Related:** [Reader Documentation](../monads/reader_monad.md), [Monad](type-classes.md#monad), [Monad Transformer](type-classes.md#monad-transformer)

---

## Snoc

**Definition:** A list decomposition pattern that views a non-empty list as a pair of all elements except the last (init) and the last element. The name "snoc" is "cons" spelled backwards, reflecting that it works from the opposite end of the list.

**Structure:** A list `[a, b, c, d, e]` is decomposed as `Pair.of([a, b, c, d], e)`.

**Example:**
<!-- verify -->
```java
import org.higherkindedj.optics.util.ListPrisms;

// Snoc prism decomposes list as (init, last)
Prism<List<Integer>, Pair<List<Integer>, Integer>> snoc = ListPrisms.snoc();

List<Integer> numbers = List.of(1, 2, 3, 4, 5);
Optional<Pair<List<Integer>, Integer>> decomposed = snoc.getOptional(numbers);
// decomposed = Optional.of(Pair.of([1, 2, 3, 4], 5))

// Empty lists return Optional.empty()
Optional<Pair<List<Integer>, Integer>> empty = snoc.getOptional(List.of());
// empty = Optional.empty()

// Build a list by appending
List<Integer> built = snoc.build(Pair.of(List.of(1, 2, 3), 4));
// built = [1, 2, 3, 4]
```

**When To Use:**
- Processing lists from back to front
- Algorithms that need the final element
- Pattern matching on "everything before last" structure
- Building lists by appending elements

**Relationship to Cons:** Cons and Snoc are dual patterns. Cons works from the front (head/tail), Snoc works from the back (init/last).

**Related:** [Cons](#cons), [List Decomposition](../optics/list_decomposition.md)

---

## State {#state}

**Definition:** `State<S, A>` describes a computation that threads a state of type `S` through a sequence of steps. Running it returns a `StateTuple<S, A>` containing the result value and the next state. State changes are returned as values rather than applied to a shared mutable variable.

**Core Operations:**

| Operation | Purpose |
|---|---|
| `State.of(Function<S, StateTuple<S, A>>)` | Wrap a state-transition function. |
| `run(S)` | Supply the initial state and return the value and final state. |
| `State.pure(A)` | Return a value without changing the state. |
| `State.get()` | Read the current state as the result value. |
| `State.set(S)` | Replace the state, returning `Unit`. |
| `State.modify(Function<S, S>)` | Transform the state, returning `Unit`. |
| `State.inspect(Function<S, A>)` | Read a value from the state without changing it. |
| `map(f)` | Transform the result value, preserving the state transition. |
| `flatMap(f)` | Sequence another `State` using the state produced by the first. |

**Effect Path Equivalent:** Use [WithStatePath](../effect/advanced_effects.md#withstatepath-computation-with-memory) for fluent composition.

**Related:** [State Documentation](../monads/state_monad.md), [Monad](type-classes.md#monad), [Monad Transformer](type-classes.md#monad-transformer)

---

## TimeSource {#timesource}

**Definition:** `java.time.Clock` lifted into the effect world, so reading the time is a lazy, composable effect rather than a scattered `Instant.now()` that makes every timestamp untestable. `TimeSource.now()` returns an `IO<Instant>` (with `nowAsync()` for the deferred variant); nothing is read until the effect runs, and each run reads afresh. It is deliberately named `TimeSource`, not `Clock`, so it never clashes with `java.time.Clock`.

**Example:**
<!-- verify -->
```java
import org.higherkindedj.hkt.time.TimeSource;

TimeSource time  = TimeSource.system();         // production
TimeSource fixed = TimeSource.fixed(instant);   // deterministic in tests

IO<Reservation> reserve =
    time.now().map(t -> new Reservation(order.id(), t.plus(hold)));
```

**Testing:** inject `TimeSource.fixed(...)`, or `TimeSource.of(steppableClock)` with `hkj-test`'s `SteppableClock`, and time-dependent code becomes deterministic by moving the clock rather than sleeping.

**Related:** [TimeSource](../monads/io_monad.md), [IO](#io)

---

## Try

**Definition:** A type that captures the result of a computation that may throw an exception. Converts exception-based code into value-based error handling, making exceptions composable.

**Structure:** `Try<A>` is either `Success<A>` (computation succeeded) or `Failure` (exception was thrown).

**Example:**
<!-- verify -->
```java
// Wrapping exception-throwing code
Try<Integer> parsed = Try.of(() -> Integer.parseInt("42"));     // Success(42)
Try<Integer> failed = Try.of(() -> Integer.parseInt("abc"));    // Failure(NumberFormatException)

// For checked-throwing APIs, use Try.attempt with a CheckedSupplier
Try<String> contents = Try.attempt(() -> Files.readString(Path.of("data.txt")));

// Safe chaining - exceptions don't propagate
Try<String> result = parsed
    .map(n -> n * 2)
    .map(Object::toString);  // Success("84")

// Recovery from failure
Integer value = failed
    .recover(ex -> 0)        // Provide default on any exception
    .get();                  // 0

// Conditional recovery
Try<Integer> recovered = failed.recoverWith(ex -> {
    if (ex instanceof NumberFormatException) {
        return Try.success(0);
    }
    return Try.failure(ex);  // Re-throw other exceptions
});
```

**When To Use:**
- Wrapping legacy code that throws exceptions
- Making exception-based APIs composable
- When you want to defer exception handling

**Effect Path Equivalent:** Use [TryPath](effect-paths.md#effect-path) for fluent composition.

**Related:** [Try Documentation](../monads/try_monad.md), [TryPath](../effect/path_try.md)

---

## Tuple

**Definition:** An immutable, fixed-size container that groups multiple values of potentially different types into a single value. Higher-Kinded-J provides `Tuple2` through `Tuple12`, where the number indicates how many elements the tuple holds.

**Structure:** Each tuple is a Java `record` with typed accessors `_1()` through `_N()`.

**Example:**
<!-- verify -->
```java
// Create tuples using the factory method
Tuple2<String, Integer> pair = Tuple.of("Alice", 30);
Tuple3<String, Integer, Boolean> triple = Tuple.of("Alice", 30, true);

// Accessors
String name = pair._1();    // "Alice"
Integer age = pair._2();    // 30

// Mapping individual elements
Tuple2<String, String> mapped = pair.mapSecond(Object::toString);
// ("Alice", "30")

// Full map across all elements
Tuple3<Integer, String, String> transformed = triple.map(
    String::length, Object::toString, b -> b ? "yes" : "no"
);
// (5, "30", "yes")
```

**Available Arities:**
- `Tuple2<A, B>` through `Tuple5<A, B, C, D, E>` are hand-written
- `Tuple6` through `Tuple12` are generated by the `hkj-processor` annotation processor

**When To Use:**
- Accumulating values in for-comprehensions (tuples are used internally to carry bound values between steps)
- Returning multiple values from a function
- Grouping related values without defining a dedicated record

**Related:** [For Comprehension](../functional/for_comprehension.md), [Bifunctor](type-classes.md#bifunctor) (for `Tuple2`)

---

## Unit

**Definition:** A type with exactly one value (`Unit.INSTANCE`), representing the completion of an operation that doesn't produce a meaningful result. The functional equivalent of `void`, but usable as a type parameter.

**Example:**
<!-- verify -->
```java
// IO action that performs a side effect
Kind<IOKind.Witness, Unit> printAction =
    IO_OP.widen(IO.fromRunnable(() -> System.out.println("Hello")));

// Optional as MonadError<..., Unit>
MonadError<OptionalKind.Witness, Unit> optionalMonad = Instances.monadError(optional());
Kind<OptionalKind.Witness, String> empty =
    optionalMonad.raiseError(Unit.INSTANCE);  // Creates Optional.empty()
```

**When To Use:**
- Effects that don't return a value (logging, printing, etc.)
- Error types for contexts where absence is the only error (Optional, Maybe)

**Related:** [How the Encoding Works](../hkts/core-concepts.md)

---

## Validated

**Definition:** A type for accumulating multiple errors instead of failing fast on the first error. Unlike `Either`, which short-circuits on the first `Left`, `Validated` collects all errors using a `Semigroup`.

**Structure:** `Validated<E, A>` is either `Valid<A>` (success) or `Invalid<E>` (accumulated errors).

**Example:**
<!-- verify -->
```java
// Individual validations
Validated<List<String>, String> validName = Validated.valid("Alice");
Validated<List<String>, Integer> invalidAge = Validated.invalid(List.of("Age must be positive"));
Validated<List<String>, String> invalidEmail = Validated.invalid(List.of("Invalid email format"));

// Combine with Applicative - ALL errors accumulated
Semigroup<List<String>> listSemigroup = Semigroups.list();
Applicative<ValidatedKind.Witness<List<String>>> app = ValidatedMonad.instance(listSemigroup);

Validated<List<String>, User> result = VALIDATED.narrow(app.map3(
    VALIDATED.widen(validName),
    VALIDATED.widen(invalidAge),
    VALIDATED.widen(invalidEmail),
    User::new
));
// Invalid(["Age must be positive", "Invalid email format"])

// Convert from Either for fail-fast then accumulate pattern
Either<String, Integer> eitherResult = Either.left("First error");
Validated<String, Integer> validated =
    eitherResult.fold(Validated::invalid, Validated::valid);
```

**Modern accumulating idiom:** the canonical error channel is now [NonEmptyList](#nonemptylist), so `Validated.invalidNel("...")` and `Validated.validNel(value)` bake in the `Semigroup` and drop the manual `Semigroups.list()` argument. To build a record from several validated fields with every error located, use [Validated Assembly](optics.md#validated-assembly) (`Validated.fields()`), which reports each failure as a [FieldError](optics.md#fielderror).

**When To Use:**
- Form validation where all errors should be shown
- Batch processing where you want all failures reported
- Configuration validation
- Any scenario where fail-fast behaviour loses important information

**Effect Path Equivalent:** Use [ValidationPath](effect-paths.md#effect-path) for fluent composition.

**Related:** [Validated Documentation](../monads/validated_monad.md), [ValidationPath](../effect/path_validation.md), [NonEmptyList](#nonemptylist), [Validated Assembly](optics.md#validated-assembly), [FieldError](optics.md#fielderror)

---

## VStream

**Definition:** A lazy sequence of elements, each produced by a task only when you pull it. The task may block or fail. Nothing is read until a terminal operation runs the stream. You can run it as often as you like, unless it was built from an iterator or a Java `Stream`, which gives its elements only once.

**Structure:** `VStream<A>` has one abstract method, `pull()`, which gives a `VTask` of a step: an element with the rest of the stream, a skip, a failed element, or the end.

**Example:**
<!-- verify -->
```java
// Describing a stream (nothing is read yet)
VStream<Integer> numbers = VStream.range(0, 10);

// Limiting it and reading the first three elements
List<Integer> firstThree = numbers.take(3).toList().run();   // [0, 1, 2]
```

**When To Use:**
- Elements that arrive one at a time from work that may block or fail, such as a paged API
- Giving a value in place of a failed element, or keeping what was read when the source fails
- Stopping early without reading the rest of the source

**Effect Path Equivalent:** Use [VStreamPath](effect-paths.md#vstreampath) for fluent composition.

**Related:** [VTask](#vtask), [VStream Documentation](../monads/vstream.md), [VStreamPath](../effect/path_vstream.md)

---

## VTask

**Definition:** A description of work that may block or throw a checked exception, held as a `Callable` that nothing has run yet. You compose tasks first and choose afterwards how to run them: on the calling thread, on a virtual thread of its own, or at the same time as other tasks.

**Structure:** `VTask<A>` gives a value of type `A` when it runs, never `null`.

**Example:**
<!-- verify -->
```java
// Describing work (nothing runs yet)
VTask<Integer> task = VTask.of(() -> Integer.parseInt("42"));

// Running on the calling thread
Integer value = task.run();      // 42

// Holding a failure as a value instead of throwing it
Try<Integer> safe = task.runSafe();
```

**When To Use:**
- Work that blocks, or that throws a checked exception
- Running tasks at the same time, each on a virtual thread, with `Par`
- Replacing a `Callable` submitted to an `ExecutorService`

**Effect Path Equivalent:** Use [VTaskPath](effect-paths.md#vtaskpath) for fluent composition.

**Related:** [IO](#io), [VTask Documentation](../monads/vtask_monad.md), [VTaskPath](../effect/path_vtask.md), [Virtual Thread](concurrency.md#virtual-thread)

---

## Writer {#writer}

**Definition:** `Writer<W, A>` is a record pairing a computed value of type `A` with an accumulated log of type `W`. `flatMap` combines step logs through a `Monoid<W>`, so each step can add output without a mutable logger. `run()` returns the value; `exec()` returns the log.

**Core Operations:**

| Operation | Purpose |
|---|---|
| `Writer.value(Monoid<W>, A)` | Pair a value with the monoid's empty log. |
| `Writer.of(W, A)` | Pair a log with a value. |
| `Writer.tell(W)` | Add a log with `Unit` as the value. |
| `map(f)` | Transform the value, keeping the log. |
| `flatMap(Monoid<W>, f)` | Sequence another `Writer` and combine the logs. |
| `run()` | Return the value. |
| `exec()` | Return the log. |

**Effect Path Equivalent:** Use [WriterPath](../effect/advanced_effects.md#writerpath-accumulating-output) for fluent composition.

**Related:** [Writer Documentation](../monads/writer_monad.md), [Monoid](type-classes.md#monoid), [Monad Transformer](type-classes.md#monad-transformer)

---

**Previous:** [Type Classes](type-classes.md)
**Next:** [Effect Paths & Handlers](effect-paths.md)
