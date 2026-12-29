# Effect Path Cookbook

_Recipes for a service that already returns Paths, each one tested code from the order service._

## Find your recipe {#quick-reference}

| You want to | Recipe |
|---|---|
| Check a request whose parts have parts, and name every fault by its path | [A nested request](#nested-validation) |
| Turn a repository's "nothing found" into an error the caller can act on | [From repository to service](#repository-pattern) |
| Ask a second source when the first fails, and report each failure | [Fallback sources](#service-with-fallbacks) |
| Say which step failed, without losing the error that stopped it | [Error enrichment](#error-enrichment) |
| Carry on with a default, and leave a record that you did | [Recovery with logging](#recovery-with-logging) |
| Answer a caller that expects an `Optional` or an exception | [Leaving Paths at the edge](#exposing-to-non-path-consumers) |
| Test a method that returns a Path | [Testing](#testing-patterns) |

For these jobs, the recipe is on the page that teaches them:

| You want to | Go to |
|---|---|
| Check one request's fields, and keep every error | [ValidationPath](path_validation.md#in-use) |
| Chain calls that each need the last one's answer | [Capstone: Placing an Order](capstone.md#the-method) |
| Open a resource and be sure it is closed | [IOPath: Resource Management](path_io.md#resource-management) |
| Describe work now and run it later | [IOPath](path_io.md#in-use) |
| Make independent calls at the same time | [Parallel Composition](composition.md#parallel-composition) |
| Try a failed call again | [Retry on a Path](../resilience/retry.md#path-native-retry) |
| Try again, then ask a backup, then use a default | [Resilience Patterns](advanced_topics.md#resilience-patterns) |
| Stop calling a service that is down | [A Breaker on a Path](../resilience/circuit_breaker.md#path-native-circuit-breakers) |
| Put code that throws, or returns an `Optional` or a future, on a Path | [Coming from `try`/`catch`, `Optional` and `CompletableFuture`](migration_cookbook.md) |
| See the mistakes others make | [Common mistakes](composition.md#common-mistakes), and [Convert at boundaries](conversions.md#convert-at-boundaries) |

---

<!-- source: Hunter S. Thompson, "Fear and Loathing at the Super Bowl", Rolling Stone 155, 28 February 1974; collected in The Great Shark Hunt -->
> *"When the going gets weird, the weird turn pro."*
>
> — Hunter S. Thompson, "Fear and Loathing at the Super Bowl", *The Great Shark Hunt*

Every service gets weird in time: a form inside a form, a rate service that is down on a Monday, a caller that will only take an exception. These recipes are for those days.

~~~admonish example title="See Example Code"
**The code on this page is [CookbookBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java) and its [CookbookBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookTest.java).**
~~~

The recipes use these imports:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
```

---

## A nested request {#nested-validation}

A checkout form holds a buyer and an address, and each has fields of its own:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:nested_types}}
```

Give each part a method that checks it, and put the parts together the way the form does. A part the client left out arrives as `null`, so each method refuses that first:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:nested}}
```

Each field's check says only what is wrong, and knows nothing of where it is used. The `Nel` in `validNel` and `invalidNel` is `NonEmptyList`, so a refused form always has a first error:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:nested_checks}}
```

`field("buyer", …)` puts `buyer.` in front of every error from inside it. So one run reports faults at any depth, each under the path the client sent:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:nested_outcomes}}
```

A part the client may leave out becomes an `Optional`, and is still checked when it is there:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:nested_optional}}
```

`address` can check any address in this way, whatever its field is called. For a part that repeats, such as an order's lines, see [Locating a line](path_validation.md#locating-a-line).

---

## From repository to service {#repository-pattern}

A repository answers "nothing found" with an empty `Optional`. Only the service knows whether that is an error, so it converts the empty `Optional` to one there:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:boundary}}
```

`findChangeable` starts from `find`, so each rule is written once, and each refusal has a type of its own:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:boundary_outcomes}}
```

Leave the repository returning `Optional`. Another caller may treat the same empty answer as good news, such as a check that an order number is free.

---

## Fallback sources {#service-with-fallbacks}

Ask the live rate service, then the stored rate, then use a fixed one. Each failure is worth a warning, even when the next source answers:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:fallback}}
```

`orElse` takes a supplier, so the stored rate is asked for only when the live one fails. With both sources down, `warn` is called twice and the fixed rate is used:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:fallback_outcomes}}
```

`peekFailure` sees a failure and leaves it in place. The last `recover` handles every exception, a bug in `Rates` included. Where that matters, [recover only what you expect](migration_cookbook.md#recipe-1-trycatch-to-trypath).

---

## Error enrichment {#error-enrichment}

`PaymentDeclined` says what went wrong, but not which step was running. `mapError` adds the step, and keeps the first error inside the new one. `charge` calls the payment gateway:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:enrich}}
```

The caller can log the step, and still switch on the cause:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:enrich_outcomes}}
```

~~~admonish warning title="Keep the error, not its text"
Turning the error into a message throws away what the caller needs:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:flattened}}
```

A refused card and a missing order now give the same `Left`, so no caller can answer one with a 402 and the other with a 404. Write the message at the edge, where the error is shown to someone.
~~~

---

## Recovery with logging {#recovery-with-logging}

`recover` turns a failure into a value, and the failure is then gone. Report it in the same step:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:logged}}
```

The function runs only on a failure, so a success logs nothing. Pass the logger in as a `Consumer<String>`, such as `log::warn`, and a test can collect the warnings in a list.

Use a default only where a wrong answer does little harm. A missing recommendation can become an empty list; a missing price should stay an error.

---

## Leaving Paths at the edge {#exposing-to-non-path-consumers}

Some callers will not take a Path: a framework that expects an `Optional`, or older code that expects an exception. Keep the Path method, and add a thin one beside it:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/cookbook/CookbookBook.java:expose}}
```

`fold` makes both outcomes give an `Order` or throw, so no branch is forgotten. The exception carries the `OrderError`, so an exception handler can still switch on it.

~~~admonish tip title="At the Spring boundary"
A Spring controller needs neither method. It can return the `EitherPath`, and the [starter writes the response](capstone.md#spring-boundary).
~~~

---

## Testing {#testing-patterns}

A method that returns a Path needs no mocks to test its failures, because a failure is a value to compare. The assertions come from [`hkj-test`](../tooling/test_assertions.md) and AssertJ, and the stubs are ordinary classes:

<!-- verify -->
```java
import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;
```

### Test each outcome {#testing-success-and-failure}

In these tests, `orders()` is an in-memory repository. It has two orders, `PLACED` and `SHIPPED`, and none under the id `UNKNOWN`:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookTest.java:test_outcomes}}
```

`hasLeft` compares the whole error, so the test also checks which order was refused.

### Test that a failure stops the chain {#testing-error-propagation}

The outcome alone does not show that later steps were skipped. `PaymentGateway` has one method, so a lambda can stand in for it and count its calls:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookTest.java:test_stops}}
```

### Test every fault in a form {#testing-every-fault}

`hasFieldErrors` takes each error as `path: message`:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookTest.java:test_fields}}
```

### Test a rule over many inputs {#property-based-testing}

An example test covers the cases you thought of. A property states a rule, and [jqwik](https://jqwik.net/) tries it on many combinations of inputs. Here the rule is that an address has one fault for each blank field:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookPropertyTest.java:test_property}}
```

### Test a deferred Path {#testing-deferred-effects}

An `IOPath` does nothing until it is run. A test can check that nothing has happened before the run, and that the work is done after it. `runSafe()` gives a `Try`, so an exception is a value here too:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/cookbook/CookbookBookTest.java:test_deferred}}
```

~~~admonish tip title="See Also"
- [Composition Patterns](composition.md): `via`, `zipWith` and `recover`, and when to use each
- [Capability Interfaces](capabilities.md): Which Path has which operation
- [Validated Assembly](../monads/validated_assembly.md): `fields()` and `accumulate()` in full
~~~

---

**Previous:** [Coming from try/catch, Optional and CompletableFuture](migration_cookbook.md)
**Next:** [Effects with Optics](focus_integration.md)
