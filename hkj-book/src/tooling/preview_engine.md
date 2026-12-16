<!-- description: Run Higher-Kinded-J's Par and Scope on JDK 25's preview StructuredTaskScope with the opt-in hkj-structured-jdk25 module, in Gradle or Maven. -->

# Preview Features (Opt-In)

~~~admonish info title="What You'll Learn"
- Decide whether the opt-in `hkj-structured-jdk25` module is worth what it costs
- Turn it on through the build plugins, or by hand
- Fix a JVM that cannot load it, from the message it gives
~~~

Higher-Kinded-J needs no preview feature. [`Par`](../monads/vtask_monad.md#parallel-composition-with-par), [`Scope`](../monads/vtask_scope.md) and the [parallel stream operations](../monads/vstream_parallel.md) fork their tasks onto virtual threads through an engine of the library's own, on Java 25 or any later release.

Java has a structured concurrency API of its own, `StructuredTaskScope`, which is a preview feature in JDK 25. The `hkj-structured-jdk25` module runs the same operations on it. Nothing in your code changes: with the module on the class path or the module path, `Par` and `Scope` use the JDK's scope.

---

## What It Gives {#what-it-gives}

| | The default engine | With `hkj-structured-jdk25` |
|---|---|---|
| Java release | 25 or later | JDK 25 alone |
| `--enable-preview` | Not needed | Needed at run time and for tests, and to compile code that names `StructuredJoiners` |
| `ScopedValue` bindings a forked task sees | Those of [registered keys](../monads/context_scoped.md#which-threads-see-a-binding) | Every binding of the thread that forked it |
| `ThreadLocal`s a forked task holds | The registered ones: [A thread-local of your own](../monads/context_scoped.md#a-thread-local-of-your-own) | The same |
| A `ScopeJoiner` in a `StructuredTaskScope` you open yourself | Not available | `StructuredJoiners.of(joiner)` |

Choose it in one of two cases:

- **A forked task must see a `ScopedValue` you cannot register**, such as a private key in another library. This covers the tasks `Par`, `Scope` and `parEvalMap` fork, and not the stream operations that [read on threads of their own](../monads/context_scoped.md#onto-a-thread-that-sees-none).
- **You open a `StructuredTaskScope` of your own**, and want a [`ScopeJoiner`](../monads/vtask_scope.md#a-joiner-of-your-own) to decide its result.

Otherwise leave it off, and [register your own keys](../monads/context_scoped.md#a-key-of-your-own). For preview features in your own code, see the [plugin page](gradle_plugin.md#preview-engine): this module is not needed for them.

~~~admonish warning title="What it costs"
The module is built with JDK 25's preview features, so its classes load on JDK 25 alone, and only with `--enable-preview`. Every JVM that runs your code needs both: the application, its tests, and each tool that loads it.
~~~

---

## With the Build Plugins {#with-the-plugins}

Set `preview` in the plugin's configuration. The plugin adds the module and passes `--enable-preview` to the compiler and to the tests. A class of yours that uses a preview API itself, as a caller of `StructuredJoiners.of` does, is marked by the compiler and needs JDK 25 as well. The rest of your class files stay unmarked.

```gradle
// build.gradle.kts
hkj {
    preview = true
}
```

```xml
<!-- pom.xml, in the hkj-maven-plugin's <configuration> -->
<preview>true</preview>
```

Compiling and testing then need JDK 25, and the build stops with a message that says so on another. A Maven build that names its own compiler JDK, through a toolchain or a forked `<executable>`, is not checked: make sure that JDK and the one the tests run on are both 25. The Maven plugin does not configure `exec-maven-plugin` or Javadoc, so pass the flag to those yourself. [Opting In to the Preview Engine](gradle_plugin.md#preview-engine) has the detail for each build tool.

---

## By Hand {#by-hand}

Add the module beside `hkj-core`, at the same version, and pass the flag to each JVM that runs your code. On the module path its Java module is `org.higherkindedj.structured`.

```gradle
// build.gradle.kts
dependencies {
    implementation("io.github.higher-kinded-j:hkj-structured-jdk25:LATEST_VERSION")
}

tasks.withType<Test>().configureEach {
    jvmArgs("--enable-preview")
}

tasks.withType<JavaExec>().configureEach {
    jvmArgs("--enable-preview")
}
```

```xml
<!-- pom.xml -->
<dependency>
    <groupId>io.github.higher-kinded-j</groupId>
    <artifactId>hkj-structured-jdk25</artifactId>
    <version>LATEST_VERSION</version>
</dependency>

<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <argLine>--enable-preview</argLine>
    </configuration>
</plugin>
```

The Maven snippet covers the tests. For `exec:exec`, add `--enable-preview` to its arguments; `exec:java` runs inside Maven's own JVM, which takes the flag from `MAVEN_OPTS`.

Your own code compiles without the flag, and its class files then carry no preview marker. Removing the module, and the JVM flag with it, is all it takes to run on a later JDK.

Code that names `StructuredJoiners` or `StructuredTaskScope` is the exception. It must be compiled at release 25 with `--enable-preview`, which `preview = true` in a build plugin sets up.

---

## When the JDK or the Flag Is Wrong {#when-it-cannot-load}

With the module present, a JVM that cannot load it fails each parallel operation, at the first one it runs. It does not fall back to the default engine, since you asked for another. The failure is an `IllegalStateException`:

```text
The ScopeEngine provided on the class path or module path could not be loaded on Java 26
(<the error that stopped it loading>). If it is hkj-structured-jdk25, that module
runs only on JDK 25 with --enable-preview: run on JDK 25 with the flag, or remove the module.
Or set -Dhkj.scope.engine=virtual to run the default engine with the module still present.
```

| You see it | Do this |
|---|---|
| On JDK 25 | Pass `--enable-preview` to that JVM |
| On another JDK | Run on JDK 25, or take the module off the path |
| In one tool or test run that cannot have the flag | Pass `-Dhkj.scope.engine=virtual`, which keeps the default engine for that JVM |

`./gradlew hkjDiagnostics` and `mvn hkj:diagnostics` print the engine a build declares, as `Scope engine`: [Diagnostics](diagnostics.md) shows the output.

---

## Other Java Releases {#other-java-releases}

A preview API can change from one release to the next, and this one did after JDK 25, so the module is built for that release alone. On a later JDK, use the default engine. Running on a `StructuredTaskScope` that is no longer a preview API is not supported yet.

~~~admonish tip title="See Also"
- [Build Plugins](gradle_plugin.md#preview-engine): what `preview = true` adds in Gradle and in Maven
- [Context](../monads/context_scoped.md#which-threads-see-a-binding): which bindings a forked task sees, and how to register a key
- [Scope](../monads/vtask_scope.md#a-joiner-of-your-own): a `ScopeJoiner` in a `StructuredTaskScope` you open yourself
- [Preview Features Guide](https://github.com/higher-kinded-j/higher-kinded-j/blob/main/docs/PREVIEW-FEATURES-GUIDE.md): for contributors, how the library builds a feature on a preview API
~~~

---

**Previous:** [Manual Gradle and Maven Setup](manual_setup.md)
**Next:** [Compile-Time Checks](compile_checks.md)
