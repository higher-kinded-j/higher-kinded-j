plugins {
  `java-library`
  alias(libs.plugins.jmh)
}

dependencies {
  // Depend on core module for benchmarking
  implementation(project(":hkj-core"))
  implementation(project(":hkj-api"))

  // JMH dependencies are provided by the plugin
  jmhImplementation(libs.jmh.core)
  jmhAnnotationProcessor(libs.jmh.generator.annprocess)

  // Optional: Java Object Layout for allocation analysis
  jmhImplementation(libs.jol.core)

  // PCollections — for HKT compatibility benchmarks
  jmhImplementation(libs.pcollections)

  // Mapping benchmarks: the generated mapper against MapStruct, with and without Bean Validation
  jmhAnnotationProcessor(project(":hkj-processor-plugins"))
  jmhImplementation(libs.mapstruct)
  jmhAnnotationProcessor(libs.mapstruct.processor)
  jmhImplementation(libs.hibernate.validator)

  // Test dependencies for benchmark assertions
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.assertj.core)
  testImplementation(libs.gson)
  testRuntimeOnly(libs.junit.platform.launcher)
}

// Enable preview features for JMH compilation (required for VTask benchmarks)
tasks.named<JavaCompile>("compileJmhJava") {
  options.compilerArgs.addAll(listOf("--enable-preview"))
}

// Enable preview features for JMH bytecode generator (runs as separate JVM process)
tasks.named("jmhRunBytecodeGenerator") {
  (this as me.champeau.jmh.JmhBytecodeGeneratorTask).jvmArgs.add("--enable-preview")
}

// Enable preview features for JMH annotation processing
tasks.named<JavaCompile>("jmhCompileGeneratedClasses") {
  options.compilerArgs.addAll(listOf("--enable-preview"))
}

// The benchmark assertion tests read the results of the last jmh run, and a run with -Pincludes
// writes only part of the suite there. So they run only when asked for: by path, as
// :hkj-benchmarks:test, or through benchmarkValidation or releaseReadiness, which run the whole
// suite first. Any other build leaves them out, whatever the results file holds; asked for with
// no results, they fail and say to run jmh first
val benchmarkAssertionsAskedFor =
  gradle.startParameter.taskNames.any {
    it.removePrefix(":") in setOf("hkj-benchmarks:test", "benchmarkValidation", "releaseReadiness")
  }

// Enable JUnit 6 for test discovery
tasks.test {
  useJUnitPlatform()
  onlyIf("the benchmark assertions are asked for") { benchmarkAssertionsAskedFor }
  // The results are what the tests check, so new results run them again rather than leaving
  // the task up to date
  inputs
    .files(layout.buildDirectory.file("reports/jmh/results.json"))
    .withPropertyName("jmhResults")
    .withPathSensitivity(PathSensitivity.NONE)
}

// Compile the benchmarks, and the harness JMH generates for them, in every build, so a change
// that breaks one fails the build that made it. JMH's annotation processor runs in that compile
// and refuses a benchmark javac alone accepts, such as a @Benchmark method that is not public.
// Running them stays the jmh task's job
tasks.named("check") { dependsOn("jmhCompileGeneratedClasses") }

// A -P property's text, or null when it is not given. A blank value is refused, since it would
// quietly fall back to the default
fun textProperty(name: String): String? =
  project.findProperty(name)?.toString()?.also {
    if (it.isBlank()) throw GradleException("-P$name needs a value")
  }

// A whole-number -P property, or the default when it is not given
fun intProperty(name: String, default: Int): Int =
  textProperty(name)?.let {
    it.toIntOrNull() ?: throw GradleException("-P$name must be a whole number, got: $it")
  } ?: default

// A comma-separated -P property's values, or null when it is not given. A property that gives no
// values, such as -Pjmh.profilers=",", is refused
fun valuesProperty(name: String): List<String>? =
  textProperty(name)?.let { text ->
    text.split(',').map(String::trim).filter(String::isNotEmpty).ifEmpty {
      throw GradleException("-P$name needs at least one value, got: $text")
    }
  }

// The cold-start benchmarks time each method's first call in a fresh JVM, from their own
// annotations. The jmh task's warm-up, iteration and fork settings would override those, and JMH
// cannot apply settings to some benchmarks only, so the jmh task leaves them out and jmhColdStart
// runs them on their own
val coldStartBenchmarks = "\\.ColdStartBenchmark\\."

// -Pjmh.benchmarkParameters.<name>=<values> sets a @Param, for both tasks
val parameterPrefix = "jmh.benchmarkParameters."

// The forks' JVM arguments, for both tasks: preview features for VTask, and a fixed heap
val forkJvmArgs = listOf("-Xms512M", "-Xmx512M", "--enable-preview")

jmh {
  // The plugin brings its own JMH for the bytecode generator; use the catalogue's, so the
  // generator and jmh-core cannot resolve at different versions
  jmhVersion = libs.versions.jmh.asProvider()

  textProperty("includes")?.let { includes.set(listOf(it)) }
  excludes.add(coldStartBenchmarks)

  // Optimised for fast feedback (~1 minute total). For a rigorous run, pass
  // -Pjmh.iterations=5 -Pjmh.warmupIterations=3 -Pjmh.fork=2, and -Pjmh.timeOnIteration and
  // -Pjmh.warmup to lengthen each iteration, such as -Pjmh.timeOnIteration=1s
  iterations = intProperty("jmh.iterations", 1)
  warmupIterations = intProperty("jmh.warmupIterations", 1)
  fork = intProperty("jmh.fork", 1)
  timeOnIteration = textProperty("jmh.timeOnIteration") ?: "200ms"
  warmup = textProperty("jmh.warmup") ?: "200ms"

  // -Pjmh.profilers=gc, or a comma-separated list such as gc,stack, adds JMH profilers
  valuesProperty("jmh.profilers")?.let { profilers.set(it) }

  jvmArgs = forkJvmArgs

  // Output format
  resultFormat = "JSON"

  // Results file
  resultsFile = project.file("${project.layout.buildDirectory.get()}/reports/jmh/results.json")

  // Human-readable output
  humanOutputFile = project.file("${project.layout.buildDirectory.get()}/reports/jmh/human.txt")

  // Fail on error
  failOnError = true

  // Configure benchmark parameters based on project property
  // Usage: ./gradlew :hkj-benchmarks:jmh -PbenchmarkMode=long
  val benchmarkMode = findProperty("benchmarkMode")?.toString() ?: "short"
  if (benchmarkMode == "long") {
    benchmarkParameters.put("chainDepth", project.objects.listProperty<String>().value(listOf("10000")))
    benchmarkParameters.put("recursionDepth", project.objects.listProperty<String>().value(listOf("10000")))
  }
  // Short mode uses default @Param values (chainDepth=50, recursionDepth=100)

  // -Pjmh.benchmarkParameters.<name>=<values> sets a @Param, such as
  // -Pjmh.benchmarkParameters.chainDepth=1000, or 100,1000 for both; it wins over benchmarkMode
  project.properties
    .keys
    .filter { it.startsWith(parameterPrefix) }
    .forEach { key ->
      benchmarkParameters.put(
        key.removePrefix(parameterPrefix),
        project.objects.listProperty<String>().value(valuesProperty(key)))
    }
}

tasks {
  // Coerce a JMH JSON metric value to Double. JMH writes the literal string
  // "NaN" / "Infinity" (instead of a JSON number) when a benchmark produced
  // no usable measurement, which would otherwise crash a `value as Number` cast.
  val asDouble = { v: Any? ->
    when (v) {
      is Number -> v.toDouble()
      is String -> v.toDoubleOrNull() ?: Double.NaN
      else -> Double.NaN
    }
  }

  // Short benchmarks for quick local feedback (default depths)
  register("shortBenchmark") {
    group = "benchmark"
    description = "Run benchmarks with small chain/recursion depths for quick feedback"
    dependsOn("jmh")
    doFirst {
      println("Running SHORT benchmarks (chainDepth=50, recursionDepth=100)")
      println("Results will be in: build/reports/jmh/")
    }
  }

  // Long benchmarks for thorough stack-safety validation
  // Usage: ./gradlew :hkj-benchmarks:longBenchmark
  register<Exec>("longBenchmark") {
    group = "benchmark"
    description = "Run benchmarks with large chain/recursion depths for stress testing"
    workingDir = rootProject.projectDir
    commandLine(
      if (System.getProperty("os.name").lowercase().contains("windows")) "gradlew.bat" else "./gradlew",
      ":hkj-benchmarks:jmh",
      "-PbenchmarkMode=long"
    )
    doFirst {
      println("Running LONG benchmarks (chainDepth=10000, recursionDepth=10000)")
      println("This will take longer but provides thorough stack-safety validation")
      println("Results will be in: build/reports/jmh/")
    }
  }

  // Usage: ./gradlew :hkj-benchmarks:jmhColdStart. It takes -Pincludes, which still selects
  // cold-start benchmarks only, -Pjmh.fork of at least 1, -Pjmh.benchmarkParameters.<name> and
  // -Pjmh.profilers.
  // The warm-up and iteration settings would leave nothing cold, so it takes neither. The results
  // go to their own file, so the results the benchmark assertions read stay as the last jmh run
  // left them
  register<JavaExec>("jmhColdStart") {
    group = "benchmark"
    description = "Run the cold-start benchmarks, which time each method's first call in a fresh JVM"
    val results = layout.buildDirectory.file("reports/jmh/cold-start.json")
    classpath(named<Jar>("jmhJar").flatMap { it.archiveFile })
    mainClass = "org.openjdk.jmh.Main"
    jvmArgs("--enable-preview")
    args(
      textProperty("includes") ?: coldStartBenchmarks,
      // Leave out every benchmark outside the cold-start class, whatever -Pincludes selects
      "-e", "^(?!.*$coldStartBenchmarks)",
      "-jvmArgs", forkJvmArgs.joinToString(" "),
      "-foe", "true",
      "-rf", "json",
      "-rff", results.get().asFile.path
    )
    // Without -Pjmh.fork, the class's @Fork applies
    val forks = textProperty("jmh.fork")?.let { intProperty("jmh.fork", 0) }
    forks?.let { args("-f", it) }
    project.properties.keys.filter { it.startsWith(parameterPrefix) }.forEach { key ->
      args("-p", "${key.removePrefix(parameterPrefix)}=${valuesProperty(key)!!.joinToString(",")}")
    }
    valuesProperty("jmh.profilers")?.forEach { args("-prof", it) }
    outputs.file(results)
    // A benchmark run measures the machine as it is now, so it is never up to date
    outputs.upToDateWhen { false }
    doFirst {
      // One fork gives one cold sample. With -f 0, JMH would run every case in this one JVM, each
      // after the ones before it had loaded the classes. Refused here rather than while configuring,
      // since -Pjmh.fork=0 is the jmh task's to take
      if (forks != null && forks < 1) {
        throw GradleException(
          "-Pjmh.fork must be at least 1 for jmhColdStart, since each fork gives one cold sample, " +
            "got: $forks")
      }
      results.get().asFile.parentFile.mkdirs()
    }
  }

  // A pattern that names the cold-start benchmarks is refused with a pointer to jmhColdStart,
  // since the jmh task leaves them out: alone, it would fail with JMH's "Miss-spelled regexp?", and
  // beside other benchmarks it would quietly drop them
  val includesPattern = textProperty("includes")
  named("jmh") {
    doFirst {
      if (includesPattern?.contains("ColdStart") == true) {
        throw GradleException(
          "The cold-start benchmarks run with :hkj-benchmarks:jmhColdStart, since the jmh " +
            "task's warm-up would leave nothing cold to measure")
      }
    }
  }

  // Create a task to run benchmarks and show formatted results
  register("benchmarkReport") {
    dependsOn("jmh")
    doLast {
      val resultsFile = file("${layout.buildDirectory.get()}/reports/jmh/results.json")

      if (resultsFile.exists()) {
        @Suppress("UNCHECKED_CAST")
        val results = groovy.json.JsonSlurper().parse(resultsFile) as List<Map<String, Any>>

        println("\n${"=".repeat(90)}")
        println("  JMH BENCHMARK RESULTS")
        println("${"=".repeat(90)}\n")

        // Group by benchmark class
        val grouped = results.groupBy { result ->
          val benchmark = result["benchmark"] as String
          benchmark.substringBeforeLast(".")
        }

        grouped.forEach { (className, benchmarks) ->
          val shortName = className.substringAfterLast(".")
          println("┌${"─".repeat(88)}┐")
          println("│ %-86s │".format(shortName))
          println("├${"─".repeat(44)}┬${"─".repeat(21)}┬${"─".repeat(20)}┤")
          println("│ %-42s │ %19s │ %18s │".format("Benchmark", "Score", "Error (±)"))
          println("├${"─".repeat(44)}┼${"─".repeat(21)}┼${"─".repeat(20)}┤")

          benchmarks.sortedBy { it["benchmark"] as String }.forEach { result ->
            val benchmark = (result["benchmark"] as String).substringAfterLast(".")
            @Suppress("UNCHECKED_CAST")
            val primaryMetric = result["primaryMetric"] as Map<String, Any>
            val score = asDouble(primaryMetric["score"])
            val scoreError = asDouble(primaryMetric["scoreError"])
            val scoreUnit = primaryMetric["scoreUnit"] as String

            val formattedScore = when {
              score.isNaN() -> "NaN"
              score >= 1_000_000 -> "%.2f M".format(score / 1_000_000)
              score >= 1_000 -> "%.2f K".format(score / 1_000)
              else -> "%.2f".format(score)
            }

            val formattedError = when {
              scoreError.isNaN() -> "NaN"
              scoreError >= 1_000_000 -> "%.2f M".format(scoreError / 1_000_000)
              scoreError >= 1_000 -> "%.2f K".format(scoreError / 1_000)
              else -> "%.2f".format(scoreError)
            }

            val unit = scoreUnit.replace("ops/", "/")
            println("│ %-42s │ %15s %3s │ %14s %3s │".format(
              benchmark.take(42),
              formattedScore,
              unit,
              formattedError,
              unit
            ))
          }
          println("└${"─".repeat(44)}┴${"─".repeat(21)}┴${"─".repeat(20)}┘")
          println()
        }

        println("Mode: Throughput (higher is better)")
        println("JSON results: ${resultsFile.absolutePath}")
      } else {
        println("No results found. Run './gradlew :hkj-benchmarks:jmh' first.")
      }
    }
  }

  // Quick summary task (doesn't re-run benchmarks)
  register("benchmarkSummary") {
    doLast {
      val resultsFile = file("${layout.buildDirectory.get()}/reports/jmh/results.json")

      if (resultsFile.exists()) {
        @Suppress("UNCHECKED_CAST")
        val results = groovy.json.JsonSlurper().parse(resultsFile) as List<Map<String, Any>>

        println("\n=== Benchmark Summary ===\n")
        println("%-50s %15s".format("Benchmark", "ops/μs"))
        println("-".repeat(67))

        results.sortedByDescending {
          @Suppress("UNCHECKED_CAST")
          asDouble((it["primaryMetric"] as Map<String, Any>)["score"]).let {
            if (it.isNaN()) Double.NEGATIVE_INFINITY else it
          }
        }.forEach { result ->
          val benchmark = (result["benchmark"] as String)
            .removePrefix("org.higherkindedj.benchmarks.")
          @Suppress("UNCHECKED_CAST")
          val score = asDouble((result["primaryMetric"] as Map<String, Any>)["score"])

          val formattedScore = when {
            score.isNaN() -> "NaN"
            score >= 1_000_000 -> "%,.0f M".format(score / 1_000_000)
            score >= 1_000 -> "%,.0f K".format(score / 1_000)
            else -> "%,.2f".format(score)
          }
          println("%-50s %15s".format(benchmark.take(50), formattedScore))
        }
      } else {
        println("No results found. Run './gradlew :hkj-benchmarks:jmh' first.")
      }
    }
  }
}
