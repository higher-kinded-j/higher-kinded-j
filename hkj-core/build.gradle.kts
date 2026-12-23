import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
    jacoco
}

dependencies {
  // API dependencies
  api(libs.jspecify)
  api(project(":hkj-api"))
  api(project(":hkj-annotations"))

  annotationProcessor(project(":hkj-processor"))

  // Testing dependencies
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)
  testImplementation(libs.assertj.core)
  testImplementation(project(":hkj-test"))
  testImplementation(libs.awaitility)
  testImplementation(libs.bundles.jqwik)
  testImplementation(libs.archunit)

  // PCollections — validates java.util.List/Set HKT compatibility (Phase 1)
  testImplementation(libs.pcollections)
}


// =============================================================================
// Nullness checking of hkj-core's own code
// =============================================================================
//
// Compiles hkj-core's sources, and the sources its annotation processor generates, once more with
// NullAway in JSpecify mode, so the nullness annotations hkj-core declares are checked against the
// code behind them. hkj-processor's nullnessTest reads the same annotations from a consumer's side;
// this reads the library's own code. compileJava still builds the classes that ship: this compile
// stops after flow analysis and writes nothing.
//
// A finding fails the build. A deliberate exception is spelled @SuppressWarnings("NullAway") on
// the narrowest declaration, with its reason in a trailing comment. IntelliJ's "NullableProblems",
// which the of and recover overrides that refuse null carry, suppresses a finding too.
//
// Error Prone and NullAway resolve on a configuration of their own, as in nullnessTest.
val nullnessChecker by configurations.creating {
  isCanBeConsumed = false
  isCanBeResolved = true
}

dependencies {
  nullnessChecker(libs.errorprone.core)
  nullnessChecker(libs.nullaway)
}

val nullnessCheck by tasks.registering(JavaCompile::class) {
  group = "verification"
  description = "Checks hkj-core's code against its nullness annotations with NullAway"
  val main = sourceSets.main.get()
  source(main.java)
  source(tasks.compileJava.flatMap { it.options.generatedSourceOutputDirectory })
  classpath = main.compileClasspath
  destinationDirectory = layout.buildDirectory.dir("nullness-check")
  // Registered by hand, a JavaCompile runs on the JVM running Gradle: this one takes the toolchain
  javaCompiler = javaToolchains.compilerFor(java.toolchain)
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
              " -XepOpt:NullAway:SuppressionNameAliases=NullableProblems"))
  // Error Prone reads jdk.compiler internals, which the compiler JVM must export
  options.isFork = true
  val exported = listOf("api", "file", "main", "model", "parser", "processing", "tree", "util")
  val opened = listOf("code", "comp")
  options.forkOptions.jvmArgs?.addAll(
      exported.map { "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" } +
          opened.map { "--add-opens=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" })
}

tasks.check {
  dependsOn(nullnessCheck)
}

tasks.javadoc {
  // Ensure annotation processing runs first so generated classes (Tuple2-12,
  // MonadicSteps2-12, FilterableSteps2-12, *PathSteps2, etc.) are available.
  dependsOn(tasks.compileJava)

  // Include both hand-written and annotation-processor-generated sources
  source = sourceSets.main.get().allJava
  val generatedSources = layout.buildDirectory.dir("generated/sources/annotationProcessor/java/main")
  source(generatedSources)

  // Add compiled classes to classpath so javadoc can resolve all symbols
  classpath = files(sourceSets.main.get().compileClasspath, sourceSets.main.get().output.classesDirs)

  exclude("org/higherkindedj/example/**")
  (options as? CoreJavadocOptions)?.addStringOption("Xdoclint:none", "-quiet")
}

// -PscopeEngine=structured runs the suite on the StructuredTaskScope engine, which needs the
// preview flag; with no property it runs on the default engine, with none.
val scopeEngine = providers.gradleProperty("scopeEngine").orNull
require(scopeEngine == null || scopeEngine == "structured") {
  "-PscopeEngine=$scopeEngine names no engine: give structured, or leave the property out"
}
val structuredEngine = scopeEngine == "structured"
val testJdk = providers.gradleProperty("testJdk").orNull
require(!structuredEngine || testJdk == null || testJdk.toIntOrNull() == 25) {
  "-PscopeEngine=structured runs on JDK 25 alone, so it cannot be combined with -PtestJdk=$testJdk"
}
if (structuredEngine) {
  dependencies { testRuntimeOnly(project(":hkj-structured-jdk25")) }
}

tasks.test {
  useJUnitPlatform()
  if (structuredEngine) {
    jvmArgs("--enable-preview")
    // EnginesTest fails a run that was meant for this engine and fell back to the default one
    systemProperty(
        "hkj.test.expectedEngine", "org.higherkindedj.structured.StructuredScopeEngine")
  }
  // NullMarkedPackageRules reads this module's sources, which are not on the test class path
  inputs
      .dir(rootProject.file("hkj-structured-jdk25/src/main/java"))
      .withPropertyName("structuredSources")
      .withPathSensitivity(PathSensitivity.RELATIVE)
  finalizedBy(tasks.jacocoTestReport)
  // Headroom for large-N stack-safety stress tests (e.g. 200,000-element traversals).
  maxHeapSize = "1g"
 // jvmArgs = listOf("--add-opens", "org.higherkindedj.hkj/org.higherkindedj.internal=ALL-UNNAMED")

  // Note: Parallel execution disabled due to:
  // - Performance test timing instability
  // - Thread-safety issues in some test fixtures (Lazy memoisation)
  // - Performance testing should be handled by hkj-benchmarks module
  // Future: May re-enable with @Execution(CONCURRENT) opt-in per test class
}

tasks.jacocoTestReport {
  dependsOn(tasks.test)

  reports {
    xml.required.set(true)
    html.required.set(true)
    csv.required.set(false)
  }

  // Include both hkj-core and hkj-api classes for coverage measurement
  val coreSourceSet = sourceSets.main.get()
  val apiProject = project(":hkj-api")

  // Combine class directories from both modules
  classDirectories.setFrom(
      files(
          // hkj-core classes (with existing exclusions)
          coreSourceSet.output.classesDirs.map { dir ->
            fileTree(dir).apply {
              exclude(
                  "**/StateTupleLenses.class", // Exclude the example package
                  "**/*Kind.class",
                  "**/*Kind\$Witness.class", // Witness inner classes (phantom type markers)
                  "**/FunctionKind.Witness.class",
                  "**/*Holder*.class"
              )
            }
          },
          // hkj-api classes (interface default methods we want to cover)
          apiProject.sourceSets.main.get().output.classesDirs.map { dir ->
            fileTree(dir).apply {
              exclude(
                  // Exclude default methods that are overridden by ALL implementations
                  // (and thus unreachable through hkj-core tests)
                  // Add entries here as identified by DefaultMethodCoverageRules
              )
            }
          }
      )
  )

  // Combine source directories from both modules for accurate source linking
  sourceDirectories.setFrom(
      files(
          coreSourceSet.allSource.srcDirs,
          apiProject.sourceSets.main.get().allSource.srcDirs
      )
  )
}



// Central configuration for publishing. This is inherited by all submodules
// that apply the 'com.vanniktech.maven.publish' plugin.
mavenPublishing {
  publishToMavenCentral()
  signAllPublications()
  configure(JavaLibrary(
    // - `JavadocJar.Javadoc()` to publish standard javadocs
    javadocJar = JavadocJar.Javadoc(),
    // whether to publish a sources jar
    sourcesJar = SourcesJar.Sources(),
  ))

  coordinates(
    groupId = project.group.toString(),
    artifactId = "hkj-core",
    version = project.version.toString()
  )

  // POM details are defined once and inherited by all published submodules.
  pom {
    name.set("Higher-Kinded-J Core")
    description.set("Core Higher-Kinded-J implementations: higher-kinded type simulations, monads and type classes, the Effect Path API, optics for Java, and the runtime behind compile-time DTO mapping (ValidatedPrism, StandardCodecs, FieldError, Edits).")
    url.set("https://github.com/higher-kinded-j/higher-kinded-j")

    licenses {
      license {
        name.set("The MIT License")
        url.set("https://opensource.org/licenses/MIT")
      }
    }
    developers {
      developer {
        id.set("higher-kinded-j")
        name.set("Magnus Smith")
        email.set("simulation-hkt@gmail.com")
      }
    }
    scm {
      connection.set("scm:git:git://github.com/higher-kinded-j/higher-kinded-j.git")
      developerConnection.set("scm:git:ssh://github.com/higher-kinded-j/higher-kinded-j.git")
      url.set("https://github.com/higher-kinded-j/higher-kinded-j")
    }
    inceptionYear.set("2025")
    organization {
      name.set("The Higher-Kinded-J Team")
      url.set("https://github.com/higher-kinded-j")
    }
    issueManagement {
      system.set("GitHub")
      url.set("https://github.com/higher-kinded-j/higher-kinded-j/issues")
    }
  }

}




