# Diagnostics: Understanding Your HKJ Configuration

~~~admonish info title="What You'll Learn"
- How to run the `hkjDiagnostics` task to inspect your configuration
- How to read the diagnostics output
- Common configuration issues and their fixes
~~~

---

## Running the Diagnostics Task

### Gradle

The HKJ Gradle plugin registers an `hkjDiagnostics` task in the `help` group. Run it from the command line:

```bash
./gradlew hkjDiagnostics
```

### Maven

The HKJ Maven plugin provides a `diagnostics` goal. Run it from the command line:

```bash
mvn hkj:diagnostics
```

---

## Reading the Output

With default configuration, the Gradle task prints:

```
HKJ Configuration:
  Version:            0.7.0
  Preview features:   disabled
  Scope engine:       built in (the default)
  Spring integration: disabled
  Test assertions:    disabled
  HKJ skills:         disabled
  Compile-time checks:
    Checker: enabled
    Global severity: default (error)
  Dependencies added:
    implementation:          io.github.higher-kinded-j:hkj-core:0.7.0
    annotationProcessor:     io.github.higher-kinded-j:hkj-processor-plugins:0.7.0
    testAnnotationProcessor: io.github.higher-kinded-j:hkj-processor-plugins:0.7.0
    annotationProcessor:     io.github.higher-kinded-j:hkj-checker:0.7.0
    testAnnotationProcessor: io.github.higher-kinded-j:hkj-checker:0.7.0
  Compiler args added:
    -parameters
    -implicit:class (where a task sets no -implicit policy)
    -Xplugin:HKJChecker
```

The Maven goal starts with a "Build configured" line, then prints the same settings under "Dependencies found" and "Compiler args configured". It has no `-implicit:class` line, because only the Gradle plugin adds that flag. Where the plugin has not configured the project, as when it is declared without `<extensions>true</extensions>`, that line starts with "no". The goal then warns, and lists the arguments under "Compiler args it would add as an extension".

### Sections Explained

| Section | What It Shows |
|---------|--------------|
| **Version** | The HKJ library version used for all dependencies |
| **Preview features** | Whether `preview` is on: `hkj-structured-jdk25` and `--enable-preview` added to the compiler and the tests, and in Gradle to exec and javadoc tasks |
| **Scope engine** | What runs `Par` and `Scope`: the library's own engine, or `StructuredTaskScope` when the build has `hkj-structured-jdk25`, through `preview` or added by hand. It reads the dependencies the build declares, so it shows neither a module that only another library brings in nor a JVM run with `-Dhkj.scope.engine=virtual` |
| **Spring integration** | Whether `hkj-spring-boot-starter` and the `@HkjHttpClient` processor are included |
| **Test assertions** | Whether `testAssertions` is on, so that `hkj-test` is added to `testImplementation` (Maven: in `test` scope) |
| **Compile-time checks** | Which compile-time checks are active |
| **Dependencies added** | The exact Maven coordinates added to each configuration |
| **Compiler args added** | Additional arguments passed to `javac` |

---

## Common Issues and Fixes

### Dependencies Not Resolving

**Symptom:** Build fails with "Could not resolve" errors for HKJ dependencies.

**Check:** Run `hkjDiagnostics` to verify the version is correct, then ensure Maven Central (or the Sonatype snapshots repository for SNAPSHOTs) is configured:

```gradle
repositories {
    mavenCentral()
}
```

### Preview Features Not Working

**Symptom:** Compilation fails with errors about preview features.

**Check:** Higher-Kinded-J needs no preview feature, so the plugin adds no flag by default, and "Preview features: disabled" is the usual report. Code of your own that uses a preview feature needs `--enable-preview` from your own build. With `preview = true` the plugin adds the flag and `hkj-structured-jdk25`. The build must then use JDK 25, or it stops with a message that the module "runs only on JDK 25". [Opting In to the Preview Engine](gradle_plugin.md#preview-engine) says what that gives.

### Checker Not Running

**Symptom:** The HKJ checker's lines, such as `Path type mismatch in via()`, never appear beside javac's errors.

**Check:** Run `hkjDiagnostics` and verify:
- "Checker: enabled" appears under Compile-time checks
- `hkj-checker` appears in the Dependencies section
- `-Xplugin:HKJChecker` appears in the Compiler args section

If any of these are missing, check your `hkj { }` block for `checks { enabled = false }` (or the deprecated `pathTypeMismatch = false`). When the checker is disabled, the report states that configured check severities are not used. If a compile task supplies `-Xplugin:HKJChecker` manually, the report notes that argument instead of claiming the checker cannot run. When the checker is enabled, a manual argument overrides the `checks` block options. With Maven, a warning that the plugin has not configured the project means it is not declared there with `<extensions>true</extensions>`; the arguments are then listed only as what it would add.

If the plugin *is* running, two gates silence checks by design: the code sits inside a type annotated with `org.higherkindedj.optics.annotations.Generated`, or an enclosing class, method or variable carries `@SuppressWarnings` naming the check id (or `hkj-checker`). See [Opting out one declaration](compile_checks.md#opting-out-one-declaration).

### Version Mismatch Between Modules

**Symptom:** Runtime errors from incompatible HKJ module versions.

**Check:** Run `hkjDiagnostics` and confirm all dependencies show the same version. The plugin always uses a single version for all modules. If you have manual dependency declarations elsewhere in your build file, they may override the plugin's version.

---

~~~admonish info title="Key Takeaways"
* **`hkjDiagnostics` (Gradle) or `mvn hkj:diagnostics` (Maven)** provides a single view of your entire HKJ configuration
* **Check it first** when troubleshooting build or compilation issues
* **All dependencies** use the same version, eliminating version mismatch problems
~~~

---

**Previous:** [Migration Recipes](openrewrite.md)
**Next:** [Traversal Generator Plugins](generator_plugins.md)
