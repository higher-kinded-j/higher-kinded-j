// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.dsl.DependencyHandler;
import org.gradle.api.file.Directory;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.api.tasks.testing.Test;
import org.gradle.external.javadoc.MinimalJavadocOptions;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;

/**
 * Gradle plugin for Higher-Kinded-J projects.
 *
 * <p>This plugin configures HKJ dependencies and compile-time Path type mismatch checking, and,
 * when asked, the opt-in engine that needs JDK 25's preview features. Apply it with:
 *
 * <pre>{@code
 * plugins {
 *     id("io.github.higher-kinded-j.hkj")
 * }
 * }</pre>
 *
 * <p>Configuration is available through the {@code hkj} extension block. See {@link HKJExtension}
 * for available options.
 */
public class HKJPlugin implements Plugin<Project> {

  /** Creates a new HKJ plugin instance. */
  public HKJPlugin() {}

  private static final String GROUP_ID = "io.github.higher-kinded-j";
  private static final String EXTENSION_NAME = "hkj";

  /** The one JDK release whose preview features the opt-in module is built with. */
  private static final int PREVIEW_JDK = 25;

  /** The opt-in module that runs the parallel operations on the preview StructuredTaskScope. */
  private static final String STRUCTURED_MODULE = "hkj-structured-jdk" + PREVIEW_JDK;

  private static final String INSTALL_SKILLS = "hkjInstallSkills";

  /**
   * A line of a javadoc options file that sets the language level: -source, --source or --release.
   */
  private static final Pattern LANGUAGE_LEVEL_OPTION = Pattern.compile("--?(source|release)\\s.*");

  @Override
  public void apply(Project project) {
    project.getPluginManager().apply("java");

    HKJExtension extension = project.getExtensions().create(EXTENSION_NAME, HKJExtension.class);

    // Set defaults - use the plugin's own published version, not the consuming project's version
    extension.getVersion().convention(readPluginVersion());
    extension.getPreview().convention(false);
    extension.getSpring().convention(false);
    extension.getTestAssertions().convention(false);
    extension.getSkills().convention(false);
    extension.getSkillsDirs().convention(List.of(InstalledSkills.DEFAULT_FOLDER));
    extension
        .getChecks()
        .getEnabled()
        .convention(legacyPathTypeMismatch(extension.getChecks()).orElse(true));

    project.afterEvaluate(p -> configure(p, extension));

    registerInstallSkillsTask(project, extension);
    registerDiagnosticsTask(project, extension);
  }

  private void configure(Project project, HKJExtension extension) {
    String version = extension.getVersion().get();
    DependencyHandler deps = project.getDependencies();
    SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);

    deps.add("implementation", GROUP_ID + ":hkj-core:" + version);

    // Register the processors on every source set's processor path, so that each source set's
    // compile task (compileJava, compileTestJava, and a custom source set's, such as
    // integrationTest's) loads them. A compile task outside the source sets keeps its own path.
    // Using sourceSets.all(...) also wires up source sets added after the plugin is configured.
    sourceSets.all(
        sourceSet ->
            deps.add(
                sourceSet.getAnnotationProcessorConfigurationName(),
                GROUP_ID + ":hkj-processor-plugins:" + version));

    // Record parameter names in class files: some copy strategies read them, and in Gradle's
    // incremental build javac reads an unchanged merge spec, or a client's unchanged base
    // interface, from its class file, which keeps those names only under this flag.
    //
    // -parameters and -implicit:class, unlike the checker's argument, are decided here rather than
    // as the task runs: javac accepts either twice and applies the last -implicit policy it is
    // given, so a flag the build adds later does no harm, and the build's own policy still wins.
    project
        .getTasks()
        .withType(JavaCompile.class)
        .configureEach(
            task -> {
              List<String> args = task.getOptions().getCompilerArgs();
              if (!passes(args, "-parameters")) {
                args.add("-parameters");
              }
              // javac's default implicit policy, made explicit, unless the build sets one. An
              // incremental compile of a modular source set reads each javadoc-only
              // package-info.java from the source path, as it has no class file, and with no policy
              // set javac warns that the processors did not see it, which -Werror makes fatal.
              if (!setsImplicitPolicy(args)) {
                args.add("-implicit:class");
              }
            });

    // The StructuredTaskScope engine, and the preview flags it needs
    if (Boolean.TRUE.equals(extension.getPreview().get())) {
      deps.add("implementation", GROUP_ID + ":" + STRUCTURED_MODULE + ":" + version);
      configurePreviewFeatures(project);
    }

    // Compile-time checks
    HKJChecksExtension checks = extension.getChecks();
    if (legacyPathTypeMismatch(checks).isPresent()) {
      project
          .getLogger()
          .warn(
              "hkj.checks.pathTypeMismatch is deprecated and will be removed in 0.8.0."
                  + " Use hkj.checks.enabled instead.");
    }
    boolean checksEnabled = Boolean.TRUE.equals(checks.getEnabled().get());
    String globalSeverity = checks.globalSeverityOrNull();
    Map<String, String> checkSeverities = checks.checkSeveritiesSnapshot();
    validateCheckIds(project, version, checkSeverities.keySet());

    if (checksEnabled) {
      sourceSets.all(
          sourceSet ->
              deps.add(
                  sourceSet.getAnnotationProcessorConfigurationName(),
                  GROUP_ID + ":hkj-checker:" + version));
      project
          .getTasks()
          .withType(JavaCompile.class)
          .configureEach(
              task -> {
                // Decided as the task runs, to find a checker argument the build adds anywhere
                task.getOptions()
                    .getCompilerArgumentProviders()
                    .add(new CheckerArgument(task.getOptions(), globalSeverity, checkSeverities));
                // The checker accesses jdk.compiler internals at compile time
                task.getOptions().setFork(true);
                task.getOptions()
                    .getForkOptions()
                    .getJvmArgs()
                    .addAll(
                        List.of(
                            "--add-exports",
                            "jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
                            "--add-exports",
                            "jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED",
                            "--add-exports",
                            "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                            "--add-exports",
                            "jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED"));
              });
    }

    // Spring integration: the starter, and the processor that generates @HkjHttpClient clients.
    // A dependency never adds to the processor path, so the starter cannot bring the processor.
    if (Boolean.TRUE.equals(extension.getSpring().get())) {
      deps.add("implementation", GROUP_ID + ":hkj-spring-boot-starter:" + version);
      sourceSets.all(
          sourceSet ->
              deps.add(
                  sourceSet.getAnnotationProcessorConfigurationName(),
                  GROUP_ID + ":hkj-spring-boot-client-processor:" + version));
    }

    // Test assertions: hkj-test brings AssertJ, so it is added only when the build asks for it, and
    // only to the test class path.
    if (Boolean.TRUE.equals(extension.getTestAssertions().get())) {
      deps.add("testImplementation", GROUP_ID + ":hkj-test:" + version);
    }
  }

  private void configurePreviewFeatures(Project project) {
    project
        .getTasks()
        .withType(JavaCompile.class)
        .configureEach(
            task -> {
              if (!task.getOptions().getCompilerArgs().contains("--enable-preview")) {
                task.getOptions().getCompilerArgs().add("--enable-preview");
              }
              task.doFirst(t -> requirePreviewJdk((JavaCompile) t));
            });

    project
        .getTasks()
        .withType(Test.class)
        .configureEach(
            task -> {
              if (task.getJvmArgs() == null || !task.getJvmArgs().contains("--enable-preview")) {
                task.jvmArgs("--enable-preview");
              }
              task.doFirst(t -> requirePreviewJdk((Test) t));
            });

    project
        .getTasks()
        .withType(JavaExec.class)
        .configureEach(
            task -> {
              if (task.getJvmArgs() == null || !task.getJvmArgs().contains("--enable-preview")) {
                task.jvmArgs("--enable-preview");
              }
            });

    project
        .getTasks()
        .withType(Javadoc.class)
        .configureEach(
            task -> {
              StandardJavadocDocletOptions options =
                  (StandardJavadocDocletOptions) task.getOptions();
              options.addBooleanOption("-enable-preview", true);
              task.doFirst(t -> addReleaseUnlessSet((Javadoc) t));
            });
  }

  /**
   * Fails a task that {@code preview = true} cannot serve: hkj-structured-jdk25 is built with JDK
   * 25's preview features, so its classes load on that release alone. Deciding as the task runs
   * reads the JDK the task will really use, toolchain or not, and only for a task that runs. A run
   * task is left alone: it may run a tool that never loads the module, on a JDK of its own.
   */
  private static void requirePreviewJdk(JavaCompile task) {
    requirePreviewJdk(
        task.getPath(),
        "compiles with",
        task.getJavaCompiler().get().getMetadata().getLanguageVersion().asInt());
  }

  /** As {@link #requirePreviewJdk(JavaCompile)}, for the JDK a test task forks. */
  private static void requirePreviewJdk(Test task) {
    requirePreviewJdk(
        task.getPath(),
        "runs on",
        task.getJavaLauncher().get().getMetadata().getLanguageVersion().asInt());
  }

  // Package-private for testing with a JDK other than the one the tests run on
  static void requirePreviewJdk(String taskPath, String uses, int jdk) {
    // Gradle gives no release for a JDK it cannot probe, and nothing can be said about that one
    if (jdk > 0 && jdk != PREVIEW_JDK) {
      throw new GradleException(
          "hkj { preview = true } adds "
              + STRUCTURED_MODULE
              + ", which runs only on JDK "
              + PREVIEW_JDK
              + ", but "
              + taskPath
              + " "
              + uses
              + " JDK "
              + jdk
              + ". Use JDK "
              + PREVIEW_JDK
              + " for it, as with java.toolchain.languageVersion = JavaLanguageVersion.of("
              + PREVIEW_JDK
              + "), or set preview = false: Higher-Kinded-J needs no preview feature, and a build"
              + " that wants one of its own can add --enable-preview itself.");
    }
  }

  /**
   * Passes javadoc {@code --release} at its own tool's version, unless the task already passes
   * {@code -source} or {@code --release}. javadoc takes {@code --enable-preview} only beside one of
   * the two, at the release of the JDK that runs it, and refuses the pair. Deciding as the task
   * runs sees an option the build adds at any point, and reads the javadoc tool, which Gradle locks
   * once read, only for a task that runs.
   */
  static void addReleaseUnlessSet(Javadoc task) {
    MinimalJavadocOptions options = task.getOptions();
    if (!setsLanguageLevel(options, task.getTemporaryDir())) {
      int release = task.getJavadocTool().get().getMetadata().getLanguageVersion().asInt();
      ((StandardJavadocDocletOptions) options).addStringOption("-release", String.valueOf(release));
    }
  }

  /**
   * Whether {@code options} pass javadoc {@code -source} or {@code --release}, however the build
   * added it. They are read from the options file they write, as javadoc reads them, since Gradle
   * offers no way to read back an option added by name.
   */
  private static boolean setsLanguageLevel(MinimalJavadocOptions options, File dir) {
    Path probe = dir.toPath().resolve("hkj-language-level.options");
    try {
      options.write(probe.toFile());
      try (Stream<String> lines = Files.lines(probe)) {
        return lines.anyMatch(line -> LANGUAGE_LEVEL_OPTION.matcher(line).matches());
      } finally {
        Files.deleteIfExists(probe);
      }
    } catch (IOException e) {
      throw new GradleException("Could not read the javadoc options: " + e.getMessage(), e);
    }
  }

  /**
   * Whether the build already passes javac {@code option}. An argument is read as a string, as a
   * Groovy build can add a GString to the list.
   */
  private static boolean passes(List<?> args, String option) {
    return args.stream().map(String::valueOf).anyMatch(option::equals);
  }

  /**
   * Whether the build already passes javac an {@code -implicit} policy, read as {@link #passes}.
   */
  private static boolean setsImplicitPolicy(List<?> args) {
    return args.stream().map(String::valueOf).anyMatch(arg -> arg.startsWith("-implicit:"));
  }

  /**
   * Reads the deprecated compatibility property while keeping the {@code removal} suppression on
   * this single line rather than on {@code apply()} or {@code configure()}.
   */
  @SuppressWarnings("removal") // Deliberate compatibility support until removal in 0.8.0
  private static Property<Boolean> legacyPathTypeMismatch(HKJChecksExtension checks) {
    return checks.getPathTypeMismatch();
  }

  private static final String CHECK_IDS_RESOURCE = "/META-INF/hkj-checks.txt";

  static Set<String> readKnownCheckIds() {
    try (InputStream in = HKJPlugin.class.getResourceAsStream(CHECK_IDS_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Missing bundled check-ID list: " + CHECK_IDS_RESOURCE);
      }
      return new TreeSet<>(
          new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
              .lines()
              .map(String::trim)
              .filter(line -> !line.isEmpty())
              .collect(Collectors.toSet()));
    } catch (IOException e) {
      throw new IllegalStateException("Could not read " + CHECK_IDS_RESOURCE, e);
    }
  }

  private static void validateCheckIds(
      Project project, String configuredVersion, Set<String> configuredIds) {
    if (configuredIds.isEmpty()) {
      return;
    }
    Set<String> knownIds = readKnownCheckIds();
    List<String> unknownIds =
        configuredIds.stream().filter(id -> !knownIds.contains(id)).sorted().toList();
    if (unknownIds.isEmpty()) {
      return;
    }
    String pluginVersion = readPluginVersion();
    if (configuredVersion.equals(pluginVersion)) {
      throw new GradleException(
          "Unknown HKJ check ID"
              + (unknownIds.size() == 1 ? "" : "s")
              + ": "
              + String.join(", ", unknownIds)
              + ". Known check IDs for HKJ "
              + pluginVersion
              + ": "
              + String.join(", ", knownIds)
              + ".");
    }
    project
        .getLogger()
        .warn(
            "Unknown HKJ check ID{} for plugin version {}: {}. Passing through to configured HKJ"
                + " version {}.",
            unknownIds.size() == 1 ? "" : "s",
            pluginVersion,
            String.join(", ", unknownIds),
            configuredVersion);
  }

  /** Left-aligns {@code label} by padding with trailing spaces to at least {@code width} chars. */
  private static String padLabel(String label, int width) {
    return String.format("%-" + width + "s ", label);
  }

  /** The plugin's own release, which is also the release of the skills it bundles. */
  static String readPluginVersion() {
    Properties props = new Properties();
    try (InputStream in = HKJPlugin.class.getResourceAsStream("/hkj-version.properties")) {
      if (in != null) {
        props.load(in);
        String version = props.getProperty("version");
        if (version != null && !version.trim().isEmpty()) {
          return version.trim();
        }
      }
    } catch (IOException e) {
      // fall through
    }
    throw new IllegalStateException(
        "Could not determine HKJ plugin version. "
            + "Please set hkj.version explicitly in your build script.");
  }

  /**
   * Gives the project an {@code hkjInstallSkills} that installs into each folder {@code skillsDirs}
   * names, at the root of the build. Every project's install writes to the same folders, and writes
   * only what differs, so a multi-project build holds one copy in each however many projects
   * install it. The build reports on each, and on any copy in the project's own directory, once its
   * tasks have run.
   */
  private void registerInstallSkillsTask(Project project, HKJExtension extension) {
    Directory root = project.getLayout().getSettingsDirectory();
    TaskProvider<HKJInstallSkillsTask> install =
        project.getTasks().register(INSTALL_SKILLS, HKJInstallSkillsTask.class);
    install.configure(
        task ->
            task.getOutputDirs()
                .convention(
                    extension
                        .getSkillsDirs()
                        .map(
                            dirs ->
                                InstalledSkills.folders(dirs).stream().map(root::dir).toList())));

    project.afterEvaluate(
        p -> {
          // The reports read the folders now, so a later change would leave them behind the install
          extension.getSkillsDirs().finalizeValue();
          List<String> folders = InstalledSkills.folders(extension.getSkillsDirs().get());
          if (folders.isEmpty()) {
            throw new GradleException(InstalledSkills.NO_FOLDER);
          }
          SkillsReport.register(p, folders);
          // When skills = true, the project's install runs before its classes
          if (Boolean.TRUE.equals(extension.getSkills().get())) {
            p.getTasks().named("classes").configure(classes -> classes.dependsOn(install));
          }
        });
  }

  private void registerDiagnosticsTask(Project project, HKJExtension extension) {
    SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
    // The configuration cache cannot store the project, so the action holds only the report's
    // provider, whose value the cache stores.
    ConfigurationContainer configurations = project.getConfigurations();
    Provider<String> report =
        project.provider(
            () ->
                diagnosticsReport(
                    extension,
                    sourceSets.stream()
                        .map(SourceSet::getAnnotationProcessorConfigurationName)
                        .toList(),
                    declaresStructuredModule(configurations),
                    collectCompileCheckerState(project)));
    project
        .getTasks()
        .register(
            "hkjDiagnostics",
            task -> {
              task.setGroup("help");
              task.setDescription("Prints the current HKJ plugin configuration");
              task.doLast(t -> t.getLogger().lifecycle(report.get()));
            });
  }

  /**
   * Whether the build declares the opt-in module, through {@code preview = true} or by hand, in a
   * configuration that reaches its runtime class path. Declared dependencies are read without
   * resolving anything, so a module that only another library brings in is not seen.
   */
  private static boolean declaresStructuredModule(ConfigurationContainer configurations) {
    // The runtime class path's declared dependencies include those of every configuration it
    // extends: implementation, api, runtimeOnly and any the build adds to them
    return Stream.ofNullable(configurations.findByName("runtimeClasspath"))
        .flatMap(configuration -> configuration.getAllDependencies().stream())
        .anyMatch(
            dependency ->
                GROUP_ID.equals(dependency.getGroup())
                    && STRUCTURED_MODULE.equals(dependency.getName()));
  }

  private record CompileCheckerState(
      List<String> taskNames, Map<String, List<String>> manualArgsByTask) {
    boolean hasManualArgs() {
      return !manualArgsByTask.isEmpty();
    }

    boolean allTasksManual() {
      return !taskNames.isEmpty() && taskNames.stream().allMatch(manualArgsByTask::containsKey);
    }
  }

  private static CompileCheckerState collectCompileCheckerState(Project project) {
    List<String> taskNames = new ArrayList<>();
    Map<String, List<String>> manualArgsByTask = new LinkedHashMap<>();
    for (JavaCompile task : project.getTasks().withType(JavaCompile.class)) {
      String name = task.getName();
      taskNames.add(name);
      List<String> manual = CheckerArgument.manualCheckerArgs(task.getOptions());
      if (!manual.isEmpty()) {
        manualArgsByTask.put(name, manual);
      }
    }
    return new CompileCheckerState(List.copyOf(taskNames), manualArgsByTask);
  }

  /**
   * The report {@code hkjDiagnostics} prints, naming each annotation processor configuration the
   * plugin adds to.
   */
  private static String diagnosticsReport(
      HKJExtension extension,
      List<String> processorConfigurations,
      boolean structuredModule,
      CompileCheckerState checkerState) {
    String version = extension.getVersion().get();
    boolean preview = extension.getPreview().get();
    boolean spring = extension.getSpring().get();
    boolean testAssertions = extension.getTestAssertions().get();
    boolean skills = extension.getSkills().get();
    HKJChecksExtension checksExt = extension.getChecks();
    boolean checks = checksExt.getEnabled().get();
    String globalSeverity = checksExt.globalSeverityOrNull();
    Map<String, String> checkSeverities = checksExt.checkSeveritiesSnapshot();
    boolean hasManualCheckerArg = checkerState.hasManualArgs();
    boolean allTasksManual = checkerState.allTasksManual();

    // Compute padding so labels align with the longest configuration name.
    int width = "implementation:".length();
    for (String configuration : processorConfigurations) {
      width = Math.max(width, configuration.length() + 1);
    }

    List<String> depsAdded = new ArrayList<>();
    depsAdded.add(padLabel("implementation:", width) + GROUP_ID + ":hkj-core:" + version);
    for (String configuration : processorConfigurations) {
      depsAdded.add(
          padLabel(configuration + ":", width) + GROUP_ID + ":hkj-processor-plugins:" + version);
    }
    if (checks) {
      for (String configuration : processorConfigurations) {
        depsAdded.add(padLabel(configuration + ":", width) + GROUP_ID + ":hkj-checker:" + version);
      }
    }
    if (preview) {
      depsAdded.add(
          padLabel("implementation:", width) + GROUP_ID + ":" + STRUCTURED_MODULE + ":" + version);
    }
    if (spring) {
      depsAdded.add(
          padLabel("implementation:", width) + GROUP_ID + ":hkj-spring-boot-starter:" + version);
      for (String configuration : processorConfigurations) {
        depsAdded.add(
            padLabel(configuration + ":", width)
                + GROUP_ID
                + ":hkj-spring-boot-client-processor:"
                + version);
      }
    }
    if (testAssertions) {
      depsAdded.add(padLabel("testImplementation:", width) + GROUP_ID + ":hkj-test:" + version);
    }

    List<String> compilerArgs = new ArrayList<>(List.of("-parameters"));
    compilerArgs.add("-implicit:class (where a task sets no -implicit policy)");
    if (preview) {
      compilerArgs.add("--enable-preview");
    }
    if (checks && !allTasksManual) {
      compilerArgs.add(CheckerArgument.formatArgument(globalSeverity, checkSeverities));
    }

    StringBuilder sb = new StringBuilder();
    sb.append("HKJ Configuration:\n");
    sb.append("  Version:            ").append(version).append("\n");
    sb.append("  Preview features:   ").append(preview ? "enabled" : "disabled").append("\n");
    sb.append("  Scope engine:       ")
        .append(
            structuredModule
                ? "StructuredTaskScope (" + STRUCTURED_MODULE + ", JDK " + PREVIEW_JDK + " only)"
                : "built in (the default)")
        .append("\n");
    sb.append("  Spring integration: ").append(spring ? "enabled" : "disabled").append("\n");
    sb.append("  Test assertions:    ")
        .append(testAssertions ? "enabled" : "disabled")
        .append("\n");
    sb.append("  HKJ skills:         ")
        .append(
            skills
                ? "enabled, into "
                    + String.join(", ", InstalledSkills.folders(extension.getSkillsDirs().get()))
                : "disabled")
        .append("\n");
    sb.append("  Compile-time checks:\n");
    sb.append("    Checker: ").append(checks ? "enabled" : "disabled").append("\n");
    if (checks) {
      sb.append("    Global severity: ")
          .append(globalSeverity != null ? globalSeverity : "default (error)")
          .append("\n");
      if (!checkSeverities.isEmpty()) {
        sb.append("    Per-check overrides:\n");
        for (Map.Entry<String, String> entry : checkSeverities.entrySet()) {
          sb.append("      ")
              .append(entry.getKey())
              .append(" = ")
              .append(entry.getValue())
              .append("\n");
        }
      }
      if (allTasksManual) {
        sb.append("    Note: manually supplied -Xplugin:HKJChecker overrides the checks block")
            .append(" options on all compile tasks.\n");
      } else if (hasManualCheckerArg) {
        sb.append("    Note: manually supplied -Xplugin:HKJChecker overrides the checks block")
            .append(" options on ")
            .append(String.join(", ", checkerState.manualArgsByTask().keySet()))
            .append("; other compile tasks still use the checks block options.\n");
      }
    } else {
      sb.append(
          "    Note: configured check severities are not used while the checker is disabled.\n");
      if (hasManualCheckerArg) {
        sb.append("    Note: a manual -Xplugin:HKJChecker argument is present on ")
            .append(String.join(", ", checkerState.manualArgsByTask().keySet()))
            .append(".\n");
      }
    }
    sb.append("  Dependencies added:\n");
    for (String dep : depsAdded) {
      sb.append("    ").append(dep).append("\n");
    }
    sb.append("  Compiler args added:\n");
    for (String arg : compilerArgs) {
      sb.append("    ").append(arg).append("\n");
    }
    if (hasManualCheckerArg) {
      sb.append("  Manual checker args detected:\n");
      for (Map.Entry<String, List<String>> entry : checkerState.manualArgsByTask().entrySet()) {
        for (String arg : entry.getValue()) {
          sb.append("    ").append(entry.getKey()).append(": ").append(arg).append("\n");
        }
      }
    }
    return sb.toString().stripTrailing();
  }
}
