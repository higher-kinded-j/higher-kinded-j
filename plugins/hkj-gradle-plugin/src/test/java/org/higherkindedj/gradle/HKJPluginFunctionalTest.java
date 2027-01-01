// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("HKJPlugin functional tests")
class HKJPluginFunctionalTest {

  @TempDir Path testProjectDir;

  @BeforeEach
  void setUp() throws IOException {
    // Create settings.gradle
    Files.writeString(
        testProjectDir.resolve("settings.gradle"), "rootProject.name = 'test-project'\n");
  }

  private void writeBuildFile(String content) throws IOException {
    Files.writeString(testProjectDir.resolve("build.gradle"), content);
  }

  private GradleRunner runner(String... args) {
    return GradleRunner.create()
        .withProjectDir(testProjectDir.toFile())
        .withPluginClasspath()
        .withArguments(args)
        .forwardOutput();
  }

  private BuildResult buildWithConfigurationCache(String... tasks) {
    List<String> args = new ArrayList<>(List.of(tasks));
    args.add("--configuration-cache");
    return runner(args.toArray(String[]::new)).build();
  }

  /**
   * Writes empty but valid jars standing in for the published HKJ {@code artifacts} at 0.3.0, in
   * {@code libs}. Storing a configuration cache entry resolves compileJava's classpaths, and javac
   * can open them, so a task depending on them compiles too.
   */
  private void writeEmptyJars(String... artifacts) throws IOException {
    Path libs = Files.createDirectories(testProjectDir.resolve("libs"));
    for (String artifact : artifacts) {
      new JarOutputStream(Files.newOutputStream(libs.resolve(artifact + "-0.3.0.jar"))).close();
    }
  }

  private static final String ISOLATED_PROJECTS = "-Dorg.gradle.unsafe.isolated-projects=true";

  /** Fails a build that uses a deprecated Gradle feature. */
  private static final String WARNINGS_FAIL = "--warning-mode=fail";

  /**
   * Writes a build whose root applies no plugin, as in most multi-project builds, and whose {@code
   * modules} each apply it, with {@code hkj} in their {@code hkj} block.
   */
  private void writeModules(String hkj, String... modules) throws IOException {
    Files.writeString(
        testProjectDir.resolve("settings.gradle"),
        "rootProject.name = 'test-project'\ninclude "
            + String.join(", ", Stream.of(modules).map(m -> "'" + m + "'").toList())
            + "\n");
    for (String module : modules) {
      Files.writeString(
          Files.createDirectories(testProjectDir.resolve(module)).resolve("build.gradle"),
          """
          plugins {
              id 'java'
              id 'io.github.higher-kinded-j.hkj'
          }

          hkj {
              version = '0.3.0'
              %s
          }

          repositories {
              flatDir { dirs '../libs' }
          }
          """
              .formatted(hkj));
    }
    writeEmptyJars("hkj-core", "hkj-processor-plugins", "hkj-checker");
  }

  /** The outcomes of the tasks at {@code paths}, each of which the build must have run. */
  private static List<TaskOutcome> outcomes(BuildResult result, String... paths) {
    return Stream.of(paths)
        .map(
            path -> {
              BuildTask task = result.task(path);
              assertThat(task).as("task %s", path).isNotNull();
              return task.getOutcome();
            })
        .toList();
  }

  /** The skills directory at the root of the test build, as the plugin names it. */
  private Path rootSkills() throws IOException {
    return testProjectDir.toRealPath().resolve(".claude").resolve("skills");
  }

  private static void deleteRecursively(Path dir) throws IOException {
    try (Stream<Path> paths = Files.walk(dir)) {
      for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(path);
      }
    }
  }

  /**
   * Writes a project with one documented class, whose HKJ dependencies resolve to empty jars, so
   * that it compiles and documents without the published artifacts. The checker stays off, since it
   * needs the real hkj-checker jar. {@code extra} is appended to the build file.
   */
  private void writeDocumentedProject(String extra) throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            preview = true
            checks {
                pathTypeMismatch = false
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """
            + extra);
    writeEmptyJars("hkj-core", "hkj-processor-plugins", "hkj-structured-jdk25");
    Path srcDir = Files.createDirectories(testProjectDir.resolve("src/main/java/test"));
    Files.writeString(
        srcDir.resolve("App.java"),
        """
        package test;

        /** An application. */
        public class App {}
        """);
  }

  /**
   * Writes the jars the {@code libs} repository serves at 0.3.0. The hkj-checker jar holds a
   * stand-in javac plugin, also named HKJChecker and compiled in {@code workDir}, that prints the
   * options javac gives it. javac answers one request for a plugin and reports any other as not
   * found, as it does for the real checker, so a compile task that hands it two different checker
   * arguments fails. hkj-core and hkj-processor-plugins are empty.
   */
  private void writeStandInChecker(Path workDir) throws IOException {
    Path source = workDir.resolve("standin/HKJChecker.java");
    Files.createDirectories(source.getParent());
    Files.writeString(
        source,
        """
        package standin;

        import com.sun.source.util.JavacTask;
        import com.sun.source.util.Plugin;
        import java.util.List;

        public class HKJChecker implements Plugin {
          @Override
          public String getName() {
            return "HKJChecker";
          }

          @Override
          public void init(JavacTask task, String... args) {
            System.out.println("HKJChecker options: " + List.of(args));
          }
        }
        """);
    Path classes = workDir.resolve("classes");
    int exit =
        ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-d", classes.toString(), source.toString());
    assertThat(exit).as("javac exit code for the stand-in checker").isZero();

    Path libs = Files.createDirectories(testProjectDir.resolve("libs"));
    try (JarOutputStream jar =
        new JarOutputStream(Files.newOutputStream(libs.resolve("hkj-checker-0.3.0.jar")))) {
      jar.putNextEntry(new JarEntry("standin/HKJChecker.class"));
      jar.write(Files.readAllBytes(classes.resolve("standin/HKJChecker.class")));
      jar.putNextEntry(new JarEntry("META-INF/services/com.sun.source.util.Plugin"));
      jar.write("standin.HKJChecker\n".getBytes(UTF_8));
    }
    writeEmptyJars("hkj-core", "hkj-processor-plugins");
  }

  /**
   * Writes one class into the source set {@code sourceSet}, so that its compile task runs javac.
   */
  private void writeSource(String sourceSet) throws IOException {
    Path dir = Files.createDirectories(testProjectDir.resolve("src/" + sourceSet + "/java/test"));
    String name = capitalised(sourceSet);
    Files.writeString(
        dir.resolve(name + ".java"),
        """
        package test;

        public class %s {}
        """
            .formatted(name));
  }

  /**
   * The places a build can add its own checker argument, each on a source set of that name: in the
   * script body, after the plugin configures the task, as the task runs, and through an argument
   * provider.
   */
  private static final List<String> CHECKER_ARG_PLACES =
      List.of(
          "configureEach", "named", "afterEvaluate", "projectsEvaluated", "doFirst", "provider");

  /** The compile task of the source set {@code sourceSet}. */
  private static String compileTask(String sourceSet) {
    return sourceSet.equals("main") ? "compileJava" : "compile" + capitalised(sourceSet) + "Java";
  }

  /** {@code args}, followed by the argument that fails a build using a deprecated feature. */
  private static String[] withWarningsFailing(String... args) {
    return Stream.concat(Stream.of(args), Stream.of(WARNINGS_FAIL)).toArray(String[]::new);
  }

  private static String capitalised(String name) {
    return Character.toUpperCase(name.charAt(0)) + name.substring(1);
  }

  /** The options file Gradle wrote for the Javadoc task {@code taskName}. */
  private String javadocOptions(String taskName) throws IOException {
    return Files.readString(testProjectDir.resolve("build/tmp/" + taskName + "/javadoc.options"));
  }

  @Test
  @DisplayName("build succeeds with default configuration")
  void build_succeeds_withDefaultConfiguration() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        repositories {
            mavenCentral()
        }
        """);

    // Create a minimal Java source file
    Path srcDir = testProjectDir.resolve("src/main/java/test");
    Files.createDirectories(srcDir);
    Files.writeString(
        srcDir.resolve("App.java"),
        """
        package test;
        public class App {}
        """);

    // We only test that the plugin applies without error and tasks are configured.
    // Actual compilation would require published HKJ artifacts on the classpath.
    BuildResult result = runner("tasks", "--all").build();
    assertThat(result.getOutput()).contains("hkjDiagnostics");
  }

  @Test
  @DisplayName("diagnostics task prints configuration")
  void diagnostics_task_printsConfiguration() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        version = '1.0.0'

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("HKJ Configuration:");
    assertThat(output).contains("Version:            0.3.0");
    assertThat(output).contains("Preview features:   disabled");
    assertThat(output).contains("Scope engine:       built in (the default)");
    assertThat(output).doesNotContain("hkj-structured-jdk25:");
    assertThat(output).contains("Spring integration: disabled");
    assertThat(output).contains("Test assertions:    disabled");
    assertThat(output).doesNotContain("hkj-test:");
    assertThat(output).contains("Checker: enabled");
    assertThat(output).contains("hkj-core:0.3.0");
    assertThat(output).contains("hkj-processor-plugins:0.3.0");
    assertThat(output).contains("hkj-checker:0.3.0");
    assertThat(output).contains("-parameters");
    assertThat(output).contains("-implicit:class");
    assertThat(output).doesNotContain("--enable-preview");
    assertThat(output).contains("-Xplugin:HKJChecker");
    // Regression: both annotation processor classpaths must be reported so users
    // can see that compileTestJava has the checker/processor available too.
    assertThat(output)
        .contains("testAnnotationProcessor: io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
    assertThat(output)
        .contains("testAnnotationProcessor: io.github.higher-kinded-j:hkj-checker:0.3.0");
  }

  @Test
  @DisplayName("diagnostics task reflects preview turned on")
  void diagnostics_task_reflectsPreviewOn() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            preview = true
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Preview features:   enabled");
    assertThat(output)
        .contains("Scope engine:       StructuredTaskScope (hkj-structured-jdk25, JDK 25 only)");
    assertThat(output).contains("io.github.higher-kinded-j:hkj-structured-jdk25:0.3.0");
    assertThat(output).contains("--enable-preview");
  }

  @Test
  @DisplayName("diagnostics task reflects spring enabled")
  void diagnostics_task_reflectsSpringEnabled() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            spring = true
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Spring integration: enabled");
    assertThat(output).contains("hkj-spring-boot-starter:0.3.0");
    assertThat(output).contains("hkj-spring-boot-client-processor:0.3.0");
  }

  @Test
  @DisplayName("diagnostics task reflects test assertions enabled")
  void diagnostics_task_reflectsTestAssertionsEnabled() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            testAssertions = true
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Test assertions:    enabled");
    assertThat(output)
        .containsPattern("testImplementation: +io\\.github\\.higher-kinded-j:hkj-test:0\\.3\\.0");
  }

  @Test
  @DisplayName("custom version overrides default")
  void customVersion_overridesDefault() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.2.2'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Version:            0.2.2");
    assertThat(output).contains("hkj-core:0.2.2");
  }

  @Test
  @DisplayName("checks closure DSL disables path type mismatch")
  void checks_closure_disablesPathTypeMismatch() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                pathTypeMismatch = false
            }
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Checker: disabled");
    assertThat(output).doesNotContain("hkj-checker");
    assertThat(output).doesNotContain("-Xplugin:HKJChecker");
    // hkj-processor-plugins is always registered on both configurations, even when
    // the checker is disabled.
    assertThat(output)
        .contains("testAnnotationProcessor: io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
  }

  @Test
  @DisplayName(
      "javac gets the build's own checker argument wherever the build adds it, with or without the"
          + " configuration cache")
  void checkerArgAddedAnywhere_isTheOnlyCheckerArg(@TempDir Path standIn) throws IOException {
    // The GStrings are as a Groovy build writes them, and as a Groovy provider returns them
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            flatDir { dirs 'libs' }
        }

        %s.each { sourceSets.create(it) }

        def checker = { String place -> "-Xplugin:HKJChecker severity=warn added=${place}" }

        tasks.withType(JavaCompile).configureEach {
            if (name == 'compileConfigureEachJava') {
                options.compilerArgs << checker('configureEach')
            }
        }
        tasks.named('compileNamedJava') {
            options.compilerArgs << checker('named')
        }
        afterEvaluate {
            tasks.named('compileAfterEvaluateJava') {
                options.compilerArgs << checker('afterEvaluate')
            }
        }
        gradle.projectsEvaluated {
            tasks.named('compileProjectsEvaluatedJava') {
                options.compilerArgs << checker('projectsEvaluated')
            }
        }
        tasks.named('compileDoFirstJava') {
            doFirst { JavaCompile task ->
                task.options.compilerArgs << '-Xplugin:HKJChecker severity=warn added=doFirst'
            }
        }

        class CheckerOptions implements CommandLineArgumentProvider {
            @Input String place

            Iterable<String> asArguments() {
                ["-Xplugin:HKJChecker severity=warn added=${place}"]
            }
        }
        tasks.named('compileProviderJava') {
            options.compilerArgumentProviders << new CheckerOptions(place: 'provider')
        }
        """
            .formatted(
                CHECKER_ARG_PLACES.stream()
                    .map(place -> "'" + place + "'")
                    .collect(Collectors.joining(", ", "[", "]"))));
    writeStandInChecker(standIn);
    List<String> tasks = new ArrayList<>(List.of("clean"));
    for (String sourceSet :
        Stream.concat(Stream.of("main"), CHECKER_ARG_PLACES.stream()).toList()) {
      writeSource(sourceSet);
      tasks.add(compileTask(sourceSet));
    }
    String[] args = tasks.toArray(String[]::new);

    // A plain build, then one that stores a configuration cache entry and one that reuses it
    String plain = runner(withWarningsFailing(args)).build().getOutput();
    String stored = buildWithConfigurationCache(withWarningsFailing(args)).getOutput();
    String reused = buildWithConfigurationCache(withWarningsFailing(args)).getOutput();

    assertThat(stored).contains("Configuration cache entry stored.");
    assertThat(reused).contains("Reusing configuration cache.");
    for (String output : List.of(plain, stored, reused)) {
      // compileJava gets the plugin's own argument, and each other task only the build's
      assertThat(output).contains("HKJChecker options: []");
      for (String place : CHECKER_ARG_PLACES) {
        assertThat(output).contains("HKJChecker options: [severity=warn, added=" + place + "]");
      }
    }
  }

  @Test
  @DisplayName("javadoc runs with preview features on")
  void javadoc_runsWithPreviewFeatures() throws IOException {
    writeDocumentedProject("");

    BuildResult result = runner("javadoc").build();

    assertThat(result.task(":javadoc").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(testProjectDir.resolve("build/docs/javadoc/test/App.html")).isRegularFile();
    assertThat(javadocOptions("javadoc"))
        .contains("--enable-preview")
        .contains("--release '" + Runtime.version().feature() + "'");
  }

  @Test
  @DisplayName("a build with preview on stores a configuration cache entry and reuses it")
  void previewBuild_runsWithConfigurationCache() throws IOException {
    writeDocumentedProject("");

    BuildResult stored = buildWithConfigurationCache("javadoc");
    BuildResult reused = buildWithConfigurationCache("javadoc");

    assertThat(stored.getOutput()).contains("Configuration cache entry stored");
    assertThat(reused.getOutput()).contains("Configuration cache entry reused");
    // The JDK check the plugin adds to the compile task does not put it out of date
    assertThat(reused.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
  }

  @Test
  @DisplayName("tests run with preview on from a stored configuration cache entry")
  void previewTests_runWithConfigurationCache() throws IOException {
    // JUnit from this test's own classpath, as the build has no repository to fetch it from
    String junit =
        Stream.of(System.getProperty("java.class.path").split(File.pathSeparator))
            .map(Path::of)
            .filter(jar -> jar.getFileName().toString().matches("(junit|opentest4j|apiguardian).*"))
            .map(jar -> "'" + jar.toUri() + "'")
            .collect(Collectors.joining(", "));
    writeDocumentedProject(
        """

        dependencies {
            testImplementation files(%s)
        }

        tasks.named('test') {
            useJUnitPlatform()
        }
        """
            .formatted(junit));
    Files.writeString(
        Files.createDirectories(testProjectDir.resolve("src/test/java/test"))
            .resolve("AppTest.java"),
        """
        package test;

        class AppTest {
          @org.junit.jupiter.api.Test
          void runs() {}
        }
        """);

    // Cleaned first, so that both builds run the JDK checks the plugin adds to the tasks
    BuildResult stored = buildWithConfigurationCache("clean", "test");
    BuildResult reused = buildWithConfigurationCache("clean", "test");

    assertThat(stored.getOutput()).contains("Configuration cache entry stored");
    assertThat(reused.getOutput()).contains("Configuration cache entry reused");
    assertThat(outcomes(reused, ":compileJava", ":compileTestJava", ":test"))
        .containsOnly(TaskOutcome.SUCCESS);
  }

  @Test
  @DisplayName(
      "diagnostics names the StructuredTaskScope engine for a module the build adds itself")
  void diagnostics_task_seesAModuleAddedByHand() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }

        dependencies {
            runtimeOnly 'io.github.higher-kinded-j:hkj-structured-jdk25:0.3.0'
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();

    assertThat(output).contains("Preview features:   disabled");
    assertThat(output)
        .contains("Scope engine:       StructuredTaskScope (hkj-structured-jdk25, JDK 25 only)");
  }

  @Test
  @DisplayName("javadoc runs with preview features on and a toolchain")
  void javadoc_runsWithPreviewFeaturesAndToolchain() throws IOException {
    writeDocumentedProject(
        """

        java {
            toolchain {
                languageVersion = JavaLanguageVersion.of(JavaVersion.current().majorVersion)
            }
        }
        """);

    BuildResult result = runner("javadoc").build();

    assertThat(result.task(":javadoc").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(testProjectDir.resolve("build/docs/javadoc/test/App.html")).isRegularFile();
  }

  @Test
  @DisplayName("Javadoc tasks run beside the build's own -source, --release or tool, however set")
  void javadoc_runsBesideTheBuildsOwnSettings() throws IOException {
    writeDocumentedProject(
        """

        def documented = { Javadoc task, String dir ->
            task.source = sourceSets.main.allJava
            task.classpath = sourceSets.main.compileClasspath + sourceSets.main.output
            task.destinationDir = layout.buildDirectory.dir(dir).get().asFile
        }
        tasks.register('javadocWithSource', Javadoc) {
            documented(it, 'withSource')
        }
        tasks.register('javadocWithRelease', Javadoc) {
            documented(it, 'withRelease')
            options.addStringOption('-release', JavaVersion.current().majorVersion)
        }
        tasks.register('javadocWithSourceOption', Javadoc) {
            documented(it, 'withSourceOption')
            options.addStringOption('source', JavaVersion.current().majorVersion)
        }
        afterEvaluate {
            tasks.named('javadocWithSource', Javadoc) {
                options.source = JavaVersion.current().majorVersion
            }
            tasks.named('javadoc', Javadoc) {
                javadocTool = javaToolchains.javadocToolFor {
                    languageVersion = JavaLanguageVersion.of(JavaVersion.current().majorVersion)
                }
            }
        }
        """);

    // The afterEvaluate settings land after the plugin configures the tasks. javadoc refuses
    // -source beside --release, and Gradle locks a javadoc tool once it has been read.
    BuildResult result =
        runner("javadocWithSource", "javadocWithRelease", "javadocWithSourceOption", "javadoc")
            .build();

    assertThat(result.task(":javadocWithSource").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(javadocOptions("javadocWithSource")).contains("-source").doesNotContain("--release");
    assertThat(result.task(":javadocWithRelease").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":javadocWithSourceOption").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":javadoc").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  @DisplayName("javadoc gets neither --enable-preview nor --release with preview features off")
  void javadoc_getsNeitherFlag_withPreviewOff() throws IOException {
    writeDocumentedProject(
        """

        hkj {
            preview = false
        }
        """);

    BuildResult result = runner("javadoc").build();

    assertThat(result.task(":javadoc").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(javadocOptions("javadoc"))
        .doesNotContain("--enable-preview")
        .doesNotContain("--release");
  }

  @Test
  @DisplayName("dependencies task lists hkj-core in implementation")
  void dependencies_listsCoreDependency() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("dependencies", "--configuration", "implementation").build();
    String output = result.getOutput();

    assertThat(output).contains("io.github.higher-kinded-j:hkj-core:0.3.0");
  }

  @Test
  @DisplayName("dependencies task lists checker in annotationProcessor")
  void dependencies_listsCheckerDependency() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("dependencies", "--configuration", "annotationProcessor").build();
    String output = result.getOutput();

    assertThat(output).contains("io.github.higher-kinded-j:hkj-checker:0.3.0");
    assertThat(output).contains("io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
  }

  @Test
  @DisplayName("dependencies task excludes checker when checks disabled")
  void dependencies_excludesCheckerWhenDisabled() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                pathTypeMismatch = false
            }
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("dependencies", "--configuration", "annotationProcessor").build();
    String output = result.getOutput();

    assertThat(output).contains("io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
    assertThat(output).doesNotContain("hkj-checker");
  }

  @Test
  @DisplayName("dependencies task lists checker in testAnnotationProcessor")
  void dependencies_listsCheckerDependency_onTestAnnotationProcessor() throws IOException {
    // Regression test for the "plug-in not found: HKJChecker" error during compileTestJava.
    // Because -Xplugin:HKJChecker is added to every JavaCompile task, the checker JAR must
    // be registered on testAnnotationProcessor too, otherwise javac cannot load the plugin
    // when compiling test sources.
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result =
        runner("dependencies", "--configuration", "testAnnotationProcessor").build();
    String output = result.getOutput();

    assertThat(output).contains("io.github.higher-kinded-j:hkj-checker:0.3.0");
    assertThat(output).contains("io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
  }

  @Test
  @DisplayName("dependencies task lists checker on a custom source set's processor classpath")
  void dependencies_listsCheckerDependency_onCustomSourceSet() throws IOException {
    // Custom source sets (integrationTest, functionalTest, etc.) also receive
    // -Xplugin:HKJChecker on their JavaCompile task, so their annotation processor
    // configuration must carry the checker and processor-plugins JARs too.
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        sourceSets {
            integrationTest {}
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result =
        runner("dependencies", "--configuration", "integrationTestAnnotationProcessor").build();
    String output = result.getOutput();

    assertThat(output).contains("io.github.higher-kinded-j:hkj-checker:0.3.0");
    assertThat(output).contains("io.github.higher-kinded-j:hkj-processor-plugins:0.3.0");
  }

  @Test
  @DisplayName("diagnostics task reflects skills enabled")
  void diagnostics_task_reflectsSkillsEnabled() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            skills = true
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("HKJ skills:         enabled, into .claude/skills");
  }

  @Test
  @DisplayName("diagnostics task reflects skills disabled by default")
  void diagnostics_task_reflectsSkillsDisabledByDefault() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("HKJ skills:         disabled");
  }

  @Test
  @DisplayName("hkjInstallSkills task is registered")
  void installSkillsTask_isRegistered() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("tasks", "--all").build();
    assertThat(result.getOutput()).contains("hkjInstallSkills");
  }

  @Test
  @DisplayName("hkjInstallSkills task installs skills into .claude/skills/")
  void installSkillsTask_installsSkills() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjInstallSkills").build();
    String output = result.getOutput();

    // The task should complete and report installed files
    assertThat(output).contains("Installed");
    assertThat(output).contains("HKJ skill files");

    // Verify skill files were actually created, and stamped with the plugin's release
    Path skillsDir = testProjectDir.resolve(".claude/skills");
    String release = HKJPlugin.readPluginVersion();
    assertThat(output).contains("skill files for Higher-Kinded-J " + release);
    assertThat(skillsDir.resolve(InstalledSkills.STAMP_FILE))
        .content()
        .contains("version=" + release);
    assertThat(skillsDir).isDirectory();
    assertThat(skillsDir.resolve("hkj-guide/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve("hkj-optics/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve("hkj-effects/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve("hkj-bridge/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve("hkj-spring/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve("hkj-arch/SKILL.md")).isRegularFile();
    // Only hkj-* skills ship: a skill for contributors to this repository stays out of consumer
    // projects, whatever it is called
    assertThat(skillsDir.resolve("book-authoring")).doesNotExist();
    try (var installed = Files.list(skillsDir)) {
      assertThat(installed.map(dir -> dir.getFileName().toString()))
          .allMatch(name -> name.startsWith("hkj-") || name.equals(InstalledSkills.STAMP_FILE));
    }
  }

  @Test
  @DisplayName("diagnostics task runs with the configuration cache, and a second build reuses it")
  void diagnostics_task_runsWithConfigurationCache() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
        }

        sourceSets {
            integrationTest {}
        }
        """);

    String stored = buildWithConfigurationCache("hkjDiagnostics").getOutput();
    String reused = buildWithConfigurationCache("hkjDiagnostics").getOutput();

    assertThat(stored).contains("Configuration cache entry stored.");
    assertThat(reused).contains("Reusing configuration cache.");
    // The reused build prints the report the first build stored, source sets included
    for (String output : List.of(stored, reused)) {
      assertThat(output)
          .contains("Version:            0.3.0")
          .contains("Checker: enabled")
          .contains(
              "integrationTestAnnotationProcessor: io.github.higher-kinded-j:hkj-checker:0.3.0");
    }
  }

  @Test
  @DisplayName("a skills build runs with the configuration cache, and a second build reuses it")
  void skillsBuild_runsWithConfigurationCache() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            skills = true
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);
    writeEmptyJars("hkj-core", "hkj-processor-plugins", "hkj-checker");
    Path skillsDir = testProjectDir.resolve(".claude/skills");
    String installedInto = "into " + rootSkills();

    BuildResult stored = buildWithConfigurationCache("classes");
    assertThat(stored.task(":hkjInstallSkills").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(stored.getOutput())
        .contains("Configuration cache entry stored.")
        .contains(installedInto);
    assertThat(skillsDir.resolve("hkj-guide/SKILL.md")).isRegularFile();

    // Removing the skills makes the install run again, from the stored entry
    deleteRecursively(skillsDir);
    BuildResult reused = buildWithConfigurationCache("classes");
    assertThat(reused.task(":hkjInstallSkills").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(reused.getOutput()).contains("Reusing configuration cache.").contains(installedInto);
    assertThat(skillsDir.resolve("hkj-guide/SKILL.md")).isRegularFile();
  }

  @Test
  @DisplayName("a multi-project build installs one copy, at its root, and one up to date quietly")
  void multiProjectBuild_installsOneCopy_atItsRoot() throws IOException {
    writeModules("skills = true", "app", "lib");
    Path skillsDir = testProjectDir.resolve(".claude/skills");
    // A copy an older plugin installed into one module is left as it is, with a line saying so
    Path libCopy = testProjectDir.resolve("lib/.claude/skills/hkj-guide/SKILL.md");
    Files.createDirectories(libCopy.getParent());
    Files.writeString(libCopy, "old");

    // Each project's install runs, and the first to run leaves the second nothing to do
    BuildResult result = buildWithConfigurationCache("classes", WARNINGS_FAIL);

    assertThat(outcomes(result, ":app:hkjInstallSkills", ":lib:hkjInstallSkills"))
        .containsExactlyInAnyOrder(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE);
    assertThat(result.getOutput())
        .contains("Configuration cache entry stored.")
        .containsOnlyOnce("Installed ")
        .contains("into " + rootSkills());
    assertThat(skillsDir.resolve("hkj-guide/SKILL.md")).isRegularFile();
    assertThat(skillsDir.resolve(InstalledSkills.STAMP_FILE))
        .content()
        .contains("version=" + HKJPlugin.readPluginVersion());
    assertThat(testProjectDir.resolve("app/.claude")).doesNotExist();
    assertThat(libCopy).hasContent("old");
    assertThat(testProjectDir.resolve("lib/.claude/skills").resolve(InstalledSkills.STAMP_FILE))
        .doesNotExist();
    String strayLine =
        "skills in "
            + testProjectDir.toRealPath().resolve("lib/.claude/skills")
            + " are a copy this build no longer updates";
    assertThat(result.getOutput()).containsOnlyOnce(strayLine);

    // The next build finds the skills up to date, and says nothing about them. It reuses the
    // configuration cache, and still names the copy in the module, once its tasks have run
    BuildResult again = buildWithConfigurationCache("classes", WARNINGS_FAIL);
    assertThat(outcomes(again, ":app:hkjInstallSkills", ":lib:hkjInstallSkills"))
        .containsOnly(TaskOutcome.UP_TO_DATE);
    assertThat(again.getOutput())
        .contains("Reusing configuration cache.")
        .doesNotContain("Installed ")
        .doesNotContain("Stamped ")
        .containsOnlyOnce(strayLine);

    // Any project's install, run on its own, repairs what has changed since another one wrote it
    Path guide = skillsDir.resolve("hkj-guide/SKILL.md");
    String bundled = Files.readString(guide);
    Files.writeString(guide, "edited");
    Files.writeString(skillsDir.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
    BuildResult repaired = runner(":lib:hkjInstallSkills", WARNINGS_FAIL).build();
    assertThat(repaired.task(":lib:hkjInstallSkills").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(repaired.getOutput()).contains("Installed 1 HKJ skill file for");
    assertThat(guide).hasContent(bundled);
    assertThat(skillsDir.resolve(InstalledSkills.STAMP_FILE))
        .content()
        .contains("version=" + HKJPlugin.readPluginVersion());
    assertThat(libCopy).hasContent("old");
  }

  @Test
  @DisplayName("projects configured in isolation report unstamped skills once, and install once")
  void isolatedProjects_reportOnce_andInstallOnce() throws IOException {
    writeModules("", "a", "b", "c", "d");
    Files.createDirectories(testProjectDir.resolve(".claude/skills/hkj-guide"));

    assertThat(runner("help", "--parallel", ISOLATED_PROJECTS).build().getOutput())
        .containsOnlyOnce("do not say which Higher-Kinded-J release they describe");

    BuildResult install = runner("hkjInstallSkills", "--parallel", ISOLATED_PROJECTS).build();
    assertThat(install.getOutput())
        .containsOnlyOnce("Installed ")
        .doesNotContain("do not say which");
  }

  @Test
  @DisplayName("projects that load the plugin through two classloaders give one report on the root")
  void twoClassloaders_giveOneReport() throws IOException {
    Files.writeString(
        testProjectDir.resolve("settings.gradle"),
        "rootProject.name = 'test-project'\ninclude 'app', 'lib'\n");
    // Each project puts the plugin on a buildscript classpath of its own, and app's has one more
    // entry, so Gradle loads the plugin's classes for each through another classloader
    String plugin =
        GradleRunner.create().withPluginClasspath().getPluginClasspath().stream()
            .map(file -> "'" + file.getAbsolutePath().replace('\\', '/') + "'")
            .collect(Collectors.joining(", "));
    String extra =
        Files.createDirectories(testProjectDir.resolve("extra"))
            .toAbsolutePath()
            .toString()
            .replace('\\', '/');
    for (String module : List.of("app", "lib")) {
      String classpath = module.equals("app") ? plugin + ", '" + extra + "'" : plugin;
      Files.writeString(
          Files.createDirectories(testProjectDir.resolve(module)).resolve("build.gradle"),
          """
          buildscript { dependencies { classpath files(%s) } }
          apply plugin: 'java'
          apply plugin: 'io.github.higher-kinded-j.hkj'
          println 'HKJ loaded by ' + System.identityHashCode(
              plugins.getPlugin('io.github.higher-kinded-j.hkj').class.classLoader)
          """
              .formatted(classpath));
    }
    Files.createDirectories(testProjectDir.resolve(".claude/skills/hkj-guide"));
    Files.createDirectories(testProjectDir.resolve("app/.claude/skills/hkj-guide"));

    String output =
        GradleRunner.create()
            .withProjectDir(testProjectDir.toFile())
            .withArguments("help", WARNINGS_FAIL)
            .forwardOutput()
            .build()
            .getOutput();

    assertThat(output.lines().filter(line -> line.startsWith("HKJ loaded by ")).distinct())
        .hasSize(2);
    assertThat(output)
        .containsOnlyOnce("do not say which Higher-Kinded-J release they describe")
        .containsOnlyOnce(
            "skills in "
                + testProjectDir.toRealPath().resolve("app/.claude/skills")
                + " are a copy this build no longer updates");
  }

  @Test
  @DisplayName(
      "a multi-project build warns once about skills of another release, unless it installs")
  void multiProjectBuild_warnsOnce_unlessItInstalls() throws IOException {
    writeModules("", "app", "lib");
    Path skillsDir = testProjectDir.resolve(".claude/skills");
    Files.createDirectories(skillsDir.resolve("hkj-guide"));
    Files.writeString(skillsDir.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");

    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce("describe Higher-Kinded-J 0.0.1");

    // One project's install, run on its own, brings the copy up to date, so the build says nothing
    BuildResult install = runner(":lib:hkjInstallSkills", WARNINGS_FAIL).build();
    assertThat(install.getOutput()).doesNotContain("describe Higher-Kinded-J 0.0.1");
    assertThat(skillsDir.resolve(InstalledSkills.STAMP_FILE))
        .content()
        .contains("version=" + HKJPlugin.readPluginVersion());
  }

  @Test
  @DisplayName("a build that names other folders reports a stale copy left in .claude/skills")
  void otherFolders_reportTheCopyLeftInClaudeSkills() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            skillsDirs = ['.agents/skills']
        }
        """);
    Files.createDirectories(rootSkills().resolve("hkj-guide"));
    Files.writeString(rootSkills().resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");

    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce(
            "The HKJ skills in "
                + rootSkills()
                + " are a copy that a project of this build no longer updates, since skillsDirs"
                + " in its hkj block names other folders")
        .doesNotContain("describe Higher-Kinded-J 0.0.1");
  }

  @Test
  @DisplayName("a module's .claude/skills is still checked when the build names other folders")
  void otherFolders_stillCheckAModulesClaudeSkills() throws IOException {
    writeModules("skillsDirs = ['.agents/skills']", "app");
    Path inApp = testProjectDir.toRealPath().resolve("app/.claude/skills");
    Files.createDirectories(inApp.resolve("hkj-guide"));

    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce(
            "The HKJ skills in "
                + inApp
                + " are a copy this build no longer updates, since skillsDirs in the hkj block"
                + " names other folders. Remove the hkj-* directories")
        .doesNotContain("Run the hkjInstallSkills task to install them there");
  }

  @Test
  @DisplayName("a folder named by its absolute path is the folder, so nothing calls it dropped")
  void absoluteFolder_isTheSameFolder() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            skillsDirs = [rootDir.absolutePath + '/.claude/skills']
        }
        """);
    Files.createDirectories(rootSkills().resolve("hkj-guide"));
    Files.writeString(rootSkills().resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");

    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce("describe Higher-Kinded-J 0.0.1")
        .doesNotContain("no longer updates");
  }

  @Test
  @DisplayName(
      "a project's own folder that it names from the root is one to reinstall, not to remove")
  void projectsOwnFolder_namedFromTheRoot_isOneToReinstall() throws IOException {
    writeModules(
        "skillsDirs = ['.agents/skills', 'app/.agents/skills', 'app/.claude/skills']",
        "app",
        "lib");
    Path app = testProjectDir.toRealPath().resolve("app");
    Path inLib = testProjectDir.toRealPath().resolve("lib/.agents/skills");
    for (Path dir : List.of(app.resolve(".agents/skills"), app.resolve(".claude/skills"), inLib)) {
      Files.createDirectories(dir.resolve("hkj-guide"));
      Files.writeString(dir.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
    }

    // The folders the build names are ones to reinstall, and only lib's copy is one to remove
    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce(
            "The HKJ skills in "
                + app.resolve(".agents/skills")
                + " describe Higher-Kinded-J 0.0.1")
        .containsOnlyOnce(
            "The HKJ skills in "
                + app.resolve(".claude/skills")
                + " describe Higher-Kinded-J 0.0.1")
        .containsOnlyOnce("no longer updates")
        .containsOnlyOnce(
            "The HKJ skills in " + inLib + " are a copy this build no longer updates");
  }

  @Test
  @DisplayName("a skillsDirs that names no folder fails the build when it is read")
  void emptySkillsDirs_failTheBuild() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            skillsDirs = ['  ']
        }
        """);

    assertThat(runner("help").buildAndFail().getOutput())
        .contains("skillsDirs in the hkj block names no folder");
  }

  @Test
  @DisplayName("a skillsDirs changed once the reports have read it fails the build")
  void skillsDirsChangedAfterTheReportsReadIt_failTheBuild() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        afterEvaluate {
            hkj.skillsDirs = ['.agents/skills']
        }
        """);

    assertThat(runner("help").buildAndFail().getOutput())
        .contains("property 'skillsDirs' is final and cannot be changed any further");
  }

  @Test
  @DisplayName("skillsDirs installs into each folder it names, and the build reports on each")
  void skillsDirs_installIntoEachFolder_andReportOnEach() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            skillsDirs = ['.claude/skills', '.agents/skills']
        }
        """);
    Path agents = testProjectDir.resolve(".agents/skills");
    Files.createDirectories(agents.resolve("hkj-guide"));
    Files.writeString(agents.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
    String release = HKJPlugin.readPluginVersion();

    // Only the folder whose skills are of another release is reported
    assertThat(runner("help", WARNINGS_FAIL).build().getOutput())
        .containsOnlyOnce(
            "The HKJ skills in "
                + testProjectDir.toRealPath().resolve(".agents/skills")
                + " describe Higher-Kinded-J 0.0.1");

    BuildResult install = runner("hkjInstallSkills", WARNINGS_FAIL).build();
    for (Path folder :
        List.of(rootSkills(), testProjectDir.toRealPath().resolve(".agents/skills"))) {
      assertThat(install.getOutput())
          .contains("skill files for Higher-Kinded-J " + release + " into " + folder);
      assertThat(folder.resolve("hkj-guide/SKILL.md")).isRegularFile();
      assertThat(folder.resolve(InstalledSkills.STAMP_FILE))
          .content()
          .contains("version=" + release);
    }
    assertThat(install.getOutput()).doesNotContain("describe Higher-Kinded-J 0.0.1");
  }

  @Test
  @DisplayName("a folder the install cannot write to stops no other, and the build names each")
  void unwritableFolders_stopNoOtherInstall() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            skillsDirs = ['.claude/skills', '.agents/skills', '.github/skills']
        }
        """);
    Path root = testProjectDir.toRealPath();
    // A file where a skill's directory belongs makes the folder's install fail. Gradle refuses
    // a file in place of the folder itself before the task runs.
    for (String folder : List.of(".claude/skills", ".github/skills")) {
      Files.createDirectories(root.resolve(folder));
      Files.createFile(root.resolve(folder).resolve("hkj-guide"));
    }

    assertThat(runner("hkjInstallSkills").buildAndFail().getOutput())
        .contains("Failed to install HKJ skills into " + root.resolve(".claude/skills") + " (")
        .contains("; " + root.resolve(".github/skills") + " (");
    Path agents = root.resolve(".agents/skills");
    assertThat(agents.resolve("hkj-guide/SKILL.md")).isRegularFile();
    assertThat(agents.resolve(InstalledSkills.STAMP_FILE))
        .content()
        .contains("version=" + HKJPlugin.readPluginVersion());
  }

  @Test
  @DisplayName(
      "skills of another release give a warning on every build, until they are reinstalled")
  void skillsOfAnotherRelease_warnEveryBuild_untilReinstalled() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }
        """);
    Path skillsDir = testProjectDir.resolve(".claude/skills");
    Files.createDirectories(skillsDir.resolve("hkj-guide"));
    Files.writeString(skillsDir.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
    String release = HKJPlugin.readPluginVersion();
    String warning =
        "The HKJ skills in "
            + rootSkills()
            + " describe Higher-Kinded-J 0.0.1, but this build's HKJ plugin is "
            + release;

    // The report comes once the build's tasks have run, so a build that reuses the
    // configuration cache gives it too
    assertThat(buildWithConfigurationCache("help").getOutput())
        .containsOnlyOnce(warning)
        .contains("Run the hkjInstallSkills task to install the " + release + " skills");
    assertThat(buildWithConfigurationCache("help").getOutput())
        .contains("Reusing configuration cache.")
        .containsOnlyOnce(warning);

    // The build that reinstalls them says nothing about the copy it replaces, nor does the next
    assertThat(runner("hkjInstallSkills").build().getOutput()).doesNotContain("HKJ skills in");
    assertThat(buildWithConfigurationCache("help").getOutput()).doesNotContain("HKJ skills in");
  }

  @Test
  @DisplayName("unstamped skills get a line suggesting a reinstall, unless the build installs them")
  void unstampedSkills_suggestReinstall_unlessTheBuildInstalls() throws IOException {
    String build =
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            skills = %s
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """;
    writeEmptyJars("hkj-core", "hkj-processor-plugins", "hkj-checker");
    Files.createDirectories(testProjectDir.resolve(".claude/skills/hkj-guide"));

    writeBuildFile(build.formatted(false));
    assertThat(runner("classes").build().getOutput())
        .containsOnlyOnce("do not say which Higher-Kinded-J release they describe")
        .contains("Run the hkjInstallSkills task");

    // A build with skills = true installs them before it compiles, so it has nothing to say
    writeBuildFile(build.formatted(true));
    assertThat(runner("classes").build().getOutput())
        .contains("Installed ")
        .doesNotContain("HKJ skills in");
  }

  @Test
  @DisplayName("an install task the build registers installs into .claude/skills or its outputDir")
  void installSkillsTask_registeredByTheBuild_installsIntoItsOutputDir(@TempDir Path elsewhere)
      throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        tasks.register('installAgain', org.higherkindedj.gradle.HKJInstallSkillsTask)
        tasks.register('installElsewhere', org.higherkindedj.gradle.HKJInstallSkillsTask) {
            outputDir = file('%s')
        }
        """
            .formatted(elsewhere.toString().replace('\\', '/')));

    BuildResult result = runner("installAgain", "installElsewhere").build();

    assertThat(result.task(":installAgain").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(testProjectDir.resolve(".claude/skills/hkj-guide/SKILL.md")).isRegularFile();
    assertThat(result.task(":installElsewhere").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(elsewhere.resolve("hkj-guide/SKILL.md")).isRegularFile();
    // A directory outside the project is named in full
    assertThat(result.getOutput()).contains("into " + elsewhere);
  }

  @Test
  @DisplayName("all options combined configures correctly")
  void allOptionsCombined() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            preview = false
            spring = true
            skills = true
            checks {
                pathTypeMismatch = false
            }
        }

        repositories {
            mavenCentral()
        }
        """);

    BuildResult result = runner("hkjDiagnostics").build();
    String output = result.getOutput();

    assertThat(output).contains("Version:            0.3.0");
    assertThat(output).contains("Preview features:   disabled");
    assertThat(output).contains("Spring integration: enabled");
    assertThat(output).contains("HKJ skills:         enabled, into .claude/skills");
    assertThat(output).contains("Checker: disabled");
    assertThat(output).contains("hkj-spring-boot-starter:0.3.0");
    assertThat(output).doesNotContain("hkj-checker");
    assertThat(output).doesNotContain("--enable-preview");
    assertThat(output).doesNotContain("-Xplugin:HKJChecker");
  }

  /**
   * Compiles a minimal javac plugin named {@code HKJChecker} into {@code
   * libs/hkj-checker-0.3.0.jar} that reads {@code severity:<id>=error|warn} and {@code
   * disable=<id>} from its arguments and emits a matching diagnostic on any compiled class.
   */
  private void writeStubCheckerJar() throws IOException {
    Path srcDir = Files.createDirectories(testProjectDir.resolve("stub-checker-src"));
    Path outDir = Files.createDirectories(testProjectDir.resolve("stub-checker-out"));
    Path pluginSource = srcDir.resolve("StubHKJChecker.java");
    Files.writeString(
        pluginSource,
        """
        import com.sun.source.util.JavacTask;
        import com.sun.source.util.Plugin;
        import com.sun.source.util.TaskEvent;
        import com.sun.source.util.TaskListener;
        import javax.tools.Diagnostic;

        public class StubHKJChecker implements Plugin {
          @Override
          public String getName() {
            return "HKJChecker";
          }

          @Override
          public void init(JavacTask task, String... args) {
            String joined = String.join(" ", args);
            boolean disabled = joined.contains("disable=discarded-effect");
            boolean error = joined.contains("severity:discarded-effect=error");
            task.addTaskListener(
                new TaskListener() {
                  @Override
                  public void finished(TaskEvent event) {
                    if (event.getKind() != TaskEvent.Kind.ANALYZE || disabled) {
                      return;
                    }
                    Diagnostic.Kind kind =
                        error ? Diagnostic.Kind.ERROR : Diagnostic.Kind.WARNING;
                    com.sun.source.util.Trees.instance(task)
                        .printMessage(
                            kind,
                            "STUB_CHECK args=[" + joined + "]",
                            event.getCompilationUnit(),
                            event.getCompilationUnit());
                  }
                });
          }
        }
        """);

    var javac = ToolProvider.getSystemJavaCompiler();
    int rc = javac.run(null, null, null, "-d", outDir.toString(), pluginSource.toString());
    assertThat(rc).as("compile stub checker").isZero();

    Path libs = Files.createDirectories(testProjectDir.resolve("libs"));
    try (JarOutputStream jar =
        new JarOutputStream(Files.newOutputStream(libs.resolve("hkj-checker-0.3.0.jar")))) {
      try (Stream<Path> files = Files.list(outDir)) {
        for (Path classFile : files.filter(p -> p.toString().endsWith(".class")).toList()) {
          jar.putNextEntry(new JarEntry(classFile.getFileName().toString()));
          jar.write(Files.readAllBytes(classFile));
          jar.closeEntry();
        }
      }
      jar.putNextEntry(new JarEntry("META-INF/services/com.sun.source.util.Plugin"));
      jar.write("StubHKJChecker\n".getBytes(UTF_8));
      jar.closeEntry();
    }
  }

  private void writeSampleSource() throws IOException {
    Path src = Files.createDirectories(testProjectDir.resolve("src/main/java/demo"));
    Files.writeString(
        src.resolve("Sample.java"),
        """
        package demo;

        public class Sample {}
        """);
  }

  @Test
  @DisplayName(
      "changing check severity from warn to error without clean reruns compileJava and fails")
  void severityChange_invalidatesCompileJavaWithoutClean() throws IOException {
    writeEmptyJars("hkj-core", "hkj-processor-plugins");
    writeStubCheckerJar();
    writeSampleSource();

    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('discarded-effect', 'warn')
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);

    BuildResult first = runner("compileJava").build();
    assertThat(outcomes(first, ":compileJava")).containsExactly(TaskOutcome.SUCCESS);
    assertThat(first.getOutput()).contains("STUB_CHECK args=[severity:discarded-effect=warn]");

    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('discarded-effect', 'error')
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);

    BuildResult second = runner("compileJava").buildAndFail();
    assertThat(outcomes(second, ":compileJava")).containsExactly(TaskOutcome.FAILED);
    assertThat(second.getOutput()).contains("STUB_CHECK args=[severity:discarded-effect=error]");
  }

  @Test
  @DisplayName("doFirst manual checker argument is detected at execution time without duplicating")
  void doFirst_manualCheckerArgument_isNotDuplicated() throws IOException {
    writeEmptyJars("hkj-core", "hkj-processor-plugins");
    writeStubCheckerJar();
    writeSampleSource();

    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('discarded-effect', 'error')
            }
        }

        tasks.named('compileJava') {
            doFirst {
                options.compilerArgs.add('-Xplugin:HKJChecker severity:discarded-effect=warn')
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);

    BuildResult result = runner("compileJava").build();
    assertThat(outcomes(result, ":compileJava")).containsExactly(TaskOutcome.SUCCESS);
    assertThat(result.getOutput()).contains("STUB_CHECK args=[severity:discarded-effect=warn]");
  }

  @Test
  @DisplayName("checks configuration stores and reuses configuration cache")
  void checksConfiguration_reusesConfigurationCache() throws IOException {
    writeEmptyJars("hkj-core", "hkj-processor-plugins", "hkj-checker");
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = true
                severity('WARN')
                severity('migration-nudge', 'off')
                severity('discarded-effect', 'error')
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);

    String stored = buildWithConfigurationCache("hkjDiagnostics").getOutput();
    String reused = buildWithConfigurationCache("hkjDiagnostics").getOutput();

    assertThat(stored).contains("Configuration cache entry stored.");
    assertThat(reused).contains("Reusing configuration cache.");
    for (String output : List.of(stored, reused)) {
      assertThat(output)
          .contains("Checker: enabled")
          .contains("Global severity: warn")
          .contains("discarded-effect = error")
          .contains("migration-nudge = off")
          .contains(
              "-Xplugin:HKJChecker severity=warn disable=migration-nudge severity:discarded-effect=error");
    }
  }

  @Test
  @DisplayName("global off severity fails the build")
  void globalOff_failsBuild() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('off')
            }
        }
        """);

    BuildResult result = runner("hkjDiagnostics").buildAndFail();
    assertThat(result.getOutput()).contains("enabled = false");
  }

  @Test
  @DisplayName("per-check off disables only that check and normalises warning case-insensitively")
  void perCheckOff_andWarningNormalisation() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('WaRnInG')
                severity('migration-nudge', 'OFF')
                severity('raw-kind', 'WARNING')
            }
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("Global severity: warn")
        .contains("migration-nudge = off")
        .contains("raw-kind = warn")
        .contains(
            "-Xplugin:HKJChecker severity=warn disable=migration-nudge severity:raw-kind=warn");
  }

  @Test
  @DisplayName("unknown check ID fails when version matches plugin version")
  void unknownCheckId_failsWhenVersionMatchesPlugin() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            checks {
                severity('unknown-check-xyz', 'warn')
            }
        }
        """);

    BuildResult result = runner("hkjDiagnostics").buildAndFail();
    assertThat(result.getOutput())
        .contains("Unknown HKJ check ID: unknown-check-xyz")
        .contains("Known check IDs for HKJ");
  }

  @Test
  @DisplayName("unknown check ID warns and passes through when version differs from plugin version")
  void unknownCheckId_warnsWhenVersionDiffers() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                severity('future-check', 'warn')
            }
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("Unknown HKJ check ID")
        .contains("future-check")
        .contains("Passing through to configured HKJ version 0.3.0")
        .contains("-Xplugin:HKJChecker severity:future-check=warn");
  }

  @Test
  @DisplayName("enabled takes precedence over deprecated pathTypeMismatch and legacy setting warns")
  void enabled_precedence_andLegacyWarning() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = true
                pathTypeMismatch = false
            }
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("hkj.checks.pathTypeMismatch is deprecated and will be removed in 0.8.0")
        .contains("Checker: enabled")
        .contains("hkj-checker:0.3.0");
  }

  @Test
  @DisplayName("deprecated pathTypeMismatch alone warns with 0.8.0 and disables checker")
  void pathTypeMismatchAlone_warnsWith080AndFallsBack() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                pathTypeMismatch = false
            }
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("hkj.checks.pathTypeMismatch is deprecated and will be removed in 0.8.0")
        .contains("Checker: disabled")
        .doesNotContain("hkj-checker:0.3.0");
  }

  @Test
  @DisplayName("disabled checker diagnostics note severities are unused and detect manual args")
  void disabledDiagnostics_andManualArgs() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = false
                severity('warn')
            }
        }

        tasks.named('compileJava') {
            options.compilerArgs.add('-Xplugin:HKJChecker severity=error')
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("Checker: disabled")
        .contains("configured check severities are not used while the checker is disabled")
        .contains("a manual -Xplugin:HKJChecker argument is present on compileJava")
        .contains("compileJava: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName("enabled checker diagnostics report when manual arg overrides checks block")
  void enabledDiagnostics_manualArgOverridesBlock() throws IOException {
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = true
                severity('warn')
            }
        }

        tasks.named('compileJava') {
            options.compilerArgs.add('-Xplugin:HKJChecker severity=error')
        }
        """);

    String output = runner("hkjDiagnostics").build().getOutput();
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options on"
                + " compileJava; other compile tasks still use the checks block options.")
        .contains("-Xplugin:HKJChecker severity=warn")
        .contains("compileJava: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName("manual arg on only compileJava leaves compileTestJava using checks block options")
  void manualArgOnSingleTask_keepsBlockArgForOtherTask() throws IOException {
    writeEmptyJars("hkj-core", "hkj-processor-plugins");
    writeStubCheckerJar();
    writeSampleSource();
    Path testSrc = Files.createDirectories(testProjectDir.resolve("src/test/java/demo"));
    Files.writeString(
        testSrc.resolve("SampleTest.java"),
        """
        package demo;

        public class SampleTest {}
        """);

    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = true
                severity('discarded-effect', 'warn')
            }
        }

        tasks.named('compileJava') {
            options.compilerArgs.add('-Xplugin:HKJChecker severity:discarded-effect=error')
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);

    String diag = runner("hkjDiagnostics").build().getOutput();
    assertThat(diag)
        .contains("compileJava; other compile tasks still use the checks block options.")
        .contains("-Xplugin:HKJChecker severity:discarded-effect=warn")
        .contains("compileJava: -Xplugin:HKJChecker severity:discarded-effect=error");

    BuildResult compile = runner("compileJava").buildAndFail();
    assertThat(compile.getOutput()).contains("STUB_CHECK args=[severity:discarded-effect=error]");

    // compileTestJava compiles without compileJava when we verify provider arguments directly:
    writeBuildFile(
        """
        plugins {
            id 'java'
            id 'io.github.higher-kinded-j.hkj'
        }

        hkj {
            version = '0.3.0'
            checks {
                enabled = true
                severity('discarded-effect', 'warn')
            }
        }

        tasks.named('compileJava') {
            options.compilerArgs.add('-Xplugin:HKJChecker severity:discarded-effect=error')
        }

        tasks.register('printCheckerArgs') {
            doLast {
                println 'MAIN=' + tasks.compileJava.options.allCompilerArgs
                println 'TEST=' + tasks.compileTestJava.options.allCompilerArgs
            }
        }

        repositories {
            flatDir { dirs 'libs' }
        }
        """);
    String printed = runner("printCheckerArgs").build().getOutput();
    assertThat(printed)
        .contains("MAIN=[")
        .contains("-Xplugin:HKJChecker severity:discarded-effect=error")
        .contains("TEST=[")
        .contains("-Xplugin:HKJChecker severity:discarded-effect=warn");
  }
}
