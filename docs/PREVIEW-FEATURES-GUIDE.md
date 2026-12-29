# Preview Features Guide

*How to build a feature on a Java preview API without tying the library to one JDK.*

Java ships some APIs as previews before they are final. Higher-Kinded-J may use one, but never in an artefact every user depends on. This guide is for a contributor who wants to build on a preview API. It covers:

- the rule, and the build check that enforces it
- how to decide whether a preview API is worth using
- the pattern: a service provider interface (SPI) in core, a default on final API, and an opt-in module
- names, the build, tests, benchmarks and documentation
- what to do when the API becomes final, and when a new JDK ships

One feature follows the pattern today: `Par`, `Scope` and the parallel stream operations can run on JDK 25's preview `StructuredTaskScope`. Each section points at the file that shows its step for that feature.

## The Rule

**No artefact but an opt-in add-on holds a class file compiled with preview features.** An add-on is a separate module that a user adds to a build by choice, and that nothing else depends on.

`javac` marks a class file when its source file uses a preview API or language feature: a class-file minor version of 65535. The marker covers every class the file declares, nested ones included, and an import of a preview type is a use. A JVM loads a marked class only on the release that compiled it, and only with `--enable-preview`. One marked class in `hkj-core` would tie every user to one JDK release and one JVM flag, whether or not they call the feature. A class that only calls a marked class carries no marker, so at run time the reach of a preview API stops at the source files that name it. Compiling is stricter: `javac` reads a marked class file only with the flag, so whatever compiles against an add-on's classes needs `--enable-preview` too. Core therefore never compiles against an add-on, and takes it on a run-time path only.

The build enforces the rule. The root `build.gradle.kts` registers `verifyNoPreviewClassFiles` in every Java module whose name is not in `previewModules`, and `check` depends on it. The task reads the minor version of each main class file. A marked one fails the build, with a message such as:

```text
hkj-core holds 1 class file(s) compiled with preview features, which load on one JDK release only and need --enable-preview:
  Scope.class
Code that needs a preview API belongs in an opt-in add-on module, behind an SPI.
```

No module but an add-on passes `--enable-preview` to its compiler, so the usual failure comes sooner: `javac` refuses the preview API as it compiles. The check is there for the build file that gains the flag by mistake.

## Decide Whether to Use a Preview API

Most of the time, wait for the final API. An add-on is a second implementation to keep correct, a module to publish, a page to write and a suite to run twice. Use a preview API only when all of these hold:

| Question | It is worth an add-on when |
|---|---|
| Does the feature work without it? | Yes. Core must offer the whole feature on final API, since most users never add the module |
| What does the preview add? | Something a user can name and core cannot give: a guarantee, tooling support, or a JDK type the user's own code needs |
| Is the API likely to become final? | It has been through several preview rounds and its shape has settled |
| Which release is it built for? | One whose users will stay on it for years: a long-term-support release |

A preview that only makes the implementation shorter fails the second question. Write the code on final API and move to the new API when it is final.

Say what the feature does without the add-on before writing either implementation. For `StructuredTaskScope` the answer was a group of virtual threads on final API, with one difference a user can see: a forked task sees the bindings of registered `ScopedValue` keys, where the JDK's scope lets it see every binding.

## The Pattern

A preview feature has four parts.

```mermaid
flowchart LR
    accTitle: The parts of a feature built on a preview API
    accDescr: Code in hkj-core calls an interface that hkj-core declares. A default implementation in hkj-core, on final Java API, serves it unless an opt-in add-on module provides another through ServiceLoader. Only the add-on is compiled with preview features.
    caller["Par, Scope, VStreamPar<br/>(hkj-core)"] --> spi["ScopeEngine<br/>(hkj-core, exported)"]
    spi --> core["default implementation<br/>(hkj-core, final API)"]
    spi -. "ServiceLoader" .-> addon["hkj-structured-jdk25<br/>(preview API, opt-in)"]
```

### 1. An interface in core, in the library's own types

Declare the service provider interface in an exported `hkj-core` package ending in `.spi`. It names no preview type, in a signature or in an import, or core would carry the marker. `ScopeEngine` (`hkj-core/src/main/java/org/higherkindedj/hkt/vtask/spi/ScopeEngine.java`) declares its own `Group`, `Subtask`, `Status`, `Joiner` and `Expired` where the JDK has `StructuredTaskScope`, its `Subtask` and `Subtask.State`, its `Joiner` and its timeout exception.

Write down what every implementation guarantees, in the interface's Javadoc. The list is a contract for the next implementation, and each line of it gets a test. Promise only what both implementations do. Where they differ, the Javadoc says an implementation may do more, as it does for the bindings a subtask sees.

Core's `module-info.java` exports the package and declares `uses` for the interface.

### 2. A default implementation in core, on final API

The default is what nearly every user runs, so it is not a fall-back to keep small. `VirtualThreadScopeEngine` and `VirtualThreadGroup`, beside the interface, give each subtask a virtual thread. It meets the full contract, and core's coverage rule: every line and branch of `hkj-core` is covered by its tests.

### 3. An add-on module that provides the preview implementation

The add-on depends on `hkj-core`, implements the interface on the preview API, and registers the implementation twice, since a user may put it on either path:

- `provides ... with` in `module-info.java`, for the module path;
- a file in `META-INF/services` named after the interface, for the class path.

`hkj-structured-jdk25` shows both. A user-facing bridge to the JDK's own types belongs here too: `StructuredJoiners.of` turns a `ScopeJoiner` into a `StructuredTaskScope.Joiner`, which core cannot name.

Adding the module to a build is the whole opt-in. No code changes, and no configuration key selects it.

### 4. A loud failure, and no silent fall-back

An add-on on the path that cannot load is a mistake in the user's build: the wrong JDK, or a JVM without the flag. Falling back to the default would hide it, and the user would run an engine they did not choose. `Engines`, beside the interface, chooses once, on the first request for an engine, and keeps a failure to load as its answer. Every `Scope.join()` makes that request before it forks, an empty one included, so an application that never opens a scope never loads the add-on. With several providers on the path it takes the first. In detail:

- it loads through `ServiceLoader` from the class loader that holds `hkj-core`;
- it catches `ServiceConfigurationError` and `LinkageError`, which is what a class of the wrong release or a missing flag throws;
- each later call throws an `IllegalStateException` that names the JDK in use, the flag, the module to remove, and the way out below.

Give one escape for a JVM that cannot have the flag, such as a tool that loads the application's classes. `-Dhkj.scope.engine=virtual` keeps the default engine with the module still present.

## Names

| What | Rule | Example |
|---|---|---|
| Artefact and Gradle module | `hkj-<feature>-jdk<N>`, with the one release it runs on | `hkj-structured-jdk25` |
| Java module | `org.higherkindedj.<feature>`, with no release number | `org.higherkindedj.structured` |
| Package | The same as the Java module | `org.higherkindedj.structured` |
| System property | `hkj.<what it selects>`, named for the choice and not for the add-on | `hkj.scope.engine` |
| Build property | The same choice in camel case, with the add-on's short name as its value | `-PscopeEngine=structured` |

The release number stays out of the Java module's name because `javac` warns about a module name that ends in digits, and the build treats a warning as an error. It belongs in the artefact's name, where a user choosing a dependency reads it.

## The Build

An add-on's own `build.gradle.kts` is the only place a compiler is given the flag: `hkj-structured-jdk25/build.gradle.kts` passes `--enable-preview` to its compile tasks, its tests and its Javadoc. The JVMs that run the add-on's engine take it as a run-time flag, from the `hkj-core` and `hkj-benchmarks` rows below. The rest is in shared files:

| File | What to add |
|---|---|
| `settings.gradle.kts` | The module |
| Root `build.gradle.kts`, `previewModules` | The module's name, which exempts it from `verifyNoPreviewClassFiles` |
| Root `build.gradle.kts`, `testsTiedToJdk25` | The module's name, so `-PtestJdk=<n>` skips its tests on another JDK |
| `hkj-bom/build.gradle.kts` | The module, so a user of the BOM gets a matching version |
| The add-on's `build.gradle.kts` | The publishing block, and a coverage rule of 100% for instructions and branches |
| `hkj-core/build.gradle.kts` | The build property that runs core's tests on the add-on: the module on `testRuntimeOnly`, the flag, and the expected class name |
| `hkj-benchmarks/build.gradle.kts` | The same property for the benchmarks |
| `.github/workflows/ci.yml` | A step in the `extra-checks` job that runs core's tests with the property |
| `NullMarkedPackageRules` in core's tests, and its input in `hkj-core/build.gradle.kts` | The add-on's source directory, so its packages are checked for `package-info.java` |
| `.github/workflows/publish.yml` | The artefact, in the list a release prints |
| `CONTRIBUTING.md` | The module, in the project structure list |

Core stays free of the compiler flag because nothing in it names a preview type. Do not add the flag to another module's compile tasks to make a test or an example compile. Code that needs the preview API goes in the add-on's own sources, as the book's `StructuredBook` example does in the add-on's test sources.

The whole build runs on JDK 25, and the names above say so: `testsTiedToJdk25`, and the check in `hkj-core/build.gradle.kts` that refuses the property on another JDK. An add-on for a later release needs a toolchain of its own, a skip set for its release, and a CI job on that JDK. Settle that design in an issue before writing the module.

The build plugins, under `plugins/`, have one option, `preview`, that adds the add-on and the flags to a user's build. A second add-on needs a decision on how the plugins offer it, settled in the same issue.

## Testing

**The contract runs on both implementations.** `ScopeEngineContractTest` in `hkj-core` tests each guarantee in the interface's Javadoc against whichever engine the run selected. A build property selects the other:

```bash
./gradlew :hkj-core:test                            # the default engine
./gradlew :hkj-core:test -PscopeEngine=structured   # the add-on's engine, on JDK 25
```

`hkj-core/build.gradle.kts` reads the property. With it, the add-on joins the tests' run-time class path and the test JVM gets `--enable-preview`. The whole of core's suite runs each way, so every caller of the interface is tested on both. CI runs the second command as a step of its own, without the coverage report, in `.github/workflows/ci.yml`.

**A run proves which implementation it used.** A run meant for the add-on that fell back to the default would pass and test nothing new. The build passes the expected class name as a system property, and `EnginesTest` fails when the engine in use is another.

**A difference gets a test on each side.** Where the implementations differ by design, pin both behaviours, so neither drifts:

| Behaviour | Default engine | Add-on's engine |
|---|---|---|
| A fork reads a `ScopedValue` key nobody registered | Unbound: `VirtualThreadGroupTest`, "a fork does not see a binding of a key nobody registered" | Bound: `StructuredScopeEngineTest`, "a fork inherits a binding of a key nobody registered" |

A core test that takes whichever engine the run selected must not assert the difference, since it runs on both. Put each side's assertion where only that engine runs: `VirtualThreadGroupTest` opens its groups on a `VirtualThreadScopeEngine` it creates, and `StructuredScopeEngineTest` is in the add-on.

**The add-on has tests of its own**, for what core's suite cannot reach: its bridge types, and the branches only its implementation has. `StructuredScopeEngineTest` covers every line and branch of the module.

**The failure to load is tested without the wrong JDK.** `EnginesTest` gives the chooser a provider that throws what a class of another release throws, and checks the message.

## Benchmarking

Measure both implementations against the commit the branch starts from. Take that base measurement in a worktree at the commit, since a checkout can move under a long run. The [Performance Testing Guide](PERFORMANCE-TESTING-GUIDE.md) says how to run benchmarks and how to read them.

```bash
./gradlew :hkj-benchmarks:jmh -Pincludes='ScopeBenchmark|VTaskParBenchmark'
./gradlew :hkj-benchmarks:jmh -Pincludes='ScopeBenchmark|VTaskParBenchmark' -PscopeEngine=structured
```

The second command puts the add-on in the benchmark jar and gives the forked JVMs the flag. The A/B script, `hkj-benchmarks/BenchmarkAB.java`, has no such switch: it runs each commit on the engine that commit uses with no add-on. It passes `--enable-preview` to every fork only so that a base commit from before the default engine still loads.

Two results matter:

- **The interface costs nothing measurable.** The add-on's engine, reached through the interface, should match the code it replaced.
- **The default is no slower where users feel it.** Look at the smallest cases first. Forking two or three trivial tasks is where a hand-written engine shows its overhead: there the cost of parking and waking the owner exceeds the tasks.

Compare groups of benchmarks, not single rows. Two JVM launches of the same code can settle far apart on these benchmarks.

## Documentation

A preview feature owes its users four things:

| Where | What |
|---|---|
| An opt-in page in the book's Tooling chapter | What the add-on gives, what it costs, how to turn it on in Gradle and Maven, and each failure with its fix: `hkj-book/src/tooling/preview_engine.md` |
| The pages on the feature itself | Written for the default implementation, with one link to the opt-in page where the two differ |
| `hkj-book/src/release-history/unreleased.md` | An entry for the feature, and an Upgrading row for each behaviour a user's code can see change |
| `hkj-book/src/llms.txt` and the `hkj-*` skills | One line each: the library needs no preview feature, and the opt-in exists |

The book states the JDK as a floor: "Java 25 or later". Only the add-on's page names one release. The [Style Guide](STYLE-GUIDE.md) has the rule, in its carve-out for a supported version.

## When the API Becomes Final

A preview API that becomes final arrives in a release later than the lowest one the library runs on, its minimum release. Core still cannot name it in a class every JVM loads. There are two ways to use it, and the choice is a design decision to settle in an issue first:

| Route | How | Cost |
|---|---|---|
| A multi-release entry | Core's jar carries an implementation under `META-INF/versions/<N>` that a JVM of release N or later loads in place of the default | The build compiles one source set against a later JDK; both implementations stay, and both are tested |
| Raise the minimum release | Core is compiled for the release that has the final API, and uses it directly | Every user must move to that release |

A class under `META-INF/versions/<N>` is not marked as preview, so the rule still holds.

Then, in this order:

1. Check the final API against the contract. A final API often differs from its last preview, so run `ScopeEngineContractTest` on the new implementation before trusting it.
2. Keep the default implementation while the minimum release is below that release. Delete it only when the minimum moves.
3. Deprecate the add-on in one release, with a note that says what replaces it, and stop publishing it in the next. Its users are on one old JDK by definition, and the last version of it keeps working there.
4. Release the Gradle and Maven plugins that stop requesting the add-on no later than the release that stops publishing it. With `preview = true` they add it at their own version (`HKJPlugin.configure` and `HKJLifecycleParticipant.configureDependencies`), so a plugin that still asks for it would fail dependency resolution. Tell users who set `preview = true` what to change.
5. Rewrite the opt-in page as a note on which releases get which implementation, and add the Upgrading rows.

## When a New JDK Ships

An add-on is built for one release and is not ported to each new one. A preview API can change between releases, and an add-on per release would be a module to maintain for every six months of Java.

When a JDK reaches general availability:

1. Set `LATEST_GA_JDK` in `.github/workflows/pre-release.yml` to its number.
2. Run the suite on it, against classes compiled for the minimum release:

   ```bash
   ./gradlew test -PtestJdk=<n>
   ./gradlew :hkj-examples:consumerSmoke -PtestJdk=<n>
   ```

   The add-on's tests are skipped there, with the modules whose own tools are tied to JDK 25. [CONTRIBUTING.md](../CONTRIBUTING.md#the-pre-release-checks) describes the workflow.
3. Read the release's JEPs for the preview API the add-on uses. If the API changed, the add-on stays on its own release and nothing is done. If it became final, follow the section above.
4. Check that a JVM of the new release, with the add-on on its path, still fails with the library's own message and not a raw linkage error.

A new long-term-support release is the time to ask whether a preview API still in preview deserves a second add-on for that release. The answer needs the questions in [Decide Whether to Use a Preview API](#decide-whether-to-use-a-preview-api), asked again.
