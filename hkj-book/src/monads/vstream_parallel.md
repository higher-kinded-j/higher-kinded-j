<!-- description: Run several VStream elements' tasks at once with VStreamPar, batch elements by number or group them into time windows, and merge streams. -->

# Parallel Operations: Several Elements at Once

_Run the tasks for several elements at the same time, group elements by number or by time, and merge streams._

~~~admonish info title="What You'll Learn"
- Run several elements' tasks at once, up to a limit you set, keeping their order or taking each result as it arrives
- Say how far each operation reads ahead of the consumer, and which thread reads the source
- Choose a concurrency, and keep going when one element's task fails
- Batch elements for one call, or group them into windows by when each happened, late ones included
- Merge streams read at the same time
~~~

~~~admonish example title="See Example Code"
**The code on this page is [VStreamParBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java)**: the page includes it, so the build compiles and runs it. [VStreamParBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBookTest.java) holds what the page says each operation does.
~~~

---

## Several quotes at once {#several-quotes-at-once}

`mapTask` runs one element's task at a time, so four courier quotes that each take a second take four seconds. `VStreamPar` runs several at once, each on a virtual thread.

The code on this page uses the order feed and the `Courier` from the [VStream](vstream.md#reading-a-feed-one-page-at-a-time) page, with these imports:

<!-- verify -->
```java
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamPar;
import org.higherkindedj.hkt.vstream.Watermark;
import org.higherkindedj.hkt.vstream.Windowed;
import org.higherkindedj.hkt.vtask.VTask;
```

The paid orders are the stream to quote for, and `ZONED_COURIER` quotes by where each customer lives, so each quote shows which order it belongs to:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:paid}}
```

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:zoned}}
```

`parEvalMap(stream, concurrency, f)` asks for up to `concurrency` quotes at once, and gives them in the orders' order:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:in_order}}
```

It works a batch at a time. A pull reads up to `concurrency` elements from the source, forks a task for each, and waits for every task in the batch. It answers that pull with the first result, and answers the pulls after it from the rest of the batch:

```mermaid
%%{init: {"sequence": {"actorMargin": 20, "diagramMarginX": 10}}}%%
sequenceDiagram
    accTitle: How parEvalMap answers the pulls for four quotes
    accDescr: The first pull reads four paid orders from the source, forks a quote task for each, and waits for all four before it answers with the first quote. The next three pulls are answered from the batch. The fifth pull starts the next batch: it reads the source again, finds its end, and answers Done.
    participant L as toList
    participant P as parEvalMap(4)
    participant S as paid orders
    participant Q as quote tasks
    L->>P: pull 1
    P->>S: read four orders
    P->>Q: fork four quotes
    Q-->>P: all four quotes
    P-->>L: Emit 4.99
    L->>P: pulls 2 to 4
    P-->>L: Emit 6.49, 3.99, 5.49
    L->>P: pull 5
    P->>S: read
    S-->>P: Done
    P-->>L: Done
```

The arrows to the right are pulls and forks, and the dashed arrows back are what each gives. A batch's results wait for its slowest task. The source is read again only after every result of the batch has been taken. The [tail](vstream.md#what-a-pull-gives) of the batch's last result is the next batch, so pull 5 reads the source and finds its end.

The source is read on the thread that pulls, and each task runs on a virtual thread of its own. That thread sees the caller's bindings of every [registered](context_scoped.md#which-threads-see-a-binding) `ScopedValue` key, and holds its values of [registered thread-locals](context_scoped.md#a-thread-local-of-your-own). A `concurrency` of 1 runs the tasks one at a time, as `mapTask` does, but each on a virtual thread.

## In order, or as each arrives {#in-order-or-as-each-arrives}

When the order of the results does not matter, `parEvalMapUnordered` gives each one as its task completes, so a slow quote holds back only itself:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:as_they_arrive}}
```

The quotes arrive in whatever order the courier answers, so the example sorts them to show they are all there.

| | `parEvalMap` | `parEvalMapUnordered` |
|---|---|---|
| Order of the results | The elements' order | The order the tasks complete |
| A slow task holds back | Its whole batch, and the next | Only its own result |
| Reads ahead of the consumer | A batch of up to `concurrency` elements | Up to `concurrency` elements whose results are not yet pulled |
| Reads the source on | The thread that pulls | A virtual thread of its own |
| Tasks see the caller's registered `ScopedValue` bindings and thread-locals | Yes | No |

`parEvalMapUnordered` starts the next element's task each time you take a result. If you stop reading part-way, close the tail you hold, or the run's thread is left waiting. `take` and the other operations that stop early close it for you.

`parEvalFlatMap(stream, concurrency, f)` builds the stream `f` gives for each element, up to `concurrency` at once through `parEvalMap`, then reads those streams one after another, in order. Closing it closes each stream it built but never reached, so their finalisers run when a `take` stops early or a failure ends the stream first.

## Choosing a concurrency {#choosing-a-concurrency}

For tasks that wait on I/O, such as calls to another service, set `concurrency` to the number of calls that service accepts at once. Virtual threads make the waiting cheap, so the service's limit is the one that counts. For tasks that compute, more than `Runtime.getRuntime().availableProcessors()` gains nothing, since that is how many virtual threads run at once by default. Each stage of a pipeline takes its own `concurrency`, so a stage that downloads can run eight at once and the stage that uploads after it two.

## When a task fails {#when-a-task-fails}

A task that fails makes its element a failure in its place, as a failed `mapTask` task does, and the other tasks run on. `PATCHY_COURIER`, from [When an element fails](vstream.md#when-an-element-fails), quotes 4.99 for every order but cannot quote for Edsger, and `FLAT_RATE` is 9.99:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:failures}}
```

Without a `recover`, the stream fails with the courier's own exception when it reaches Edsger's quote. A `recover` after the parallel operation gives a value in its place, and the stream goes on with the next quote. `parEvalMapUnordered` hands on a task's failure as the task completes, as it does a result. In `parEvalFlatMap`, a call of `f` that fails is a failed task, so `recover` gives one value in place of the stream that call would have built.

Two failures still end the stream. A function that throws, rather than returning a task that fails, ends it as it would `mapTask`, so do the work inside the task, as `VTask.of` does. A task that fails with an `InterruptedException` ends it at once: the tasks still running are cancelled, and `parEvalMap` hands on none of that batch's results. A `recover` after it lets the interrupt through, as [Running a stream](vstream.md#running-a-stream) says, so the run fails with it.

A failed element from further up is handed on in the same way. When a `mapTask` task fails before the parallel operation, its element passes through as a failure, so a `recover` after the parallel operation gives a value in its place and the stream goes on. `parEvalMap`, `parEvalMapUnordered` and `parEvalFlatMap` all do this, while a merge of several streams ends there. Any other failure further up, such as a `map` that throws, ends the stream, after the elements read before it.

## Chunking operations {#chunking-operations}

`chunk(size)` groups elements into batches of up to `size`, and `chunkWhile` starts a new batch wherever a test fails between neighbours:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:chunks}}
```

Each batch is a [`NonEmptyList`](nonemptylist_monad.md), since a chunk is given only once it holds an element, so `head()` and `reduce` on it always have a value. The last chunk may be shorter, and an empty stream gives no chunks. A `size` larger than the stream, even `Integer.MAX_VALUE`, gives one chunk of every element, without reserving room for the rest. A `parEvalMap` `concurrency` that large reads the whole stream as one batch in the same way.

A batch suits a call that takes several elements at once, such as a warehouse that packs a list of orders:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:warehouse}}
```

`chunk` followed by `parEvalMap` makes one call for each batch, with up to `concurrency` calls at once. The warehouse's `pack` blocks and can throw, so each call runs as a task. `mapChunked(size, f)` suits a function that cannot fail and does not block: it applies `f` to each batch and flattens the lists it gives:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:packed}}
```

## Windows over time {#windows-over-time}

For a question about a period, such as the orders placed in each minute, `windowByTime(size, timeOf, watermark)` groups the elements by when each happened, which `timeOf` gives. Other streaming libraries call these tumbling windows over event time:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:by_minute}}
```

The watermark is a time: every order placed up to it is taken to have arrived, so a window closes when it reaches the window's end. `Watermark.boundedLateness` keeps the watermark ten seconds behind the latest order seen, so the minute from 09:00 is given once an order placed at 09:01:10 or later arrives. Any order for that minute after that is late.

Each result is a `Windowed`, either a `Window` or a `Late` element. The type is sealed, so a `switch` has to handle both:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:window_or_late}}
```

To leave late elements out, give nothing for them:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:per_minute}}
```

To correct a count already given, add a late element to it by its `start()`, even if it is the first for that window:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:corrected}}
```

Here six orders reach the feed. Edsger's was placed at 09:00:58 and arrives after Alan's, placed at 09:01:04. Ken's was placed at 09:00:20 and arrives last:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:windows}}
```

Edsger's order is in its own minute, though it arrived after one from the next. Barbara's, placed at 09:01:30, closes the first minute, so Ken's is `Late`, and only the corrected count has it.

| Question | Answer |
|---|---|
| Which times are in a window? | From its `start()` up to, and not including, its `end()` |
| Where do windows start? | At multiples of `size` from 1970-01-01T00:00Z, so days start at midnight UTC, and seven-day windows on a Thursday |
| Which elements are late? | Only those whose window has closed. An element further behind than the lateness still goes in its window while that is open |
| What does a period with no elements give? | Nothing |
| In what order are windows given? | In time order, each with its elements in the order they arrived |
| What happens when the stream ends? | The windows still open are given |
| What happens when the source goes quiet? | The open windows wait for the next element, since no clock closes them |
| What happens when an element has failed? | It passes through in its place, and the windows stay open for the elements after it |

To go on after a failed element, put a `recover` after the step that turns each `Windowed` into a result. A `recoverWith` goes before `windowByTime`. It replaces the rest of the stream, so after `windowByTime` it loses the open windows, with no error.

### Choosing the lateness {#choosing-the-lateness}

A longer lateness makes fewer elements late, gives each window later, and holds more in memory. With 100 elements to each second of their own time, five-second windows hold about 550 elements with a lateness of 500 milliseconds, and 6,500 with a minute. While the times do not move on, no window closes, and what is held grows without a limit. Closing a window takes time in proportion to the windows left open, so a lateness thousands of times the size is slow.

The lateness is measured in the elements' own times, not in how long they take to arrive. A feed replayed from a log can give an hour of orders in a second. The operations before `windowByTime` decide how much you need:

| Before `windowByTime` | The lateness has to cover |
|---|---|
| `map`, `mapTask`, `parEvalMap` | How far out of order the source is, since these keep the order |
| `parEvalMapUnordered` | That, and how far the times of other elements run on while a slow task holds one back |
| `flatMap` | How far out of order any one element's stream is, or how far one reaches past the earliest time in any later one, whichever is more |
| `merge` | How far out of order each source is, and how far one can run ahead of another |

After it, `flatMap`, `mapTask` and `parEvalMap` keep the windows in time order, and `parEvalMapUnordered` does not. `parEvalMap` waits for a batch of windows before it gives the first, so on a live feed use `mapTask` to act on each window as it closes.

~~~admonish warning title="One wrong clock makes the rest late"
An element with a time far ahead of the others moves the watermark there, which closes every window that ends by then. The elements after it are late until their times reach an open window, and code that leaves late ones out gives nothing, with no error. Refuse it first: `filter(order -> order.placedAt().isBefore(clock.instant().plusSeconds(60)))`, with a `java.time.Clock`, allows a clock a minute fast. Count the late ones too, so that you notice.
~~~

## Merging streams {#merge-concurrent-multi-source-consumption}

`VStreamPar.merge` reads several streams at the same time, each on a virtual thread of its own, and gives each element as it arrives from any of them. The sources' threads do not see the caller's `ScopedValue` bindings, nor hold its registered thread-locals:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:merged}}
```

The order depends on which feed answers first, so the example sorts the names. It gives each feed 16 slots, for up to 32 across the merge. An unread element or a pull in progress uses one slot. A feed with all its slots in use waits until the consumer takes one of its elements. Limits of 1 or 2 cost much more per element because the producers wait and resume more often.

When the consumer stops early, with `take(n)` or `headOption()` for example, the merge is closed. It interrupts each source still being read or waiting for room and waits for the sources' threads to stop. Then it closes each source that had not finished, so each source's finalisers run. A source failing stops the merge in the same way. A source finaliser that fails while the merge closes is dropped, since the merge has already stopped.

~~~admonish warning title="Plain merge reads ahead without a limit"
`merge(streams)` and `merge(first, second)` read each source as fast as it gives elements. A fast endless source or a large finite source can fill memory while the consumer is behind. Use `merge(streams, maxBufferedPerSource)` to bound the merge's buffer. A merge of one stream is that stream.
~~~

## How far each operation reads ahead {#how-far-each-operation-reads-ahead}

A `VStream` is read by pulling, so a consumer that stops pulling stops the reading. Each operation reads only so far ahead of it:

| Operation | Reads ahead of the consumer |
|---|---|
| `parEvalMap`, `parEvalFlatMap` | One batch of up to `concurrency` elements, at a pull |
| `parEvalMapUnordered` | Up to `concurrency` elements whose results are not yet pulled |
| `chunk(size)`, `mapChunked(size, f)` | One batch of up to `size` elements |
| `windowByTime(size, timeOf, watermark)` | Every element up to the next that is late or closes a window |
| `merge(streams, maxBufferedPerSource)` | Up to `maxBufferedPerSource` per source, including a pull in progress |
| Plain `merge` of several streams | Every element its sources give, without a limit |

Those bounds are why a `VStream` needs no backpressure protocol, the signal by which a consumer tells a producer how much it can take, of the kind Project Reactor's streams use. When the consumer is slow, the operation waits, and a waiting virtual thread holds no platform thread. There are two exceptions. A plain merge of several streams reads without waiting, as its warning says. What `windowByTime` holds depends on the elements' times, as [Choosing the lateness](#choosing-the-lateness) says.

## On a `VStreamPath` {#on-a-vstreampath}

[`VStreamPath`](../effect/path_vstream.md) has `parEvalMap`, `parEvalMapUnordered`, `chunk`, `mapChunked` and `windowByTime` too:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/foundations/vstream/VStreamParBook.java:path}}
```

## Collecting the results {#collecting-the-results}

`toList()` collects what a parallel operation gives, as each example on this page does. The work runs in parallel inside the tasks `parEvalMap`'s function returns; collecting is reading the stream, one pull at a time, so it cannot be parallel itself.

`VStreamPar.parCollect(stream, batchSize)`, `VStreamPath.parCollect` and `PathOps.parCollectVStream` are deprecated for removal in 0.7.0. Each gives what `toList()` gives. The [0.7.0 deprecation recipe](../tooling/openrewrite.md#070-deprecation-migration) rewrites each call to `toList()`, and marks any call it cannot rewrite safely.

## Methods {#methods}

| Method | What it does |
|---|---|
| `VStreamPar.parEvalMap(stream, concurrency, f)` | Runs up to `concurrency` tasks at once, a batch at a time, and keeps the elements' order |
| `VStreamPar.parEvalMapUnordered(stream, concurrency, f)` | Runs up to `concurrency` tasks at once, and gives each result as its task completes |
| `VStreamPar.parEvalFlatMap(stream, concurrency, f)` | Builds up to `concurrency` of `f`'s streams at once, and reads them in order |
| `VStreamPar.merge(streams)`, `VStreamPar.merge(first, second)` | Reads every stream at once, and gives each element as it arrives |
| `VStreamPar.merge(streams, maxBufferedPerSource)` | Merges in arrival order with a read-ahead limit for each source |
| `stream.chunk(size)`, `stream.chunkWhile(test)` | Batches of up to `size` elements, or of neighbours that pass the test |
| `stream.mapChunked(size, f)` | Applies `f` to each batch, and flattens the lists it gives |
| `stream.windowByTime(size, timeOf, watermark)` | Groups elements by their own time, and gives each window, and each late element, as a `Windowed` |

## When to use parallel operations {#when-to-use-them}

| You need | Use |
|---|---|
| A task for each element, several at once, results in order | `parEvalMap` |
| The same, each result as soon as it is ready | `parEvalMapUnordered` |
| One call for several elements | `chunk`, then `parEvalMap` |
| A total for each minute, or any other period | `windowByTime`, then a `switch` on each `Windowed` |
| Elements from several sources as they arrive | `merge`, with endless sources bounded |
| One task at a time, on the caller's thread | `mapTask`, on the [VStream](vstream.md#shaping-a-stream) page |
| A few independent tasks, not a stream | [Structured Concurrency](vtask_scope.md) |

~~~admonish info title="Hands-On Learning"
Practise parallel streams in [TutorialVStreamParallel](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/tutorial/concurrency/TutorialVStreamParallel.java) (8 exercises).
~~~

**Benchmarks:** `VStreamBenchmark` measures `parEvalMap`, `parEvalMapUnordered` and the chunking operations. [Performance](vstream_performance.md) says what it measures and how to run it, and [Benchmarks](../benchmarks.md) covers every benchmark.

---

**Previous:** [HKT and Type Classes](vstream_hkt.md)
**Next:** [Performance](vstream_performance.md)
