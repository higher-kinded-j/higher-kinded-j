# Build Plugins: One-Line HKJ Setup

~~~admonish info title="What You'll Learn"
- How to replace multi-block build configuration with a single plugin for Gradle or Maven
- The full Gradle `hkj { }` extension DSL and its defaults
- Maven plugin configuration via `<configuration>` block
- How to enable Spring Boot integration
- How to override the HKJ library version
- How to opt in to the preview `StructuredTaskScope` engine on JDK 25
- Manual setup for projects not using the plugins
~~~

---

## Before and After

### Without the Plugin

A manual setup requires dependencies, annotation processors, the compile-time checker and compiler flags wired into every task that needs them. The full build file runs to roughly 30 lines; see [Manual Gradle and Maven Setup](manual_setup.md) for the complete configuration.

### With the Plugin

```gradle
// build.gradle.kts
plugins {
    id("io.github.higher-kinded-j.hkj") version "LATEST_VERSION"
}
```

That is it. The plugin wires in dependencies and compile-time checks automatically. It also enables `-parameters`, which keeps parameter names in the compiled class files: some copy strategies and the [record mapper](../mapping/ch_intro.md) read them, and an [incremental build](manual_setup.md#incremental-compilation) needs them to write what a clean build writes. In a multi-module build, apply the plugin to **every** module that declares mapping specs or `@GenerateFocus` records other modules navigate into, not only the one that consumes them: a spec is nested through its generated `Impl` and a record is navigated through its generated `Focus`, so each must exist. See [Multi-module builds](manual_setup.md#multi-module-builds).

A build that applies the plugin can turn on Gradle's [configuration cache](https://docs.gradle.org/current/userguide/configuration_cache.html).

### Using SNAPSHOT Versions

SNAPSHOT versions of the plugin are published to the Sonatype snapshots repository. Add it to `pluginManagement` in your `settings.gradle.kts`:

```gradle
// settings.gradle.kts
pluginManagement {
    repositories {
        maven {
            url = uri("https://central.sonatype.com/repository/maven-snapshots/")
        }
        gradlePluginPortal()
        mavenCentral()
    }
}
```

You also need the same repository in your project's `repositories` block so the plugin can resolve HKJ library dependencies:

```gradle
// build.gradle.kts
repositories {
    mavenCentral()
    maven {
        url = uri("https://central.sonatype.com/repository/maven-snapshots/")
    }
}
```

~~~admonish note
Release versions are published to both Maven Central and the [Gradle Plugin Portal](https://plugins.gradle.org), so no extra repository configuration is needed for releases.
~~~

---

## Extension DSL Reference

The plugin creates an `hkj` extension block with these options:

```gradle
hkj {
    version = "LATEST_VERSION"       // HKJ library version (default: plugin version)
    preview = false          // run Par and Scope on JDK 25's preview StructuredTaskScope (default: false)
    spring = false           // add the starter and the @HkjHttpClient processor (default: false)
    testAssertions = false   // add hkj-test to testImplementation (default: false)
    skills = false           // install the HKJ skills (default: false)
    skillsDirs = [".claude/skills"]  // the folders the skills go into (default: .claude/skills); listOf(...) in build.gradle.kts
    checks {
        enabled = true                     // add the HKJ compile-time checker (default: true)
        severity("warn")                   // global default severity: error or warn
        severity("migration-nudge", "off") // per-check override: error, warn or off
    }
}
```

### Defaults {#defaults}

| Property | Default | Description |
|----------|---------|-------------|
| `version` | Plugin version | Version of HKJ libraries to use |
| `preview` | `false` | When `true`, adds `hkj-structured-jdk25` to `implementation` and `--enable-preview` to compile, test, exec, and javadoc tasks, with the `--release` javadoc needs beside it. The build must then compile with JDK 25 |
| `spring` | `false` | Adds `hkj-spring-boot-starter` to `implementation`, and the `@HkjHttpClient` processor to every annotation processor configuration |
| `testAssertions` | `false` | Adds [`hkj-test`](test_assertions.md) to `testImplementation`, at the same version. It brings AssertJ with it, which can change the AssertJ version the build uses. Only the `test` source set gets it: a test suite the build adds, such as `integrationTest`, does not |
| `skills` | `false` | Installs the HKJ skills into each folder `skillsDirs` names, at the root of the build, before `classes` |
| `skillsDirs` | `[".claude/skills"]` | The folders the skills go into, relative to the root of the build. Add `.agents/skills` for Codex, Gemini CLI or Antigravity, as [Skills for Other Coding Agents](claude_code_skills.md#other-agents) says. Assign the whole list, since `add` replaces the default. A list that names no folder fails the build. In a multi-project build, give every project that applies the plugin the same list: each installs into and reports on the folders its own block names |
| `checks.enabled` | `true` | Adds the HKJ compile-time checker, whose [checks](compile_checks.md) explain a rejected chain step and report mistakes javac accepts |
| `checks.severity(level)` | unset (`error`) | Sets the global default severity (`error` or `warn`; `warning` is accepted case-insensitively and normalised to `warn`). Does not promote the four warn-default checks (`error-type-mismatch`, `map-nests-effect`, `migration-nudge`, `raw-kind`); override each with `checks.severity(id, "error")` if you want errors. `off` is rejected globally; use `enabled = false` instead |
| `checks.severity(id, level)` | unset | Overrides one check's severity. Accepts `error`, `warn` (`warning` is accepted case-insensitively and normalised to `warn`), or `off` to disable that check |
| `checks.pathTypeMismatch` | deprecated (0.8.0) | Compatibility fallback when `enabled` is absent. Scheduled for removal in `0.8.0`; emits a warning whenever explicitly set. `enabled` takes precedence if both are set |

With default settings, the plugin adds:

- `hkj-core` to `implementation`
- `hkj-processor-plugins` to every source set's annotation processor configuration, such as `annotationProcessor`
- `hkj-checker` to every source set's annotation processor configuration
- `-parameters` to every `JavaCompile` task (unconditional)
- `-implicit:class` to every `JavaCompile` task that sets no `-implicit` policy of its own, so a modular source set's incremental build passes under `-Werror` (see [Incremental compilation](manual_setup.md#incremental-compilation))
- `-Xplugin:HKJChecker` to every `JavaCompile` task, or nothing to a task that already names the checker, such as one that [sets the checker's options](compile_checks.md#configuration)

The plugin decides whether to add `-Xplugin:HKJChecker` as each compile task runs, so it finds a checker argument the build adds in an `afterEvaluate` or a `doFirst`, or through `options.compilerArgumentProviders`, too. It passes its own through an argument provider, so `options.allCompilerArgs` lists it and `options.compilerArgs` does not.

---

## Spring Boot Mode

Enable Spring Boot integration to add the HKJ Spring Boot starter:

```gradle
hkj {
    spring = true
}
```

This adds `hkj-spring-boot-starter` to the `implementation` configuration, which provides auto-configuration for using HKJ types with Spring's dependency injection and web layer. It also adds `hkj-spring-boot-client-processor` to every annotation processor configuration, which generates the [`@HkjHttpClient`](../spring/declarative_http_clients.md) clients: a dependency never adds to the processor path, so the starter alone would not.

~~~admonish tip title="See Also"
- [Spring Boot Integration](../spring/spring_boot_integration.md) - Full guide to using HKJ with Spring Boot
~~~

---

## Claude Code Skills

Install the eight HKJ skills, which give Claude Code and other coding agents contextual guidance for HKJ:

```gradle
hkj {
    skills = true
}
```

This installs them into `.claude/skills/` at the root of the build before each project's `classes`, one copy however many projects apply the plugin, as [Installing Skills](claude_code_skills.md#gradle) says. `skillsDirs` names other folders for other coding agents. You can also run the task manually:

```bash
./gradlew hkjInstallSkills
```

With the Maven plugin, `<skills>true</skills>` installs them during every build too. Either plugin warns when the installed skills describe another release, as [Updating Skills](claude_code_skills.md#updating-skills) shows.

~~~admonish tip title="See Also"
- [Claude Code Skills](claude_code_skills.md) - Full reference for the eight bundled skills
~~~

---

## Version Management

By default, the plugin uses its own published version for HKJ dependencies. Override this to pin a different version:

```gradle
hkj {
    version = "0.2.2"    // use an older version
}
```

All HKJ dependencies (`hkj-core`, `hkj-processor-plugins`, `hkj-checker`, `hkj-structured-jdk25`, `hkj-spring-boot-starter`, `hkj-spring-boot-client-processor`, `hkj-test`) use the same version.

---

## Opting In to the Preview Engine {#preview-engine}

Higher-Kinded-J needs no preview feature: `Par`, `Scope` and the parallel stream operations fork onto virtual threads through an engine of the library's own. On JDK 25 you can run them on the JDK's preview `StructuredTaskScope` instead, which lets a forked task see every `ScopedValue` binding, [registered](../monads/context_scoped.md#which-threads-see-a-binding) or not:

```gradle
hkj {
    preview = true
}
```

[Preview Features (Opt-In)](preview_engine.md) says what the module gives, what it costs, and how to add it by hand. With `preview = true` the plugin adds:

- `hkj-structured-jdk25` to `implementation`, which switches the engine with no change to your code
- `--enable-preview` to `JavaCompile`, `Test`, `JavaExec`, and `Javadoc` tasks
- `--release`, at the javadoc tool's version, to a `Javadoc` task that passes no `-source` or `--release` of its own: javadoc takes `--enable-preview` only beside one of the two. A task that passes javadoc `--add-exports` for a JDK module sets `options.source` instead, since javadoc refuses that beside `--release`

~~~admonish warning
The module is built with JDK 25's preview features, so it runs on that release alone. A compile or test task on any other JDK fails with a message that says so, and a run on another JDK fails at its first parallel operation. The application needs JDK 25 and `--enable-preview` wherever it runs with the module. The compiler marks a class file of yours only when it uses a preview API itself, so the rest load on any later JDK once the module is gone. To compile without the flag, leave `preview` off, add `hkj-structured-jdk25` yourself, and pass `--enable-preview` to each JVM that runs it, tests included; that JVM must still be JDK 25.
~~~

On JDK 25, `preview = true` also serves preview features your own code uses. On any other JDK, leave `preview` off and add `--enable-preview` to your own compile, test and run tasks.

`./gradlew hkjDiagnostics` prints the engine as `Scope engine`, read from the dependencies the build declares, so it also sees a module added by hand. A module that only another library brings in is not shown.

---

## Disabling Features

### Disable Compile-Time Checks {#disable-compile-time-checks}

To leave the HKJ checker out of the build:

```gradle
hkj {
    checks {
        enabled = false
    }
}
```

This removes `hkj-checker` from the annotation processor path and omits the `-Xplugin:HKJChecker` compiler argument. Configured check severities are not used while the checker is disabled. To turn off one check or change its severity, keep `enabled = true` and use `severity(checkId, "off")` or `severity(checkId, "warn")`; see [Configuration](compile_checks.md#configuration).

To keep the checker's findings out of one compile task, give that task its own checker argument, whose `disable=` lists [the checks](compile_checks.md#what-the-checker-detects) to skip, and the plugin adds none beside it. A compile task outside the source sets, such as JMH's `jmhCompileGeneratedClasses`, compiles on a processor path the plugin leaves alone. Add `hkj-checker`, at the version of `hkj-core`, to that task's `options.annotationProcessorPath` as well. Taking `-Xplugin:HKJChecker` out of `options.compilerArgs` changes nothing, since the plugin passes its own through an argument provider.

---

## Maven Users

### With the HKJ Maven Plugin

The HKJ Maven plugin provides similar automation to the Gradle plugin. Add it with `<extensions>true</extensions>` so it can configure dependencies and compiler settings automatically:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.higher-kinded-j</groupId>
            <artifactId>hkj-bom</artifactId>
            <version>LATEST_VERSION</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<build>
    <plugins>
        <plugin>
            <groupId>io.github.higher-kinded-j</groupId>
            <artifactId>hkj-maven-plugin</artifactId>
            <version>LATEST_VERSION</version>
            <extensions>true</extensions>
        </plugin>
    </plugins>
</build>
```

The plugin automatically adds `hkj-core`, annotation processors and compile-time checks. Configure options in the `<configuration>` block:

```xml
<configuration>
    <version>LATEST_VERSION</version>   <!-- HKJ library version (default: plugin version) -->
    <preview>false</preview>             <!-- run Par and Scope on JDK 25's preview StructuredTaskScope (default: false) -->
    <spring>false</spring>               <!-- add hkj-spring-boot-starter and the @HkjHttpClient processor (default: false) -->
    <testAssertions>false</testAssertions>  <!-- add hkj-test in test scope (default: false) -->
    <skills>false</skills>               <!-- install the HKJ skills at the root of the build (default: false) -->
    <skillsDirs>                         <!-- the folders the skills go into (default: .claude/skills) -->
        <skillsDir>.claude/skills</skillsDir>
    </skillsDirs>
    <checks>                             <!-- compile-time checker settings -->
        <enabled>true</enabled>          <!-- add the HKJ compile-time checker (default: true) -->
        <severity>warn</severity>        <!-- global default severity: error or warn -->
        <severities>                     <!-- per-check overrides: error, warn or off -->
            <migration-nudge>off</migration-nudge>
        </severities>
    </checks>
</configuration>
```

The plugin writes `<annotationProcessorPaths>` into every compiler execution, which replaces javac's processor discovery, so list any other processor, such as Lombok, there too. A build that names its processors in `<annotationProcessors>` gets HKJ's added to that list while `<version>` is unset or names the plugin's own release, and no HKJ processor on the path is pinned to another. Otherwise list them yourself: they are the names in that release's `hkj-processor` jar, under `META-INF/services/javax.annotation.processing.Processor`. Run diagnostics with `mvn hkj:diagnostics` or install skills with `mvn hkj:install-skills`.

Without `preview`, the plugin sets the compiler's `<release>` to 25 only when the build names none, so a build that names a lower one must raise it: `hkj-core` is compiled for Java 25.

`<preview>true</preview>` is the Maven form of [Opting In to the Preview Engine](#preview-engine). It adds `hkj-structured-jdk25`, sets the compiler's release to 25 with `<enablePreview>`, in place of a release the build names, and adds `--enable-preview` to surefire's `argLine`. A compiler execution that names a release different from the plugin's keeps its release and gets no preview setting. Failsafe reads the same `argLine` property, but an `<argLine>` its own configuration writes needs the flag added by hand. Maven itself must then run on JDK 25, or the build stops with a message that says so, unless the build names its own compiler JDK through a toolchain or the compiler's forked `<executable>`. The tests then need JDK 25 too, through the same toolchain or surefire's `<jvm>`. `mvn hkj:diagnostics` prints the engine as `Scope engine`.

### Manual Maven Setup

Projects that cannot apply the Maven plugin should see [Manual Gradle and Maven Setup](manual_setup.md) for the full `pom.xml`, including the BOM, annotation processors and the `HKJChecker` compiler plugin.

---

~~~admonish info title="Key Takeaways"
* **One line** (Gradle) or a short plugin block (Maven) replaces extensive build configuration
* **Sensible defaults** enable compile-time checks out of the box, with no preview feature
* **The HKJ skills** bring contextual HKJ guidance into Claude Code and other coding agents
* **Everything is optional** and can be disabled or overridden through DSL/configuration
* **The BOM** manages versions across all HKJ modules for both Gradle and Maven
~~~

---

**Previous:** [Tooling](ch_intro.md)
**Next:** [Manual Gradle and Maven Setup](manual_setup.md)
