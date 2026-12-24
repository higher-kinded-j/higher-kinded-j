import java.io.DataInputStream
import org.gradle.api.internal.tasks.userinput.UserInputHandler
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.kotlin.dsl.support.serviceOf

plugins {
    java
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.spotless)
    alias(libs.plugins.openrewrite)
}

// Global properties for all modules
group = "io.github.higher-kinded-j"
// A release passes projectVersion; otherwise this is gradle.properties' snapshotVersion, which
// checkSnapshotVersion holds to the latest release tag.
version = project.findProperty("projectVersion")?.toString() ?: providers.gradleProperty("snapshotVersion").get()


// Repositories for root project (required for OpenRewrite dependencies)
repositories {
    mavenCentral()
}
// OpenRewrite configuration for the root project
rewrite {
    activeRecipe("com.higherkindedj.ShortenFullyQualifiedTypeReferencesJavaOnly")
    failOnDryRunResults = true  // CI enforcement
}


// Modules that use java-platform instead of java-library
val platformModules = setOf("hkj-bom")
// Modules whose tests run on JDK 25 alone, and are skipped when -PtestJdk names another.
val testsTiedToJdk25 = setOf("hkj-structured-jdk25", "hkj-gradle-plugin", "hkj-openrewrite")

// The JDK the tests run on, when it is not the one the build compiles with: -PtestJdk=<n>.
val testJdk: Int? = providers.gradleProperty("testJdk").orNull?.let { given ->
    requireNotNull(given.toIntOrNull()?.takeIf { it >= 25 }) {
        "-PtestJdk=$given names no JDK the library runs on: give a release number, 25 or later"
    }
}
// Tests run under a fixed English locale, so their results do not depend on the machine's default
// locale: javac translates its messages, and a comma-decimal or Turkish locale changes %.2f and
// toUpperCase output. To run a module's tests under another locale by hand:
// ./gradlew :hkj-core:test -PtestLocale=tr_TR
// A test run from an IDE with its own runner bypasses this setting; IntelliJ should delegate test
// runs to Gradle.
val testLocale = providers.gradleProperty("testLocale").orElse("en_GB").get()
val testLanguage = testLocale.substringBefore('_')
val testCountry = testLocale.substringAfter('_', "")

// The modules compiled with preview features, each an opt-in add-on
val previewModules = setOf("hkj-structured-jdk25")

// The modules whose code nullnessCheck reads against their own nullness annotations, and the
// checker it runs, taken from the version catalog here, outside subprojects
val nullnessCheckedModules = setOf("hkj-api", "hkj-core")
val nullnessCheckerDependencies = listOf(libs.errorprone.core, libs.nullaway)

// Configure all submodules
subprojects {
    group = rootProject.group
    version = rootProject.version

    // Apply necessary plugins to each submodule (skip java-library for platform modules)
    if (project.name !in platformModules) {
        plugins.apply("java-library")
    }
    plugins.apply("com.diffplug.spotless")

    // Set Java version for all submodules with Java sources
    if (project.name !in platformModules) {
        java {
            toolchain {
                languageVersion.set(JavaLanguageVersion.of(25))
            }
        }
    }

    repositories {
        mavenCentral()
        gradlePluginPortal()
    }

    // -PtestJdk=<n> runs the tests on JDK <n>, against the classes this build compiled for 25.
    // The two tasks that regenerate the golden files keep the build's own JDK, so the committed
    // copies are always written by one JDK. Three modules' tests are skipped on any other
    // JDK, each tied to 25 by what it runs: hkj-structured-jdk25 loads on JDK 25 alone,
    // hkj-gradle-plugin's tests start Gradle itself on the test JVM, and hkj-openrewrite's use
    // OpenRewrite's parser for Java 25.
    if (project.name !in platformModules && testJdk != null) {
        val launcher = extensions.getByType<JavaToolchainService>().launcherFor {
            languageVersion.set(JavaLanguageVersion.of(testJdk))
        }
        tasks.withType<Test>().configureEach {
            if (name !in setOf("updateGoldenFiles", "verifyGoldenFiles")) {
                javaLauncher.set(launcher)
                if (project.name in testsTiedToJdk25 && testJdk != 25) {
                    enabled = false
                }
            }
        }
    }

    tasks.withType<Test>().configureEach {
        jvmArgs("-Duser.language=$testLanguage", "-Duser.country=$testCountry")
        // Gradle counts neither the locale nor the JDK's vendor and update as an input, so without
        // these it could skip the tests, or reuse a cached result, when one of them changes.
        inputs.property("testLocale", testLocale)
        inputs.property(
            "testJvm",
            javaLauncher.map { "${it.metadata.vendor} ${it.metadata.javaRuntimeVersion}" }
        )
    }

    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.addAll(
            // -Werror ratchet: a new unchecked/raw-type use must carry an explicit,
            // justified @SuppressWarnings or the build fails (see issue #560).
            listOf("-Xmaxerrs", "10000", "-Xlint:unchecked,rawtypes", "-Werror")
        )
        // javac's default implicit policy, set explicitly. An incremental compile of a modular
        // source set reads the javadoc-only package-info.java files from the source path, as
        // they have no class file, and with the policy unset javac warns that they were not
        // processed, which -Werror makes fatal.
        options.compilerArgs.add("-implicit:class")
    }

    // Run HKJ's own compile-time checks over HKJ. The checks exist for HKJ shapes, so the
    // library is their most demanding user: the two false positives fixed alongside this
    // wiring (a requireNonNull guard read as a discarded effect, and eager paths judged by
    // the lazy-effect rule) were both invisible while the checker never saw this codebase.
    //
    // severity=warn keeps a new finding advisory at the checker's own level; -Werror above
    // still turns it into a build failure, which is the intent — the repo is at zero
    // findings and a regression should stop the build. A deliberate exception is spelled
    // @SuppressWarnings("<check-id>") on the narrowest enclosing declaration.
    //
    // hkj-checker is excluded: it cannot run itself while being built, and its fixtures
    // violate the checks on purpose.
    if (project.name !in platformModules && project.name != "hkj-checker") {
        dependencies {
            add("annotationProcessor", project(":hkj-checker"))
            add("testAnnotationProcessor", project(":hkj-checker"))
        }
        // The JMH source set compiles against its own processor path, so it needs its own
        // entry; the -Xplugin flag below is added to every JavaCompile.
        plugins.withId("me.champeau.jmh") {
            dependencies.add("jmhAnnotationProcessor", dependencies.project(":hkj-checker"))
        }
        tasks.withType<JavaCompile>().configureEach {
            // JMH's generated benchmark wrappers are harness code compiled on their own
            // processor path, with nothing of ours to check. nullnessCheck compiles sources
            // compileJava has already checked, on a processor path of its own.
            if (name == "jmhCompileGeneratedClasses" || name == "nullnessCheck") return@configureEach
            options.compilerArgs.add("-Xplugin:HKJChecker severity=warn")
            // The checker reads jdk.compiler internals, which the compiler JVM must export.
            options.isFork = true
            options.forkOptions.jvmArgs?.addAll(
                listOf(
                    "--add-exports", "jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                    "--add-exports", "jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
                    "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                    "--add-exports", "jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED"
                )
            )
        }
    }

    // Compiles the module's sources, and the sources its annotation processor generates, once more
    // with NullAway in JSpecify mode, so the nullness annotations the module declares are checked
    // against the code behind them. hkj-processor's nullnessTest reads the same annotations from a
    // consumer's side; this reads the library's own code. compileJava still builds the classes that
    // ship: this compile stops after flow analysis and writes nothing. It sets the two options the
    // book's "What a nullness checker sees" asks of a consumer: the JDK's nullness models, and
    // wildcard handling.
    //
    // A finding fails the build. A deliberate exception is spelled @SuppressWarnings("NullAway") on
    // the narrowest declaration, with its reason in a trailing comment. IntelliJ's
    // "NullableProblems", which the of and recover overrides that refuse null carry, suppresses a
    // finding too.
    //
    // Error Prone and NullAway resolve on a configuration of their own, as in nullnessTest.
    if (project.name in nullnessCheckedModules) {
        val nullnessChecker = configurations.create("nullnessChecker") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
        dependencies {
            nullnessCheckerDependencies.forEach { add(nullnessChecker.name, it) }
        }
        val main = the<SourceSetContainer>()["main"]
        // Registered by hand, a JavaCompile runs on the JVM running Gradle: this one takes the
        // toolchain
        val toolchainCompiler = extensions.getByType<JavaToolchainService>()
            .compilerFor(the<JavaPluginExtension>().toolchain)
        val nullnessCheck = tasks.register<JavaCompile>("nullnessCheck") {
            group = "verification"
            description = "Checks ${project.name}'s code against its nullness annotations with NullAway"
            source(main.java)
            source(
                tasks.named<JavaCompile>("compileJava")
                    .flatMap { it.options.generatedSourceOutputDirectory })
            classpath = main.compileClasspath
            destinationDirectory = layout.buildDirectory.dir("nullness-check")
            javaCompiler = toolchainCompiler
            options.annotationProcessorPath = nullnessChecker
            options.isIncremental = false
            options.compilerArgs.addAll(
                listOf(
                    "-proc:none",
                    "-XDcompilePolicy=simple",
                    "--should-stop=ifError=FLOW",
                    "--should-stop=ifNoError=FLOW",
                    "-Xplugin:ErrorProne -XepDisableAllChecks -Xep:NullAway:ERROR" +
                        " -XepOpt:NullAway:OnlyNullMarked=true -XepOpt:NullAway:JSpecifyMode=true" +
                        " -XepOpt:NullAway:JSpecifyJDKModels=true" +
                        " -XepOpt:NullAway:HandleWildcardGenerics=true" +
                        " -XepOpt:NullAway:SuppressionNameAliases=NullableProblems",
                    // javac stops printing at 100 errors by default
                    "-Xmaxerrs",
                    "1000"))
            // Error Prone reads jdk.compiler internals, which the compiler JVM must export
            options.isFork = true
            val exported = listOf("api", "file", "main", "model", "parser", "processing", "tree", "util")
            val opened = listOf("code", "comp")
            options.forkOptions.jvmArgs?.addAll(
                exported.map { "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" } +
                    opened.map { "--add-opens=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" })
        }
        tasks.named("check") {
            dependsOn(nullnessCheck)
        }
    }

    tasks.withType<Javadoc>().configureEach {
        (options as StandardJavadocDocletOptions).addStringOption("source", "25")
    }

    // No artefact but the opt-in add-on may hold a class file compiled with preview features.
    // javac marks one with minor version 65535, and a JVM loads it only on the release that
    // compiled it, and only with --enable-preview, so a single one would tie every user of the
    // artefact to that release.
    if (project.name !in previewModules) {
        plugins.withId("java") {
            val mainClasses =
                the<SourceSetContainer>()["main"].output.classesDirs.asFileTree.matching {
                    include("**/*.class")
                }
            val moduleName = project.name
            val verifyNoPreviewClassFiles =
                tasks.register("verifyNoPreviewClassFiles") {
                    group = "verification"
                    description = "Fails when a main class file was compiled with preview features"
                    inputs.files(mainClasses).withPropertyName("mainClasses")
                    doLast {
                        val marked =
                            mainClasses.files.filter { file ->
                                DataInputStream(file.inputStream().buffered()).use { input ->
                                    input.readInt()
                                    input.readUnsignedShort() == 0xFFFF
                                }
                            }
                        if (marked.isNotEmpty()) {
                            throw GradleException(
                                "$moduleName holds ${marked.size} class file(s) compiled with preview " +
                                    "features, which load on one JDK release only and need " +
                                    "--enable-preview:\n" +
                                    marked.take(10).joinToString("\n") { "  ${it.name}" } +
                                    "\nCode that needs a preview API belongs in an opt-in add-on " +
                                    "module, behind an SPI."
                            )
                        }
                    }
                }
            tasks.named("check") { dependsOn(verifyNoPreviewClassFiles) }
        }
    }

    plugins.withId("jacoco") {
        the<JacocoPluginExtension>().toolVersion = libs.versions.jacoco.get()
    }

    // Central does not require snapshots to be signed. A disabled Sign task drops its .asc files
    // and their checksums from the publication, halving the PUTs that trip the snapshots
    // repository's 429 rate limit. Releases are still signed.
    tasks.withType<Sign>().configureEach {
        enabled = !rootProject.version.toString().endsWith("-SNAPSHOT")
    }

    // Apply Spotless configuration to all java sources in subprojects
    spotless {
        lineEndings = com.diffplug.spotless.LineEnding.UNIX
        java {
            target("src/**/*.java")
            googleJavaFormat(libs.versions.google.java.format.get()).formatJavadoc(true)
            removeUnusedImports()
            trimTrailingWhitespace()
            licenseHeaderFile(rootProject.file("config/spotless/copyright.txt"), "(package|import|public|@)")
        }
    }
}

// =============================================================================
// Custom Tasks
// =============================================================================

// mustRunAfter, unless the task has already run. A task listing such as `gradle :x:test tasks`
// configures the tasks below after others have run, and Gradle refuses to order a started task.
fun Task.mustRunAfterIfPending(vararg paths: Any) {
    if (!state.executed) mustRunAfter(*paths)
}

/**
 * Full benchmark validation task.
 *
 * Runs the complete benchmark pipeline:
 * 1. VTask and Par unit tests (hkj-core)
 * 2. JaCoCo coverage report
 * 3. JMH benchmarks
 * 4. Benchmark assertion tests
 *
 * Usage: ./gradlew benchmarkValidation
 *
 * Note: This is separate from the regular test task as it takes several minutes.
 */
tasks.register("benchmarkValidation") {
    group = "verification"
    description = "Runs full benchmark validation: tests, coverage, JMH benchmarks, and assertions"

    dependsOn(":hkj-core:test")
    dependsOn(":hkj-core:jacocoTestReport")
    dependsOn(":hkj-benchmarks:jmh")
    dependsOn(":hkj-benchmarks:test")

    // Ensure proper ordering
    tasks.getByPath(":hkj-core:jacocoTestReport").mustRunAfterIfPending(":hkj-core:test")
    tasks.getByPath(":hkj-benchmarks:jmh").mustRunAfterIfPending(":hkj-core:jacocoTestReport")
    tasks.getByPath(":hkj-benchmarks:test").mustRunAfterIfPending(":hkj-benchmarks:jmh")

    doLast {
        println("\n" + "=".repeat(70))
        println("  BENCHMARK VALIDATION COMPLETE")
        println("=".repeat(70))
        println("\nReports generated:")
        println("  - JaCoCo:     hkj-core/build/reports/jacoco/test/html/index.html")
        println("  - JMH JSON:   hkj-benchmarks/build/reports/jmh/results.json")
        println("  - JMH Human:  hkj-benchmarks/build/reports/jmh/human.txt")
        println("\nRun './gradlew :hkj-benchmarks:benchmarkSummary' for a quick results overview.")
    }
}

/**
 * British spelling check over the repository's prose, as docs/STYLE-GUIDE.md asks. CI
 * runs it too. It needs Node.js. To rewrite the spellings it reports, run the script
 * itself: node .github/scripts/british-spelling-check.cjs --fix
 *
 * Usage: ./gradlew britishSpellingCheck
 */
tasks.register<Exec>("britishSpellingCheck") {
    group = "verification"
    description = "Checks that the repository's prose uses British spelling"
    workingDir = rootProject.projectDir
    commandLine("node", ".github/scripts/british-spelling-check.cjs")
}

/**
 * Release readiness quality gate.
 *
 * Runs the release's checks from fastest to slowest, failing fast
 * on the cheapest checks first:
 *
 * 1. britishSpellingCheck — British spelling in prose (seconds)
 * 2. spotlessCheck        — code formatting, every module (seconds)
 * 3. verifyGoldenFiles    — golden files regenerated and compared with git (about a minute
 *                           once the processor is compiled)
 * 4. build                — compile + unit tests, every module but hkj-benchmarks, and the
 *                           JaCoCo limits of the modules that set them (minutes)
 * 5. jmh                  — JMH benchmarks (minutes)
 * 6. benchmark tests      — benchmark assertion tests (seconds, requires jmh)
 * 7. pitest (full)        — mutation testing with STRONGER mutators (slowest)
 *
 * CI runs steps 1 and 3 too, with the same script and task. Step 3 refuses to start while a
 * golden file has uncommitted changes, which it would overwrite, and
 * fails on a golden file git does not track. Steps 2 and 4 name every module's task by path.
 * In dependsOn, a bare task name means this root project's own task, which checks nothing;
 * only on the command line does a name select the task in every project. hkj-benchmarks is
 * left out of step 4 because its build includes the benchmark assertion tests, which read the
 * results step 5 writes; CI's build leaves those tests out, and step 5 compiles the benchmarks
 * itself. The book's own checks are separate: hkj-book/check.sh.
 *
 * Usage: ./gradlew releaseReadiness
 *
 * This is the essential quality gate before any release. All steps must pass.
 */
tasks.register("releaseReadiness") {
    group = "verification"
    description = "Release quality gate: British spelling, spotless in every module, golden files, build in every module but hkj-benchmarks, benchmarks, benchmark assertions, pitest (full profile)"

    val spelling = ":britishSpellingCheck"
    val formatChecks = subprojects.map { "${it.path}:spotlessCheck" }
    val goldenFiles = ":hkj-processor:verifyGoldenFiles"
    val builds = subprojects.filter { it.path != ":hkj-benchmarks" }.map { "${it.path}:build" }

    dependsOn(spelling)
    dependsOn(formatChecks)
    dependsOn(goldenFiles)
    dependsOn(builds)
    dependsOn(":hkj-benchmarks:jmh")
    dependsOn(":hkj-benchmarks:test")
    dependsOn("pitestFull")

    // Enforce fast-to-slow ordering. mustRunAfter orders a task but not the tasks it depends
    // on, so the rules go on every module task, not just each build: Spotless's tasks after the
    // spelling check, every other task after both, and every test after the golden files, which
    // need only compilation first. clean is exempt, since Spotless orders its own tasks after
    // it. Gradle configures this task only when it is requested or listed, so other builds keep
    // their order.
    subprojects {
        tasks.configureEach {
            when {
                name == "clean" -> Unit
                name.startsWith("spotless") -> mustRunAfterIfPending(spelling)
                else -> {
                    mustRunAfterIfPending(spelling, formatChecks)
                    if (this is Test && path != goldenFiles) mustRunAfterIfPending(goldenFiles)
                }
            }
        }
    }
    tasks.getByPath(":hkj-benchmarks:jmh").mustRunAfterIfPending(builds)
    tasks.getByPath(":hkj-benchmarks:test").mustRunAfterIfPending(":hkj-benchmarks:jmh")
    tasks.getByName("pitestFull").mustRunAfterIfPending(builds)

    doLast {
        println("\n" + "=".repeat(70))
        println("  RELEASE READINESS — ALL CHECKS PASSED")
        println("=".repeat(70))
        println("\nAll quality gates passed (fast to slow):")
        println("  1. British spelling   — prose across the repository")
        println("  2. Spotless           — code formatting, every module")
        println("  3. Golden files       — regenerated, and identical to the committed copies")
        println("  4. Build              — compile + unit tests, every module but hkj-benchmarks; JaCoCo limits where set")
        println("  5. JMH Benchmarks     — performance benchmarks")
        println("  6. Benchmark Tests    — performance assertions")
        println("  7. Pitest (full)      — mutation testing (STRONGER mutators)")
        println("\nReports:")
        println("  - JaCoCo:     hkj-core/build/reports/jacoco/test/html/index.html")
        println("  - JMH JSON:   hkj-benchmarks/build/reports/jmh/results.json")
        println("  - JMH Human:  hkj-benchmarks/build/reports/jmh/human.txt")
        println("  - Pitest:     hkj-processor/build/reports/pitest/index.html")
    }
}

tasks.register<Exec>("pitestFull") {
    group = "verification"
    description = "Run pitest with full profile (STRONGER mutators, all CPU cores)"
    workingDir = rootProject.projectDir
    commandLine(
        if (System.getProperty("os.name").lowercase().contains("windows")) "gradlew.bat" else "./gradlew",
        ":hkj-processor:pitest",
        "-Ppitest.profile=full"
    )
    // Pitest is the slowest step — run it after everything else
    mustRunAfter(":hkj-benchmarks:test")
    doFirst {
        println("\nRunning pitest with FULL profile (STRONGER mutators, all CPU cores)")
    }
}

/**
 * Snapshot version check.
 *
 * A merge to main publishes gradle.properties' snapshotVersion to the snapshots repository. After
 * a release a.b.c the usual snapshot is a.b.(c+1)-SNAPSHOT, and that passes as it is. A minor or
 * major step, a.(b+1).0-SNAPSHOT or (a+1).0.0-SNAPSHOT, is legitimate but deliberate, so this asks
 * you to confirm it, once, and records the answer as confirmedSnapshotVersion in gradle.properties
 * for you to commit. A version that is not ahead of the latest release, or that skips one, fails.
 *
 * A build that cannot ask, such as CI's, fails on an unconfirmed step instead, naming the fix.
 * Without release tags, as in a shallow clone, there is nothing to compare with and it passes.
 *
 * Usage: ./gradlew checkSnapshotVersion (check runs it, and publish.yml before a snapshot)
 */
val checkSnapshotVersion = tasks.register("checkSnapshotVersion") {
    group = "verification"
    description = "Checks snapshotVersion follows the latest release tag, asking to confirm a minor or major step"

    val userInput = serviceOf<UserInputHandler>()
    val propertiesFile = layout.projectDirectory.file("gradle.properties").asFile
    val declared = providers.gradleProperty("snapshotVersion")
    val confirmed = providers.gradleProperty("confirmedSnapshotVersion")
    val tags = providers.exec {
        commandLine("git", "tag", "--list", "v[0-9]*", "--sort=-v:refname")
        isIgnoreExitValue = true
    }.standardOutput.asText

    doLast {
        val snapshot = declared.get()
        val snapshotParts = Regex("""(\d+)\.(\d+)\.(\d+)-SNAPSHOT""").matchEntire(snapshot)
            ?: throw GradleException("snapshotVersion in gradle.properties must read a.b.c-SNAPSHOT, found '$snapshot'.")
        val latestTag = tags.get().lineSequence().map { it.trim() }
            .firstOrNull { Regex("""v\d+\.\d+\.\d+""").matches(it) }
        if (latestTag == null) {
            logger.lifecycle("checkSnapshotVersion: no release tag to compare $snapshot with")
            return@doLast
        }
        val (major, minor, patch) = latestTag.removePrefix("v").split('.').map { it.toInt() }
        val nextPatch = "$major.$minor.${patch + 1}-SNAPSHOT"
        val nextMinor = "$major.${minor + 1}.0-SNAPSHOT"
        val nextMajor = "${major + 1}.0.0-SNAPSHOT"

        fun record(key: String, value: String) {
            val lines = propertiesFile.readLines()
            val updated =
                if (lines.any { it.startsWith("$key=") }) lines.map { if (it.startsWith("$key=")) "$key=$value" else it }
                else lines.flatMap { if (it.startsWith("snapshotVersion=")) listOf(it, "$key=$value") else listOf(it) }
            propertiesFile.writeText(updated.joinToString("\n", postfix = "\n"))
        }

        val (a, b, c) = snapshotParts.destructured
        val ahead = compareValuesBy(
            Triple(a.toInt(), b.toInt(), c.toInt()), Triple(major, minor, patch),
            { it.first }, { it.second }, { it.third }) > 0
        when {
            snapshot == nextPatch ->
                logger.lifecycle("checkSnapshotVersion: $snapshot follows $latestTag")
            (snapshot == nextMinor || snapshot == nextMajor) && confirmed.orNull == snapshot ->
                logger.lifecycle("checkSnapshotVersion: $snapshot follows $latestTag, as confirmed")
            snapshot == nextMinor || snapshot == nextMajor -> {
                val step = if (snapshot == nextMinor) "minor" else "major"
                val answer = userInput.askYesNoQuestion(
                    "The latest release is $latestTag, so the usual next snapshot is $nextPatch. " +
                        "snapshotVersion is $snapshot, a $step step. Publish $snapshot from main?")
                when (answer) {
                    true -> {
                        record("confirmedSnapshotVersion", snapshot)
                        logger.lifecycle("checkSnapshotVersion: confirmed $snapshot in gradle.properties; commit it")
                    }
                    false -> throw GradleException(
                        "snapshotVersion $snapshot is not confirmed. For the next patch release, set snapshotVersion=$nextPatch in gradle.properties.")
                    null -> throw GradleException(
                        "snapshotVersion $snapshot is a $step step from $latestTag, where the usual next snapshot is $nextPatch, " +
                            "and Gradle cannot ask you to confirm it here: this build has no interactive console, as in CI, an IDE " +
                            "or a shell without a terminal. Run ./gradlew checkSnapshotVersion in a terminal and commit " +
                            "gradle.properties, or add confirmedSnapshotVersion=$snapshot to it yourself.")
                }
            }
            !ahead -> {
                val answer = userInput.askYesNoQuestion(
                    "snapshotVersion $snapshot is not ahead of the latest release $latestTag. Move it to $nextPatch?")
                if (answer == true) {
                    record("snapshotVersion", nextPatch)
                    logger.lifecycle("checkSnapshotVersion: set snapshotVersion=$nextPatch in gradle.properties; commit it")
                } else {
                    throw GradleException(
                        "snapshotVersion $snapshot is not ahead of the latest release $latestTag. Set snapshotVersion in " +
                            "gradle.properties to $nextPatch, or to $nextMinor or $nextMajor for a minor or major release.")
                }
            }
            else -> throw GradleException(
                "snapshotVersion $snapshot skips a release after $latestTag. The next snapshot is $nextPatch, " +
                    "$nextMinor or $nextMajor.")
        }
    }
}

tasks.named("check") {
    dependsOn(checkSnapshotVersion)
}
