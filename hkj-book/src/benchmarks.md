# Benchmarks & Performance

Higher-Kinded-J ships with a comprehensive JMH benchmark suite in the `hkj-benchmarks` module. These benchmarks measure the real cost of the library's abstractions so you can make informed decisions about where and when to use them.

~~~admonish info title="What You'll Learn"
- What the benchmark suite covers and how it is organised
- How to run benchmarks: all, per-type, with GC profiling
- How to interpret results and spot regressions
- What performance characteristics to expect from each type
~~~

> *"Measure. Don't guess."*
> — **Kirk Pepperdine**, Java performance expert

---

## Why Benchmarks Matter

Functional abstractions wrap values. Wrapping has a cost. The question is never "is there overhead?" (there always is) but "does the overhead matter for my workload?" The benchmark suite answers that question with data rather than intuition.

The suite is designed around three principles:

1. **Honesty**: measure real abstraction costs, not contrived best cases
2. **Comparability**: include raw Java baselines alongside library operations
3. **Actionability**: organise results so regressions are immediately visible

---

## What Is Measured

The `hkj-benchmarks` module's benchmark classes cover every major type in the library:

### Core Types

| Benchmark | Type | What It Tells You |
|-----------|------|-------------------|
| `EitherBenchmark` | `Either<L,R>` | Instance reuse on the Left track, short-circuit efficiency |
| `MaybeBenchmark` | `Maybe<A>` | Instance reuse on Nothing, nullable interop cost |
| `TrampolineBenchmark` | `Trampoline<A>` | Stack-safe recursion overhead vs naive recursion |
| `FreeBenchmark` | `Free<F,A>` | Free monad interpretation cost |
| `FreeEffectBenchmark` | `Free`, `EitherF` | Effect handler overhead: `EitherF` dispatch, `Free.translate`, error handling, combined interpreters and program analysis |
| `FoldPlusBenchmark` | `Fold` | `Fold.plus` and `Fold.sum` against a single fold and a manual `Stream.concat` |

### Effect Types

| Benchmark | Type | What It Tells You |
|-----------|------|-------------------|
| `IOBenchmark` | `IO<A>` | Lazy construction and platform thread execution |
| `VTaskBenchmark` | `VTask<A>` | Virtual thread execution, map/flatMap chains |
| `VStreamBenchmark` | `VStream<A>` | Pull-based stream construction, combinator pipelines, parallel ops, chunking, Java Stream comparison |
| `VTaskParBenchmark` | `Par` combinators | Parallel zip, all, race and traverse, each task on a virtual thread |
| `ScopeBenchmark` | `Scope`, `Resource` | Scope joiner strategies (allSucceed, anySucceed, accumulating), Resource bracket overhead |
| `ContextPropagationBenchmark` | `ContextPropagation` | What a fork pays to carry a registered key or thread-local, against carrying nothing |

### Effect Path Wrappers

| Benchmark | Type | What It Tells You |
|-----------|------|-------------------|
| `VTaskPathBenchmark` | `VTaskPath<A>` | Wrapper overhead on top of VTask |
| `IOPathBenchmark` | `IOPath<A>` | Wrapper overhead on top of IO |
| `ForPathVTaskBenchmark` | ForPath with VTask | For-comprehension tuple allocation cost |

### Comparisons

| Benchmark | What It Compares |
|-----------|-----------------|
| `VTaskVsIOBenchmark` | Virtual threads vs platform threads |
| `VTaskVsPlatformThreadsBenchmark` | VTask vs ExecutorService at scale |
| `VTaskPathVsIOPathBenchmark` | Path wrapper costs across effect types |
| `AbstractionOverheadBenchmark` | HKJ abstractions vs raw Java |
| `ConcurrencyScalingBenchmark` | Thread scaling under concurrent load |
| `MemoryFootprintBenchmark` | Allocation rates for VTask, IO, CompletableFuture |
| `ColdStartBenchmark` | The first VTask, IO and CompletableFuture values a fresh JVM builds, class loading included |
| `FocusPathCostBenchmark` | A Focus path's `get`, `set` and `modify`, stored and built where it is used, and `getAll` and `modifyAll` over 1,000 elements, against the same code written by hand |
| `PCollectionsHktBenchmark` | PCollections `PVector` against `ArrayList` through `ListMonad` and `ListTraverse` |

### Mapping

| Benchmark | What It Compares |
|-----------|-----------------|
| `MappingBenchmark` | The generated mapper's `build` and `parse` against a hand-written mapper, MapStruct, and MapStruct with Bean Validation, on a nested pair and a flat one |

### Scaling

Each of these runs at two sizes, ten times apart, so a test can check that the cost grows in proportion to the input.

| Benchmark | What It Measures |
|-----------|-----------------|
| `AccumulationBenchmark` | Collecting every failure of a bulk parse, `Edits.accumulate`, `PathOps.traverseValidated` and a generated mapping's null scan |
| `EachRebuildBenchmark` | Modifying every element through a Focus path's `.each(EachInstances.listEach())` on a `List`, and through `EachInstances.arrayEach()` |

---

## Running Benchmarks

### All Benchmarks

```bash
./gradlew :hkj-benchmarks:jmh
```

### A Single Benchmark Class

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VStreamBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*EitherBenchmark.*"
```

### A Single Benchmark Method

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskBenchmark.runSucceed.*"
```

### With GC Profiling

This reveals allocation rates and GC pressure, essential for understanding memory behaviour:

```bash
./gradlew :hkj-benchmarks:jmh -Pjmh.profilers=gc
```

### Options {#options}

The defaults give quick feedback: one warm-up and one measured iteration of 200 ms, in one fork. These properties change them:

| Property | Default | Sets |
|---|---|---|
| `-Pincludes` | every benchmark | A regular expression for the benchmarks to run |
| `-Pjmh.iterations` | 1 | Measured iterations |
| `-Pjmh.warmupIterations` | 1 | Warm-up iterations |
| `-Pjmh.fork` | 1 | Forked JVMs |
| `-Pjmh.timeOnIteration`, `-Pjmh.warmup` | `200ms` | How long each measured and warm-up iteration runs |
| `-Pjmh.profilers` | none | JMH profilers, comma-separated, such as `gc` or `gc,stack` |
| `-Pjmh.benchmarkParameters.<name>` | the benchmark's `@Param` values | A parameter's values, comma-separated, such as `-Pjmh.benchmarkParameters.chainDepth=1000` |
| `-PbenchmarkMode=long` | short | `chainDepth` and `recursionDepth` of 10000, as `longBenchmark` runs |

A run with five measured iterations after three warm-ups, in two forks:

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VStreamBenchmark.*" \
  -Pjmh.warmupIterations=3 -Pjmh.iterations=5 -Pjmh.fork=2
```

### Long / Stress Mode

Runs with `chainDepth=10000` and `recursionDepth=10000` for thorough stack-safety validation:

```bash
./gradlew :hkj-benchmarks:longBenchmark
```

### Cold Start

`ColdStartBenchmark` times the first calls that build VTask, IO and CompletableFuture values in a fresh JVM, so the time includes loading the classes they reach. It has its own task, since the `jmh` task's warm-up would leave nothing cold to measure:

```bash
./gradlew :hkj-benchmarks:jmhColdStart
```

Add `-Pjmh.profilers=gc` for the bytes the JVM allocates during each first call. Unlike the times, they are the same in every fork. They include JMH's own first iteration, so compare them between methods rather than read one alone.

### The Mapping Benchmark {#the-mapping-benchmark}

A quick run goes through Gradle:

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*MappingBenchmark.*"
```

For figures worth quoting, run the benchmark jar directly: more iterations, four forks, time per operation, and the allocation per operation. Two forks can settle into different compiled code and disagree; four show which figure is typical:

```bash
./gradlew :hkj-benchmarks:jmhJar
java -jar hkj-benchmarks/build/libs/hkj-benchmarks-<version>-jmh.jar MappingBenchmark \
  -wi 3 -w 1s -i 5 -r 1s -f 4 -bm avgt -tu ns -prof gc
```

Run it on a quiet machine. Another build running at the same time shows up as forks that disagree with each other.

### Formatted Report

```bash
./gradlew :hkj-benchmarks:benchmarkReport
```

---

## Reading the Output

JMH reports throughput in operations per microsecond. Higher is better.

```
Benchmark                                    Mode  Cnt   Score   Error   Units
EitherBenchmark.rightMap                   thrpt   20  15.234 ± 0.512  ops/us
EitherBenchmark.leftMap                    thrpt   20  89.123 ± 1.234  ops/us
```

**Score** is the measured throughput. **Error** is the 99.9% confidence interval. If the error is larger than ~30% of the score, the result is noisy. Increase warmup or measurement iterations.

### What to Look For

| Signal | Meaning |
|--------|---------|
| Left/Nothing operations 5-40x faster than Right/Just | Instance reuse is working |
| VTask ~10-30% slower than IO for simple ops | Expected virtual thread overhead |
| VTask blocking I/O 10x+ faster than platform threads at scale | Virtual thread scheduler scaling |
| Deep chain (50+ steps) completes without error | Stack safety is intact |
| VStream slower than Java Stream | Expected; each pull is a task, which adds overhead |
| parEvalMap scales with concurrency for I/O | Parallel pipeline working correctly |
| Scope joiners similar speed to Par.all | Minimal Scope abstraction cost |
| Wrapper overhead < 15% | Acceptable Path wrapper cost |
| PVector via ListKind 30-70% the throughput of ArrayList | Persistent collection iteration tax |

### Warning Signs

| Signal | Possible Cause |
|--------|---------------|
| Left/Nothing same speed as Right/Just | Instance reuse broken |
| Error margin > 50% of score | Noisy environment, insufficient warmup |
| Deep chain throws StackOverflowError | Stack safety regression |
| VStream > 100x slower than Java Stream | Excessive allocation in pull loop |
| Wrapper overhead > 30% | Unnecessary allocation in Path wrapper |

---

## Expected Performance by Type

### Either and Maybe

These types use **instance reuse**: `Left` and `Nothing` operations return the same object without allocating, making short-circuit paths essentially free.

| Comparison | Expected Ratio |
|------------|---------------|
| `leftMap` vs `rightMap` | Left 5-10x faster |
| `nothingMap` vs `justMap` | Nothing 5-10x faster |
| `leftLongChain` vs `rightLongChain` | Left 10-50x faster |
| `constructNothing` vs `constructJust` | Singleton reuse can reach 30-40x |

The "construct" pair is the strongest signal that allocation, not branching, dominates the gap. `constructNothing` returns the cached singleton, whereas `constructJust` allocates a fresh wrapper. On hot paths producing many `Just` or `Right` values, that allocation cost is real.

### VTask

Virtual thread overhead is the dominant cost for simple operations. For real workloads involving I/O, this overhead is negligible, and the scheduling story flips dramatically in VTask's favour.

| Comparison | Expected |
|------------|----------|
| Construction (succeed, delay) | Very fast (~100+ ops/us) |
| VTask vs IO (simple execution) | VTask ~10-30% slower |
| Deep chains (50+) | Completes without error |
| Blocking I/O at concurrency 10 | Roughly equivalent to platform threads |
| Blocking I/O at concurrency 100 | VTask ~3-4x faster |
| Blocking I/O at concurrency 1000 | VTask 15-20x faster |

The blocking I/O numbers come from `VTaskVsPlatformThreadsBenchmark`. Platform throughput collapses as concurrency grows because OS threads become the bottleneck; virtual thread throughput stays roughly flat because the scheduler parks blocked carriers freely. This is the strongest single argument for VTask in I/O-bound workloads.

### VStream

VStream's pull-based model adds overhead per element compared to Java Stream's push model, but provides laziness, effectful elements, parallel operations on virtual threads, and error recovery that Java Stream cannot.

| Comparison | Expected |
|------------|----------|
| Construction (empty, of, range) | Very fast (~100+ ops/us) |
| VStream map vs Java Stream map | VStream slower |
| Deep map chain (50) | Completes without error |
| Deep flatMap chain (50) | Completes without error |
| `existsEarlyMatch` vs `existsNoMatch` | Early match much faster (short-circuit) |

### Effect Path Wrappers

| Comparison | Expected Overhead |
|------------|-------------------|
| VTaskPath vs raw VTask | 5-15% |
| IOPath vs raw IO | 5-15% |
| ForPath vs direct chaining | 10-25% |

### PCollections via `ListKind`

`PCollectionsHktBenchmark` measures `PVector` against `ArrayList` when both are processed through the standard `ListMonad`/`ListTraverse` pipeline. The widen/narrow boundary itself is free; the cost lives in iteration.

| Comparison | Expected Ratio |
|------------|---------------|
| `widenNarrow` PVector vs ArrayList | Indistinguishable, both at the JMH ceiling |
| `map` / `flatMap` / `foldMap` PVector vs ArrayList | PVector 30-40% the throughput |
| `traverse` PVector vs ArrayList | PVector ~70% the throughput |

The traverse case is the headline result. The more applicative work an operation does per element, the smaller the gap, because applicative `map2` and `Kind` boxing dominate the underlying iteration cost. See [PCollections Integration](tooling/pcollections_integration.md) for the full table and methodology.

### Free Monad

`Free` trades raw speed for program-as-data: a `Free` programme can be inspected, transformed, or interpreted multiple ways before it is run. That flexibility costs at least three orders of magnitude versus direct function composition.

| Comparison | Expected Ratio |
|------------|---------------|
| `directComposition` vs `deepChainExecution` | Direct ~3-4 orders of magnitude faster |
| `pureTrampolineIntegration` vs `flatMappedTrampolineIntegration` | Pure ~100x faster |
| `programConstruction` vs `sequentialInterpretation` | Construction far cheaper than interpretation |

If a workload is on a hot path and does not benefit from inspection or alternative interpreters, prefer direct composition. `Free` shines when the same programme is interpreted multiple ways, when the structure is analysed before execution, or when the alternatives would require substantial duplication.

---

## Benchmark Assertion Tests

The benchmark suite includes automated assertion tests that validate performance characteristics after a benchmark run. Each compares results or sets a floor: relative performance, overhead ratios, scaling, and minimum throughput. None checks only that a benchmark finished, since the `jmh` task already fails on one that does not.

~~~admonish warning title="Tests Fail If Benchmarks Haven't Run"
The assertion tests **fail** (not skip) if benchmark results are missing. This is intentional. Run `./gradlew :hkj-benchmarks:jmh` before running `./gradlew :hkj-benchmarks:test`. Silent skips hide missing quality gates.

They run only when asked for: by that path, or through `benchmarkValidation` or `releaseReadiness`, which run the whole suite first. Any other build leaves them out, so running part of the suite with `-Pincludes` cannot fail a later build.
~~~

### What the Tests Validate

| Test Group | What It Checks |
|------------|---------------|
| **SanityChecks** | In a run of three or more measured iterations, counting every fork, no error margin reaches half its score |
| **CoreTypePerformance** | `Maybe.just` and `Either.right` construction stay above 10 operations per microsecond, and Trampoline's factorial above 0.05 |
| **FoldPlusPerformance** | Fold combination overhead is bounded; `sum` vs `plus` parity |
| **AbstractionOverhead** | Raw Java beats IO and VTask; VTaskPath wrapper overhead bounded |
| **IOPerformance** | IO construction vs execution ratios |
| **IOPathPerformance** | IOPath map pipeline construction vs execution |
| **VTaskPathPerformance** | VTaskPath map pipeline construction vs execution |
| **VTaskPathVsIOPath** | IOPath and VTaskPath construction within 20 times of each other |
| **ForPathVTaskPerformance** | For-comprehension overhead vs direct chaining is bounded |
| **VStreamPerformance** | VStream construction vs execution |
| **FreeMonadPerformance** | Free construction vs execution; direct composition beats Free interpretation |
| **AccumulationScaling** | Ten times the failures cost under 30 times as long, where copying every earlier failure would cost about 100 |
| **EachRebuildScaling** | Ten times the elements cost under 30 times as long, where copying the list built so far at each element would cost about 100 |

### Running the Tests

```bash
# Step 1: Run benchmarks (generates results.json)
./gradlew :hkj-benchmarks:jmh

# Step 2: Run assertion tests against the results
./gradlew :hkj-benchmarks:test

# Or run both together via the benchmarkValidation task
./gradlew benchmarkValidation
```

---

## Release Quality Gate

The `releaseReadiness` task is a single-command quality gate that runs the build's verification steps and the two checks CI runs before its build, ordered from fastest to slowest so failures surface early. The book's own checks are separate: run `hkj-book/check.sh`.

```bash
./gradlew releaseReadiness
```

| Step | Task | What It Checks | Speed |
|------|------|---------------|-------|
| 1 | `britishSpellingCheck` | British spelling in the repository's prose; needs Node.js | Seconds |
| 2 | `spotlessCheck` | Code formatting (Google Java Format), in every module | Seconds |
| 3 | `:hkj-processor:verifyGoldenFiles` | The processor's golden files, regenerated, are identical to the committed copies | About a minute |
| 4 | `build` | Compilation and unit tests in every module except `hkj-benchmarks`, and the JaCoCo coverage limits of the modules that set them | Minutes |
| 5 | `:hkj-benchmarks:jmh` | JMH benchmarks execute successfully | Minutes |
| 6 | `:hkj-benchmarks:test` | Benchmark assertion tests pass | Seconds |
| 7 | `:hkj-processor:pitest` (full) | Mutation testing with STRONGER mutators | Slowest |

If any step fails, the build stops immediately. All seven must pass before a release.

The **Pre-release checks** workflow runs the gate on GitHub. Its weekly run on `main` leaves out step 7. A manual run includes it when the mutation tests box is ticked, as the run before a release does.

- **Step 1** lists each American spelling it finds. `node .github/scripts/british-spelling-check.cjs --fix` rewrites them.
- **Step 3** refuses to start while a golden file has uncommitted changes, since it regenerates every golden file and would overwrite them. When it fails after regenerating, the regenerated files are left in place to review and commit.
- **Step 4** leaves out `hkj-benchmarks`, whose build includes the benchmark assertion tests: they run as step 6, once step 5 has written fresh results.

~~~admonish info title="Pitest Full Profile"
The release gate runs pitest with `-Ppitest.profile=full`, which uses STRONGER mutators and all available CPU cores. This is more thorough than the default conservative profile used during local development.
~~~

### Reports Generated

After a successful run, reports are available at:

| Tool | Location |
|------|----------|
| JaCoCo | `hkj-core/build/reports/jacoco/test/html/index.html` |
| JMH (JSON) | `hkj-benchmarks/build/reports/jmh/results.json` |
| JMH (human) | `hkj-benchmarks/build/reports/jmh/human.txt` |
| Pitest | `hkj-processor/build/reports/pitest/index.html` |

---

## When Overhead Matters (and When It Doesn't)

The benchmarks consistently show that abstraction overhead is measured in **nanoseconds**. Real-world operations (database queries, HTTP calls, file reads) are measured in **milliseconds**. The overhead is three to four orders of magnitude smaller than any I/O operation.

Abstraction overhead matters in exactly three scenarios:

1. **Tight computational loops** processing millions of items per second with no I/O. Use primitives directly.
2. **Very long chains** (hundreds of steps) creating GC pressure. Break into named submethods.
3. **Reflexive parallelism on trivial work.** `VTaskParBenchmark` shows `par*` variants running thousands of times slower than their sequential equivalents when the per-task work is negligible. Forking, joining, and synchronising all cost more than a few-nanosecond computation. Reach for `Par.zip`, `Par.map2`, or `Scope` only when each branch does enough work to amortise the structured-concurrency cost.

For everything else, the type safety, composability, and testability benefits far outweigh the cost.

~~~admonish tip title="See Also"
- [Production Readiness](effect/production_readiness.md) - stack traces, allocation analysis, and stack safety for Effect Path types
- [hkj-benchmarks README](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/hkj-benchmarks/README.md) - full method reference for the benchmark classes
- [Performance Testing Guide](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/PERFORMANCE-TESTING-GUIDE.md) - what to measure, comparing two commits, and the benchmark assertions
~~~

---

**Previous:** [v0.1.0 to v0.2.8](release-history/earlier.md)
