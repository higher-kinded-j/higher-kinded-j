# Compile-Time Checks: the HKJ Checker

~~~admonish info title="What You'll Learn"
- Every check the HKJ compile-time checker performs, and what each catches
- How to configure (disable / change severity) individual checks
- The javac-plugin-only boundary, and the no-false-positives policy
~~~

The HKJ checker is a `javac` compiler plugin (`hkj-checker`) that catches
Higher-Kinded-J mistakes during compilation instead of at runtime (or,
for the silent ones, instead of never). It is the **authoritative
reference** for what is detected; the per-feature *Common Compiler
Errors* chapters cross-link here.

---

## Why a checker

Some HKJ mistakes are *silent*: the code type-checks, then does nothing
or the wrong thing. A representative example:

<!-- verify:rejects "This IOPath is built but never used" -->
```java
Path.io(() -> save(order));   // an IOPath built, and never run
```

javac accepts this, and the order is never saved. The checker's
`discarded-effect` check turns it into a compile-time error: "This IOPath
is built but never used: it describes work that has not run."

Other mistakes javac rejects, with a message that names the library's
capability types rather than the fix. A step that returns another kind
of Path is one:

```
error: incompatible types: cannot infer type-variable(s) B
        .via(id -> findUser(id))
            ^
    (argument mismatch; bad return type in lambda expression
      MaybePath<User> cannot be converted to Chainable<? extends EitherPath<? extends AppError,?>,B>)
error: Path type mismatch in via(): expected EitherPath but received MaybePath. Each Path type can only chain with the same type. Use conversion methods like toEitherPath(...) to convert.
```

The second error is the checker's. It names the fix beside javac's
message, and [Common Compiler Errors](../effect/compiler_errors.md)
explains both.

~~~admonish warning title="javac-plugin-only boundary"
The checker runs inside `javac`, driven by the HKJ Gradle/Maven plugin
(or a manual `-Xplugin:HKJChecker`). **IDEs and non-`javac` compilers
do not run it**. There you still see only the raw compiler message (or
nothing, for the silent cases). The *Common Compiler Errors* chapters
remain the reference for that audience; this page is the reference for
what the checker adds on top in a plugin-driven build/CI.
~~~

---

## What the checker detects

Each check has an id (used for configuration). **Default** is the
severity when nothing is configured. Most *warn-default* checks are the
only signal over code javac accepts. `error-type-mismatch` explains an
error javac reports, so its severity only labels the line.

| Check id | Detects | Default | Companion to a javac error? |
|---|---|---|---|
| `path-type-mismatch` | A step of another kind of Path in `via`/`flatMap`/`then`/`zipWith`/`zipWith3`/`recoverWith`/`orElse` or an accumulating method, naming the conversion when the step's Path has one | error | Companion; the only signal through a raw type, where the code compiles and throws `IllegalArgumentException` |
| `effect-composition` | `Interpreters.combine()` called with an unsupported arity | error | Companion |
| `transformer-missing-monad` | Zero-arg construction of `EitherT`/`OptionalT`/`MaybeT`/`ReaderT`/`StateT`/`WriterTMonad` (the outer `Monad<F>`, and `Monoid<W>` for WriterT, is required) | error | Companion |
| `free-switch-exhaustive` | A `switch` over `Free` matching `Pure`/`Suspend`/`FlatMapped` but missing `HandleError`/`Ap` | error | Companion |
| `discarded-effect` | A **deferred** Path or a `VTask` built and dropped as a bare statement, or by a lambda or method reference whose method returns nothing and declares no `throws` | error | No: sole signal |
| `error-type-mismatch` | A step of an `EitherPath`, `ValidationPath`, `VResultPath` or `EitherOrBothPath` chain that fails with an error the chain does not carry. It names the supertype to type the chain on and where, or says to map the step's error | **warn** | Companion |
| `kind-value-narrow` | `.value()` on a bare `Kind` (it is on the concrete transformer; narrow first) | error | Companion |
| `witness-arity` | A higher-kinded witness (type parameter or class) not `WitnessArity`-bounded, used as `Kind`/`Kind2`/`Monad`/`Functor`/`Applicative` | error | Companion |
| `via-non-path` | `via`/`flatMap`/`then` given a function that returns a plain value instead of a Path (use `map`) | error | Companion |
| `map-nests-effect` | `map` given a function that returns the **same** Path type: silently nests the effect; you meant `via` | **warn** | No: sole signal |
| `migration-nudge` | `Free.liftF`/`Free.suspend` (→ FreePath/`*Ops`) and `InjectInstances.injectLeft/injectRight/injectRightThen` (→ `@ComposeEffects`): valid code, an ergonomics nudge | **warn** | No: advisory |
| `raw-kind` | A raw `Kind`/`Kind2` used as a type (variable, parameter, field or cast): drops the witness type argument, the one compile-silent route to a wrong-witness `narrow()` and a runtime `KindUnwrapException` | **warn** | No: sole signal |

"Companion" checks add an actionable HKJ message beside `javac`'s own
cryptic error. "Sole signal" / "advisory" checks are the only
compile-time signal (the code otherwise compiles), which is why the
heuristic and advisory ones default to *warn*.

~~~admonish tip title="Eager and deferred paths"
`discarded-effect` flags a dropped `Deferred` Path or `VTask`.
For example, `ref.set(7)` builds a task and `ref.set(7).run()` sets the value.

<!-- verify -->
```java
Path.just(1).peek(log);      // MaybePath: eager — log() has already run
```

<!-- verify:rejects "This IOPath is built but never used" -->
```java
Path.io(() -> 1).peek(log);  // IOPath: deferred — log() never runs
```

Both discard their result, but only the second did nothing, and only the
second is reported: "This IOPath is built but never used". `Deferred` is a
sealed capability over `IOPath`, `VTaskPath`, `VResultPath`,
`ReaderPath`, `WithStatePath`, `LazyPath`, `StreamPath`, `VStreamPath`,
`TrampolinePath`, `FreePath` and `FreeApPath`. `CompletableFuturePath` is excluded —
its future is already in flight — and so is `GenericPath`, whose
laziness depends on the `F` it wraps.

It also checks an expression-bodied lambda or method reference targeting a
`void` method with no `throws`, such as `Consumer.accept` or `Runnable.run`
(including inherited ones). A lambda with a block body is
checked statement by statement. The checker cannot tell from a signature alone
whether a method runs, reads or builds a task. Its type-based heuristic skips
calls whose declared return type is a type parameter of the enclosing class or
interface, such as `VTask.run()`, `VTask.execute()`, `Effectful.unsafeRun()`,
`CompletableFuture.join()`, `Supplier.get()` or `Function.apply()`. `Map.put`
returns one too, so a task built in the call that stores it is not reported.
Because this
rule inspects only declared return types, a `Supplier.get()` or
`Function.apply()` call can still construct a task and go unreported. By
contrast, `VTaskPath.run()` directly declares `VTask` as its return type, so
dropping its result is still reported. A target that declares `throws`, such as
AssertJ's `ThrowingCallable`, is not checked. A test helper of your own that
takes a `Runnable` is reported: have it take a functional interface whose method
declares `throws Throwable`, or put `@SuppressWarnings("discarded-effect")` on
the narrowest declaration around the call.
~~~

~~~admonish info title="Generated sources are not checked"
Every check is advice you are expected to act on, and nobody edits
annotation-processor output — so the checker skips any type annotated
`org.higherkindedj.optics.annotations.Generated`, wherever it sits in
its file, along with everything nested inside it.

Without that gate, `@EffectAlgebra`'s generated `*Ops` class would carry
a `migration-nudge` telling you to use the generated `*Ops` smart
constructors — from inside the very class that provides them. Your own
call sites are checked as normal.

Only HKJ's own marker gates this. `javax.annotation.processing.Generated`
and its `jakarta` counterpart are *not* honoured: JaCoCo excludes any
type carrying an annotation named `Generated`, so those markers are
routinely hand-applied to hand-written code — as HKJ does itself with
`org.higherkindedj.annotation.Generated`. Honouring them would let a
coverage marker silently switch off every check on a file.
~~~

---

## Configuration

You can configure the checker through either the HKJ Gradle/Maven plugin or directly via the `javac` plugin argument string.

### Through the Gradle plugin

```kotlin
hkj {
    checks {
        enabled = true
        severity("warn")
        severity("migration-nudge", "off")
        severity("discarded-effect", "error")
    }
}
```

The `checks` block provides:

- `enabled` (default `true`): whether the plugin adds `hkj-checker` and runs the checker.
- `severity(level)`: global default severity. Accepts `error` or `warn` (and `warning`, case-insensitively, normalised to `warn`). Setting `error` does **not** promote the four warn-default checks (`error-type-mismatch`, `map-nests-effect`, `migration-nudge`, `raw-kind`); override each individually with `severity(checkId, "error")` if you want errors for them. `off` is not valid globally; use `enabled = false` to disable the entire checker.
- `severity(checkId, level)`: individual check override. Accepts `error`, `warn` (and `warning`, case-insensitively, normalised to `warn`), or `off` to disable that single check.

### Through the Maven plugin

```xml
<configuration>
    <checks>
        <enabled>true</enabled>
        <severity>warn</severity>
        <severities>
            <migration-nudge>off</migration-nudge>
            <discarded-effect>error</discarded-effect>
        </severities>
    </checks>
</configuration>
```

Each entry under `<severities>` uses the check ID as its element name so Maven merges parent and child POMs by check ID rather than by position.

~~~admonish note title="Validation and shared check-ID metadata"
The canonical list of current check IDs (`META-INF/hkj-checks.txt`) lives in `hkj-checker` and is copied into both plugins at build time; neither plugin depends on `hkj-checker` at runtime.

- When the effective configured HKJ version matches the plugin's own version, an unknown check ID fails the build and lists the known IDs.
- When the configured version differs from the plugin's version, an unknown check ID emits a warning and is passed through to the configured checker.
- The deprecated `pathTypeMismatch` setting (Gradle `checks.pathTypeMismatch`, Maven `<pathTypeMismatch>`) is scheduled for removal in `0.8.0`. It still works as a fallback when `enabled` is absent, and emits a deprecation warning whenever explicitly configured. When `enabled` is explicitly set, it takes precedence.
~~~

~~~admonish warning title="Maven incremental rebuild limitation"
Maven's compiler plugin may not detect a change solely to compiler plugin arguments (such as changing a check's severity in `pom.xml`) as a reason to recompile unchanged sources. Run `mvn clean compile` after changing check severities in Maven. Gradle tracks the configured `checks` options as task inputs, so changing severity reruns `compileJava` without `clean`.
~~~

### Direct `javac` plugin arguments

`javac` splits `-Xplugin` on whitespace into the plugin name and its arguments:

```
-Xplugin:HKJChecker disable=<id>[,<id>...] severity=error|warn severity:<id>=error|warn
```

- `disable=<id>[,<id>...]`: turn the listed checks off entirely (e.g.
  `disable=map-nests-effect,discarded-effect`).
- `severity=error|warn`: the global default severity (default `error`). It does **not** promote the four warn-default checks:
  - `error-type-mismatch`
  - `map-nests-effect`
  - `migration-nudge`
  - `raw-kind`

  Those four checks stay `warn` unless overridden individually, for example `severity:error-type-mismatch=error`, `severity:map-nests-effect=error`, `severity:migration-nudge=error`, or `severity:raw-kind=error`.
- `severity:<id>=error|warn`: override one check. Wins over the global
  default and over a check's built-in default, so a team can promote a
  warn-default check, e.g. `severity:error-type-mismatch=error`, or
  downgrade a single error-default check.

Resolution order for a check: an explicit `severity:<id>=…` override;
else the warn-default checks stay `warn`; else the global `severity`.

When passed directly on `javac`, unknown IDs and unparseable values are
ignored rather than failing the build. A typo in a raw compiler argument
must not break compilation.

If you supply `-Xplugin:HKJChecker` manually while a build plugin is
applied, your manual argument overrides the plugin's `checks` block
options for that compile task. While `enabled` is `true`, the plugin
still puts `hkj-checker` on the processor path and adds no
`-Xplugin:HKJChecker` beside yours, as [Build Plugins](gradle_plugin.md#defaults)
says.

### Opting out one declaration

`disable=` covers everything its compile task compiles. To accept a
single deliberate call site, name the check id in `@SuppressWarnings`
on the enclosing class, method or variable — `hkj-checker` covers every
check at once:

```java
@SuppressWarnings("migration-nudge") // the ergonomic layer the nudge points at
public final class StateOps {
    public static <S, A> Free<StateOpKind.Witness<S>, A> view(Getter<S, A> optic) {
        // ...
        return Free.liftF(StateOpKindHelper.STATE_OP.widen(op), functor());
    }
}
```

A local variable takes the token too, which is the narrowest scope
available:

<!-- verify -->
```java
@SuppressWarnings("map-nests-effect") // deliberate: the inner path is run later
var nested = Path.just(1).map(n -> Path.just(n + 1));
```

Suppression is per check and accumulates outward-in: a token on a class
reaches everything inside it, other checks on the same statement keep
running, and a sibling declaration is unaffected. HKJ's own smart-
constructor layer (`StateOps`, `ErrorOps`, `OpticPrograms`) and the
`FreePath`/`FreeFactory` fluent API use exactly this — they are the
layer `migration-nudge` steers callers towards, so they must build the
`Free` primitives directly.

Two deliberate limits. The tokens reach the *error*-default checks as
well as the advisory ones, so `@SuppressWarnings("path-type-mismatch")`
will silence a build-failing diagnostic — scope it narrowly. And javac's
blanket `"all"` is **not** honoured: it is too common on legacy and
generated code for a silent switch-off to be safe, so an HKJ opt-out is
always spelled explicitly.

### Manual setup

~~~admonish note title="HKJ compiles under its own checker"
Every module in this repository compiles with `-Xplugin:HKJChecker`
(`hkj-checker` itself excepted — it cannot run itself while being built,
and its fixtures violate the checks on purpose). The repo sits at zero
findings, and the `-Werror` ratchet makes a regression a build failure.

That is not ceremony: the library is the checks' most demanding user, and
two false positives — a `requireNonNull` guard read as a discarded
effect, and eager paths judged by the deferred rule — survived precisely
because the checker had never been pointed at this codebase. Deliberate
exceptions are spelled `@SuppressWarnings("<check-id>")` on the narrowest
enclosing declaration; the test suites carry them wherever a violation is
the behaviour under test.
~~~

The HKJ Gradle/Maven plugin enables the checker by default and passes
the `-Xplugin` argument through; see
[Build Plugins](gradle_plugin.md). Without the build plugin:

**Gradle**

```gradle
dependencies {
    annotationProcessor("io.github.higher-kinded-j:hkj-checker:<version>")
}
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xplugin:HKJChecker disable=effect-composition")
}
```

**Maven**

```xml
<annotationProcessorPaths>
  <path>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-checker</artifactId>
    <version>${hkj.version}</version>
  </path>
</annotationProcessorPaths>
<compilerArgs>
  <arg>-Xplugin:HKJChecker severity=warn</arg>
</compilerArgs>
```

---

## How it works

A standard `com.sun.source.util.Plugin` hooks the `ANALYZE` phase (after
type attribution). For each compilation unit a tree scanner runs the
enabled checks, resolving types via the public `javax.lang.model`
utilities (or, for the original mismatch check, javac's attributed
types) and emitting diagnostics at the exact source location. It is
part of normal compilation, with no separate build step.

---

## No false positives

The checker follows a strict **no-false-positives policy**: it is
better to miss a real mistake than to report a false one. When a type
cannot be resolved (type variables, wildcards, a method reference
the check does not read, indirect construction, runtime polymorphism)
the check is **skipped silently**. The library's runtime checks remain the safety net for
anything the compiler cannot see. Under `discarded-effect`, a custom
`Runnable` assertion helper is an accepted false positive, because `Runnable.run()`
matches side-effect runners by signature.

~~~admonish info title="Key Takeaways"
* The checker catches 13 classes of HKJ mistake at compile time,
  including several that are otherwise entirely silent.
* Configure via `-Xplugin:HKJChecker disable=<id> severity=...`.
* javac-plugin-only: IDEs/non-javac builds still rely on the
  *Common Compiler Errors* chapters.
* No false positives: unresolved cases are skipped, not guessed.
~~~

~~~admonish tip title="See Also"
- [Build Plugins](gradle_plugin.md) - plugin setup and configuration
- [Effect Compiler Errors](../effect/compiler_errors.md),
  [Transformer Compiler Errors](../transformers/common_errors.md),
  [Optics Compiler Errors](../optics/compiler_errors.md) - the
  per-feature references (and the IDE/non-plugin audience)
~~~

---

**Previous:** [Preview Features (Opt-In)](preview_engine.md)
**Next:** [Migration Recipes](openrewrite.md)
