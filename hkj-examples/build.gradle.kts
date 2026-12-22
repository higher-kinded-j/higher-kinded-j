plugins {
    application
    alias(libs.plugins.protobuf)
}

// Allow running any example via: ./gradlew :hkj-examples:run -PmainClass=<fully.qualified.ClassName>
application {
    mainClass.set(project.findProperty("mainClass")?.toString() ?: "org.higherkindedj.example.tutorials.TutorialGettingStarted")
}

dependencies {
    api(libs.jspecify)
    implementation(project(":hkj-core"))
    annotationProcessor(project(":hkj-processor-plugins"))

    // External libraries for spec interface examples
    implementation(libs.jackson.databind)
    implementation(libs.jooq)

    // The JsonNullable an openapi-generator model holds a nullable property in, so the mapping
    // chapter proves what such a model reads and writes through Jackson.
    implementation(libs.jackson.databind.nullable)

    // Eclipse Collections for cross-ecosystem portfolio risk example
    implementation(libs.eclipse.collections)

    // PCollections for the persistent-collections HKT compatibility example (Phase 1)
    implementation(libs.pcollections)

    // protobuf-java for the mapping chapter's protobuf example, whose messages protoc generates
    // from src/main/proto in this build
    implementation(libs.protobuf.java)

    // Testing dependencies for tutorials
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.assertj.core)
    testImplementation(libs.awaitility)
    testImplementation(project(":hkj-test"))

    // Test-only: the effect chapter's testing recipes include property-based tests, and without
    // jqwik on the gate's classpath those snippets could not be compiled at all.
    testImplementation(libs.bundles.jqwik)

    // The TraversableGenerator SPI (BaseTraversableGenerator, Cardinality) that hkj-optics'
    // container-types page documents, which hkj-processor-plugins brings from hkj-processor.
    // hkj-processor-plugins is wired above as `annotationProcessor`, which puts it on the PROCESSOR
    // path, not the compile classpath, so the gate could not compile a snippet that implements the
    // SPI. javac is given an explicit -processorpath, so classpath discovery stays off. Do not narrow
    // this to hkj-processor: the processor path's loader asks this classpath first, so the processor
    // is loaded from here, and it finds generators only where it was loaded from.
    testImplementation(project(":hkj-processor-plugins"))

    testImplementation(project(":hkj-spring:client"))

    // Test-only, so the examples' own artifact stays Spring-free: the hkj-spring skill's snippets
    // are Spring code, and without these the gate could not compile them at all.
    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(project(":hkj-spring:starter"))
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.webmvc.test)

    // The effect-boundary page's transaction section writes @Transactional, which spring-web does
    // not bring in. Versioned by the Boot BOM above.
    testImplementation("org.springframework:spring-tx")

    // The Spring chapter's bean validation page writes @Valid and Bean Validation constraints.
    testImplementation(libs.spring.boot.starter.validation)

    // The OpenAPI page writes @ApiResponse and an ErrorStatusResolver that answers for a type.
    // springdoc brings the swagger annotations; hkj-spring-boot-openapi leaves springdoc to the
    // application, so the gate adds it here.
    testImplementation(project(":hkj-spring:openapi"))
    testImplementation(libs.springdoc.openapi.webmvc.api)

    // The Spring chapter's security section wires a UserDetailsService and a JWT converter, both of
    // which hkj-spring declares against Spring Security (compileOnly, since the integration is
    // optional). The gate needs them on the compile classpath to check those two snippets.
    testImplementation(libs.bundles.spring.security)

    // JUnit declares apiguardian as compileOnly, so it is absent from the test runtime classpath.
    // The book gate hands that classpath to javac, and a snippet using @Test then trips
    // "unknown enum constant API.Status.STABLE" -- a warning, which the gate treats as fatal.
    // It is a gap in the harness's classpath, not a defect in the page, so close the gap.
    testRuntimeOnly("org.apiguardian:apiguardian-api:1.1.2")
}

// As the HKJ Gradle plugin does for a user's build. Gradle's incremental build hands an unchanged
// @GenerateMerge spec to the processor as a class file, which keeps its parameter names only
// under -parameters, and the processor refuses a spec without them.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
}

tasks.named("javadoc") {
    enabled = false
}

// protoc from Maven Central, at the release that matches the protobuf-java runtime.
protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.asProvider().get()}"
    }
}

// The processors the documentation gate hands to javac: this module's own, plus the @HkjHttpClient
// one, so the hkj-spring skill's client snippets are checked against the generated
// <Name>HttpExchange rather than a stub of it. Kept out of the main compile, which has no
// @HkjHttpClient to process. The root build already puts hkj-checker on annotationProcessor, so it
// reaches this path that way too; it is named here as well so the gate keeps the plugin it runs if
// that wiring changes. javac looks for a plugin on the processor path, and runs it only where a
// compile names it with -Xplugin, as the gate's does.
val bookProcessor: Configuration by configurations.creating {
    extendsFrom(configurations.annotationProcessor.get())
}

dependencies {
    bookProcessor(project(":hkj-spring:client-processor"))
    bookProcessor(project(":hkj-checker"))
}

// The book-snippet fixtures (src/test/resources/fixtures) are .java for IDE support, but they are
// resources, not sources: their imports exist for the *snippet* they are spliced into, so an
// "unused import" cleanup would silently break them.
spotless {
    java {
        targetExclude("src/test/resources/fixtures/**")
    }
}

// Default test task: runs solution tests only (tutorials are excluded)
// Solutions must pass as they verify the tutorial exercises are correct
tasks.named<Test>("test") {
    useJUnitPlatform()

    // The book gate has its own task (`bookVerify`, below): hanging it off `test` meant every edit
    // to an .md file invalidated `test` and re-ran the whole tutorial/solution suite.
    exclude("org/higherkindedj/book/**")

    // Exclude tutorial exercises (they are incomplete by design)
    // Include solutions which must always pass
    exclude("**/tutorial/optics/**")
    exclude("**/tutorial/coretypes/**")
    exclude("**/tutorial/concurrency/**")
    exclude("**/tutorial/effect/**")
    exclude("**/tutorial/expression/**")
    exclude("**/tutorial/effecthandlers/**")
    exclude("**/tutorial/context/**")
    exclude("**/tutorial/transformers/**")
    exclude("**/tutorial/resilience/**")
    // Solutions are in tutorial/solutions/ and will run
}

// The book gate: compiles hkj-book's `<!-- verify -->` snippets against this module's classpath and
// the REAL annotation processor, and checks that every `{{#include}}` resolves to a real anchor. A
// page therefore cannot drift away from the API without failing the build. It lives in this module
// rather than one of its own because this module already wires the processor, hkj-test, JUnit and
// AssertJ. See BOOK-SNIPPETS.md.
val bookVerify = tasks.register<Test>("bookVerify") {
    description = "Compiles the code in hkj-book against the library, so the docs cannot drift."
    group = "verification"
    useJUnitPlatform()

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    include("org/higherkindedj/book/**")

    // A page can include a file from any module, and only some of those files are inputs below, so a
    // result from the build cache could miss a change to one that is not.
    outputs.doNotCacheIf("the book includes files that are not declared as inputs") { true }

    val bookDir = rootProject.layout.projectDirectory.dir("hkj-book/src")
    inputs.dir(bookDir).withPropertyName("bookSources").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.book.dir", bookDir.asFile.absolutePath)

    // The Claude Code skills are documentation too, and the build plugins install the hkj-* ones
    // into consumer projects. Until they were gated, nothing compiled their code.
    val skillsDir = rootProject.layout.projectDirectory.dir(".claude/skills")
    inputs.dir(skillsDir).withPropertyName("skillSources").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.skills.dir", skillsDir.asFile.absolutePath)

    // The checker's diagnostics link into the book, and a link to a heading must name a pinned id.
    val checkerMessages =
        rootProject.layout.projectDirectory.file(
            "hkj-checker/src/main/java/org/higherkindedj/checker/DiagnosticMessages.java")
    inputs.file(checkerMessages).withPropertyName("checkerMessages").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.checker.messages", checkerMessages.asFile.absolutePath)

    // Every exercise count in the book and README is held to the tutorial code that it counts.
    val tutorialsDir = layout.projectDirectory.dir("src/test/java/org/higherkindedj/tutorial")
    inputs.dir(tutorialsDir).withPropertyName("tutorialSources").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.tutorials.dir", tutorialsDir.asFile.absolutePath)
    val readme = rootProject.layout.projectDirectory.file("README.md")
    inputs.file(readme).withPropertyName("readme").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.readme", readme.asFile.absolutePath)

    // The anchored example sources are inputs too. Without this, renaming an `// ANCHOR:` would not
    // re-run the gate: the rename is a comment, so the compiled classes are byte-identical and the
    // task stays UP-TO-DATE while the book silently loses that code block.
    val exampleSources = layout.projectDirectory.dir("src/main/java/org/higherkindedj/example/book")
    inputs
        .files(exampleSources.asFileTree)
        .withPropertyName("bookExampleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // The output-comment gate reads these sources: a comment is not compiled, so the only way to
    // hold `// Valid(...)` to what the example prints is to run it and compare.
    systemProperty("hkj.examples.dir", exampleSources.asFile.absolutePath)
    // The Example Index test walks these sources to find each basic example, so an edit to them
    // re-runs it, even one that leaves the compiled classes as they were.
    val basicExampleSources = layout.projectDirectory.dir("src/main/java/org/higherkindedj/example/basic")
    inputs
        .files(basicExampleSources.asFileTree)
        .withPropertyName("basicExampleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.basic.examples.dir", basicExampleSources.asFile.absolutePath)
    // The resilience-order check reads every main example source, the order workflows included.
    val allExampleSources = layout.projectDirectory.dir("src/main/java/org/higherkindedj/example")
    inputs
        .files(allExampleSources.asFileTree)
        .withPropertyName("allExampleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("hkj.example.root.dir", allExampleSources.asFile.absolutePath)
    inputs
        .files(layout.projectDirectory.dir("src/test/java/org/higherkindedj/example/book").asFileTree)
        .withPropertyName("bookExampleTestSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    // The estate capstone's page includes from its three modules, sources and build scripts both, so
    // they are inputs too, and the page's claims are that service module's tests.
    inputs
        .files(
            listOf("estate-api", "estate-clients", "estate-service").map { module ->
                layout.projectDirectory.dir(module).asFileTree.matching {
                    include("src/**", "build.gradle.kts")
                }
            }
        )
        .withPropertyName("bookEstateSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    dependsOn(":hkj-examples:estate-service:test")

    // Declared as a proper input (so a processor change re-runs the gate) and passed via an argument
    // provider (so the configuration cache can serialise it). It must be captured as a FileCollection,
    // not a NamedDomainObjectProvider: the cache cannot serialise the latter.
    val processorPath: FileCollection = bookProcessor
    inputs.files(processorPath)
        .withPropertyName("bookProcessorPath")
        .withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf("-Dhkj.book.processorPath=${processorPath.asPath}")
        }
    )
    // The gate runs javac in this JVM, and the HKJ checker reads javac's internals, as its own tests
    // do with the same exports.
    jvmArgs(
        "--add-exports", "jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
        "--add-exports", "jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
        "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
        "--add-exports", "jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED",
    )
}

tasks.named("check") { dependsOn(bookVerify) }

// The Compiler Messages page (hkj-book/src/mapping/compiler_errors.md) is generated by
// hkj-book/tools/compiler-messages, which compiles every entry's reproducer with the same classpath
// and processor path the book gate uses. This writes those paths, and the toolchain's javac, where
// that script reads them.
tasks.register("bookMessagesClasspath") {
    description = "Writes the classpaths and javac hkj-book/tools/compiler-messages compiles its reproducers with."
    group = "documentation"
    val runtimeClasspath: FileCollection = sourceSets["test"].runtimeClasspath
    val processorPath: FileCollection = bookProcessor
    // The toolchain's javac, so the script compiles with the release the build uses, not whatever
    // javac is first on the PATH. Absolute paths are tracked, since the files record them.
    val javac = javaToolchains.compilerFor(java.toolchain).map { it.executablePath.asFile.absolutePath }
    inputs.files(runtimeClasspath).withPropertyName("runtimeClasspath")
    inputs.files(processorPath).withPropertyName("processorPath")
    inputs.property("javac", javac)
    val outputDir = layout.buildDirectory.dir("book-messages")
    outputs.dir(outputDir)
    doLast {
        val dir = outputDir.get().asFile
        dir.resolve("classpath.txt").writeText(runtimeClasspath.asPath)
        dir.resolve("processorpath.txt").writeText(processorPath.asPath)
        dir.resolve("javac.txt").writeText(javac.get())
    }
}

// Separate task for users to run tutorial exercises
// Usage: ./gradlew :hkj-examples:tutorialTest
tasks.register<Test>("tutorialTest") {
    description = "Run tutorial exercises (expected to fail until completed by user)"
    group = "verification"
    useJUnitPlatform()

    // Configure test classpath (required for custom Test tasks)
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath

    // Only include tutorial exercises, exclude solutions
    include("**/tutorial/optics/**")
    include("**/tutorial/coretypes/**")
    include("**/tutorial/concurrency/**")
    include("**/tutorial/effect/**")
    include("**/tutorial/expression/**")
    include("**/tutorial/effecthandlers/**")
    include("**/tutorial/context/**")
    include("**/tutorial/transformers/**")
    include("**/tutorial/resilience/**")
    exclude("**/tutorial/solutions/**")
    // Don't fail the build - tutorials are expected to fail
    ignoreFailures = true
}

// Per-journey progress report: count remaining answerRequired() calls.
// Usage: ./gradlew :hkj-examples:tutorialProgress
tasks.register("tutorialProgress") {
    description =
        "Show how many answerRequired() placeholders remain in each tutorial journey."
    group = "help"

    val tutorialRoot = layout.projectDirectory
        .dir("src/test/java/org/higherkindedj/tutorial")
        .asFile

    // Capture inputs at configuration time so the task can be cached.
    val journeyDirs: List<java.io.File> = if (tutorialRoot.isDirectory) {
        tutorialRoot.listFiles()
            ?.filter { it.isDirectory && it.name != "solutions" }
            ?.sortedBy { it.name }
            ?: emptyList()
    } else {
        emptyList()
    }

    inputs.dir(tutorialRoot).withPropertyName("tutorialSources").optional(true)

    doLast {
        if (journeyDirs.isEmpty()) {
            println("No tutorial sources found under $tutorialRoot")
            return@doLast
        }

        // A finished exercise has its answerRequired() call replaced. We grep for the
        // placeholder pattern on the right-hand side of an assignment or as the sole
        // expression of a TODO line, ignoring the helper definition itself.
        //
        // We deliberately keep this a regex over text rather than a full Java parser:
        // the pattern is unambiguous and the cost of any false positive is one line off
        // a progress bar, not broken behaviour.
        val placeholderRegex = Regex("""\banswerRequired\s*\(""")
        val helperDefinitionRegex =
            Regex("""private\s+static\s+<T>\s+T\s+answerRequired\s*\(""")

        data class Stats(val journey: String, val files: Int, val remaining: Int, val total: Int)

        // We treat the *initial* remaining count per file as the "total" so the bar shows
        // progress relative to where we started. Since we cannot store a baseline in this
        // simple task, we approximate: total = remaining + (already-completed exercises),
        // estimated by counting the @Test methods in the file. Off by a small amount when
        // an exercise has multiple placeholders, but accurate enough as a signal.
        val testRegex = Regex("""@Test\b""")

        val stats = journeyDirs.map { dir ->
            val files = dir.walkTopDown()
                .filter { it.isFile && it.extension == "java" }
                .toList()

            var remaining = 0
            var total = 0
            for (file in files) {
                val text = file.readText()
                val helperHits = helperDefinitionRegex.findAll(text).count()
                val allHits = placeholderRegex.findAll(text).count()
                val callHits = (allHits - helperHits).coerceAtLeast(0)
                remaining += callHits

                val testCount = testRegex.findAll(text).count()
                // Conservative total: at least one slot per @Test, plus any extra
                // placeholders we still see. Stays sensible whether the file is fresh,
                // partly done, or completed.
                total += maxOf(testCount, callHits)
            }

            Stats(
                journey = dir.name,
                files = files.size,
                remaining = remaining,
                total = total,
            )
        }

        val barWidth = 24
        val nameWidth = (stats.maxOfOrNull { it.journey.length } ?: 10).coerceAtLeast(10)

        println()
        println("Tutorial Progress")
        println("=".repeat(nameWidth + barWidth + 30))
        var grandRemaining = 0
        var grandTotal = 0
        for (s in stats) {
            grandRemaining += s.remaining
            grandTotal += s.total
            val done = s.total - s.remaining
            val ratio = if (s.total == 0) 1.0 else done.toDouble() / s.total
            val filled = (ratio * barWidth).toInt().coerceIn(0, barWidth)
            val bar = "[" + "#".repeat(filled) + "-".repeat(barWidth - filled) + "]"
            val pct = (ratio * 100).toInt()
            val line = String.format(
                "  %-${nameWidth}s  %s  %3d%%   %d/%d done   (%d files)",
                s.journey, bar, pct, done, s.total, s.files,
            )
            println(line)
        }
        println("-".repeat(nameWidth + barWidth + 30))
        val grandDone = grandTotal - grandRemaining
        val grandPct = if (grandTotal == 0) 100 else (grandDone * 100 / grandTotal)
        println(
            "  %-${nameWidth}s  %d/%d done overall (%d%%)".format(
                "TOTAL", grandDone, grandTotal, grandPct,
            ),
        )
        println()
        println("Tip: run ./gradlew :hkj-examples:tutorialTest --tests \"*<JourneyName>*\"")
        println("     to focus on a single journey.")
    }
}

// Runs ParallelSmoke as an application would: from the jars, with no JVM flag, on the build's
// JDK or on the one -PtestJdk names.
// Usage: ./gradlew :hkj-examples:consumerSmoke -PtestJdk=<n>
tasks.register<JavaExec>("consumerSmoke") {
    description = "Runs each kind of parallel operation once from the built jars, with no JVM flag"
    group = "verification"
    mainClass.set("org.higherkindedj.example.smoke.ParallelSmoke")
    classpath = files(tasks.jar) + configurations.runtimeClasspath.get()
    val testJdk = providers.gradleProperty("testJdk").map { it.toInt() }
    javaLauncher.set(
        javaToolchains.launcherFor {
            languageVersion.set(testJdk.map { JavaLanguageVersion.of(it) }.orElse(java.toolchain.languageVersion))
        }
    )
    doFirst {
        check(allJvmArgs.none { it == "--enable-preview" }) {
            "consumerSmoke must run with no preview flag, but its JVM arguments hold --enable-preview"
        }
    }
}
