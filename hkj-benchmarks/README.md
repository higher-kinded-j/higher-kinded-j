# Higher-Kinded-J Benchmarks

This module contains JMH (Java Microbenchmark Harness) benchmarks for measuring the performance characteristics of higher-kinded-j types and operations.

## Purpose

Unlike unit tests which verify correctness, these benchmarks:

- Measure **throughput** and **latency** of operations
- Detect **performance regressions** across commits
- Analyse **memory allocation** patterns
- Compare performance between different approaches
- Provide **statistical analysis** with confidence intervals

---

## Benchmark Architecture

### Benchmark Coverage by HKJ Type

| Benchmark File | HKJ Type(s) Tested | Focus Area |
|----------------|-------------------|------------|
| `EitherBenchmark` | `Either<L,R>` | Instance reuse, short-circuit efficiency |
| `MaybeBenchmark` | `Maybe<A>` | Instance reuse, nullable interop |
| `IOBenchmark` | `IO<A>` | Lazy construction, platform thread execution |
| `VTaskBenchmark` | `VTask<A>` | Virtual thread execution |
| `ShortChainBenchmark` | `VTask<A>` | Prebuilt and freshly built `map` and `flatMap` chains at 3 and 50 steps |
| `VTaskParBenchmark` | `Par` combinators | Parallel execution with StructuredTaskScope |
| `ScopeBenchmark` | `Scope`, `Resource` | Joiner strategies and resource bracketing, against direct `Par` combinators |
| `ContextPropagationBenchmark` | `ContextPropagation` | What a `Par` fork pays to carry a registered key, a registered thread-local, or both |
| `VTaskPathBenchmark` | `VTaskPath<A>` | Effect Path wrapper overhead |
| `IOPathBenchmark` | `IOPath<A>` | Effect Path wrapper for IO |
| `EitherPathBenchmark` | `EitherPath<E,A>` | What each step of a chain allocates, on a `Right` and on a `Left` |
| `VTaskPathVsIOPathBenchmark` | VTaskPath vs IOPath | Wrapper comparison |
| `VTaskVsIOBenchmark` | VTask vs IO | Virtual vs platform threads |
| `VTaskVsPlatformThreadsBenchmark` | VTask vs ExecutorService | Virtual threads vs thread pools |
| `ForPathVTaskBenchmark` | ForPath with VTask | For-comprehension overhead, par() parallel composition |
| `TrampolineBenchmark` | `Trampoline<A>` | Stack-safe recursion |
| `FreeBenchmark` | `Free<F,A>` | Free monad overhead |
| `FreeEffectBenchmark` | `Free`, `EitherF`, `Interpreters`, `ProgramAnalyser` | Effect handler overhead: composed interpretation, `translate`, `HandleError`, program analysis |
| `VStreamBenchmark` | `VStream<A>` | Pull-based stream construction, combinators, pipelines |
| `ConcurrencyScalingBenchmark` | VTask, IO | Thread scaling behaviour |
| `MemoryFootprintBenchmark` | VTask, IO, CompletableFuture | Memory allocation patterns |
| `ColdStartBenchmark` | VTask, IO, CompletableFuture | The first construction in a fresh JVM, run by `jmhColdStart` |
| `AbstractionOverheadBenchmark` | VTask, IO vs raw Java | Abstraction cost measurement |
| `AccumulationBenchmark` | `Validated`, `Edits` | Failure accumulation grows linearly with the failures |
| `EachRebuildBenchmark` | Focus `.each(listEach())`, `arrayEach()` | List and array rebuilds grow linearly with the elements |
| `FocusPathCostBenchmark` | Focus paths, navigators | A path's get, set and modify, stored and built where it is used, and `getAll` and `modifyAll` over 1,000 elements, against the same code written by hand |
| `NavigatorPathBenchmark` | Navigator paths, `LensFocusPath` | A navigator's get, set and modify against the lens path it wraps, directly and at a shared call site |
| `FoldPlusBenchmark` | `Fold` | `plus` and `sum` combinations against `Stream.concat` |
| `ReachableBenchmark` | `TreeTraversals.reachable` | `getAll`, `foldMap` and `modifyF` under `Maybe` over a binary tree behind a list lookup |
| `PCollectionsHktBenchmark` | `ListKind` | PCollections `PVector` against `ArrayList` through `ListMonad` and `ListTraverse` |
| `MappingBenchmark` | `@GenerateMapping` mappers | The generated mapper's `build` and `parse` against a hand-written mapper, MapStruct, and MapStruct with Bean Validation |

### Benchmark Categories

Benchmarks are organised into these categories:

#### Category 1: Construction (Lazy)
Methods matching `construct*`, `*Construction`, `*constructionOnly`
- Measures cost of building effect graphs without execution
- Important for understanding lazy evaluation overhead

#### Category 2: Execution
Methods matching `run*`, `*Execution`, `execute*`, `unsafeRun*`
- Measures cost of actually running effects
- Includes virtual thread spawn overhead for VTask

#### Category 3: Composition
Methods matching `*Chain*`, `*Map*`, `*FlatMap*`, `*Via*`
- Measures map/flatMap/via chaining overhead
- Tests linear scaling of composition

#### Category 4: Parallel
Methods in `VTaskParBenchmark` and `ForPathVTaskBenchmark`, methods matching `*par*`, `*zip*`, `*race*`
- Measures StructuredTaskScope overhead
- Tests parallel combinator efficiency
- Compares ForPath.par() comprehension overhead vs direct Par.map2/map3
- Compares par() (applicative) vs from() (monadic) for independent computations

#### Category 5: Concurrency Scaling
Methods with `@Threads` annotations in `ConcurrencyScalingBenchmark`
- Measures behaviour under concurrent load
- Validates virtual thread scalability

#### Category 6: Error Handling
Methods matching `handleError*`, `*Recovery*`, `*Error*`
- Measures error path performance
- Tests short-circuit efficiency on failure paths

---

## Expected Performance Characteristics

Use these expectations to identify potential problems in benchmark results:

### Instance Reuse (Either/Maybe)

| Comparison | Expected Ratio | Explanation |
|------------|---------------|-------------|
| `leftMap` vs `rightMap` | 5-10x faster | Left reuses instance, no allocation |
| `nothingMap` vs `justMap` | 5-10x faster | Nothing reuses instance |
| `leftLongChain` vs `rightLongChain` | 10-50x faster | Sustained reuse benefit |
| `nothingLongChain` vs `justLongChain` | 10-50x faster | Sustained reuse benefit |

**Warning signs:**
- If Left/Nothing operations allocate memory, instance reuse is broken
- If ratios are < 3x, short-circuit optimisation may not be working

### VTask vs IO

| Comparison | Expected Result | Explanation |
|------------|-----------------|-------------|
| Construction | Similar (~100 ops/us) | Both are lazy wrappers |
| Simple execution | VTask ~10-30% slower | Virtual thread spawn overhead |
| Deep chains (50+) | Similar performance | Composition overhead dominates |
| High concurrency (1000+ tasks) | VTask significantly better | Virtual threads scale better |

**Warning signs:**
- VTask > 2x slower than IO for simple operations suggests VT overhead issue
- VTask slower than IO at high concurrency indicates scheduling problem

### Effect Path Wrappers (VTaskPath/IOPath)

| Comparison | Expected Overhead | Explanation |
|------------|-------------------|-------------|
| VTaskPath vs raw VTask | 5-15% | Wrapper allocation + delegation |
| IOPath vs raw IO | 5-15% | Wrapper allocation + delegation |
| ForPath vs direct chaining | 10-25% | Tuple allocation overhead |
| `let()` vs `from()` | `let()` ~20% faster | No VTaskPath wrapping |

**Warning signs:**
- Wrapper overhead > 30% suggests unnecessary allocation
- ForPath overhead > 50% indicates tuple handling inefficiency

### ForPath.par() Parallel Composition

| Comparison | Expected Result | Explanation |
|------------|-----------------|-------------|
| `forPath_par2` vs `direct_parMap2` | 5-15% overhead | ForPath wrapper + VTaskPath wrapping |
| `forPath_par3` vs `direct_parMap3` | 5-15% overhead | Same wrapper overhead at arity 3 |
| `forPath_par2` vs `forPath_from2_sequential` | Similar for instant tasks | No I/O means parallelism has no advantage |
| `forPath_par2_constructionOnly` vs `forPath_constructionOnly` | par() faster | par() builds fewer closures than from() chains |
| `forPath_par2_thenChain` vs `forPath_from_thenChain` | Similar for instant tasks | Chaining overhead dominates |

**Warning signs:**
- ForPath.par() > 30% slower than direct Par.map2 suggests excessive wrapping
- par() significantly slower than from() for instant tasks indicates scope overhead

### VStream

| Comparison | Expected Result | Explanation |
|------------|-----------------|-------------|
| Construction | Very fast (~100+ ops/us) | Lazy wrappers, no materialisation |
| VStream map vs Java Stream map | VStream slower | A step and a call for each element, on the caller's thread |
| Deep map chain (50) | Completes without error | A run of `map` and `filter` calls is one stage |
| Deep flatMap chain (50) | Completes without error | A run of `flatMap` calls is one stage |
| `existsEarlyMatch` vs `existsNoMatch` | Early match much faster | Short-circuit avoids full traversal |

**Warning signs:**
- StackOverflowError in deep chains indicates broken stack safety
- VStream > 100x slower than Java Stream suggests excessive allocation
- `existsEarlyMatch` same speed as `existsNoMatch` means short-circuit is broken

### Stack Safety (Trampoline/Free)

| Metric | Expected | Explanation |
|--------|----------|-------------|
| Deep recursion (10,000+) | Completes without error | Trampoline and `Free.foldMap` run in a loop |
| Performance scaling | Linear with depth | No exponential blowup |
| `factorialTrampoline` vs `factorialNaive` | Similar at depth 100 | Trampoline overhead minimal |

**Warning signs:**
- StackOverflowError at any depth indicates a broken loop
- Non-linear scaling suggests memory leak or quadratic complexity

### Parallel Combinators (Par)

| Comparison | Expected | Explanation |
|------------|----------|-------------|
| `zipTwoTasks` vs `sequentialZipEquivalent` | Similar for instant tasks | Parallelism overhead with no I/O |
| `allTasks` (50 tasks) | Near-linear scaling | Virtual thread efficiency |
| `highConcurrencyAll` | Completes efficiently | StructuredTaskScope handles load |

**Warning signs:**
- Parallel slower than sequential for > 10 tasks indicates scope overhead
- Memory growth with task count suggests resource leak

### Abstraction Overhead

| Comparison | Expected Overhead | Acceptable Range |
|------------|-------------------|------------------|
| VTask chain vs raw Java | 50-200x slower | Expected for effect wrapping |
| IO chain vs raw Java | 50-200x slower | Expected for effect wrapping |
| VTaskPath vs VTask | 5-15% | Acceptable wrapper cost |

**Note:** Abstraction overhead is acceptable because:
1. Real workloads involve I/O that dominates compute time
2. Type safety and composability benefits outweigh cost
3. Overhead is constant, not proportional to data size

---

## Key Metrics to Monitor

### Critical for Regression Detection

These benchmarks should be monitored in CI for regressions:

1. **`VTaskBenchmark.runSucceed`** - Core VTask execution baseline
2. **`VTaskPathBenchmark.runPure`** - Effect Path overhead baseline
3. **`VTaskParBenchmark.zipTwoTasks`** - Parallel combinator baseline
4. **`TrampolineBenchmark.factorialTrampoline`** - Stack safety validation
5. **`EitherBenchmark.leftMap`** - Instance reuse validation
6. **`MaybeBenchmark.nothingMap`** - Instance reuse validation

### Important for Design Decisions

These benchmarks inform architectural choices:

1. **`VTaskVsIOBenchmark.*`** - When to use virtual threads vs platform threads
2. **`VTaskVsPlatformThreadsBenchmark.*`** - Comparison with traditional ExecutorService
3. **`ForPathVTaskBenchmark.forPath_* vs direct_*`** - For-comprehension syntax overhead
4. **`ForPathVTaskBenchmark.forPath_par* vs direct_parMap*`** - par() comprehension overhead vs direct Par combinators
5. **`AbstractionOverheadBenchmark.*`** - Cost of HKJ abstractions vs raw Java
6. **`ConcurrencyScalingBenchmark.*`** - Thread scaling characteristics

### Memory-Sensitive Operations

Run with GC profiler (`-Pjmh.profilers=gc`) for these:

1. **`*LongChain*`** - Should show allocation only for Right/Just paths
2. **`MemoryFootprintBenchmark.*`** - Direct memory comparison
3. **`VTaskParBenchmark.allTasks`** - Allocation per task

---

## Running Benchmarks

### Run All Benchmarks

```bash
./gradlew :hkj-benchmarks:jmh
```

### Run Specific Benchmark Class

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*EitherBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*MaybeBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*IOBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VStreamBenchmark.*"
./gradlew :hkj-benchmarks:jmh -Pincludes=".*VTaskVsPlatformThreadsBenchmark.*"
```

### Run Specific Benchmark Method

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes=".*EitherBenchmark.rightChainedOperations.*"
```

### Run with GC Profiling

```bash
./gradlew jmh -Pjmh.profilers=gc
```

This shows allocation rates and GC pressure.

### Run with Custom Parameters

```bash
./gradlew :hkj-benchmarks:jmh -Pjmh.warmupIterations=3 -Pjmh.iterations=5 -Pjmh.fork=2
```

| Property | Default | Sets |
|----------|---------|------|
| `-Pincludes` | every benchmark | A regular expression for the benchmarks to run |
| `-Pjmh.iterations` | 1 | Measurement iterations |
| `-Pjmh.warmupIterations` | 1 | Warm-up iterations |
| `-Pjmh.fork` | 1 | Forked JVMs |
| `-Pjmh.timeOnIteration`, `-Pjmh.warmup` | `200ms` | The length of each measurement and warm-up iteration |
| `-Pjmh.profilers` | none | JMH profilers, comma-separated, such as `gc` or `gc,stack` |
| `-Pjmh.benchmarkParameters.<name>` | the `@Param` values | A `@Param`'s values, comma-separated, such as `-Pjmh.benchmarkParameters.chainDepth=1000` |
| `-PscopeEngine=structured` | the default engine | Runs `Par`, `Scope` and the parallel stream benchmarks on the `StructuredTaskScope` engine of `hkj-structured-jdk25`. Needs JDK 25; the forks get `--enable-preview` |
| `-PbenchmarkMode=long` | short | `chainDepth` and `recursionDepth` of 10000 |

### Run the Cold-Start Benchmarks

```bash
./gradlew :hkj-benchmarks:jmhColdStart
```

`ColdStartBenchmark` times each method's first call in a fresh JVM, with no warm-up, so the time includes loading the classes the call reaches. Each of its ten forks gives one sample. The `jmh` task leaves it out, since its warm-up and fork settings would override the benchmark's own. The results go to `build/reports/jmh/cold-start.json`. It takes `-Pincludes`, which still selects cold-start benchmarks only, `-Pjmh.fork`, `-Pjmh.benchmarkParameters.<name>` and `-Pjmh.profilers` from the table above, but not the warm-up and iteration settings. A fork count below 1 is refused, since each fork gives one sample.

With `-Pjmh.profilers=gc`, the bytes are the same in every fork, unlike the times. They count everything the JVM allocates during the call, JMH's own first iteration included, so compare them between methods rather than read one alone.

### Run Long/Stress Benchmarks

```bash
./gradlew :hkj-benchmarks:longBenchmark
```

This runs with `chainDepth=10000` and `recursionDepth=10000` for thorough stack-safety validation.

### Compare Two Commits

To show what a change does to the benchmarks, compare the working tree with the commit your branch starts from:

```bash
java hkj-benchmarks/BenchmarkAB.java "$(git merge-base main HEAD)" 'EitherBenchmark|MaybeBenchmark'
```

The pattern is a JMH regular expression, found anywhere in a benchmark's full name, so `VTaskBenchmark` alone also selects `ForPathVTaskBenchmark`; `\.VTaskBenchmark\.` selects the one class.

The script needs only the JDK. It builds both sides' JMH jars, the base's in a temporary worktree, and runs them in turns, four times each by default, with the gc profiler. By default the base builds with the working tree's benchmark sources, so a benchmark you add with the change runs on both sides; `--base-benchmarks` keeps the base's own.

It prints a Markdown table to paste into a pull request:

- each benchmark's score on both sides and the change between them
- the noise: how much each side's own rounds differ
- whether the change is beyond that noise
- bytes per operation on both sides

A change counts as beyond the noise only when every round of one side beats every round of the other, and the means differ by 2% or more. Each round is a fresh JVM, and two JVMs running the same code can settle a quarter apart, so a spread taken within one side is not enough. With four rounds a side, a benchmark the change does not affect passes that test by chance about 3 times in 100; the summary says how many to expect by chance among the benchmarks it compared.

Bytes per operation hardly vary between runs, so they show a change that timings on a busy machine would hide. The results stay in `hkj-benchmarks/build/ab/`.

- `--rounds N` runs each side N times, from 3 up.
- Options after `--` replace the default JMH options, `-f 1 -wi 3 -i 5 -w 300ms -r 300ms`.
- Give `HEAD` as the base, with nothing uncommitted, to see the noise on its own.
- Run it on a quiet machine. Each run prints the load average.

### Check Allocation

```bash
./gradlew :hkj-benchmarks:allocationCheck
```

`allocation-baseline.txt` records how many bytes each of a set of benchmarks allocates per operation, as the gc profiler reports them. The check runs those benchmarks, which takes about a minute and a half once the benchmark jar is built, and fails when one moves by more than 8 bytes or 0.1%, whichever is larger. CI runs it on every pull request.

Unlike timings, these figures are the same from one machine to the next on a HotSpot JDK, such as Temurin. GraalVM's compiler removes other objects, so it reports other figures. Every benchmark in the file gave the same bytes on four CPU models from two makers, with 4 or 32 CPUs, and on two JDK 25 releases, apart from the odd JVM that the next paragraph describes. Each benchmark runs with the parameters its line names, whatever its `@Param` defaults say.

Now and then a JVM reports a different figure though nothing changed, because the JIT compiler removed an object there that it kept elsewhere, or the reverse. A real change shows in every JVM. So a benchmark that moves runs again in two fresh JVMs, and the check fails only if all three disagree with the file. When one of the three agrees, the check passes and says which benchmark moved.

When a change means to alter allocation, record the new figures and commit the file, so the review shows them:

```bash
./gradlew :hkj-benchmarks:allocationBaseline
```

It runs each benchmark in three JVMs and records the middle figure, so one JVM's stray figure cannot become the baseline. That takes about four minutes.

Fewer bytes fail the check too, so the file records an improvement rather than hiding it.

To add a benchmark, add a line with its name, `-` and `0`, and run the baseline task, which fills in its parameters and bytes. If the task says the benchmark ran with several values of a parameter, name one in the line, such as `recursionDepth=50`. Then run the check three times, and keep the line only if the check never reports it as moving. Some benchmarks often settle on a different figure from one JVM to the next: parallel ones, and some that build many small objects. Those stay out.

---

## Understanding Results

### Throughput Mode (ops/us)

Higher is better. Shows operations per microsecond:

```
Benchmark                                    Mode  Cnt   Score   Error   Units
EitherBenchmark.rightMap                    thrpt   20  15.234 +/- 0.512  ops/us
```

This means the `map` operation on Right can execute ~15 times per microsecond.

### Statistical Confidence

JMH provides error margins:

```
Score: 15.234 +/- 0.512
```

This means the true performance is likely between 14.722 and 15.746 ops/us with 99.9% confidence.

### GC Profiling Output

```
Benchmark                                   Mode  Cnt    Score     Error   Units
*gc.alloc.rate                             thrpt   20   45.123 +-  2.341  MB/sec
*gc.alloc.rate.norm                        thrpt   20  512.000 +-  0.001    B/op
*gc.count                                  thrpt   20    5.000            counts
```

- `alloc.rate`: Memory allocation rate
- `alloc.rate.norm`: Bytes allocated per operation
- `gc.count`: Number of GC cycles during benchmark

---

## Interpreting Comparison Results

### Example: VTask vs IO

```
Benchmark                                    Mode  Cnt   Score   Error   Units
VTaskVsIOBenchmark.io_simpleExecution       thrpt   20  25.123 +/- 1.234  ops/us
VTaskVsIOBenchmark.vtask_simpleExecution    thrpt   20  18.456 +/- 0.987  ops/us
```

**Analysis:**
- IO: ~25 ops/us
- VTask: ~18 ops/us
- Ratio: VTask is ~26% slower
- **Verdict:** Within expected range (10-30% slower due to virtual thread overhead)

### Example: Instance Reuse

```
Benchmark                                    Mode  Cnt   Score   Error   Units
EitherBenchmark.leftMap                     thrpt   20  89.123 +/- 1.234  ops/us
EitherBenchmark.rightMap                    thrpt   20  15.234 +/- 0.512  ops/us
```

**Analysis:**
- Left: ~89 ops/us
- Right: ~15 ops/us
- Ratio: Left is ~5.8x faster
- **Verdict:** Instance reuse working correctly (expected 5-10x)

### Example: ForPath Overhead

```
Benchmark                                           Mode  Cnt   Score   Error   Units
ForPathVTaskBenchmark.direct_threeStepChain        thrpt   20  12.345 +/- 0.456  ops/us
ForPathVTaskBenchmark.forPath_threeStepEquivalent  thrpt   20  10.234 +/- 0.321  ops/us
```

**Analysis:**
- Direct: ~12.3 ops/us
- ForPath: ~10.2 ops/us
- Overhead: ~17%
- **Verdict:** Acceptable overhead for improved readability (expected 10-25%)

### Example: ForPath.par() Overhead

```
Benchmark                                           Mode  Cnt   Score   Error   Units
ForPathVTaskBenchmark.forPath_par2                 thrpt   20  11.234 +/- 0.456  ops/us
ForPathVTaskBenchmark.direct_parMap2               thrpt   20  12.567 +/- 0.321  ops/us
ForPathVTaskBenchmark.forPath_from2_sequential     thrpt   20  10.890 +/- 0.432  ops/us
```

**Analysis:**
- ForPath.par(): ~11.2 ops/us
- Direct Par.map2: ~12.6 ops/us
- Overhead: ~11%
- **Verdict:** Acceptable wrapper overhead for comprehension readability (expected 5-15%)

---

## Warning Signs

### High Variance

Large error margins suggest instability:

```
Score: 15.234 +/- 8.512  # Bad - error is > 50% of score
```

**Causes:**
- JIT compilation instability
- GC interference
- Background processes
- Insufficient warmup

### Unexpected Allocation

If `leftMap` or `nothingMap` shows allocation:

```
EitherBenchmark.leftMap
*gc.alloc.rate.norm    thrpt   20  48.000 +/- 0.001  B/op  # Bad - should be 0
```

**Cause:** Instance reuse optimisation broken

### Non-Linear Scaling

If doubling iterations more than doubles time:

```
chainDepth=50:  Score: 10.0 ops/us
chainDepth=100: Score:  2.0 ops/us  # Bad - should be ~5.0
```

**Causes:**
- Memory leak
- Quadratic complexity
- GC pressure

---

## Best Practises

### 1. Warmup Matters

JMH runs warmup iterations to allow JIT compilation. Don't skip them.

### 2. Isolate Benchmarks

Run on quiet system:
- Close other applications
- Disable background processes
- Use consistent JVM settings

### 3. Compare Fairly

When comparing implementations:
- Use same JVM version
- Same warmup/measurement iterations
- Same fork count

### 4. Don't Micro-Optimise Prematurely

Focus on:
- Algorithmic improvements
- Reducing allocations
- Instance reuse
- Short-circuiting

Not:
- Nanosecond differences
- Statistically insignificant changes

---

## Advanced Usage

### Custom JMH Configuration

Edit `build.gradle.kts` in this module to change defaults:

```kotlin
jmh {
  iterations = 15           // More iterations = higher confidence
  warmupIterations = 10     // More warmup = more stable results
  fork = 3                  // More forks = better variance analysis
}
```

### Adding New Benchmarks

Create new benchmark class in `src/jmh/java/org/higherkindedj/benchmarks/`:

```java
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Thread)
public class MyBenchmark {

  @Benchmark
  public MyType myOperation() {
    // Code to benchmark
  }
}
```

Leave out `@Fork`, `@Warmup` and `@Measurement`: the `jmh` task and the comparison script set forks, iterations and the forks' JVM arguments, which take precedence over them. The [Performance Testing Guide](../docs/PERFORMANCE-TESTING-GUIDE.md#write-a-benchmark) gives the conventions the benchmarks follow.

### Profiling Options

Available profilers:
- `gc` - Garbage collection
- `stack` - Stack traces (hotspots)
- `perf` - Linux perf (requires perf tool)
- `perfasm` - Assembly output

```bash
./gradlew jmh -Pjmh.profilers=stack
```

---

## Benchmark Method Quick Reference

### EitherBenchmark (16 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `rightMap` / `leftMap` | Composition | Basic map, instance reuse |
| `rightChainedOperations` / `leftChainedOperations` | Composition | Multi-operation chains |
| `rightLongChain` / `leftLongChain` | Composition | 50-deep chains |
| `rightFold` / `leftFold` | Execution | Pattern matching |
| `rightRecovery` / `leftRecovery` | Error Handling | Error recovery |
| `realWorldPattern` | Composition | Mixed operations |
| `constructRight` / `constructLeft` | Construction | Instance creation |
| `nestedFlatMap` | Composition | 4-level nesting |

### MaybeBenchmark (17 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `justMap` / `nothingMap` | Composition | Basic map, instance reuse |
| `justFlatMap` / `nothingFlatMap` | Composition | Monadic bind |
| `justLongChain` / `nothingLongChain` | Composition | 50-deep chains |
| `justOrElse` / `nothingOrElse` | Execution | Default values |
| `justFilter*` / `nothingFilter` | Composition | Filtering |
| `constructJust` / `constructNothing` | Construction | Instance creation |
| `*Nullable` | Execution | Nullable interop |

### VTaskBenchmark (13 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `constructSucceed` / `constructDelay` | Construction | Lazy construction |
| `runSucceed` / `runDelay` | Execution | Virtual thread execution |
| `mapConstruction` / `mapExecution` | Composition | Map overhead |
| `flatMapConstruction` / `flatMapExecution` | Composition | FlatMap overhead |
| `longChainConstruction` / `longChainExecution` | Composition | 50-deep chains |
| `deepRecursion` | Composition | Stack safety |
| `errorRecovery` | Error Handling | Recovery overhead |

### VTaskParBenchmark (13 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `zipTwoTasks` / `zip3Tasks` | Parallel | Parallel zip |
| `sequentialZipEquivalent` | Parallel | Sequential baseline |
| `map2Tasks` / `map3Tasks` | Parallel | Parallel map combining |
| `allTasks` / `sequentialAllEquivalent` | Parallel | Collect all results |
| `traverseList` / `sequentialTraverseEquivalent` | Parallel | Parallel traverse |
| `raceWithImmediateWinner` | Parallel | Race combinator |
| `highConcurrencyAll` / `highConcurrencyTraverse` | Parallel | High task counts |

### ContextPropagationBenchmark (2 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `zipTwoTasks` / `zip3Tasks` | Parallel | A `Par` zip whose forks carry nothing, a registered key, a registered thread-local that copies a map as the MDC does, or both (`carried`) |

### VStreamBenchmark (51 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `constructEmpty` / `constructSingle` | Construction | Empty and single-element streams |
| `constructFromList` / `constructRange` | Construction | List and range sources |
| `mapConstruction` / `filterConstruction` | Construction | Lazy combinator building |
| `flatMapConstruction` / `takeConstruction` / `concatConstruction` | Construction | More lazy combinators |
| `mapExecution` / `filterExecution` / `flatMapExecution` | Execution | Single combinator materialisation |
| `takeExecution` / `concatExecution` | Execution | Early termination, concatenation |
| `zipWithExecution` / `unfoldExecution` | Execution | Two streams read in pairs, and a source that runs a task for each element |
| `toListExecution` / `foldLeftExecution` / `countExecution` | Execution | Terminal operations |
| `existsEarlyMatch` / `existsNoMatch` / `findEarlyMatch` | Execution | Short-circuit terminals |
| `pipelineFilterMap` / `pipelineMapFilterTake` | Composition | Multi-stage pipelines |
| `pipelineThreeFlatMaps` | Composition | Three `flatMap` calls in a row, which run as one stage |
| `deepMapChainConstruction` / `deepMapChainExecution` | Composition | 50-deep map chains |
| `deepFlatMapChainExecution` | Composition | Stack safety for flatMap chains |
| `mapTaskExecution` | Execution | A task for each element, none failing |
| `recoverThroughOperators` | Execution | Failed elements recovered through a `map` and a `filter` |
| `onFinalizeExecution` / `bracketExecution` | Execution | Reading through a finaliser, which runs once at the end |
| `fromStreamExecution` / `fromIteratorExecution` | Execution | `fromStream`, which closes its Java stream, against `fromIterator` |
| `fromPublisherExecution` | Execution | Reading a `Flow.Publisher` that sends what is asked for |
| `mergeTwoExecution` | Parallel | Two streams merged, each read on a thread of its own |
| `baselineJavaStream*` | Execution | Raw Java Stream baselines for comparison |
| `realWorldTransformPipeline` / `realWorldFlatMapFilter` | Composition | ETL-style patterns |

### ForPathVTaskBenchmark (30 methods)

| Method | Category | Measures |
|--------|----------|----------|
| `baseline_directVia` | Composition | Direct VTaskPath chaining baseline |
| `forPath_twoStep` / `threeStep` / `fourStep` / `fiveStep` | Composition | Step count scaling |
| `forPath_withLet` / `withFrom` / `mixedLetFrom` | Composition | let() vs from() overhead |
| `direct_threeStepChain` / `forPath_threeStepEquivalent` | Composition | ForPath overhead |
| `direct_valueCombination` / `forPath_valueCombination` | Composition | Tuple access overhead |
| `forPath_serviceWorkflow` / `direct_serviceWorkflow` | Composition | Real-world pattern |
| `forPath_calculationWorkflow` | Composition | Mixed let/from pattern |
| `forPath_constructionOnly` / `direct_constructionOnly` | Construction | Pure construction cost |
| `forPath_par2` / `forPath_par3` | Parallel | ForPath.par() composition |
| `direct_parMap2` / `direct_parMap3` | Parallel | Direct Par.map2/map3 baseline |
| `forPath_from2_sequential` / `from3_sequential` | Parallel | Sequential baseline for par() comparison |
| `forPath_par2_thenChain` / `forPath_from_thenChain` | Parallel | Chaining after par() vs from() |
| `forPath_par2_constructionOnly` / `par3_constructionOnly` | Construction | par() construction cost |
| `forPath_par_serviceWorkflow` / `from_serviceWorkflow` | Parallel | Real-world par() vs from() |

### Comparison Benchmarks

| File | Methods | Measures |
|------|---------|----------|
| `VTaskVsIOBenchmark` | 14 | Virtual vs platform thread overhead |
| `VTaskPathVsIOPathBenchmark` | 30 | Effect Path wrapper comparison |
| `VTaskVsPlatformThreadsBenchmark` | 8 | VTask vs ExecutorService at scale |
| `AbstractionOverheadBenchmark` | 9 | HKJ vs raw Java |
| `ConcurrencyScalingBenchmark` | 6 | Thread scaling (@Threads) |

---

## Examples

### Benchmark Output

```
Benchmark                                    Mode  Cnt   Score   Error   Units
EitherBenchmark.rightMap                    thrpt   20  15.234 +/- 0.512  ops/us
EitherBenchmark.leftMap                     thrpt   20  89.123 +/- 1.234  ops/us
```

**Interpretation:** `leftMap` is ~6x faster due to instance reuse (no allocation).

### GC Profiling

```
Benchmark                                   Mode  Cnt    Score     Error   Units
EitherBenchmark.rightMap                   thrpt   20   15.234 +-  0.512  ops/us
*gc.alloc.rate                             thrpt   20  156.234 +- 12.345  MB/sec
*gc.alloc.rate.norm                        thrpt   20  512.000 +-  0.001    B/op
```

**Interpretation:** Each `rightMap` allocates 512 bytes (new Either instance).

---

## References

- [JMH Documentation](https://github.com/openjdk/jmh)
- [JMH Samples](https://hg.openjdk.java.net/code-tools/jmh/file/tip/jmh-samples/src/main/java/org/openjdk/jmh/samples/)
- [Avoiding Benchmarking Pitfalls](https://shipilev.net/blog/2014/nanotrusting-nanotime/)
- [Performance Testing Guide](../docs/PERFORMANCE-TESTING-GUIDE.md)
