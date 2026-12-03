# HKJ Processor Plugins

Traversal generator plugins for Higher-Kinded-J's `@GenerateTraversals` annotation processor. This module provides `TraversableGenerator` implementations that teach the processor how to generate type-safe traversal code for a wide range of collection and container types.

## How It Works

When you annotate a Java record with `@GenerateTraversals`, the `TraversalProcessor` in `hkj-processor` generates traversal optics for each record component whose type is a supported container. The processor discovers generator plugins at compile time via Java's `ServiceLoader` mechanism.

This module ships 33 generators covering JDK collections, Higher-Kinded-J core types, and five popular third-party libraries.

## Supported Types

### JDK Standard Library

| Type | Generator | Focus |
|------|-----------|-------|
| `java.util.List<A>` | `ListGenerator` | Each element |
| `java.util.Set<A>` | `SetGenerator` | Each element |
| `java.util.Optional<A>` | `OptionalGenerator` | 0 or 1 element |
| `java.util.Map<K, V>` | `MapValueGenerator` | Each value (index 1) |
| `A[]` | `ArrayGenerator` | Each element |

### Higher-Kinded-J Core Types

| Type | Generator | Focus |
|------|-----------|-------|
| `Maybe<A>` | `MaybeGenerator` | 0 or 1 element |
| `Either<L, R>` | `EitherGenerator` | Right value (index 1) |
| `Try<A>` | `TryGenerator` | Success value |
| `Validated<E, A>` | `ValidatedGenerator` | Valid value (index 1) |

### Eclipse Collections

| Type | Generator |
|------|-----------|
| `ImmutableBag<A>` | `EclipseImmutableBagGenerator` |
| `ImmutableList<A>` | `EclipseImmutableListGenerator` |
| `ImmutableSet<A>` | `EclipseImmutableSetGenerator` |
| `ImmutableSortedSet<A>` | `EclipseImmutableSortedSetGenerator` |
| `MutableBag<A>` | `EclipseMutableBagGenerator` |
| `MutableList<A>` | `EclipseMutableListGenerator` |
| `MutableSet<A>` | `EclipseMutableSetGenerator` |
| `MutableSortedSet<A>` | `EclipseMutableSortedSetGenerator` |

### Google Guava

| Type | Generator |
|------|-----------|
| `ImmutableList<A>` | `GuavaImmutableListGenerator` |
| `ImmutableSet<A>` | `GuavaImmutableSetGenerator` |

### Vavr

| Type | Generator |
|------|-----------|
| `io.vavr.collection.List<A>` | `VavrListGenerator` |
| `io.vavr.collection.Set<A>` | `VavrSetGenerator` |

### Apache Commons Collections

| Type | Generator |
|------|-----------|
| `HashBag<A>` | `ApacheHashBagGenerator` |
| `HashMultiSet<A>` | `ApacheHashMultiSetGenerator` |
| `TreeMultiSet<A>` | `ApacheTreeMultiSetGenerator` |
| `UnmodifiableList<A>` | `ApacheUnmodifiableListGenerator` |

### PCollections

| Type | Generator | Focus |
|------|-----------|-------|
| `org.pcollections.PVector<A>` | `PVectorGenerator` | Each element |
| `org.pcollections.PStack<A>` | `PStackGenerator` | Each element |
| `org.pcollections.PSet<A>` | `PSetGenerator` | Each element |
| `org.pcollections.PSortedSet<A>` | `PSortedSetGenerator` | Each element (rebuilt with the source's comparator) |
| `org.pcollections.PBag<A>` | `PBagGenerator` | Each element |
| `org.pcollections.PMap<K, V>` | `PMapValueGenerator` | Each value (index 1) |
| `org.pcollections.PSortedMap<K, V>` | `PSortedMapValueGenerator` | Each value (index 1, rebuilt with the source's comparator) |

## Architecture

```
TraversableGenerator (SPI interface in hkj-processor)
└── BaseTraversableGenerator (abstract base in hkj-processor)
    ├── JDK generators (basejdk/)
    ├── HKJ type generators (hkj/)
    ├── EclipseBaseSingleIterableTraversableGenerator
    │   └── Eclipse Collections generators (eclipse/)
    ├── EclipseBaseSortedSetTraversableGenerator
    │   └── Eclipse sorted set generators (eclipse/)
    ├── GuavaBaseSingleIterableTraversableGenerator
    │   └── Guava generators (guava/)
    ├── ApacheBaseSingleIterableTraversableGenerator
    │   └── Apache generators (apache/)
    ├── PCollectionsBaseSingleIterableTraversableGenerator
    │   └── PCollections collection generators (pcollections/)
    ├── PCollectionsBaseMapValueTraversableGenerator
    │   └── PCollections map value generators (pcollections/)
    └── VavrBaseSingleIterableTraversableGenerator
        └── Vavr generators (vavr/)
```

### Key Components

- **`TraversableGenerator`** (SPI) -- The interface in `hkj-processor` that all generators implement. Each implements `supports(TypeMirror)` and the `generateModifyF(...)` form that takes a `GenerationContext`, and overrides the defaulted methods, such as `getFocusTypeArgumentIndex()` and `generateOpticExpression()`, as its container needs.
- **`BaseTraversableGenerator`** -- The abstract base class in `hkj-processor`, providing helper methods for extracting generic type names and generating record constructor arguments.
- **`@ServiceProvider`** -- Each concrete generator uses [Avaje SPI](https://avaje.io/spi/) to automatically generate `META-INF/services` entries and validate the `module-info.java` `provides` clause at compile time.

## Usage

If you use the HKJ Gradle or Maven build plugin, `hkj-processor-plugins` is added to your annotation processor path automatically. No additional configuration is needed for JDK types and HKJ core types.

For third-party library support (Eclipse Collections, Guava, Vavr, Apache Commons, PCollections), simply add the library to your project's dependencies. The generators detect supported types at compile time regardless of whether the library is present at runtime.

### Manual Setup

If not using the build plugin, add the processor plugins to your annotation processor path:

**Gradle:**
```kotlin
dependencies {
    annotationProcessor("io.github.higher-kinded-j:hkj-processor-plugins:LATEST-VERSION")
}
```

**Maven:**
```xml
<annotationProcessorPaths>
    <path>
        <groupId>io.github.higher-kinded-j</groupId>
        <artifactId>hkj-processor-plugins</artifactId>
        <version>LATEST-VERSION</version>
    </path>
</annotationProcessorPaths>
```

## Writing a Custom Generator

To add support for a new container type, implement `TraversableGenerator` and register it as a service provider. See the [Traversal Generator Plugins](https://higher-kinded-j.github.io/higher-kinded-j/tooling/generator_plugins.html) page in the HKJ Book for a complete guide.

## Testing

Each generator has integration tests using the [compile-testing](https://github.com/google/compile-testing) library. Tests compile source records annotated with `@GenerateTraversals` and assert that the generated code contains the expected traversal logic.

Run tests with:

```bash
./gradlew :hkj-processor-plugins:test
```

## License

[MIT License](../LICENSE.md)
