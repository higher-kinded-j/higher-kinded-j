# Traversal Generator Plugins

~~~admonish info title="What You'll Learn"
- Which container types `@GenerateTraversals` supports out of the box
- How to enable third-party collection support (Eclipse Collections, Guava, Vavr, Apache Commons, PCollections)
- How the plugin discovery mechanism works
- How to write your own generator for a custom container type
~~~

---

## What Are Generator Plugins?

When you annotate a record with `@GenerateTraversals`, the annotation processor needs to know *how* to traverse each field's container type. A `List<String>` field requires different generated code than an `Optional<String>` or an `Either<Error, String>`.

Each container type is handled by a **generator plugin**: a small class that implements the `TraversableGenerator` SPI (Service Provider Interface). The processor discovers these plugins at compile time via Java's `ServiceLoader` and delegates code generation to whichever plugin claims support for the field's type.

Higher-Kinded-J ships 33 generator plugins covering JDK types, HKJ core types, and five popular third-party collection libraries.

---

## Supported Types at a Glance

### JDK Standard Library (Always Available)

These generators are always active. No additional dependencies are required.

| Type | Focus | Behaviour |
|------|-------|-----------|
| `List<A>` | Each element | Traverses all elements via `Traversals.traverseList()` |
| `Set<A>` | Each element | Traverses all elements in iteration order via `Traversals.traverseSet()`, keeping that order; elements that map to equal values collapse into one |
| `Collection<A>` | Each element | Rebuilds a set source as a set and any other source as a list, via `Traversals.traverseCollection()` |
| `Optional<A>` | 0 or 1 element | Applies function if present; returns unchanged if empty |
| `Map<K, V>` | Each value | Traverses values whilst preserving keys |
| `A[]` | Each element | Converts to list, traverses, converts back to array |

### HKJ Core Types (Always Available)

These types are part of `hkj-core`, which is always on your classpath.

| Type | Focus | Behaviour |
|------|-------|-----------|
| `Maybe<A>` | 0 or 1 element | Applies function to `Just`; passes through `Nothing` |
| `Either<L, R>` | Right value | Applies function to `Right`; passes through `Left` |
| `Try<A>` | Success value | Applies function to `Success`; passes through `Failure` |
| `Validated<E, A>` | Valid value | Applies function to `Valid`; passes through `Invalid` |

### Third-Party Libraries (Add to Your Dependencies)

Generator plugins for third-party libraries activate automatically when the library is on the annotation processor's classpath. Simply add the library as a dependency; no further configuration is needed.

#### Eclipse Collections

```kotlin
dependencies {
    implementation("org.eclipse.collections:eclipse-collections:13.0.0")
}
```

| Type | Notes |
|------|-------|
| `ImmutableList<A>` | |
| `ImmutableSet<A>` | |
| `ImmutableBag<A>` | |
| `ImmutableSortedSet<A>` | Rebuilt with the source's comparator |
| `MutableList<A>` | |
| `MutableSet<A>` | |
| `MutableBag<A>` | |
| `MutableSortedSet<A>` | Rebuilt with the source's comparator |

#### Google Guava

```kotlin
dependencies {
    implementation("com.google.guava:guava:33.7.2-jre")
}
```

| Type | Notes |
|------|-------|
| `ImmutableList<A>` | Uses `ImmutableList.copyOf()` for reconstruction |
| `ImmutableSet<A>` | Uses `ImmutableSet.copyOf()` for reconstruction |

#### Vavr

```kotlin
dependencies {
    implementation("io.vavr:vavr:1.0.1")
}
```

| Type | Notes |
|------|-------|
| `io.vavr.collection.List<A>` | |
| `io.vavr.collection.Set<A>` | |

#### Apache Commons Collections

```kotlin
dependencies {
    implementation("org.apache.commons:commons-collections4:4.6.0")
}
```

| Type | Notes |
|------|-------|
| `HashBag<A>` | Deprecated in commons-collections4 4.6.0, which recommends `HashMultiSet` |
| `HashMultiSet<A>` | |
| `TreeMultiSet<A>` | Rebuilt with the source's comparator. commons-collections4 4.6.0 recommends it in place of `TreeBag`, which has no generator |
| `UnmodifiableList<A>` | |

#### PCollections

```kotlin
dependencies {
    implementation("org.pcollections:pcollections:5.0.0")
}
```

| Type | Notes |
|------|-------|
| `org.pcollections.PVector<A>` | Reconstructed via `TreePVector.from(Collection)` |
| `org.pcollections.PStack<A>` | Reconstructed via `ConsPStack.from(Collection)` |
| `org.pcollections.PSet<A>` | Reconstructed via `HashTreePSet.from(Collection)` |
| `org.pcollections.PSortedSet<A>` | Reconstructed via `TreePSet.from(Comparator, Collection)`, with the source's comparator |
| `org.pcollections.PBag<A>` | Reconstructed via `HashTreePBag.from(Collection)` |
| `org.pcollections.PMap<K, V>` | Value-focused; reconstructed via `HashTreePMap.from(Map)` |
| `org.pcollections.PSortedMap<K, V>` | Value-focused; reconstructed via `TreePMap.from(Comparator, Map)`, with the source's comparator |

---

## Using Third-Party Types with @GenerateTraversals

Once the library is on your classpath, usage is identical to JDK types:

<!-- verify -->
```java
import org.eclipse.collections.api.list.ImmutableList;
import org.higherkindedj.optics.annotations.GenerateTraversals;

@GenerateTraversals
public record Warehouse(
    String name,
    ImmutableList<String> products
) {}

// The processor generates a traversal for the 'products' field automatically.
// Use it exactly like a List traversal:
Warehouse warehouse = new Warehouse("Depot", Lists.immutable.of("bolt", "nut"));
Warehouse updated = Traversals.modify(
    WarehouseTraversals.products(),
    String::toUpperCase,
    warehouse
);
```

---

## How Plugin Discovery Works

The processor uses a three-layer mechanism to discover generators:

1. **SPI Interface**: `TraversableGenerator` in `hkj-processor` defines the contract. Any class implementing this interface can be discovered.

2. **ServiceLoader**: At compile time, `@GenerateTraversals`, `@GenerateFocus` and `@ImportOptics` share one discovery of every registered implementation through `ServiceLoader.load(TraversableGenerator.class)`, made once per compilation, when the first of them starts. One instance of each generator serves every record, every round and all three processors, so a generator must keep no state that changes between calls.

3. **Avaje SPI**: Each generator class is annotated with `@ServiceProvider(TraversableGenerator.class)`. The [Avaje SPI](https://avaje.io/spi/) annotation processor automatically generates the `META-INF/services` files and validates that the `module-info.java` `provides` clause is complete. A missing entry causes a compile error with a copy-pasteable fix.

```text
Annotation processors
    │
    ▼
ServiceLoader.load(TraversableGenerator.class)
    │
    ├── ListGenerator         (supports List<A>)
    ├── CollectionGenerator   (supports Collection<A>)
    ├── OptionalGenerator     (supports Optional<A>)
    ├── EitherGenerator       (supports Either<L, R>)
    ├── GuavaImmutableListGenerator  (supports ImmutableList<A>)
    └── ... 28 more generators
```

A plugin that cannot be loaded is reported as an error, once, and every other generator still loads. See [the message it prints](../optics/compiler_errors.md#traversablegenerator-plugin-cannot-be-loaded). So is a plugin that implements no form of `generateModifyF`, which has no traversal body to write: see [its message](../optics/compiler_errors.md#traversablegenerator-plugin-implements-no-form-of-generatemodifyf).

For each record component, the processor asks every loaded generator `supports(TypeMirror)`, and the highest-priority generator that answers `true` handles code generation for that field, wherever its registration entry lands. Generators rank themselves through `priority()`: `PRIORITY_OVERRIDE` (100) beats `PRIORITY_DEFAULT` (0) beats `PRIORITY_FALLBACK` (-100). Two generators claiming the same type at the same priority draw a compile-time warning naming both, and the first registered wins. The same resolution serves `@GenerateTraversals`, the Focus DSL's widening and `@ImportOptics`, so the three annotations always agree about which generator claims a type. The exceptions are the five types `@GenerateFocus` recognises by name, which it widens without asking a generator, and a primitive array, which it never widens.

A component that holds elements but reaches no generator is not passed over silently. A `java.util.Collection` or `java.util.Map` subtype that no loaded generator supports — a `Deque`, a `SortedMap`, a Guava, Apache Commons or PCollections type whose plugin is not on the processor path — draws a compile-time **note** on the component, naming the unsupported type and the remedy: declare the component as a supported container, or put a `TraversableGenerator` for it on the annotation processor path. A container that is not a `java.util.Collection` or `Map` at all — Vavr's collections and Eclipse Collections' `Immutable*` types are `Iterable` only — is passed over silently, as is a `String` or an `int`, for the same reason a bare `Iterable` is not the bar: `java.nio.file.Path` implements it.

---

## Writing a Custom Generator

If your project uses a container type that is not covered by the built-in plugins, you can write your own generator and register it as a service provider.

### The TraversableGenerator Interface

```java
public interface TraversableGenerator {

    /** Return true if this generator handles the given type. */
    boolean supports(TypeMirror type);

    /**
     * Declares the cardinality of elements in this container type. For a generator
     * that names an optic expression, it decides the path tier the Focus DSL gives
     * the field:
     *   ZERO_OR_ONE  → AffinePath, always  (Either, Try, Validated)
     *   ZERO_OR_MORE → TraversalPath under widenCollections, or when widenFields
     *                  names the field
     *
     * Default is ZERO_OR_MORE, which is correct for collection-like types.
     */
    default Cardinality getCardinality() {
        return Cardinality.ZERO_OR_MORE;
    }

    /**
     * The optic @GenerateFocus composes to widen the field: an expression producing
     * an Affine for ZERO_OR_ONE, or an Each for ZERO_OR_MORE. Leave it empty and the
     * generator serves @GenerateTraversals and @ImportOptics only: under
     * @GenerateFocus the path stops at the container, as if no generator supported it.
     */
    default String generateOpticExpression() {
        return "";
    }

    /** The classes the optic expression names, imported where it is written. */
    default Set<String> getRequiredImports() {
        return Set.of();
    }

    /**
     * Which type argument to focus on (0-indexed).
     * Default is 0. Override to 1 for types like Either<L, R>
     * where the traversal focuses on the second argument.
     */
    default int getFocusTypeArgumentIndex() {
        return 0;
    }

    /**
     * The type argument the container orders its contents by (0-indexed): a sorted
     * set's element, a sorted map's key. Default is empty, for a container that keeps
     * no order of its own. A component with a wildcard there needs a capture-safe rebuild.
     */
    default OptionalInt getOrderedTypeArgumentIndex() {
        return OptionalInt.empty();
    }

    /** Whether a traversal can rebuild a wildcard ordering argument safely. */
    default boolean supportsWildcardOrderedTypeArgument() {
        return false;
    }

    /**
     * Rank among generators claiming the same type: the highest priority wins.
     * PRIORITY_OVERRIDE (100) replaces a built-in generator; PRIORITY_FALLBACK
     * (-100) yields to any default. Default is PRIORITY_DEFAULT (0).
     */
    default int priority() {
        return PRIORITY_DEFAULT;
    }

    /**
     * Generate the body of the modifyF method, for a file written where the context
     * says: the form a generator implements, and the one hkj's processors call.
     * Returns a Palantir JavaPoet CodeBlock. The default calls the older form below,
     * so a generator written for an earlier release runs as it did.
     */
    default CodeBlock generateModifyF(
        RecordComponentElement component,
        ClassName recordClassName,
        List<? extends RecordComponentElement> allComponents,
        GenerationContext context) {
        return generateModifyF(component, recordClassName, allComponents, context.targetPackage());
    }

    /**
     * The same, for a body written into targetPackage. The default calls the form
     * below. Deprecated for removal in 0.7.0: implement the context form instead.
     */
    @Deprecated(since = "0.6.0", forRemoval = true)
    default CodeBlock generateModifyF(
        RecordComponentElement component,
        ClassName recordClassName,
        List<? extends RecordComponentElement> allComponents,
        String targetPackage) {
        return generateModifyF(component, recordClassName, allComponents);
    }

    /**
     * The same, with nothing to say where the file lands. The default throws, naming
     * the context form to use instead. Deprecated for removal in 0.7.0: implement the
     * context form instead.
     */
    @Deprecated(since = "0.6.0", forRemoval = true)
    default CodeBlock generateModifyF(
        RecordComponentElement component,
        ClassName recordClassName,
        List<? extends RecordComponentElement> allComponents) {
        throw new UnsupportedOperationException(
            getClass().getName() + " does not implement generateModifyF(...). Use the"
                + " GenerationContext form, the form a generator implements.");
    }
}
```

~~~admonish note title="Naming a type in the body"
A body that writes out a component's type, such as a local it declares, is not always written into that type's package: a companion generated under a `targetPackage`, or the optics generated for a type reached with `@ImportOptics`, land elsewhere. Name such a type with `context.typeNameOf(type)`. A type-use annotation the file cannot write cleanly is then left off rather than copied: one package-private to the component's own package, and one deprecated, by `@Deprecated` or by a javadoc `@deprecated` tag alone, which would draw a warning in the generated file that no one can suppress. So is one javac would not take against the version of its types here, such as a class value its member's bound no longer takes. `BaseTraversableGenerator.getTypeArgumentName(component, index, context)` does the same for a type argument. A generator that names no type of its own needs neither. The built-in generators' bodies read and rebuild the record only through its accessors and canonical constructor. A body that does the same needs nothing for a deprecated record, accessor or constructor, since the class it lands in suppresses it.
~~~

~~~admonish note title="Which form to implement"
A generator implements the context form alone. The two older forms are deprecated for removal in 0.7.0, with the naming helpers that take no `Elements`; those that take `Elements` but no `Types` go in 0.8.0, and `context.typeNameOf(type)`, `context.resolvedTypeNameOf(argument)` and `context.typeVariableOf(parameter)` replace both. Neither older form can name a type well. The form that takes no package is handed nothing to say where the file lands, so a type it writes either loses its type-use annotations, `@Nullable` included, or keeps one the file cannot name. A generator written for an earlier release, which implements only an older form, runs unchanged through the defaults, naming types as it did, and its build reports a `[removal]` warning at each override. Move its body to the context form. A generator that implements no form compiles, since each form has a default, but hkj's processors [leave it out and report it](../optics/compiler_errors.md#traversablegenerator-plugin-implements-no-form-of-generatemodifyf). The other exception is a generator that extends a built-in one and overrides a form the built-in declares final. It no longer compiles, and a jar built before [cannot be loaded](../optics/compiler_errors.md#traversablegenerator-plugin-cannot-be-loaded).

| Form of `generateModifyF` | Status | Its default |
|---|---|---|
| `(component, recordClassName, allComponents, context)` | The one a generator implements, and the one hkj's processors call | Calls the form below with `context.targetPackage()` |
| `(component, recordClassName, allComponents, targetPackage)` | Deprecated for removal in 0.7.0 | Calls the form below |
| `(component, recordClassName, allComponents)` | Deprecated for removal in 0.7.0 | Throws, naming the context form to use instead |
~~~

~~~admonish note title="Cardinality, the optic expression and @GenerateFocus"
Only `@GenerateFocus` reads `getCardinality()` and `generateOpticExpression()`; `@GenerateTraversals` and `@ImportOptics` need neither. A generator takes part in Focus widening by naming an optic expression. Its cardinality then decides whether a field gives an `AffinePath` (zero or one element) or a `TraversalPath` (zero or more elements), in the static Focus method and the navigators alike. A generator with no expression takes no part: the field's path stops at the container, as if no generator supported it.
~~~

~~~admonish tip title="Replacing a Built-in Generator"
To take over a type a built-in generator already claims, implement `supports()` for that type and return `PRIORITY_OVERRIDE` from `priority()`. Registration order does not matter: the higher priority wins on every route that chooses a generator, so no fork of the built-in plugin is needed. Name an optic expression too, or extend the built-in generator to inherit its one: an override with none takes the type out of `@GenerateFocus` widening. Each built-in generator implements the `GenerationContext` form of `generateModifyF` and makes its older forms final, so a generator extending one overrides the context form, the one hkj's processors call.

`@GenerateFocus` asks no generator about `Optional`, `Maybe`, `List`, `Set` or `Collection`: it recognises them by name and widens them itself, so a build without the plugins widens them too. An override for one of those changes what `@GenerateTraversals` and `@ImportOptics` generate, not its Focus path.
~~~

### Step-by-Step Example

Suppose you want to add traversal support for a custom `NonEmptyList<A>` type.

<!-- GeneratorPluginGuideTest, in hkj-processor, finds the code blocks of steps 1 to 3 by their bold lines: keep those lines as they are. -->

**1. Create the generator class:**

```java
package com.example.generator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.avaje.spi.ServiceProvider;
import java.util.List;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.generator.BaseTraversableGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;

@ServiceProvider(TraversableGenerator.class)
public class NonEmptyListGenerator extends BaseTraversableGenerator {

    private static final String FQN = "com.example.NonEmptyList";
    private static final ClassName TRAVERSALS =
        ClassName.get("org.higherkindedj.optics.util", "Traversals");

    @Override
    public boolean supports(final TypeMirror type) {
        if (!(type instanceof DeclaredType declaredType)) return false;
        return declaredType.asElement().toString().equals(FQN);
    }

    @Override
    public CodeBlock generateModifyF(
            final RecordComponentElement component,
            final ClassName recordClassName,
            final List<? extends RecordComponentElement> allComponents,
            final GenerationContext context) {

        final String componentName = component.getSimpleName().toString();
        final String constructorArgs =
            generateConstructorArgs(componentName, "newNonEmptyList", allComponents);

        return CodeBlock.builder()
            // Convert to java.util.List, traverse, convert back
            .addStatement(
                "final var javaList = source.$L().toList()", componentName)
            .addStatement(
                "final var effectOfList = $T.traverseList(javaList, f, applicative)",
                TRAVERSALS)
            .addStatement(
                "final var effectOfNonEmptyList = applicative.map(list -> com.example.NonEmptyList.of(list), effectOfList)")
            .addStatement(
                "return applicative.map(newNonEmptyList -> new $T($L), effectOfNonEmptyList)",
                recordTypeName(component, recordClassName), constructorArgs)
            .build();
    }
}
```

**2. Add the module-info.java provides clause:**

```java
module com.example.generators {
    requires org.higherkindedj.processor;
    requires com.palantir.javapoet;
    requires java.compiler;
    requires static io.avaje.spi;

    provides org.higherkindedj.optics.processing.spi.TraversableGenerator
        with com.example.generator.NonEmptyListGenerator;
}
```

**3. Add hkj-processor and Avaje SPI to your build:**

```kotlin
dependencies {
    implementation("io.github.higher-kinded-j:hkj-processor:LATEST-VERSION")
    compileOnly("io.avaje:avaje-spi-service:2.17")
    annotationProcessor("io.avaje:avaje-spi-service:2.17")
}
```

**4. Add your generator module to the annotation processor path in projects that use it:**

```kotlin
dependencies {
    annotationProcessor("com.example:my-generators:1.0.0")
}
```

The `TraversalProcessor` will now discover your `NonEmptyListGenerator` via `ServiceLoader` and generate traversals for any `NonEmptyList<A>` field. It names no optic expression, so under `@GenerateFocus` a `NonEmptyList<A>` field keeps a `FocusPath` on the list; override `generateOpticExpression()` with an `Each` for it to widen to a `TraversalPath` too.

### Implementation Tips

- **Compile against hkj-processor's exported packages only**: `spi`, `generator` and `util`, which holds `ProcessorUtils` and the `Lint` constants its suppression methods take. Its other packages are hkj's own: a plugin on the module path cannot name them, and they can change in any release.
- **Extend `BaseTraversableGenerator`** to inherit `getTypeArgumentName` and `generateConstructorArgs()`. Read every type argument through `getTypeArgumentName(component, index, context)`, which resolves a wildcard to the type it stands for, since a wildcard written into generated source does not compile. The forms that take no context are deprecated for removal in 0.7.0.
- **Construct the record through `recordTypeName(component, recordClassName)`**, not the class name you were handed: a generic record's traversal is generated in a method carrying its type variables, and naming the record without them constructs a raw instance.
- **Name the effect through `effectVariable(component)`** wherever the body you emit writes a `Kind<F, …>`: a record is free to declare a type parameter called `F`, and the generated method then declares the effect under another name.
- **Map over what `f` returns as it is.** The body is written against `source`, `f` and `applicative`, and `f` is a `Function<A, Kind<F, A>>` at the focus type, so its result needs no cast. A cast to `Kind<F, A>` names the type it already has, and javac reports it under `-Xlint:cast` in every build that compiles your generated source.
- **Read a `@Nullable` component as non-null.** For a component declared with one of the [six recognised annotations](../optics/focus_navigation.md#nullable-handle-null-values), the processor writes a null check ahead of your body that hands the record back unchanged. Your body needs no check of its own. One marked with another annotation, such as Spring's, reaches your body as it is.
- **Keep no state that changes between calls.** One instance of each generator serves a whole compilation: every record, every round and each hkj processor that loads generators. A final field set in the constructor, such as the type a generator supports, is fine.
- **Use fully qualified names** in `supports()` to avoid false matches with similarly named types.
- **Reuse `Traversals.traverseList()`** when your type can be converted to a `java.util.List`. Most third-party generators follow this pattern: convert to list, traverse, convert back. A map-shaped type hands itself to `Traversals.traverseMapValues()` instead, which keeps the keys and gives back a JDK `Map` to rebuild from.
- **Name `Traversals` with `ClassName.get`**, as the example does: it is in hkj-core, which a generator module does not depend on, so `Traversals.class` does not compile there.
- **Override `getFocusTypeArgumentIndex()`** if your type's traversal target is not the first type parameter (e.g. `Either<L, R>` focuses on index 1).
- **Override `getOrderedTypeArgumentIndex()`** if your container keeps its contents in its own order, such as a sorted set's element or a sorted map's key.
- **Return true from `supportsWildcardOrderedTypeArgument()`** only when your generated rebuild reads the component once and keeps the captured ordering type. For sorted maps, `Traversals.traverseSortedMapValues()` returns a new JDK sorted map with the original keys and comparator. The capability defaults to false. It enables generated traversals for supported components, while Focus widening still rejects them.
- **Widen a sorted container through `EachInstances.fromIterableRebuilding` or `mapValuesEachRebuilding`** in `generateOpticExpression()`. Their rebuild is handed the source as well, so a Focus path keeps the comparator too.
- **Override `getCardinality()`** to return `Cardinality.ZERO_OR_ONE` for optional-like types (e.g. `Either`, `Try`, `Validated`). The default `ZERO_OR_MORE` is correct for collection-like types and does not need overriding.
- **Override `generateOpticExpression()` and `getRequiredImports()`** for the field to widen under `@GenerateFocus`: name the `Affine` or `Each` that reads and rebuilds your container. Without them the Focus path stops at the container.
- **Write integration tests** using Google's compile-testing library to verify generated code compiles and contains the expected statements. Compiling it with `-Xlint:cast,unchecked,rawtypes -Werror` and asserting `succeededWithoutWarnings()` catches a warning your users' builds would otherwise report in a file they cannot edit.

---

~~~admonish info title="Key Takeaways"
* **33 built-in generators** cover JDK types, HKJ core types, Eclipse Collections, Guava, Vavr, Apache Commons, and PCollections
* **Third-party support activates automatically** when the library is on the classpath; no configuration required
* **The SPI is extensible**: implement `TraversableGenerator`, register it with `@ServiceProvider`, and the processor discovers it at compile time
* **Most generators follow a common pattern**: convert to `java.util.List`, traverse with `Traversals.traverseList()`, convert back to the original type; map-shaped ones traverse with `Traversals.traverseMapValues()` and rebuild from the JDK `Map` it returns
* **The optic expression opts in to widening, and cardinality picks the tier**: for a generator that names an optic, `ZERO_OR_ONE` produces an `AffinePath`, always. `ZERO_OR_MORE` produces a `TraversalPath` under `widenCollections = true`, or when `widenFields` names the field. Static Focus methods and navigator methods read the same answer
~~~

~~~admonish tip title="See Also"
- [Traversals](../optics/traversals.md) - Using generated traversals in practice
- [Common Data Structures](../optics/common_data_structure_traversals.md) - Traversals for Optional, Map, and Tuple types
- [Build Plugins](gradle_plugin.md) - The build plugin adds `hkj-processor-plugins` to your annotation processor path automatically
~~~

---

**Previous:** [Diagnostics](diagnostics.md)
**Next:** [PCollections Integration](pcollections_integration.md)
