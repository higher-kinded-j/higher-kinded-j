# Higher-Kinded-J OpenRewrite Recipes

Automated refactoring recipes for [Higher-Kinded-J](https://higher-kinded-j.github.io/). Use them
to perform version migrations and to surface code that should adopt newer, safer APIs — without
hand-editing every call site.

The module ships seven recipe groups:

| Group | Composite recipe | What it does |
|-------|------------------|--------------|
| Arity migration (0.2.x → 0.3.0) | `org.higherkindedj.openrewrite.AddArityBounds` | Adds `WitnessArity` / `TypeArity` bounds introduced by the embedded kind system |
| Effect algebra helpers | `org.higherkindedj.openrewrite.EffectAlgebraMigration` | Flags raw `Free` / manual `Inject` usage and incomplete `Free` switches |
| 0.5.0 deprecations | `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_5_0` | Migrates APIs deprecated for removal or changed in 0.5.0 |
| 0.6.0 deprecations | `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_6_0` | Migrates APIs deprecated in 0.5.0 for removal in 0.6.0 |
| 0.6.0 Path family | `org.higherkindedj.openrewrite.AddPathFamily` | Adds the Path family to code that names a capability interface, such as `Chainable<A>` |
| 0.7.0 deprecations | `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_7_0` | Migrates APIs deprecated in 0.6.0 for removal in 0.7.0 |
| 0.8.0 deprecations | `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_8_0` | Migrates APIs deprecated in 0.7.0 for removal in 0.8.0 |

## Quick Start

### Gradle

```kotlin
plugins {
    id("org.openrewrite.rewrite") version "7.39.0"
}

dependencies {
    rewrite("io.github.higher-kinded-j:hkj-openrewrite:LATEST_VERSION")
}

rewrite {
    activeRecipe("org.higherkindedj.openrewrite.AddArityBounds")
}
```

```bash
./gradlew rewriteDryRun   # preview changes
./gradlew rewriteRun      # apply changes
```

### Maven

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.openrewrite.maven</groupId>
      <artifactId>rewrite-maven-plugin</artifactId>
      <!-- Use the latest 5.x release; it pairs with the rewrite 8.x core. -->
      <version>LATEST</version>
      <configuration>
        <activeRecipes>
          <recipe>org.higherkindedj.openrewrite.AddArityBounds</recipe>
        </activeRecipes>
      </configuration>
      <dependencies>
        <dependency>
          <groupId>io.github.higher-kinded-j</groupId>
          <artifactId>hkj-openrewrite</artifactId>
          <version>LATEST_VERSION</version>
        </dependency>
      </dependencies>
    </plugin>
  </plugins>
</build>
```

```bash
mvn rewrite:dryRun   # preview changes
mvn rewrite:run      # apply changes
```

> Pick the `hkj-openrewrite` version that contains the recipe group you need: the arity recipes
> exist from 0.3.0 onward, the 0.5.0 and 0.6.0 deprecation recipes from the 0.5.0-era release
> onward. Newer releases retain the older recipes, and a group can gain one later, as the 0.5.0
> group's `Void` rewrite does with 0.6.0, so take the latest.

---

## Recipe Catalogue

### Arity migration (0.2.x → 0.3.0)

Version 0.3.0 introduced an **embedded kind system**: `Kind`, type classes, and witness types now
carry compile-time arity information via `WitnessArity<A extends TypeArity>` and `TypeArity`
(`Unary` for `* -> *`, `Binary` for `* -> * -> *`). These recipes add the required bounds and
`implements` clauses.

| Recipe | Description |
|--------|-------------|
| `org.higherkindedj.openrewrite.AddArityBounds` | **Composite** — runs both arity recipes below |
| `org.higherkindedj.openrewrite.AddWitnessArityToWitness` | Adds `implements WitnessArity<TypeArity.Unary\|Binary>` to witness classes |
| `org.higherkindedj.openrewrite.AddArityBoundsToTypeParameters` | Adds `extends WitnessArity<TypeArity.Unary\|Binary>` bounds to type parameters used as a witness with `Kind`, `Kind2`, type classes, or transformers — covering method params, return types, fields, locals, the class hierarchy, nested generics, and wildcard bounds (appended as an intersection bound when a bound already exists) |

> Required `WitnessArity` / `TypeArity` imports are added automatically by the two recipes above.

Run it with `activeRecipe("org.higherkindedj.openrewrite.AddArityBounds")`.

#### What changes

| Component | Before (0.2.x) | After (0.3.0) |
|-----------|----------------|---------------|
| `Kind<F, A>` | no bounds | `Kind<F extends WitnessArity<?>, A>` |
| `Kind2<F, A, B>` | no bounds | `Kind2<F extends WitnessArity<TypeArity.Binary>, A, B>` |
| Type classes | `Functor<F>` | `Functor<F extends WitnessArity<TypeArity.Unary>>` |
| Witness classes | `final class Witness {}` | `final class Witness implements WitnessArity<TypeArity.Unary> {}` |

#### Manual equivalents

The recipe handles the common cases; the following shows the equivalent hand edits if you need to
migrate something it does not reach (e.g. fields or local variables).

**Unary witness** (one type parameter — `Maybe<A>`, `List<A>`, `IO<A>`):

```java
public interface MyTypeKind<A> extends Kind<MyTypeKind.Witness, A> {
    final class Witness implements WitnessArity<TypeArity.Unary> {
        private Witness() {}
    }
}
```

**Binary witness** (used with `Kind2` — `Either<L, R>`):

```java
public interface MyPairKind2<A, B> extends Kind2<MyPairKind2.Witness, A, B> {
    final class Witness implements WitnessArity<TypeArity.Binary> {
        private Witness() {}
    }
}
```

**Partially applied** (binary fixed to unary, e.g. `Either<Error, ?>`) — still `Unary`, because it
represents `* -> *`:

```java
final class Witness<L> implements WitnessArity<TypeArity.Unary> {
    private Witness() {}
}
```

**Generic method signatures** using unbounded `F`:

```java
public <F extends WitnessArity<TypeArity.Unary>, A, B> Kind<F, B> transform(
        Kind<F, A> fa, Function<A, B> f, Functor<F> functor) {
    return functor.map(f, fa);
}
```

#### Common compilation errors after upgrading

| Compiler error | Cause | Fix |
|----------------|-------|-----|
| `type argument F is not within bounds` | `F` used with `Kind<F, A>` without bounds | Add `<F extends WitnessArity<TypeArity.Unary>>` |
| `Witness is not a valid substitute for F` | Witness class missing `WitnessArity` | Add the `implements WitnessArity<...>` clause |
| `cannot find symbol: WitnessArity` | Missing import | Import `org.higherkindedj.hkt.WitnessArity` and `TypeArity` |

See the [Type Arity documentation](https://higher-kinded-j.github.io/latest/hkts/type-arity.html)
for the rationale (compile-time safety, self-documenting types, clearer errors).

### Effect algebra helpers

These recipes assist migration toward `@EffectAlgebra` / `@ComposeEffects` generated
infrastructure. They are **detection-only**: each tags matching code with an OpenRewrite
[search-result marker](https://docs.openrewrite.org/concepts-and-explanations/data-tables) so it
appears in the dry-run report and data tables — they do **not** rewrite your source.

| Recipe | Detects |
|--------|---------|
| `org.higherkindedj.openrewrite.EffectAlgebraMigration` | **Composite** — runs all three below |
| `org.higherkindedj.openrewrite.AddHandleErrorCaseRecipe` | `Free` switch statements *and expressions* that match `Pure`/`Suspend`/`FlatMapped` but are missing a `HandleError` or `Ap` case |
| `org.higherkindedj.openrewrite.ConvertRawFreeToFreePathRecipe` | Direct `Free.liftF()` / `Free.suspend()` calls that could use generated `*Ops` or the `FreePath` API |
| `org.higherkindedj.openrewrite.DetectInjectBoilerplateRecipe` | Manual `InjectInstances.injectLeft/injectRight/injectRightThen` calls that `@ComposeEffects` would generate |

**Why detection-only?** The replacement is user-specific *generated* code — the `*Ops`
constructors and the `@ComposeEffects` `Support` class are named after each user's effect algebra
and composition, so a correct replacement cannot be synthesised generically. `Free.suspend` →
`FreePath.from` also changes the static type and would not compile without migrating the
surrounding composition. Flagging the call sites for a human keeps the recipes safe.

Review the matches with `./gradlew rewriteDryRun` (Gradle) or `mvn rewrite:dryRun` (Maven).

### 0.5.0 deprecation migration

Rewrites call sites of APIs deprecated for removal in 0.5.0 to their replacements, removes a
deprecated annotation that has no effect, replaces two deprecated `@PathSource` capabilities
with the levels they generate, and drops the `Monad` argument that `StateT` no longer takes. It
adds to `@GenerateFocus`'s `widenFields` each container a 0.4.x navigator stepped into, and
replaces `Void` with `Unit` as the value type of a success, with `Unit.INSTANCE` for each `null`
it can tie to that value. It also marks, without rewriting, the other null successes and null
errors it finds that 0.5.0 refuses, the values it finds that may reach a success as null, and
each container it would widen but for an element field named like a path method: `rewriteRun`
writes each mark into the source as a `/*~~(…)~~>*/` comment, to remove once the site is fixed. The composite recipe runs all
sub-recipes in one pass. Run it with `hkj-openrewrite` 0.5.0 or later while the project is still
on 0.4.x, and move it to 0.5.0 in the same change: the recipes match the 0.4.x signatures, and
the rewritten `StateT` calls and `widenFields` entries compile only against 0.5.0.

The `Void` rewrite arrives with 0.6.0, so take 0.6.0 or later to have it. On 0.4.x, `hkj-spring`
writes a `Unit` success as a JSON string, where a `Void` one wrote `null`, which is another reason
to move to 0.5.0 in the same change. On 0.5.0, a 200 response that answered `Right(null)` sends no
body, and a `Unit` nested in a body, as in a list of `Either`, writes as `"()"`, its `toString()`,
where `Void` wrote `null` (`"INSTANCE"` with `spring.jackson.use-jackson2-defaults=true`);
0.6.0 writes `null` again, as `Void` did. A 0.5.x reader refuses that `null` or reads it as a Java
`null`, so upgrade the services that read it first. A project already on 0.5.0 can run
`ReplaceVoidSuccessWithUnitRecipe` on its own, with
`DetectNullSuccessValuesRecipe` after it to mark what it leaves. A `Void` value that reaches a
success through a lambda or a wrapper of your own is neither rewritten nor marked. Migrate a
library typed with `Void` before the builds that use it.

| Recipe | Change |
|--------|--------|
| `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_5_0` | **Composite** — runs the sub-recipes below |
| `org.higherkindedj.openrewrite.RenameStateTKindNarrowK` | `StateTKind.narrowK(..)` → `StateTKind.narrow(..)` (the wildcard `Kind` parameter bypassed witness type safety, so an argument typed `Kind<?, A>` needs its witness declared by hand) |
| `org.higherkindedj.openrewrite.RenameKindValidatorNarrowWithPattern` | `KindValidator.narrowWithPattern(..)` → `KindValidator.narrowHolder(..)` |
| `org.higherkindedj.openrewrite.SwapTryFoldToFoldFailureFirstRecipe` | `Try.fold(successMapper, failureMapper)` and `TryPath.fold(successMapper, failureMapper)` → `foldFailureFirst(failureMapper, successMapper)` (renames the method *and* swaps the two arguments). It reads the declared signature and leaves the failure-first `fold` of 0.6.0 and later alone, so it finds a success-first call only while the project is on 0.4.x |
| `org.higherkindedj.openrewrite.RemovePathConfig` | Removes `@PathConfig` from a `package-info.java`; no processor reads it, so nothing generated changes |
| `org.higherkindedj.openrewrite.ReplaceDeprecatedPathSourceCapabilitiesRecipe` | `@PathSource`'s `EFFECTFUL` → `CHAINABLE` and `ACCUMULATING` → `RECOVERABLE`; each generates the same class as its replacement |
| `org.higherkindedj.openrewrite.RemoveStateTMonadArgument` | `new StateT<>(fn, monad)`, `StateT.create(fn, monad)` and `StateTKindHelper.stateT(fn, monad)` → the function alone; `stateT.mapT(monad, f)` → `stateT.mapT(f)` |
| `org.higherkindedj.openrewrite.AddWidenFieldsForNavigatedContainersRecipe` | On a `@GenerateFocus` record that writes `generateNavigators = true` and not `widenCollections = true`, adds to `widenFields` each field holding a `Map`, or third-party collection, of `@GenerateFocus` records, unless `includeFields` or `excludeFields` leaves it out. So `ImmutableList<Position> positions` gains `widenFields = "positions"`, and `positions().ticker()` compiles as it did on 0.4.x. Marks, without rewriting, a field whose elements have a field named like a path method, such as `last`, since 0.5.0 can give it no navigator: rename that field while the project is on 0.4.x. Appends where `widenFields` is written, and keeps `generateNavigators = true`. A note can remain at a field that had no navigator in 0.4.x, such as a `Map` of `List`s |
| `org.higherkindedj.openrewrite.ReplaceVoidSuccessWithUnitRecipe` | `Void` → `Unit` as the value type of an `Either`, `Try`, lazy type or `Path`, or of a `Kind` over one, at any depth, as in `List<Either<E, Void>>`; and `null` → `Unit.INSTANCE` where it filled that value: passed as the value, as to `Either.right(null)` or a wrapper of your own, returned by a lambda as the value, as to `VTask.of` or a `map`, or returned by a method overriding a success's own, such as `execute()` in an anonymous `VTask<Void>`. Leaves `Void` elsewhere, as in `CompletableFuture<Void>`, and as an error type, and marks a `null` that another overload could take once it is a `Unit`. A library typed with `Void` changes its signature for its own consumers |
| `org.higherkindedj.openrewrite.DetectNullSuccessValuesRecipe` | Marks, without rewriting: `null` passed to a success or value factory, such as `Either.right`, `Try.success`, `VTask.succeed`, `State.pure`, `Context.succeed`, a `KindHelper` or context `pure`, or a `Path` factory such as `Path.ioPure`, or a `Void` value passed there, as in `Either.right(purge())`, since it can only be `null`; a `null` `iterate` seed, `StateTuple` or `Writer` value, or stream element; a lambda returning `null` given to `Try.of`, a deferred factory such as `VTask.of` or `IO.delay`, or the `map` of a lazy type, a `Path`, an `Either` or a `Writer` (never that of a `Maybe`, an `Optional` or a list, or of their Paths); a `CompletableFuture<Void>` given to `Path.future`; and `Void` as the value type of an `Either`, `Try`, lazy type or `Path`. In the composite it runs after `ReplaceVoidSuccessWithUnitRecipe`, so of the `Void` sites it marks only those that recipe leaves. Replace each with `Unit`, or with a `Maybe` where a value may be missing |
| `org.higherkindedj.openrewrite.DetectPossibleNullSuccessValuesRecipe` | Marks, without rewriting, a value that may reach a success as `null` where no `null` is written: the `@Nullable` parameter of a wrapper whose body is only `return Either.right(value);`, or another success factory, and a `null` passed to a wrapper; a method that may return `null`, read by `Try.of`, a deferred factory or a `map` through a lambda or a method reference; and a null check in a later success step, or a method reference there to a method whose parameter is `@Nullable`, which 0.5.0 never hands a `null`. A type-use `@Nullable`, such as JSpecify's, or one on a parameter, is read only from a method in the sources the run covers. Arrives with 0.6.0, and runs on its own on a project already on 0.5.0. Carry a missing value as a `Maybe` from the call that returns it |
| `org.higherkindedj.openrewrite.DetectNullErrorValuesRecipe` | Marks, without rewriting: `null`, cast or not, passed as the error to `Either.left`, `EitherT.left`, `Maybe.toEither`, `raiseError` on any `MonadError`, or a `LensExtensions` or `PrismExtensions` helper; a `mapLeft` or `bimap` error lambda returning `null`; `Void` as the error type of an `Either`, `EitherT`, `Validated` or `EitherOrBoth`, of the Paths `EitherPath`, `ValidationPath`, `EitherOrBothPath` and `VResultPath`, and of the monads `EitherMonad`, `EitherTMonad` and `ValidatedMonad`. Replace each with an error that says what went wrong, or `Unit.INSTANCE` where the error type is `Unit` |

```kotlin
rewrite {
    activeRecipe("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_5_0")
}
```

### 0.6.0 deprecation migration

Rewrites call sites of APIs deprecated in 0.5.0 for removal in 0.6.0 to their replacements: a
Focus path's untyped shortcuts, which do not read their element type from the focus, become their
typed forms. `ScopeJoiner.resultEither()` has no recipe and is replaced by hand. Run it with
`hkj-openrewrite` 0.5.x before the project moves to 0.6.0, which removes the methods it matches.
The typed forms compile against 0.4.x and later. A typed form fits only a path that focuses on its
container exactly, so the recipe marks, rather than rewrites, a call on a raw or wildcard container
(view it through an `Iso` to the exact type), on a subtype such as `ArrayList` (declare the field as
`List`), or on another type. It also marks a key or `Traverse` that does not fit the path, a result
read with another element type, from a witness such as `<CharSequence>each()` or from the type it is
assigned to, and a method reference to a shortcut. Each mark says how to replace the call.

| Recipe | Change |
|--------|--------|
| `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_6_0` | **Composite** — runs the recipe below |
| `org.higherkindedj.openrewrite.ReplaceUntypedPathShortcutsRecipe` | On a `FocusPath`, `AffinePath`, `TraversalPath` or navigator: `each()` → `each(EachInstances.listEach())`, `some()` → `some(FocusPaths.optionalSome())`, `at(index)` → `via(FocusPaths.listAt(index))`, `atKey(key)` → `via(FocusPaths.mapAt(key))`, `traverseOver(traverse)` → `each(EachInstances.fromTraverse(traverse))`, and `head()`, `last()`, `tail()`, `init()`, `cons()`, `snoc()`, `headTail()`, `initLast()` → `via(FocusPaths.listHead())` and so on. Drops a type witness written on the shortcut, such as `<Role>each()` |

```kotlin
rewrite {
    activeRecipe("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_6_0")
}
```

### 0.6.0 Path family

From 0.6.0 each Effect Path capability interface takes the implementing Path's family as its first
type parameter, so the compiler checks what a chained step returns. Code that names a capability
type with the old arguments, such as a helper taking an `Effectful<A>` or a `PathProvider` returning
`Chainable<A>`, no longer compiles. The recipe opens the family with `?`, which keeps code that
maps, recovers with `recover` or `handleError`, or runs the path it is given. Code that calls `via`,
`then`, `zipWith`, `recoverWith`, `orElse` or an accumulating method such as `zipWithAccum` through
a capability type needs a type parameter for the family instead, as in `<P, A> Chainable<P, A>`, and
a class that implements `Combinable` names its own class as the family in its supertype and its
`zipWith`; the recipe leaves both to the author. Run it with `hkj-openrewrite` 0.6.0, before or after the project moves to 0.6.0.

| Recipe | Change |
|--------|--------|
| `org.higherkindedj.openrewrite.AddPathFamily` | **Composite** — runs the recipe below |
| `org.higherkindedj.openrewrite.AddPathFamilyToCapabilityTypesRecipe` | `Chainable<A>` → `Chainable<?, A>`, `Combinable<A>` → `Combinable<?, A>`, `Effectful<A>` → `Effectful<?, A>`, `Recoverable<E, A>` → `Recoverable<?, E, A>` and `Accumulating<E, A>` → `Accumulating<?, E, A>`, in variables, fields, parameters, return types, type arguments and `instanceof`. A raw type, and one already written with the family, are left as they are |

```kotlin
rewrite {
    activeRecipe("org.higherkindedj.openrewrite.AddPathFamily")
}
```

---


### 0.7.0 deprecation migration

Rewrites call sites of APIs deprecated in 0.6.0 for removal in 0.7.0 to their replacements.
`VStreamPar.parCollect(stream, batchSize)`, `VStreamPath.parCollect(batchSize)` and
`PathOps.parCollectVStream(path, batchSize)` become `toList()` on the stream, which gives the same
list, since a stream is read one pull at a time and `parCollect` runs nothing in parallel.
`ReplaceParCollectWithToListRecipe` marks, rather than rewrites, a call whose batch size may do
something or throw when it is evaluated, or is written as zero, negative or with a sign; whose
stream argument has a type the call infers (write its type arguments, as in
`VStream.<Number>of(1, 2)`); whose stream is `null`, a lambda, or a conditional with one as a
branch; or that calls the static form through an expression; and a method reference to
`parCollect`. Each mark says how to replace the call.

`Try.foldFailureFirst` and `TryPath.foldFailureFirst` become `fold`, which from 0.6.0 takes the
same two functions in the same order. `RenameTryFoldFailureFirst` renames each call and method reference, only in a
file whose `foldFailureFirst` is deprecated, as it is from 0.6.0. Before that, `fold` is missing
(0.5.x) or takes the success function first (0.4.x), so it changes nothing there.

Each use of the effect package's `NaturalTransformation` becomes `Natural`, which it extends, and
`FreePath.foldMapWith` and `FreeApPath.foldMapWith` become `foldMap` and `foldMapKind`, which take
a `Natural`. A class that implements `NaturalTransformation` and overrides its `andThen` or
`compose` is left to you: the rewrite gives a clash that does not compile, so drop the override or
write the `Natural` signature.

`WriterPath.listen(log)`, which appends to the log, becomes `tell(log)`, which appends the same
log. `RenameWriterPathListenToTell` renames each call and method reference, and leaves `listen()`,
which pairs the value with the log, alone.

Each use of the Spring integration's `org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier`
becomes `org.higherkindedj.spring.http.HttpHeaderCarrier`, which it extends. The new type is in
`hkj-spring-boot-http`, which depends on nothing from Spring.

A Path that `@PathSource` generates at `RECOVERABLE` takes its `MonadError` once, since a
`MonadError` is a `Monad`: `of(kind, monad, monadError)` becomes `of(kind, monadError)`, and
`pure(value, monad, monadError)` becomes `pure(value, monadError)`.
`RemovePathSourceMonadArgumentRecipe` drops the `Monad` where the call passes one instance twice, as
a local variable, a parameter or a final field. It marks a call whose two instances are written
differently, computed or read from a field that is not final, and a method reference to the
three-argument form. Build the project before the run: the recipe
reads each generated Path from the build, and without one finds nothing to change.

Run the group with `hkj-openrewrite` 0.6.x while the project is on 0.6.x, before it moves to
0.7.0, which removes the methods and the types it matches.

| Recipe | Change |
|--------|--------|
| `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_7_0` | **Composite** — runs the recipes below |
| `org.higherkindedj.openrewrite.ReplaceParCollectWithToListRecipe` | `VStreamPar.parCollect(stream, n)` → `stream.toList()`, `path.parCollect(n)` → `path.toList()`, `PathOps.parCollectVStream(path, n)` → `path.toList()` |
| `org.higherkindedj.openrewrite.RenameTryFoldFailureFirst` | `Try.foldFailureFirst(failureMapper, successMapper)` and `TryPath.foldFailureFirst(..)` → `fold(failureMapper, successMapper)`, a pure rename; a method reference such as `t::foldFailureFirst` becomes `t::fold` |
| `org.higherkindedj.openrewrite.ReplaceNaturalTransformationWithNatural` | `org.higherkindedj.hkt.effect.NaturalTransformation` → `org.higherkindedj.hkt.Natural`; `FreePath.foldMapWith` → `foldMap`, `FreeApPath.foldMapWith` → `foldMapKind` |
| `org.higherkindedj.openrewrite.RenameWriterPathListenToTell` | `WriterPath.listen(log)` → `tell(log)`, a pure rename; a method reference such as `path::listen` becomes `path::tell` |
| `org.higherkindedj.openrewrite.MoveHttpHeaderCarrierToHttpPackage` | `org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier` → `org.higherkindedj.spring.http.HttpHeaderCarrier` |
| `org.higherkindedj.openrewrite.RemovePathSourceMonadArgumentRecipe` | A `RECOVERABLE` `@PathSource` Path's `of(kind, monad, monadError)` → `of(kind, monadError)` and `pure(value, monad, monadError)` → `pure(value, monadError)`, where the call passes one instance twice |

```kotlin
rewrite {
    activeRecipe("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_7_0")
}
```

### 0.8.0 deprecation migration

`VTaskContext.run()` becomes `runSafe()`, which does the same. Run the group while the project is
on 0.7.x, before it moves to 0.8.0, which removes `run()`.

| Recipe | Change |
|--------|--------|
| `org.higherkindedj.openrewrite.MigrateDeprecationsTo0_8_0` | **Composite** — runs the recipe below |
| `org.higherkindedj.openrewrite.RenameVTaskContextRunToRunSafe` | `VTaskContext.run()` → `runSafe()`, a pure rename; a method reference such as `context::run` becomes `context::runSafe` |

```kotlin
rewrite {
    activeRecipe("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_8_0")
}
```

## Need help?

- [GitHub Discussions](https://github.com/higher-kinded-j/higher-kinded-j/discussions) — ask questions
- [Issue Tracker](https://github.com/higher-kinded-j/higher-kinded-j/issues) — report problems with a recipe
