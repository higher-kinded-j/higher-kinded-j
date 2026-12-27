<!-- description: Process a sequence that arrives a page at a time with VStreamPath: elements are pulled only when asked for, and a terminal operation gives the VTaskPath that pulls them. -->

# VStreamPath

_A sequence pulled one element at a time, where producing an element can be a call._

~~~admonish abstract title="VStreamPath at a glance"
| | |
|---|---|
| **Holds** | a `VStream<A>`: zero or more values, each produced by a task when it is asked for |
| **Replaces** | a loop over a paginated API that collects every page into a list first, and a `Stream` whose elements need blocking calls |
| **Fails with** | the exception an element's task threw, when that element is pulled |
| **Runs when** | a terminal operation's `VTaskPath` is run, on the thread that runs it; [When Does It Run, and Where?](path_types.md#when-does-it-run) covers that `VTaskPath` |
| **Type page** | [VStream](../monads/vstream.md) |
| **Choose it when** | the values arrive over time, or there may be no end to them. For one deferred value, choose [VTaskPath](path_vtask.md); [Path Types Overview](path_types.md) compares the rest |
~~~

<!-- source: Georg Brandes, Ferdinand Lassalle (English edition), the end of the first chapter; wording checked in the book -->
> *"The stream of time sweeps away the errors, and leaves the truth for the inheritance of humanity."*
>
> — Georg Brandes, *Ferdinand Lassalle*

Brandes's stream flows whether or not anyone is watching. A `VStreamPath` is the other kind: nothing moves until a consumer asks, and a failure stays with the element that raised it.

~~~admonish info title="What You'll Learn"
- Walk a paginated source without loading every page
- Build a pipeline with `map`, `via`, `filter` and `take`
- Run a stream through a terminal operation, which gives a `VTaskPath`
- Reach into each element with an optic
- Choose between `VStreamPath`, `StreamPath` and `VTaskPath`
~~~

~~~admonish info title="Hands-On Learning"
[TutorialVStreamPath.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/concurrency/TutorialVStreamPath.java)
~~~

~~~admonish example title="See Example Code"
**The code on this page is [VStreamPathBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java) and its [VStreamPathBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBookTest.java)** - the page includes them directly, so they are compiled and tested with the library. A longer program: [VStreamPathExample.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/effect/VStreamPathExample.java).
~~~

## In use: the next orders to ship {#in-use}

Each night the order service walks through every order it holds. The store hands them over a page at a time, and each page is a blocking call.

The page's code needs these imports from the library:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
```

The warehouse wants only the first few that are still waiting to be shipped:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:all_orders}}
```

`vstreamUnfold` asks for page 0, then 1, and so on. Each call answers with a `Seed`, the page and the number to ask for next, or with an empty `Optional` to end the stream. `via` turns each page into its orders. `filter`, `map` and `take` then describe what to keep. None of that fetches a page. `toList()` gives a `VTaskPath`, and running it pulls orders one at a time until `take` has enough:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:outcomes}}
```

Two orders were wanted and the first page held both, so the store was asked for one page of its three. A test holds that, and that asking for a third order reads on to the third page:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBookTest.java:pulled}}
```

This is what pull-based means: the consumer sets the pace, and a page nobody needs is never fetched.

~~~admonish tip title="At the Spring boundary"
With the [Spring Boot starter](../spring/spring_boot_integration.md), a controller method returns the `VStreamPath` as it is, and the starter sends each element as a server-sent event as it is pulled.
~~~

~~~admonish tip title="You can ship now"
`Path.vstreamUnfold` or `Path.vstreamFromList` to make the stream, `filter`, `map` and `take` to shape it, and `toList().unsafeRun()` to run it are enough to walk a paginated source. The rest of the page lists the other operations, then the fine print.
~~~

## The methods {#the-methods}

| Method | What it does | Shown in |
|---|---|---|
| `Path.vstreamOf`, `vstreamFromList`, `vstreamRange`, `vstreamIterate`, `vstreamUnfold` and others | make a stream from values, a list, a range, a rule, or a call per element | [Creation](#creation) |
| `map`, `via`, `then`, `peek`, `zipWith` | change, expand, follow, watch or pair elements | [Core Operations](#core-operations) |
| `filter`, `take`, `drop`, `takeWhile`, `dropWhile`, `distinct`, `concat` | keep, limit, skip or join | [Stream-Specific Operations](#stream-specific-operations) |
| `toList`, `fold`, `headOption`, `exists`, `forEach` and others | run the stream, giving a `VTaskPath` | [Terminal Operations](#terminal-operations-bridging-to-vtaskpath) |
| `focus` | reach into each element with an optic | [Optics Focus Bridge](#optics-focus-bridge) |

### When another Path fits better {#choosing-the-right-path-type}

| Aspect | VStreamPath | StreamPath | VTaskPath |
|--------|-------------|------------|-----------|
| **Values** | Zero or more, lazy | Zero or more; eager via `Path.stream`; per run via `Path.streamIterate`, `StreamPath.fromSupplier`, `StreamPath.iterate`, and `StreamPath.generate` | Exactly one, deferred |
| **Evaluation** | Pull-based (lazy) | Deferred, rebuilt for each terminal operation | Deferred |
| **Execution** | The thread that runs the terminal task; parallel operations on virtual threads | Synchronous | The thread that runs the task; `runAsync` on a virtual thread |
| **Infinite sources** | Yes | Yes, from `Path.streamIterate` (`take`, `takeWhile`) | N/A |
| **Terminal result** | VTaskPath | Direct access | Direct access |
| **Backpressure** | Natural (pull model) | N/A (synchronous) | N/A (single value) |

Choose [StreamPath](../monads/stream_monad.md#on-a-streampath) for a list you already hold or a pure generator, where no element needs a call. Choose [VTaskPath](path_vtask.md) for one deferred value.

## Creation

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:creation}}
```

`Path.vstreamUnfold` makes each element with a call, as [the first example](#in-use) does for a page of orders. Nothing runs until a terminal operation's `VTaskPath` is run: building a stream only describes it.

## Core Operations

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:core}}
```

`then` is `via` that ignores the element: the second stream runs once for each element of the first, so after a stream of one element it simply follows it. `peek` watches each element go by and hands it on unchanged.

## Stream-Specific Operations

These have no counterpart on a Path that holds one value.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:stream_ops}}
```

| Operation | Description |
|-----------|-------------|
| `filter(predicate)` | Keep elements matching the predicate |
| `take(n)` | Limit to the first n elements |
| `drop(n)` | Skip the first n elements |
| `takeWhile(predicate)` | Take while predicate holds |
| `dropWhile(predicate)` | Skip while predicate holds |
| `distinct()` | Remove duplicate elements |
| `concat(other)` | Append another VStreamPath after this one |

~~~admonish warning title="Infinite Streams"
`distinct()` tracks seen elements in memory. On infinite streams, this grows
without bound. Combine with `take()` or `takeWhile()` to limit memory usage.
~~~

## Terminal Operations: Bridging to VTaskPath

Every terminal operation gives a `VTaskPath`: the many values become one deferred value, and running that path runs the stream.

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:terminal}}
```

| Terminal Operation | Return Type | Description |
|-------------------|-------------|-------------|
| `toList()` | `VTaskPath<List<A>>` | Collect all elements |
| `fold(identity, op)` | `VTaskPath<A>` | Left fold with seed |
| `foldLeft(identity, f)` | `VTaskPath<B>` | Left fold with accumulator |
| `foldMap(monoid, f)` | `VTaskPath<M>` | Map and combine via monoid |
| `headOption()` | `VTaskPath<Optional<A>>` | First element or empty |
| `lastOption()` | `VTaskPath<Optional<A>>` | Last element or empty |
| `count()` | `VTaskPath<Long>` | Count elements |
| `exists(predicate)` | `VTaskPath<Boolean>` | Any match (short-circuits) |
| `forAll(predicate)` | `VTaskPath<Boolean>` | All match (short-circuits) |
| `find(predicate)` | `VTaskPath<Optional<A>>` | First matching element |
| `forEach(consumer)` | `VTaskPath<Unit>` | Side effect per element |

### Chaining After Terminal Operations

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/vstream/VStreamPathBook.java:chaining}}
```

## Optics Focus Bridge

`focus` reaches into each element with an optic. With a `FocusPath` it gives the field of every element. With an `AffinePath` it leaves out each element the optic does not match:

<!-- verify -->
```java
VStreamPath<String> activeUserNames = Path.vstream(userStream)
    .filter(user -> user.isActive())
    .focus(userNameLens)
    .map(String::toUpperCase)
    .take(10);
```

A focus that is null fails the stream. To leave such an element out instead, use `focus(path.nullable())`. [Effects with Optics](focus_integration.md) covers `focus` on every Path.

## Conversions

`first()` and `last()` give a `VTaskPath` of one element, and fail on an empty stream. `toStreamPath()`, `toListPath()` and `toNonDetPath()` run the whole stream at the call and hold its elements in memory, so bound an endless stream with `take` or `takeWhile` first. [Type Conversions](conversions.md) lists each with what it does.

## From Each Traversal

`VStreamPath.fromEach` turns any structure with an `Each` traversal into a lazy stream of its elements:

<!-- verify -->
```java
List<String> data = List.of("alpha", "beta", "gamma");

VStreamPath<String> elements = VStreamPath.fromEach(data, listEach);
// Lazy stream: ["alpha", "beta", "gamma"]
```

A null element is left out, since the stream's element type is non-null; a `TraversalPath`'s `toVStreamPath` leaves one out the same way.

## Where VStreamPath Fits

`VStreamPath` implements these [capabilities](capabilities.md):

- **`Chainable<VStreamPath<?>, A>` brings `map`, `zipWith`, `via` and `then`.**
- **`Deferred` marks it as lazy.** The [HKJ checker](../tooling/compile_checks.md) reports one dropped as a bare statement, since it would never run.

It is not `Effectful`, so it has no `unsafeRun()`. A terminal operation such as `toList()` gives a `VTaskPath`, and that path's `unsafeRun()` or `runSafe()` runs the stream. It does not implement `Recoverable` either, so code written for any `Recoverable` Path does not accept one. It has `recover` and `recoverWith` of its own, which [When an element fails](../monads/vstream.md#when-an-element-fails) describes.

```mermaid
flowchart TD
    accTitle: Where VStreamPath sits among the capabilities
    accDescr: Combinable extends Composable, Chainable extends Combinable, and Effectful extends Chainable. Deferred extends Composable. VStreamPath implements Chainable and Deferred. VTaskPath and IOPath implement Effectful and Deferred.
    COMP["Composable<br/>map, peek"]
    COMB["Combinable<br/>zipWith"]
    CHAIN["Chainable<br/>via, flatMap, then"]
    EFF["Effectful<br/>unsafeRun, runSafe"]
    DEF["Deferred<br/>lazy until run"]
    VS["VStreamPath<br/>(lazy stream)"]
    VT["VTaskPath, IOPath<br/>(single value)"]

    COMP --> COMB --> CHAIN --> EFF
    COMP --> DEF
    CHAIN --> VS
    DEF --> VS
    EFF --> VT
    DEF --> VT

    classDef capability fill:#8caaee,stroke:#1e66f5,color:#232634
    classDef path fill:#a6d189,stroke:#40a02b,color:#232634
    class COMP,COMB,CHAIN,EFF,DEF capability
    class VS,VT path
```

In words: `VStreamPath` stops at `Chainable`, while `VTaskPath` and `IOPath` go on to `Effectful`. All three are `Deferred`. Each arrow points from a capability to the capability that extends it, or to the Path that implements it.

**Package**: `org.higherkindedj.hkt.effect`
**Module**: `hkj-core`

## The fine print {#the-fine-print}

- **A stream never holds a null element.** `Path.vstreamPure(null)` and a null among `vstreamOf`'s values throw at the call. A null in a list, a generator or a `map` function's result fails the stream when that element is pulled.
- **Each run walks the source again.** Run a terminal operation's `VTaskPath` twice and the pages are fetched twice.
- **Collecting everything reads one page past the end**, since an empty page is how `vstreamUnfold` learns there are no more.
- **A stream with no end needs a bound** before `toList`, `fold`, `count` or a conversion that holds every element.

~~~admonish tip title="See Also"
- [VStream](../monads/vstream.md): the type a `VStreamPath` holds
- [Parallel Operations](../monads/vstream_parallel.md): `parEvalMap`, `merge`, chunking and windows over time
- [VTaskPath](path_vtask.md): what every terminal operation gives
- [Each Type Class](../optics/each_typeclass.md): the traversal `fromEach` takes
~~~

---

**Previous:** [IOPath](path_io.md)
**Next:** [FreePath](path_free.md)
