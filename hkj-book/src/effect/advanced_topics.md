# Advanced Paths

## _Advanced Effect Topics_

> *"The Cryptonomicon was like an idea that had been exploded into a thousand
> fragments and scattered across the world... You had to pick up all the
> pieces and fit them together just right for any of it to make sense."*
>
> — Neal Stephenson, *Cryptonomicon*

Stephenson's observation about scattered fragments applies equally to
advanced effect patterns. Stack safety, resource management, parallel
execution, resilience: these are the fragments that, assembled correctly,
transform fragile code into production-ready systems. Each piece makes
sense alone; together they unlock capabilities that would otherwise require
external frameworks or unsafe compromises.

This chapter explores advanced capabilities that build on the core Path types:
stack-safe recursion, DSL building, resource management, parallelism, and
resilience. These aren't academic exercises. They're the patterns that emerge
when simple composition meets real-world demands.

~~~admonish info title="In this section"
This page is the narrative tour; the pages it links hold the detail.

- **Environment and request data**: [Reader, State and Writer Paths](advanced_effects.md), with [RequestContext](context_request.md), [SecurityContext](context_security.md) and [Context vs ConfigContext](context_vs_config.md)
- **Programs as data**: [Effect Handlers](effect_handlers_intro.md)
- **Combined effects**: [Effect Contexts](effect_contexts.md), most of which wrap a monad transformer; the [Transformers chapter](../transformers/ch_intro.md) lists them
- **Resilience**: the [Resilience Patterns](../resilience/ch_intro.md) sub-chapter
- **Path types this page tours**: [TrampolinePath](../monads/trampoline_monad.md), on its Foundations page, and [FreePath](path_free.md) and [FreeApPath](path_freeap.md), each with a page under [Path Types Overview](path_types.md)

Assumes comfort with the everyday path types and the ForPath comprehension API.
~~~

~~~admonish info title="What You'll Learn"
- Say when a recursion needs `TrampolinePath`, and read one written as steps
- Read a `FreePath` program, and run it with an in-memory interpreter
- Release a resource with `bracket`, whatever the use does
- Take the first of two answers with `race`, and say when `parZipWith` fits instead
- Put a retry and a fallback in one chain, and find the page that holds each topic's detail
~~~

~~~admonish example title="See Example Code"
- [TrampolinePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/TrampolinePathExample.java) - Stack-safe recursion patterns
- [FreePathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/FreePathExample.java) - DSL building and interpretation
- [ResourceManagementExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ResourceManagementExample.java) - Safe resource handling
- [ParallelExecutionExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ParallelExecutionExample.java) - Concurrent operations
- [ResilienceExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/ResilienceExample.java) - Retry and backoff patterns
~~~

---

## Stack-Safe Recursion with TrampolinePath {#stack-safe-recursion-with-trampolinepath}

> *"Randy had learned that the science of secrecy was really about recursion.
> Even after you'd encrypted something, you had to worry about whether the
> encrypted thing was encrypted safely."*
>
> — Neal Stephenson, *Cryptonomicon*

*Looking for the API reference? See [TrampolinePath](../monads/trampoline_monad.md). This section is the narrative: when stack safety matters and how trampolining converts unbounded recursion into a constant-space loop.*

Recursion is elegant, until it overflows your stack. Java's call stack is
finite, typically 512KB to 1MB depending on configuration. A recursive
algorithm that works beautifully for small inputs becomes a `StackOverflowError`
waiting to happen once the depth exceeds a few thousand calls.

`TrampolinePath` eliminates this limitation through *trampolining*: converting
recursive calls into a loop that consumes constant stack space regardless of
depth. The recursive structure of your algorithm remains; the stack overflow
doesn't.

The [Trampoline](../monads/trampoline_monad.md) page's own example shows the shape. A sum to a million would need a million stack frames. Held as steps, it needs one loop:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/trampoline/TrampolineBook.java:path}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/trampoline/TrampolineBook.java:path_run}}
```

`Path.trampolineDone` ends the recursion, and `Path.trampolineDefer` holds the next call without making it. `run()` then works through the held steps in a loop, so the depth of the recursion becomes a count of iterations.

The Trampoline page has the rest:

- [how each kind of recursive call becomes a step](../monads/trampoline_monad.md#each-kind-of-call-as-a-step)
- [two functions that call each other](../monads/trampoline_monad.md#two-functions-that-call-each-other)
- the conversions to `IOPath` and `LazyPath`, in its [methods table](../monads/trampoline_monad.md#methods)
- [when plain recursion is enough](../monads/trampoline_monad.md#when-to-use-trampoline)

---

## Building DSLs with Free Structures

> *"The key to the whole thing was that Turing had taken the seemingly useless
> ability to write numbers down and combined it with a few simple rules. From
> this, everything else followed."*
>
> — Neal Stephenson, *Cryptonomicon*

*Looking for the API reference? See [FreePath](path_free.md), [FreeApPath](path_freeap.md), and [Effect Handlers](effect_handlers_intro.md) for interpreter patterns. This section is the narrative: why programs-as-data, what Free buys you, and how to interpret one.*

Sometimes you want to describe a computation without immediately executing it.
You might want to:

- Test the same program against mock and real interpreters
- Optimise the program before running it
- Log or serialise what the program *would* do
- Run the same description in different contexts

Free structures (`FreePath` and `FreeApPath`) let you build domain-specific
languages (DSLs) where the program is *data* that can be inspected, transformed,
and interpreted later.

The order service's cancellation rule is such a program. It asks for a line's price, and cancels the order when the price is over a limit:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/free/FreeBook.java:program}}
```

`priceOf` and `cancel` each hold one instruction, as [Free](../monads/free_monad.md) shows. Calling `cancelIfOver` prices nothing and cancels nothing. An interpreter decides what each step means. Here `InMemoryOrders` is that interpreter, an in-memory store, which is all a test needs:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/free/FreeBook.java:run}}
```

`foldMap` runs the program through the interpreter into `Id`, the monad that adds nothing, and `ORDER_OPS` is the instruction set's `Functor`.

`FreeApPath` gives up `via`, so no step may depend on an earlier result. In return, the whole program can be inspected before any of it runs, and its independent steps can be batched or run at once.

The type pages have the rest:

- [FreePath](path_free.md): [defining the instructions](path_free.md#defining-a-dsl), [writing interpreters](path_free.md#interpreters), and [when to use a Free structure](path_free.md#when-to-use)
- [FreeApPath](path_freeap.md): [the two compared](path_freeap.md#freepath-vs-freeappath), and static analysis
- [Effect Handlers](effect_handlers_intro.md): the order service's instruction sets, with the wiring generated

---

## Resource Management

> *"He had learned to think of the system as a living thing, with resources
> that had to be carefully husbanded."*
>
> — Lionel Davidson, *Kolymsky Heights*

Davidson's protagonist survived the Siberian wilderness by meticulous resource
management. Software faces analogous challenges: database connections, file
handles, network sockets. Acquire them, use them, release them, and make
absolutely certain the release happens even when something goes wrong.

### The bracket Pattern {#the-bracket-pattern}

The order service writes each payment to a ledger. `bracket` names the three parts: open, use and release. The release runs whether the write returned or threw, and the path gives the number of lines the ledger then holds:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/io/IOPathBook.java:record}}
```

[IOPath](path_io.md#resource-management) has the rest:

- [`bracket` and `bracketIO`](path_io.md#bracket), and [`withResource`](path_io.md#withresource) for an `AutoCloseable`
- [`guarantee`](path_io.md#guarantee), for a cleanup with no resource to open
- [nested resources](path_io.md#nested-resources), released in reverse order
- [which exception is reported when the release itself throws](path_io.md#when-the-release-throws)

---

## Parallel Execution

> *"In cryptography, you sometimes have to try many keys simultaneously.
> The first one that works wins."*
>
> — Neal Stephenson, *Cryptonomicon*

*Looking for parallel ForPath comprehensions specifically? See [ForPath Parallel Composition](forpath_comprehension.md#forpath-parallel-composition). This section is the narrative: why independent calls need not wait for each other.*

Some computations are independent. Fetching user data and fetching preferences
don't depend on each other; why wait for one to finish before starting the other?

The order service asks two couriers for a delivery quote, and takes whichever answers first:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/composition/CompositionBook.java:race}}
```

`quote` wraps a courier's blocking call in an `IOPath`. Both calls start at once, each on a virtual thread of its own. A courier that fails leaves the race to the other, so one outage does not lose the quote. When both answers are needed, `parZipWith` makes the two calls at once and joins their results.

[Parallel Composition](composition.md#parallel-composition) has the rest:

- [`parZipWith`](composition.md#expressing-parallelism-with-parzipwith), with [`parZip3` and `parZip4`](composition.md#n-ary-parallel-composition) for three or four calls
- [`parSequenceIO`](composition.md#list-parallelism-with-parsequenceio), for a list of calls
- [`race`](composition.md#racing-computations), with what a race does not do, and [`raceIO`](composition.md#racing-more-than-two) for more than two
- [when to stay sequential](composition.md#sequential-vs-parallel-the-decision)

---

## Resilience Patterns {#resilience-patterns}

> *"The protocol specified exponential backoff: wait one second, try again;
> wait two seconds, try again; wait four seconds..."*
>
> — Neal Stephenson, *Cryptonomicon*

*This section is the conceptual primer. The dedicated [Resilience Patterns](../resilience/ch_intro.md) sub-chapter goes much deeper into Retry, Circuit Breaker, Bulkhead, and Saga, including the `ResilienceBuilder` for composing multiple patterns.*

Networks fail. Services timeout. Databases hiccup. Resilient code doesn't
assume success; it plans for failure and recovers gracefully.

A retry is a step in a chain like any other, so it composes with the recovery methods. Here the primary source is retried with exponential backoff. A backup takes over when those attempts run out, and a default ends the chain:

<!-- verify -->
```java
IOPath<Data> robust = Path.io(() -> primarySource.fetch())
    .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofSeconds(1)))
    .handleErrorWith(e -> {
        log.warn("Primary exhausted, trying backup", e);
        return Path.io(() -> backupSource.fetch())
            .withRetry(RetryPolicy.fixed(2, Duration.ofMillis(100)));
    })
    .handleError(e -> {
        log.error("All sources failed", e);
        return Data.empty();
    });
```

`IOPath`, `VTaskPath` and `CompletableFuturePath` each take a policy through `withRetry`. The Resilience pages have the rest:

- [Retry](../resilience/retry.md): [the policies](../resilience/retry.md#retrypolicy), [choosing a backoff](../resilience/retry.md#choosing-a-backoff-strategy), and [what happens when the attempts run out](../resilience/retry.md#handling-exhausted-retries)
- [Combined Patterns](../resilience/combined.md): the order in which retry, circuit breaker, bulkhead and timeout wrap one another
- [IOPath](path_io.md#retry-inside-a-resource): a retry inside an open resource

---

## Summary

| Capability | Type/Method | Use Case | Taught on |
|------------|-------------|----------|-----------|
| Stack-safe recursion | `TrampolinePath` | Deep recursion, mutual recursion | [Trampoline](../monads/trampoline_monad.md) |
| Monadic DSLs | `FreePath` | Interpretable sequential programs | [FreePath](path_free.md) |
| Applicative DSLs | `FreeApPath` | Static analysis, parallel-friendly programs | [FreeApPath](path_freeap.md) |
| Resource safety | `bracket`, `withResource` | Files, connections, cleanup | [IOPath](path_io.md#resource-management) |
| Cleanup guarantee | `guarantee` | Ensure finalisers run | [IOPath](path_io.md#guarantee) |
| Parallel binary | `parZipWith` | Two independent computations | [Composition Patterns](composition.md#parallel-composition) |
| Parallel n-ary | `parZip3`, `parZip4` | 3-4 independent computations | [Composition Patterns](composition.md#n-ary-parallel-composition) |
| Parallel list | `parSequenceIO` | Dynamic number of computations | [Composition Patterns](composition.md#list-parallelism-with-parsequenceio) |
| First success | `race`, `raceIO` | Redundant sources | [Composition Patterns](composition.md#racing-computations) |
| Retry with backoff | `RetryPolicy`, `withRetry` | Transient failures | [Retry](../resilience/retry.md) |

These patterns are the fragments Stephenson described: individually useful,
collectively transformative. Combined with the core Path types from earlier
chapters, they provide a comprehensive toolkit for building robust, composable
systems that handle the full spectrum of real-world complexity.

~~~admonish tip title="See Also"
- [Trampoline Monad](../monads/trampoline_monad.md) - Underlying type for TrampolinePath
- [Free Monad](../monads/free_monad.md) - Underlying type for FreePath
- [Free Applicative](../monads/free_applicative.md) - Underlying type for FreeApPath
- [IO Monad](../monads/io_monad.md) - Resource and parallel operations
~~~

---

**Previous:** [Worked Example: Effects Meet Optics](capstone_focus_effect.md)
**Next:** [Reader, State and Writer Paths](advanced_effects.md)
