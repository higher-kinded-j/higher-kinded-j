# Performance Testing Guide

*How to measure what a change does to performance, and how to show it in a pull request.*

The `hkj-benchmarks` module holds the JMH benchmarks for the library's types. Its [README](../hkj-benchmarks/README.md) describes them, with the commands that run them and the figures to expect. This guide is for a contributor who changes how fast something runs, or adds a benchmark. It covers:

- what to measure
- how to write and run a benchmark
- how to compare two commits
- what the allocation check and the benchmark assertions check
- how to read the results

The aim is honest, reproducible numbers that inform a decision: catch a regression, guide an optimisation, or show what an abstraction costs. Chasing nanoseconds at the cost of clear code is not the aim, and neither are numbers chosen to flatter.

## Choose the Measure

Many performance properties are not timings. A test can count them, and a test that counts gives the same answer on every machine and runs on every pull request. A timing varies from run to run and from machine to machine. So it is good for comparing two versions on one machine, and poor at passing or failing a build.

| Question | Measure it with | Runs |
|---|---|---|
| Does a long chain overflow the stack? | A unit test that builds the chain 100,000 steps deep and checks its result | Every build |
| Does a traversal stop at the first failure? | A unit test that counts the calls to the function | Every build |
| Is a message built only on failure? | A unit test whose items throw from `toString()` | Every build |
| Does the cost grow in proportion to the input? | A unit test that counts the work at two sizes, such as the entries a monoid of your own copies; or a scaling assertion over two benchmark sizes | Every build; `releaseReadiness` |
| Does a change alter what a benchmark allocates? | The allocation check, for the benchmarks in its baseline | Every pull request |
| How long does it take, and how much does it allocate? | A JMH benchmark, and the A/B script for a change | When you run it |
| What does the first call cost, in a fresh JVM? | A method in `ColdStartBenchmark`, run by `jmhColdStart` | When you run it |

The message test, for example, needs no clock:

```java
record Unprintable(int value) {
  @Override
  public String toString() {
    throw new AssertionError("toString() was called");
  }
}
List<Unprintable> items = List.of(new Unprintable(1), new Unprintable(2));

VTask<List<Integer>> result = Par.traverse(items, item -> VTask.succeed(item.value() * 2));

assertThatVTask(result).succeeds().hasValue(List.of(2, 4));
```

Keep such tests fast: 100,000 steps run in milliseconds, and the test suite must not get noticeably slower. Reach for a benchmark when the question is how long something takes or how much it allocates, and a unit test cannot count it.

## Write a Benchmark

Benchmarks live in `hkj-benchmarks/src/jmh/java/org/higherkindedj/benchmarks`, one class to a type or a comparison. The module's benchmarks follow these conventions:

- **State holds the inputs.** Build them in a `@Setup` method, so the measured method does only the work being measured. Read them from fields rather than literals, which the JIT could fold into a constant.
- **Sizes are parameters.** A `@Param`, such as `chainDepth`, lets a run change the size with `-Pjmh.benchmarkParameters.chainDepth=1000`.
- **A score is for one call.** A benchmark that works through a `@Param` number of elements reports the cost of the whole call at that size, which is what a scaling assertion compares. `@OperationsPerInvocation(N)` reports one element instead, but N must be a constant, so it suits only a loop of fixed length.
- **The result escapes.** Return it, or pass it to a `Blackhole`, or the JIT can drop the work and report a figure no real call achieves.
- **State is per thread unless shared on purpose.** `@State(Scope.Thread)` gives each thread its own inputs, and `@Threads` runs the method on several threads at once, as the concurrency scaling benchmark does. `@State(Scope.Benchmark)` shares one instance, such as the thread pool the platform-threads comparison uses.
- **The mode suits the question.** Most benchmarks measure throughput, operations per unit of time, where higher is better. A few measure the average time per operation, where lower is better, or the time of a single run.
- **Comparisons are like for like.** A benchmark against another library or plain Java does the same work on both sides. Before anything is timed, the mapping benchmark's `@Setup` checks that every approach maps the valid input to the same value and fails on the bad input as claimed.
- **The Javadoc says what it measures,** and what result to expect.

Leave forks, warm-up, iterations and the forks' JVM arguments to whoever runs the benchmark. The `jmh` task and the A/B script set them, and those settings take precedence over `@Fork`, `@Warmup` and `@Measurement`. Each fork gets a 512 MB heap and `--enable-preview`.

A first call is the exception, since any warm-up would leave nothing cold to measure. To time one, add a method to `ColdStartBenchmark`, whose annotations set no warm-up, one measured call and ten forks. The `jmh` task leaves that class out, and `jmhColdStart` runs it with those settings.

Every build compiles the benchmarks, and JMH's annotation processor checks them as they compile. It refuses a benchmark that javac alone accepts, such as a `@Benchmark` method that is not public. So `./gradlew build` catches a benchmark that a change breaks. Add a new benchmark class to the coverage table in the module's README. If its bytes per operation hold steady from one JVM to the next, add it to the allocation baseline too, as [The Allocation Check](#the-allocation-check) describes.

## Run Benchmarks

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes='\.VTaskBenchmark\.'
```

The pattern is a regular expression that JMH looks for anywhere in each benchmark's full name, so `VTaskBenchmark` alone would also select `ForPathVTaskBenchmark`. The dots around the class name select that one class.

By default the task runs one fork, with one warm-up iteration and one measured iteration of 200 ms each. That shows a benchmark runs, but its figures are not worth quoting. For figures worth reading, run more forks and longer iterations, and add the GC profiler for the bytes each operation allocates:

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes='\.VTaskBenchmark\.' \
  -Pjmh.fork=2 -Pjmh.warmupIterations=3 -Pjmh.iterations=5 \
  -Pjmh.warmup=1s -Pjmh.timeOnIteration=1s -Pjmh.profilers=gc
```

The README's [Run with Custom Parameters](../hkj-benchmarks/README.md#run-with-custom-parameters) table lists every property. The results go to `hkj-benchmarks/build/reports/jmh/`, as `results.json` and `human.txt`.

The cold-start benchmarks run apart, with `./gradlew :hkj-benchmarks:jmhColdStart`, and the `jmh` task refuses a pattern that names them. The README's [Run the Cold-Start Benchmarks](../hkj-benchmarks/README.md#run-the-cold-start-benchmarks) section lists the properties that task takes, and how to read its bytes.

For an option the task has no property for, such as another mode or a bigger heap, build the jar and run it directly. The jar's name carries the project's version, so the second line takes the newest jar in the folder. Both the command and the forks need `--enable-preview`:

```bash
./gradlew :hkj-benchmarks:jmhJar
jar=$(ls -t hkj-benchmarks/build/libs/*-jmh.jar | head -1)
java --enable-preview -jar "$jar" '\.VTaskBenchmark\.' \
  -f 2 -wi 3 -i 5 -bm avgt -tu ns -prof gc -jvmArgs '-Xmx2G --enable-preview'
```

Run on a quiet machine. Another build or a test suite running at the same time slows some forks and not others, and the figures then disagree for reasons that have nothing to do with the code. Check the load average before you start, close what you can, and plug a laptop in.

## Compare Two Commits

To show what a change does, compare the working tree with the commit your branch starts from:

```bash
java hkj-benchmarks/BenchmarkAB.java "$(git merge-base main HEAD)" 'EitherBenchmark|MaybeBenchmark'
```

The script needs only the JDK. It builds both sides' benchmark jars, the base's in a temporary worktree, and runs them in turns, four rounds a side, with the GC profiler. Both sides run the working tree's benchmark sources unless you pass `--base-benchmarks`, so a benchmark added with the change runs on both, as long as it compiles against the base. One that calls an API the change adds fails the base's build; with `--base-benchmarks` it runs on the head alone, and the summary lists it as not compared. The script prints a Markdown table to paste into the pull request.

A change counts as beyond the noise only when every round of one side beats every round of the other, and the means differ by 2% or more. Each round is a fresh JVM, and two JVMs running the same code can settle a quarter apart. A spread taken within one side would call such a difference real. With four rounds a side, a benchmark the change does not affect passes the test by chance about 3 times in 100, and the summary says how many to expect among the benchmarks compared.

Bytes per operation barely move between runs, so they show a change that timings hide. This run compares a change that stopped `Par.traverse` building a message for every item with the commit before it. Each item also starts a virtual thread, which costs far more than the message, so the timings stayed within their noise. The bytes did not:

| Benchmark | Base | Head | Unit | Change | Noise | Verdict | Bytes per op |
|---|---:|---:|---|---:|---:|---|---|
| VTaskParBenchmark.traverseList listSize=50 | 0.0210 | 0.0210 | ops/us | -0.3% | 35.1% | within noise | **26,995 → 22,988** |

To see the noise on its own, give `HEAD` as the base with nothing uncommitted. The README's [Compare Two Commits](../hkj-benchmarks/README.md#compare-two-commits) section lists the script's options.

## The Allocation Check

CI runs `./gradlew :hkj-benchmarks:allocationCheck` on every pull request. It runs the benchmarks that `hkj-benchmarks/allocation-baseline.txt` names, with the GC profiler, and fails when one allocates more or fewer bytes per operation than the file records, by more than 8 bytes or 0.1%. Unlike timings, these figures are the same on every machine with a HotSpot JDK, so a check can pass or fail a build on them. It takes about a minute and a half once the benchmark jar is built.

Now and then one JVM keeps an object that the others remove, or the reverse, because the JIT compiler decided differently there. A real change shows in every JVM. So a benchmark that moves runs again in two fresh JVMs, and the check fails only if all three disagree with the file.

When a change means to alter allocation, record the new figures and commit the file, so the review shows them next to the code:

```bash
./gradlew :hkj-benchmarks:allocationBaseline
```

An improvement fails the check too, until the file records it. The README's [Check Allocation](../hkj-benchmarks/README.md#check-allocation) section says how to add a benchmark to the file, and which benchmarks stay out.

## The Benchmark Assertions

`BenchmarkAssertionsTest` reads the results of the last `jmh` run, in `hkj-benchmarks/build/reports/jmh/results.json`, and checks:

- relative performance, such as raw Java beating an effect wrapper
- overhead ratios
- scaling: ten times the input should cost about ten times as much, not a hundred
- throughput floors
- in a run of three or more measured iterations, counting every fork, error margins under half the score: the check a busy machine fails

None checks only that a benchmark finished, since the `jmh` task already fails on one that does not.

The tests run only when asked for: as `./gradlew :hkj-benchmarks:test`, or through `benchmarkValidation` or `releaseReadiness`, which run the whole suite first. Any other build leaves them out, so a run of part of the suite cannot fail a later build. Asked for with no results, they fail rather than skip. Asked for after a run of part of the suite, they fail on any benchmark they read that the run left out. They do not read every benchmark: `VTaskBenchmark`, for one, has no assertion.

To guard a scaling property, give the benchmark a `@Param` with two sizes ten times apart, and assert that the larger costs under 30 times the smaller. Linear growth gives about 10, and a cost that copies everything built so far at each step about 100. The `AccumulationScaling` test is the model. Keep bounds loose: the release gate's run is one short iteration a benchmark. Where a unit test can count the same property, prefer it, since it runs on every pull request rather than at release.

## Read the Results

- **Direction.** Throughput, in operations per unit of time, is better higher. Average time, in time per operation, is better lower.
- **The error column.** With two measured iterations or fewer, counting every fork, it is `NaN`. Otherwise it is a 99.9% interval over every measured iteration of every fork, taken as independent samples, so with few forks it understates how differently another JVM can settle.
- **Forks disagree.** JIT decisions and the core a thread lands on can move a whole fork by a quarter. Compare figures across several forks or rounds, never one fork against another.
- **Bytes per operation.** The GC profiler's `gc.alloc.rate.norm` hardly varies between runs, so a change of a byte or more that holds in every run is real. Below a byte is the profiler's rounding.
- **Warning signs.**
  - A figure faster than the work allows, often because the JIT dropped the result.
  - A score that falls faster than the input grows, which points to a cost that is not linear.
  - Forks that disagree, usually because the machine was busy.

When a figure goes into the book, run on a quiet machine, with the settings and the machine stated next to it.
