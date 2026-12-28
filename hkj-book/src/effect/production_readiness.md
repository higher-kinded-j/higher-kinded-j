# Production Readiness

_What a Path chain's stack trace shows, what its wrappers cost, and when a chain can overflow the stack._

| You want to know | In short |
|---|---|
| [How to read a stack trace through a Path](#reading-path-chain-stack-traces) | Start at the last `Caused by`, and go up to the first block that has a frame of yours. That frame is the step that threw, or a method it called |
| [What the wrappers cost](#allocation-overhead) | On an `EitherPath`, 32 bytes for a `map` on a success, and nothing for a `via` |
| [Whether a chain can overflow the stack](#stack-safety-and-trampolining) | A long chain of `via`, `map` and `recover` does not. A method that calls itself inside a step of an eager Path can |

~~~admonish example title="See Example Code"
**The code on this page is [ProductionBook.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java) and its [ProductionBookTest.java](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-examples/src/test/java/org/higherkindedj/example/book/effect/production/ProductionBookTest.java).** The test compares each trace with the one printed here.
~~~

---

## Reading a Path chain's stack trace {#reading-path-chain-stack-traces}

A failure you return, such as a `Left`, has no stack trace, because it is a value. A trace appears when a step throws. Read any of them in this order:

1. **Start at the last `Caused by`**, if there is one. Pass over one under `Suppressed`, which belongs to a clean-up that failed as well.
2. **Find your first frame in that block.** It is the step that threw, or a method that step called. If the block has no frame of yours, go up one block and look again. An HTTP client, for example, wraps the exception of the socket under it.
3. **Find your next frame after the library's.** On an eager Path it built the chain. On a [deferred](capabilities.md#deferred) Path it ran the chain. Where the block ends in `... n more`, those frames are the last ones of the block before it, so look there.

In the traces here, `>` marks the frames that are yours, and the example's package is shown as `com.example.orders`. Line numbers are left out, and `(library frames)` stands for several frames of the library. The code uses these imports:

<!-- verify -->
```java
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
```

### An eager Path's trace {#an-annotated-example}

This chain labels an order by its first item. `find` gives the order, or a `NotFound`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:eager}}
```

```text
{{#include ../../../hkj-examples/src/test/resources/golden/effect-trace-eager.txt.golden}}
```

`firstItem` is the step that threw, and `label` built the chain. An eager Path runs each step as its line is reached, so `label` is still on the stack.

### A deferred Path's trace {#a-deferred-paths-trace}

An `IOPath` is built in one place and run in another:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:deferred}}
```

```text
{{#include ../../../hkj-examples/src/test/resources/golden/effect-trace-deferred.txt.golden}}
```

`firstItem` is again the step that threw. The next frame is `print`, which ran the Path. `labelLater`, which built it, has already returned, so the trace cannot name it.

### A trace with a cause {#a-trace-with-a-cause}

`VTaskPath.unsafeRun()` wraps a checked exception in a `VTaskExecutionException`, so the step is under `Caused by`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:checked}}
```

```text
{{#include ../../../hkj-examples/src/test/resources/golden/effect-trace-wrapped.txt.golden}}
```

The first block says who ran the Path, and the second says which step threw. The `2 more` are `unsafeRun` and `printQuote`, from the first block.

A `CompletableFuturePath` wraps an exception too, in a `CompletionException`. When its future was still running, the step ran on the thread that completed the future, so the trace does not name the method that built the chain.

### Making a trace easier to read {#making-a-trace-easier-to-read}

- **Give a step a named method.** `firstItem` appears in a trace under its own name. A lambda appears under the method that wrote it, as `lambda$quoteLater$0` does.
- **Expect no caller under a step that ran on another thread.** `parZipWith` and `runAsync` run steps on virtual threads, and so does a `VTaskPath`'s `zipWith`. The step's own block then names the step, and not the method that ran the Path.
- **Expect no step in a `TimeoutException`.** The trace of a `withTimeout` that ran out names the method that ran the Path, so put the step's name in a log line.
- **Log an exception before you turn it into a `Left`.** The `Left` holds your error and no trace. [TryPath → EitherPath](conversions.md#trypath--eitherpath) shows `peekFailure` doing this.

### Using `peek` for debug logging {#using-peek-for-debug-logging}

`peek` looks at the value on the success track and hands it on, so a log line can sit between two steps:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:peek}}
```

For the order with no lines, the last line before the exception ends in `lines: 0`, so you can see what the failing step was given. After a failure, `peek` is skipped. Keep a `peek` to logging: [a write belongs in a step of its own](composition.md#mistake-2-side-effects-in-map).

---

## Allocation overhead {#allocation-overhead}

A Path is a small object round a value, so a step that makes a new Path allocates. This is what each step of an `EitherPath` adds to the work your own function does:

| Step | On a `Right` | On a `Left` |
|---|---|---|
| `map` | 32 bytes: a `Right`, and the `EitherPath` that holds it | 16 bytes: an `EitherPath` |
| `via` | Nothing: the next Path is the one your step returned | Nothing |
| `recover` | Nothing | 32 bytes: a `Right`, and the `EitherPath` that holds it |

The same logic written with `if` allocates none of these. Neither form avoids what a step makes for itself, such as a record or a lambda that captures a variable.

`EitherPathBenchmark` in the [JMH suite](../benchmarks.md) measures every figure in the table, on JDK 25 with its default object layout. The project's build checks them on every pull request.

A deferred Path allocates when its steps are described, and again each time it is run. Building a chain of fifty `via` steps on an `IOPath` and running it once allocates 4,896 bytes, as `IOPathBenchmark` measures. Those bytes include the fifty Paths that the steps return.

### When overhead matters {#when-overhead-matters}

These objects are short-lived, which is the case the garbage collector handles best. A step that calls a database or another service costs far more than its wrapper.

Leave Paths out of a loop that does arithmetic over millions of items with no I/O, and use primitives there. Put the whole loop inside one step instead, and you pay for one wrapper.

### Measuring it yourself {#measuring-it-yourself}

To see the figures on your own machine, run the benchmarks with the allocation profiler:

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*EitherPathBenchmark.*" -Pjmh.profilers=gc
./gradlew :hkj-benchmarks:jmh -Pincludes=".*IOPathBenchmark.*" -Pjmh.profilers=gc
```

The `gc.alloc.rate.norm` line gives the bytes for all fifty steps. [Benchmarks & Performance](../benchmarks.md) lists every benchmark, and says how to read the results.

---

## Stack safety {#stack-safety-and-trampolining}

| The code | Overflows? | Do |
|---|---|---|
| A long chain of `via`, `map`, and `recover` or `handleError`, on an `EitherPath`, `IOPath`, `VTaskPath` or `VResultPath` | No, at 100,000 steps | Nothing |
| A method that calls itself inside `via` on an eager Path, such as `EitherPath` or `TryPath` | Yes, once it is deep enough | [Make the Path deferred](#the-solution-trampolinepath) |
| The same method on an `IOPath`, `VTaskPath` or `VResultPath` | No, at 100,000 calls | Nothing |
| A method that calls itself and uses no Path | Yes, once it is deep enough | Use a [`TrampolinePath`](../monads/trampoline_monad.md) |
| Thousands of `guarantee` calls on one `IOPath` or `VTaskPath` | Yes, when it is run | Put one `guarantee` round the whole |
| A long chain of `via` alone, or of `map` alone, on a `VStreamPath` | No, at 100,000 steps | Nothing |
| Thousands of `map` or `via` steps on a `StreamPath`, or of `via` and `map` in turn on a `VStreamPath` | Yes, when it is run | Join the steps in one function, and pass that to one `map` or `via` |

The length that matters is the number of steps in the chain, not the number of elements in a stream.

### When recursion overflows {#when-recursion-causes-problems}

This method counts a customer's orders. `ordersOnPage` gives the count for one page, and the method asks for the rest from inside `via`:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:recursion}}
```

An `EitherPath` runs its step at once, so no call to `countFrom` can return before the next one does.

### The fix: a deferred Path {#the-solution-trampolinepath}

A `VResultPath` holds the step instead, and takes the steps in a loop when it is run. The method keeps its shape and its typed error:

```java
{{#include ../../../hkj-examples/src/main/java/org/higherkindedj/example/book/effect/production/ProductionBook.java:deferred_recursion}}
```

At a hundred thousand pages, the first overflows and the second gives the count:

```java
{{#include ../../../hkj-examples/src/test/java/org/higherkindedj/example/book/effect/production/ProductionBookTest.java:overflow}}
```

For a calculation that calls no service and cannot fail, use a `TrampolinePath`. [Trampoline](../monads/trampoline_monad.md) shows [how each kind of recursive call becomes a step](../monads/trampoline_monad.md#each-kind-of-call-as-a-step), and [when plain recursion is enough](../monads/trampoline_monad.md#when-to-use-trampoline).

~~~admonish tip title="See Also"
- [When Does It Run, and Where?](path_types.md#when-does-it-run): Which Paths are eager and which are deferred
~~~

---

**Previous:** [Common Compiler Errors](compiler_errors.md)
