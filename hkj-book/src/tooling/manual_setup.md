# Manual Gradle and Maven Setup

~~~admonish info title="What You'll Learn"
- Full manual `build.gradle.kts` configuration for Higher-Kinded-J
- Full manual `pom.xml` configuration for Higher-Kinded-J
- Snapshot repository configuration for both build tools
~~~

Most projects should use the [HKJ build plugin](gradle_plugin.md): a single line replaces all the boilerplate below. This page documents the full manual configuration for the projects that cannot use the plugin (constrained environments, in-house build frameworks, or plugins that conflict with the HKJ plugin). If the plugin is an option for you, start there instead.

The Gradle configuration on this page asks for a JDK **25** toolchain, and the Maven one sets the release to **25**. That is the lowest release the library runs on. A later one works as well: raise the number. Neither needs a preview flag. To run `Par` and `Scope` on JDK 25's preview `StructuredTaskScope`, see [Preview Features (Opt-In)](preview_engine.md#by-hand). A Maven build that sets neither a release nor a source compiles at Java 8, where the mapping processors [refuse every spec](../mapping/rules.md#java-level).

The Spring Boot starter, and the processor that generates `@HkjHttpClient` clients, are not covered here: [Declarative HTTP Clients](../spring/declarative_http_clients.md#step-1-add-the-starter) shows both, for Gradle and Maven.

---

## Gradle Manual Setup

```gradle
// build.gradle.kts
plugins { java }

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

dependencies {
    implementation("io.github.higher-kinded-j:hkj-core:LATEST_VERSION")

    // The annotation processor: generates the optics, Focus paths and Effect paths your annotations ask for
    annotationProcessor("io.github.higher-kinded-j:hkj-processor-plugins:LATEST_VERSION")
}

// -parameters and -implicit:class keep incremental builds sound (see Incremental compilation).
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-implicit:class"))
}
```

### Gradle SNAPSHOT Configuration

For SNAPSHOT versions of HKJ, add the Sonatype snapshots repository:

```gradle
repositories {
    mavenCentral()
    maven {
        url = uri("https://central.sonatype.com/repository/maven-snapshots/")
    }
}
```

---

## Maven Manual Setup {#maven-manual-setup}

```xml
<properties>
    <maven.compiler.release>25</maven.compiler.release>
</properties>

<dependencies>
    <dependency>
        <groupId>io.github.higher-kinded-j</groupId>
        <artifactId>hkj-core</artifactId>
        <version>LATEST_VERSION</version>
    </dependency>
</dependencies>

<build>
    <plugins>
        <!-- The annotation processor: generates the optics, Focus paths and Effect paths your annotations ask for -->
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-compiler-plugin</artifactId>
            <version>3.14.1</version>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>io.github.higher-kinded-j</groupId>
                        <artifactId>hkj-processor-plugins</artifactId>
                        <version>LATEST_VERSION</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
        </plugin>
    </plugins>
</build>
```

### Maven SNAPSHOT Configuration

For SNAPSHOT versions, add the Sonatype snapshots repository to your `pom.xml`:

```xml
<repositories>
    <repository>
        <id>central-snapshots</id>
        <url>https://central.sonatype.com/repository/maven-snapshots/</url>
        <snapshots>
            <enabled>true</enabled>
        </snapshots>
    </repository>
</repositories>
```

---

~~~admonish tip title="Prefer the Plugin"
The [HKJ build plugin](gradle_plugin.md) handles all of the above (dependencies, compiler flags, annotation processors, and compile-time Path type checking) with a single `plugins { }` block. Unless you have a specific reason to avoid it, the plugin is the recommended path.
~~~

---

## Incremental compilation {#incremental-compilation}

The HKJ annotation processors register with Gradle's incremental annotation processing, so a change recompiles what it touches rather than the whole source set. Each registers as one of Gradle's two kinds:

| Processor | Registered as | After a change, Gradle |
|---|---|---|
| The generators in `hkj-processor` | aggregating | reprocesses every annotated type, reading each unchanged one from its class file |
| The `@HkjHttpClient` processor | isolating | regenerates a client's files only when it recompiles that client |
| `CompanionAnnotationProcessor`, in both | isolating | has nothing to redo, as it generates nothing |

The generators aggregate because a spec's output can depend on any other annotated type in the compilation. Nested mapping resolution reads the other specs, and the mapping processors also read the classpath index described in [Multi-module builds](#multi-module-builds). Each client's files depend only on that client and what it extends. `CompanionAnnotationProcessor` claims hkj's annotations so that `-Xlint:processing` does not report them.

Two compiler flags keep incremental builds sound. The [HKJ build plugin](gradle_plugin.md) adds both, and the Gradle setup on this page passes them itself.

- **`-parameters` keeps an incremental build writing what a clean build writes.** Without it javac reads the parameters of an unchanged interface's methods as `arg0`, `arg1`, since the class file keeps no names for them.
- **`-implicit:class` keeps a modular source set building under `-Werror`.** Its javadoc-only `package-info.java` files have no class file, so an incremental compile reads them from the source path. With no policy set, javac warns `Implicitly compiled files were not subject to annotation processing`. The flag sets javac's default policy explicitly, which only silences that warning.

Where a name was lost that way, what each processor does depends on whether the name would reach run time:

| Read from a class file without `-parameters` | What the processor does |
|---|---|
| A `@GenerateMerge` spec, whose Impl names each source in its null check | Refuses it: `merge method '…' was read from a class file that records no parameter names` |
| A client binding written without its name, as a bare `@PathVariable`, on a method inherited from a base that Gradle did not recompile, or from a jar | Refuses the binding, `cannot name the binding of`, as [Declarative HTTP Clients](../spring/declarative_http_clients.md#generic-clients) says |
| A `@GeneratePathBridge` method, or any other a generator writes again from a class file | Names its parameters `arg0`, `arg1`, which changes nothing a program does |

Before it writes a class, every generator checks the class, if any, that already has its name:

| A class of the generated name | What the generator does |
|---|---|
| Without HKJ's `@Generated`, as a hand-written class or another processor's is | Refuses the name: `has the name of a class no HKJ generator wrote` |
| Carrying `@Generated` whose `origin` names another client, read from a class file, as another client's of the same simple name is in an incremental build | The `@HkjHttpClient` processor refuses the name: `a generated class of that name already exists` |
| Carrying `@Generated`, read from a class file: this build's earlier output, or another build's, as a dependency's is | Writes over it, as javac does, which `-Xlint:processing` reports |
| Carrying `@Generated`, declared in a source, as an earlier build's generated sources compiled again are | Cannot write it, as javac's Filer refuses: `a generated class of that name already exists` |

A clean build and an incremental one refuse alike. A generator takes a class carrying `@Generated` for HKJ's own output, so a class of your own must not carry it. A build compiling a type a second time, as a multi-release overlay does, reads its first build's classes as a dependency's, so a generator writes over another build's output rather than refuse it. The `@HkjHttpClient` processor refuses a hand-written class added after the client whose name it takes only when that client next compiles, or in a clean build.

A class file keeps no annotation retained in source alone, so what such an annotation decides happens only where Gradle compiles its type from source:

- **A warning is reported by the build compiling its declaration.** An incremental build that reads the declaration from its class file does not repeat it, nor does javac repeat its own. So a warning `@SuppressWarnings` kept quiet stays quiet. A new `@ImportOptics` spec draws those of this module's mix-ins in a clean build.
- **A check reading another library's source-only annotation needs source.** The [`@Singular` refusal](../mapping/rules.md#nullable-where-build-throws) is one, so the next clean build reports what an incremental one let through.
- **A Lombok bean's class file is read as Lombok's by `lombok.Generated`.** Lombok writes it by default from 1.18.34. With an earlier Lombok, an incremental build reads the bean's methods as hand-written, and can refuse what a clean build accepts. Use Lombok 1.18.34 or later, or set `lombok.addLombokGeneratedAnnotation = true` in `lombok.config`.
- **A base's source-only annotation reaches a client from source alone.** An annotation such as `@SuppressWarnings` on a base interface's method is copied onto the client's generated interface only where Gradle compiles the base. The client compiles the same either way.

A type-use annotation another processor writes reaches an optic from source alone too, for another reason. Where Gradle reads a record from its class file and deletes that processor's output, javac never resolves the annotation in that compilation again. That holds in the class file and in a record recompiled beside it, so the optic leaves it off. Under `@NullMarked` a `@Nullable` left off changes the optic's signature; the next clean build writes it.

Where a class file Gradle reads names a type another processor writes, javac shows the processors only its name, kind, modifiers, annotations, permitted subtypes and record components, though its own compile reads all of it. The optics, assembly and envelope processors read it so:

| An annotation over such a type | In the build after a change |
|---|---|
| `@GenerateLenses`, `@GenerateFocus`, `@GenerateTraversals`, `@GenerateGetters`, `@GenerateSetters` or `@GenerateFolds`, on a record | generates what a clean build does, from its components |
| The same, on a record with a type parameter its components name, or that a record the same generator reads in that round names with type arguments | refuses it, `the … class of '…' cannot be generated in this compilation`, as its type parameters cannot be read |
| `@GenerateFolds`, on a record with a component of such a type | folds the component as one value, as a clean build does. Where the type is an `Iterable`, which a clean build folds element by element, the generated `Folds` class does not compile, at a call to `notIterable` |
| `@GeneratePrisms`, on a sealed interface or an enum | refuses it the same way, as its type parameters or constants cannot be read |
| `@GenerateFocus`, on a record a navigator steps into | navigates into it as a clean build does, but for a record whose type parameter leaves no trace |
| An optics annotation on a type nested in it | generates or refuses as on a type of its own, where a record component names the nested type: one of the type it is nested in, of a record the generator meets, or of another type nested there that one of these names. Where none does, generates nothing, with no message |
| `@GenerateIsos`, on a method of it | generates nothing, with no message |
| `@ImportOptics`, listing it | imports a record as a clean build does, raw where a type parameter no component names leaves no trace, and refuses anything else, or a record whose components name a type parameter, `the optics of '…' cannot be imported in this compilation` |
| `@ImportOptics`, on it | imports what a class lists as a clean build does, and refuses an interface, `the importer '…' cannot be read in this compilation`, as the supertypes that tell a spec apart cannot be read |
| `@ImportOptics`, on a spec whose source type or `@InstanceOf` target it is | refuses the spec, `the spec '…' cannot be read in this compilation`, as that type's methods, constructors or supertypes cannot be read |
| `@ImportOptics`, on an interface extending it, at any depth | refuses the spec the same way, as the optics it inherits cannot be read. An interface that lists classes imports them, unless it reaches `OpticsSpec` another way. A clean build refuses that list where the hidden interface makes the importer a spec |
| `@ImportOptics`, on a spec whose source type or `@InstanceOf` target, or a type its optics compare, extends or implements it | generates what a clean build does where the spec needs nothing inherited through it, and otherwise refuses the spec the same way |
| `@GenerateAssembly` or `@GenerateErrorEnvelope`, on it | generates what a clean build does; one with a type parameter, which a clean build refuses, fails in the generated code, or compiles naming it raw |

The generated code can differ from a clean build's in a cast, a lambda or a `@SuppressWarnings`, and behaves the same. javac does not show whether such a type has a deprecated constructor, or another constructor or method a generated call could bind, so the code allows for one.

javac's annotation scan passes over the members of such a type, so a type nested in it is met only where a record component names it, as the table says. A type parameter no component names, and no record the generator reads in that round gives an argument, leaves no trace. The record is then generated as if it declared none, naming it raw, so a caller cannot give it a type argument, and a navigator steps into it where a clean build gives a path. Under `-Xlint:rawtypes` javac warns of the raw type, which `-Werror` makes fatal. The effect processors read such a type so:

| An effect annotation over such a type | In the build after a change |
|---|---|
| `@PathSource`, naming it as the witness or error type, or as a supertype of the witness | generates the Path a clean build does, and leaves checking that type to javac's compile of the Path |
| `@PathSource`, on it | generates the Path a clean build does |
| `@Handles`, naming it as the algebra | checks the interpreter as a clean build does |
| `@Handles`, on it | refuses it, `the handlers of '…' cannot be checked in this compilation`, as its methods cannot be read |
| `@ComposeEffects`, on it | generates the support class a clean build does |
| `@EffectAlgebra`, on it | refuses it, `the support classes of '…' cannot be generated in this compilation`, as its type parameter and `mapK` cannot be read |
| `@EffectAlgebra`, naming it in an operation's component | generates the classes a clean build does |
| `@EffectAlgebra`, naming it in the `permits` clause | refuses the algebra, `the support classes of '…' cannot be generated in this compilation`, as the operation's type parameter and supertypes cannot be read |
| `@ComposeEffects`, naming it as an algebra | refuses the component, `which @EffectAlgebra rejects because javac shows annotation processors none of its type parameters or methods` |
| `@ComposeEffects`, naming an algebra that permits it | refuses the component, `which @EffectAlgebra rejects because javac shows annotation processors none of the type parameters or supertypes of its operation '…'` |
| `@GeneratePathBridge`, naming it in a bridged signature or a bound | generates the bridge a clean build does |
| `@GeneratePathBridge`, on an interface extending it | refuses the interface, `the bridge for '…' cannot be generated in this compilation`, whatever that type declares, as the methods it inherits cannot be read |
| `@GeneratePathBridge`, on it | refuses it the same way, as its methods cannot be read |
| `@GeneratePathBridge` or `@EffectAlgebra`, naming it as a type-use annotation in what it copies | generates what a clean build does, without that annotation, as an optic leaves one off |

An algebra carrying `@EffectAlgebra` that is such a type, or that permits one, is refused whichever annotation names it. So is a `@GeneratePathBridge` interface that is such a type, or that has one anywhere among its supertypes, even a supertype declaring no `@PathVia` method.

The `@HkjHttpClient` processor reads such a type so:

| An `@HkjHttpClient` client | In the build after a change |
|---|---|
| Naming such a type in a signature: a success, error or parameter type, a type argument or a bound | generates what a clean build does, from the type's name. Where the signature names it raw, the generated files lack the `rawtypes` suppression a clean build writes. Where it is an error type that marks an `@OnUndecodable` method, the client does not ask that method until a clean build, as it cannot be read |
| Naming it in a signature only through a method inherited from a base Gradle did not recompile | generates what a clean build does, as for a signature of its own, once a round has written the type |
| Extending it, at any depth | refuses the client, `cannot generate the client for '…' in this compilation`, as the methods it inherits cannot be read. Where only a base Gradle did not recompile extends it, javac stops first, with `class file for … not found` |
| Carrying it as an annotation on the interface, a method or a parameter, naming it in such an annotation's value, as an `@OnStatus` error class, or inheriting, from a base Gradle did not recompile, a run-time annotation there that reaches it through a default, a bound or a supertype | refuses the client the same way, as there is nothing to check a copy against. An annotation on a type in a signature, as in `EitherPath<UserError, @Later UserDto>`, is left off the generated files instead, and changes no request |
| Giving a parameter of that type a binding annotation with no name, as a bare `@PathVariable` | refuses the client the same way, as a `Map`, which binds every pair, cannot be told from a single value. A binding with a name is generated |
| That is such a type itself | refuses it the same way, as its methods cannot be read |
| Nested in such a type | is not met at all, and nothing says so |

That processor is isolating, so it reads a client only in a build that compiles the client again.

A clean build generates or checks each type these tables refuse, and each incremental build after a change refuses it again. To build incrementally, declare in source the type the refusal says to declare. Or have its processor write it in a source set of its own. Where the type carries an HKJ annotation, put the processor that reads it there too: `hkj-processor`, or `hkj-spring-boot-client-processor` for an `@HkjHttpClient` interface. An effect or mapping annotation on a type nested in such a type is not met at all, and nothing says so.

Unregistered third-party processors on the same processor path disable incrementality for the whole source set, so if compile times regress, audit the other entries on the path first. Gradle's `--info` output names the cause of a full recompilation, as in `Full recompilation is required because ...`.

## Multi-module builds

A `@GenerateMapping` spec compiled in one module is found by the specs of another through an index the processor writes beside each generated `Impl` ([Across modules](../mapping/structure.md#across-modules) explains the resolution). The index travels in the jar as an empty class in the package `org.higherkindedj.mapping.index`, and four things follow for the build:

- **Every module that declares specs needs `hkj-processor` on its processor path**, not only the one that nests them. A module compiled without it has no `Impl` and no index entry, and a downstream spec reports its pair as having no usable source.
- **A spec newly added to a dependency may need a clean downstream build.** Gradle recompiles a source set when its classpath changes, but chooses which sources to recompile from what they reference, and no downstream source references an index entry. Until the downstream module is rebuilt from clean, or one of its sources changes, the new spec can go unseen.
- **The index is classpath-only.** A module with a `module-info` neither writes nor reads it, not supported yet, since the index is one package that two modules cannot share; for the same reason two spec-carrying jars cannot serve as automatic modules side by side. Across such a boundary, delegate with a leaf calling the other `Impl`'s `asValidatedPrism()`.
- **The index can be turned off.** The processor option `-Ahkj.mapping.index=false` (in Gradle, `options.compilerArgs.add("-Ahkj.mapping.index=false")` on the compile task) makes a compilation write no entries and read none, which is what a library bound for a module path beside other spec-carrying jars wants. A downstream spec that then cannot find a pair says the index is off.

A [shared vocabulary](../mapping/codecs.md#shared-vocabulary-mix-in-interfaces) is the exception to all four, because it is a plain interface rather than a spec and is found by ordinary inheritance rather than through the index. The module publishing one needs **no processor at all**, only the library its members name (`hkj-core` for a `ValidatedPrism` leaf, `hkj-api` for a `Getter`), and none of the caveats above apply to it: no index entry to go unseen, and a `module-info` or a disabled index does not stop a downstream spec extending it. So the module that owns an API's house vocabulary need not be a mapping module at all. What it does need is to be on the compile classpath wherever a spec extending it is used. A dependency's spec is read from its class file against the consumer's compile classpath, so a vocabulary the dependency declares with `implementation` leaves that spec unreadable downstream: a use site nesting it fails, naming the missing interface. Either the consumer declares the vocabulary's module itself, or the dependency exposes it with `api` rather than `implementation`, which needs the `java-library` plugin applied alongside HKJ's.

Navigators across modules use no index either. A [navigator](../optics/focus_navigation.md#which-fields-get-a-navigator) into a record declared in a dependency composes the `Focus` class that dependency generated, so **a module whose `@GenerateFocus` records are navigated from elsewhere needs the processor too**; without it, a consumer generates no navigator for those fields and says so in a note. A consumer composes only what the dependency published, so the two need not share a processor version or generator plugins to compile. What a consumer does need is to see the types a field names: a field whose type comes from one of the dependency's own dependencies is left out of the consumer's navigator, with a note, unless that type is on the consumer's compile classpath. Either the consumer declares that module itself, or the dependency exposes it with `api` rather than `implementation`, which needs the `java-library` plugin applied alongside HKJ's, since HKJ's applies plain `java`. As with specs, a dependency newly given the processor may need a clean downstream build before its records become navigable: no downstream source references the new `Focus` classes, so Gradle has nothing to recompile.

## Lombok {#lombok}

Lombok and the HKJ processors run in the same javac invocation, and the pairing is covered by a test in the HKJ build: a `@Data` class works as a bean-shaped `@GenerateMapping` wire, with the generated getters and setters visible to the bean analyser. Use Lombok 1.18.34 or later, which marks what it writes `@lombok.Generated`, so an [incremental build](#incremental-compilation) reads a bean it did not recompile as Lombok's. **Order matters: list Lombok before `hkj-processor`** (within a javac round, processors run in listed order, and the bean analyser needs the accessors already materialised; the reverse order fails with a clear diagnostic). No binding artefact is needed beyond that:

```gradle
dependencies {
    annotationProcessor("org.projectlombok:lombok:LOMBOK_VERSION")
    annotationProcessor("io.github.higher-kinded-j:hkj-processor:LATEST_VERSION")
    compileOnly("org.projectlombok:lombok:LOMBOK_VERSION")
}
```

## Mapping over types other processors generate {#mapping-over-types-other-processors-generate}

A mapping may name a type another annotation processor writes in the same compilation: a wire class generated from a schema, say. Such a type exists only from the round after the one that writes it, so the mapping processors wait. A `@GenerateMapping` or `@GenerateMerge` spec whose domain or wire type, or anything read from them (a record component, a bean property, a builder), or a mix-in method it inherits, names a type not written yet is generated once that type exists, and so is any spec that nests it. So is a mapping spec setting `@MapField` or `@MapKey` to such a type's constant. It maps as it would were the type written by hand, with nothing to configure in a clean build; this section ends with what an [incremental build](#incremental-compilation) needs.

If the type never appears, as when its processor is missing from the processor path, the spec generates nothing, nor does a spec nesting it. javac names what is missing, and code that uses the spec's `Impl` reports that `Impl` missing too; supply the type and both errors go. In an incremental build only a class file may name the type, where javac can stay silent, so the spec reports it: `generated nothing for '…'`.

A spec may also name an `Impl` the mapping processors write, its own or another spec's:

| A spec naming | What the mapping processors do |
|---|---|
| Its own `Impl` | Generate it without waiting, since nothing writes that `Impl` first |
| Another spec's `Impl`, in a `static` or `private` method, or in a method body | Generate it without waiting, since the processor never reads those |
| Another spec's `Impl`, in a default method's signature or a type the spec maps | Generate it once that `Impl` is written; a spec nesting it, or sharing a type with it, is generated meanwhile |
| The `Impl` of a spec that names this one's there, directly or through other specs | Generate none of them, and [say so](../mapping/compiler_errors.md#names-a-waiting-specs-impl): use the spec interface as the type there instead |

In Gradle's [incremental build](#incremental-compilation), javac may never resolve an `Impl` that a class file named before a round wrote it, so a spec waits for an `Impl` only until a round writes it. A component of that type is then read as javac leaves it, and may fail in the generated code where a clean build gives the processor's own message.

A type another processor writes is not read that way. Once a class file of that build names it, as an unchanged spec's does, javac shows the processors none of its supertypes or methods, in that round or any later one. The mapping processors then refuse each spec that is one or would read it, rather than wait for a type that never comes and leave the `Impl` missing with no message:

| Where the type is named | What the mapping processors do in an incremental build |
|---|---|
| The spec itself | Refuse the spec: `the Impl of '…' cannot be generated in this compilation`, as its supertypes and methods cannot be read. A source set of its own needs `hkj-processor` beside the processor writing it |
| A spec's domain or wire type, a merge's source or target, an interface the spec itself extends, or the signature of a method its `Impl` inherits from the spec | Refuse the spec: `the Impl of '…' cannot be generated in this compilation`, naming the type |
| A record, bean or mix-in the spec reads, which Gradle recompiled | Refuse the spec the same way |
| A wire bean read from its class file, as what `builder()` or `newBuilder()` returns, or as a class or interface the bean or its builder inherits from, at any depth | Refuse the spec the same way, as the accessors that type declares cannot be read. That holds for an interface that declares none, as javac does not show that either |
| Anywhere else in a record, bean or mix-in the spec reads from its class file | Read it as javac leaves it. A component or property only copied across maps as in a clean build |
| The domain or wire type of a spec refused for it, where another spec nests that pair | Refuse the nesting spec too, naming the first: `It nests through '…', which is refused in this compilation` |

The processors tell such a type from one not written yet only once they have run, which they do from the first round holding a spec. Where another processor writes every spec, in a later round than the type, a spec reading the type waits for it as for one never written. Its `Impl` can go missing with no message.

A clean build compiles every type from source, and generates them all. To avoid a clean build after each change, do one of these:

- **Have the other processor write the type in a source set or module of its own.** The mapping's compilation then reads it from the classpath, as it reads any dependency.
- **Declare the type in source**, where it is one you could write by hand.
- **Turn incremental compilation off for that compile task**, with `options.isIncremental = false` in Gradle's Kotlin DSL. Every build of the task then compiles from source.

## Optics over types other processors generate {#optics-over-types-other-processors-generate}

The optics generators wait in the same way. A type carrying `@GenerateLenses`, `@GenerateFocus`, `@GeneratePrisms`, `@GenerateGetters`, `@GenerateSetters`, `@GenerateFolds` or `@GenerateTraversals`, or a `@GenerateIsos` method, that names a type not written yet is generated once that type exists. So is one that reads a constant such a type declares, as `@GenerateLenses(targetPackage = Packages.OPTICS)` does. In a clean build, the generated class is exactly what it would be were the type written by hand.

The wait covers a component's type with every type argument in it, a type-parameter bound, a permitted subtype, a superclass or interface, an iso method's return type, and a type-use annotation. Each type in your sources that the declaration reaches is read the same way, so a record waits with a record it holds, and a navigator never steps into one still waiting. A record Gradle's [incremental build](#incremental-compilation) reads from its class file waits for a type its class file names until a round brings it. Of what it reaches, it waits only with one recompiled or handed over beside it, or an optics type javac hides. There, an optic may lose a type-use annotation another processor writes.

If the type never appears, the generator writes nothing for the declaration, and says so there with what never resolved, as [Compiler Messages](../optics/compiler_errors.md#generated-nothing-no-round-resolved) shows. A declaration read from its class file, or one javac hides, has no position, so the message names it in full. javac's own error names the missing type where the source writes it.

## Effect annotations naming what other processors generate {#effect-annotations-naming-what-other-processors-generate}

The effect processors wait too:

| Annotation | Waits while any of this is not written yet |
|---|---|
| `@GeneratePathBridge` | its own values, the `@PathVia` values of each method the bridge wraps, inherited ones included, and every type in those methods' signatures, in the interface's type-parameter bounds and among its supertypes, however far up |
| `@EffectAlgebra` | its own values, each operation record it permits, and every type in each operation's components, type-use annotations included |
| `@ComposeEffects` | its own values, each algebra it names, and what `@EffectAlgebra` waits for in each |
| `@PathSource` | its own values, its witness and error type included, and the witness's supertypes |
| `@Handles` | its value: the algebra the interpreter is checked against |

Each processor waits for a constant or a type another annotation processor writes, where it reads one. A bridge declared with `@GeneratePathBridge(suffix = Names.SUFFIX)`, say, is generated once `Names` exists, and a bridge over `UserService extends Lookups` once `Lookups` does. Either is what it would be were that type written by hand. A dependency's class file names each of its types in full, so nothing waits for one it names, even one the classpath lacks, such as an annotation the dependency declares compile-only. A bridged interface's supertype is the exception: the bridge waits for it, and javac reports one the classpath lacks, `class file for … not found`.

If what it waits for never appears, the processor generates nothing for the declaration, and javac names what is missing where the source writes it. Code that uses the class the processor would have written reports that class missing too; supply what is missing and both errors go. A `@PathSource` witness waits in the same way, as [A witness another processor writes](../effect/path_source.md#a-witness-another-processor-writes) shows. In Gradle's incremental build a written type can reach the processors only in part, as [Incremental compilation](#incremental-compilation) says.

---

**Previous:** [Build Plugins](gradle_plugin.md)
**Next:** [Preview Features (Opt-In)](preview_engine.md)
