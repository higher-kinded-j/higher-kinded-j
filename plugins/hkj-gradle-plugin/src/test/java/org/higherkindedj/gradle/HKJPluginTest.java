// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.codehaus.groovy.runtime.GStringImpl;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.file.RegularFile;
import org.gradle.api.internal.project.ProjectInternal;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.JavaExec;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.compile.JavaCompile;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;
import org.gradle.jvm.toolchain.JavaCompiler;
import org.gradle.jvm.toolchain.JavaInstallationMetadata;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.jvm.toolchain.JavadocTool;
import org.gradle.process.CommandLineArgumentProvider;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("HKJPlugin")
class HKJPluginTest {

  private Project project;

  @BeforeEach
  void setUp() {
    project = ProjectBuilder.builder().build();
  }

  private void applyPlugin() {
    project.getPluginManager().apply("io.github.higher-kinded-j.hkj");
  }

  private void evaluateProject() {
    // Force afterEvaluate callbacks to run
    ((ProjectInternal) project).evaluate();
  }

  private List<JavaCompile> javaCompileTasks() {
    // Iterating realises every task, so an assertion over them cannot pass vacuously.
    List<JavaCompile> tasks = List.copyOf(project.getTasks().withType(JavaCompile.class));
    assertThat(tasks).isNotEmpty();
    return tasks;
  }

  private Set<String> dependencyNotations(String configurationName) {
    Configuration config = project.getConfigurations().findByName(configurationName);
    if (config == null) {
      return Set.of();
    }
    return config.getDependencies().stream()
        .map(dep -> dep.getGroup() + ":" + dep.getName() + ":" + dep.getVersion())
        .collect(Collectors.toSet());
  }

  @Nested
  @DisplayName("plugin application")
  class PluginApplication {

    @Test
    @DisplayName("applies successfully without exception")
    void plugin_appliesSuccessfully() {
      assertThatCode(() -> applyPlugin()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("creates hkj extension")
    void plugin_createsHKJExtension() {
      applyPlugin();
      assertThat(project.getExtensions().findByName("hkj")).isNotNull();
      assertThat(project.getExtensions().findByType(HKJExtension.class)).isNotNull();
    }
  }

  @Nested
  @DisplayName("default configuration")
  class DefaultConfiguration {

    @Test
    @DisplayName("adds hkj-core to implementation")
    void plugin_addsCoreDependency() {
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("implementation")).anyMatch(dep -> dep.contains("hkj-core"));
    }

    @Test
    @DisplayName("adds hkj-processor-plugins to annotationProcessor")
    void plugin_addsProcessorDependency() {
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-processor-plugins"));
    }

    @Test
    @DisplayName("adds no Spring dependency or processor by default")
    void plugin_addsNoSpring_byDefault() {
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("implementation"))
          .noneMatch(dep -> dep.contains("hkj-spring-boot-starter"));
      assertThat(dependencyNotations("annotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-spring-boot-client-processor"));
      assertThat(dependencyNotations("testAnnotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-spring-boot-client-processor"));
    }

    @Test
    @DisplayName("adds hkj-test to no configuration by default")
    void plugin_addsNoTestAssertions_byDefault() {
      applyPlugin();
      evaluateProject();

      assertThat(project.getConfigurations())
          .allSatisfy(
              config ->
                  assertThat(dependencyNotations(config.getName()))
                      .noneMatch(dep -> dep.contains(":hkj-test:")));
    }

    @Test
    @DisplayName("adds hkj-processor-plugins to testAnnotationProcessor")
    void plugin_addsProcessorDependency_toTestAnnotationProcessor() {
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("testAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-processor-plugins"));
    }

    @Test
    @DisplayName("adds -parameters to JavaCompile tasks unconditionally")
    void plugin_addsParametersFlag_always() {
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task -> assertThat(task.getOptions().getCompilerArgs()).contains("-parameters"));
    }

    @Test
    @DisplayName("adds -implicit:class to JavaCompile tasks that set no implicit policy")
    void plugin_addsImplicitPolicy_whenNoneIsSet() {
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task -> assertThat(task.getOptions().getCompilerArgs()).contains("-implicit:class"));
    }

    @Test
    @DisplayName("leaves the implicit policy a JavaCompile task already sets")
    void plugin_keepsTheBuildsImplicitPolicy() {
      project.getPluginManager().apply("java");
      project
          .getTasks()
          .withType(JavaCompile.class)
          .configureEach(task -> task.getOptions().getCompilerArgs().add("-implicit:none"));
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task ->
                  assertThat(task.getOptions().getCompilerArgs())
                      .contains("-implicit:none")
                      .doesNotContain("-implicit:class"));
    }

    @Test
    @DisplayName("adds neither --enable-preview nor hkj-structured-jdk25 by default")
    void plugin_leavesPreviewOff_byDefault() {
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task ->
                  assertThat(task.getOptions().getCompilerArgs())
                      .doesNotContain("--enable-preview"));
      assertThat(dependencyNotations("implementation"))
          .noneMatch(dep -> dep.contains("hkj-structured-jdk25"));
    }

    @Test
    @DisplayName("adds hkj-checker to annotationProcessor when checks are enabled")
    void plugin_addsCheckerDependency_whenEnabled() {
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("adds hkj-checker to testAnnotationProcessor when checks are enabled")
    void plugin_addsCheckerDependency_toTestAnnotationProcessor_whenEnabled() {
      // Regression test: -Xplugin:HKJChecker is added to all JavaCompile tasks (including
      // compileTestJava); the checker JAR must also be on testAnnotationProcessor, otherwise
      // javac fails with "plug-in not found: HKJChecker" when compiling test sources.
      applyPlugin();
      evaluateProject();

      assertThat(dependencyNotations("testAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("names the checker to javac through an argument provider when checks are enabled")
    void plugin_addsXpluginArg_whenChecksEnabled() {
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task -> {
                assertThat(task.getOptions().getAllCompilerArgs()).contains("-Xplugin:HKJChecker");
                assertThat(task.getOptions().getCompilerArgs())
                    .doesNotContain("-Xplugin:HKJChecker");
              });
    }

    @Test
    @DisplayName("enables forked compilation with --add-exports for checker")
    void plugin_addsForkOptionsForChecker_whenChecksEnabled() {
      applyPlugin();
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task -> {
                assertThat(task.getOptions().isFork()).isTrue();
                assertThat(task.getOptions().getForkOptions().getJvmArgs())
                    .contains("--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED");
              });
    }

    @Test
    @DisplayName("registers hkjDiagnostics task in help group")
    void plugin_registersHKJDiagnosticsTask() {
      applyPlugin();

      Task diagnosticsTask = project.getTasks().findByName("hkjDiagnostics");
      assertThat(diagnosticsTask).isNotNull();
      assertThat(diagnosticsTask.getGroup()).isEqualTo("help");
    }
  }

  @Nested
  @DisplayName("custom configuration")
  class CustomConfiguration {

    @Test
    @DisplayName("adds --enable-preview and hkj-structured-jdk25 when preview is on")
    void plugin_addsPreviewFlagsAndModule_whenEnabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getPreview().set(true);
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task -> assertThat(task.getOptions().getCompilerArgs()).contains("--enable-preview"));
      assertThat(dependencyNotations("implementation"))
          .anyMatch(dep -> dep.contains("hkj-structured-jdk25"));
    }

    @Test
    @DisplayName("accepts preview on JDK 25, and refuses any other JDK with what to do")
    void plugin_requiresJdk25_whenPreviewOn() {
      assertThatCode(() -> HKJPlugin.requirePreviewJdk(":compileJava", "compiles with", 25))
          .doesNotThrowAnyException();
      assertThatThrownBy(() -> HKJPlugin.requirePreviewJdk(":test", "runs on", 26))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("hkj-structured-jdk25, which runs only on JDK 25")
          .hasMessageContaining(":test runs on JDK 26")
          .hasMessageContaining("JavaLanguageVersion.of(25)")
          .hasMessageContaining("set preview = false");
    }

    @Test
    @DisplayName("checks the JDK of each compile and test task as it runs, with preview on")
    void plugin_checksEachTasksJdk_whenPreviewOn() {
      applyPlugin();
      project.getExtensions().getByType(HKJExtension.class).getPreview().set(true);
      evaluateProject();
      JavaCompile compile = (JavaCompile) project.getTasks().getByName("compileJava");
      compile.getJavaCompiler().set(stub(JavaCompiler.class, 26));
      var test = gradleTestTask();
      test.getJavaLauncher().set(stub(JavaLauncher.class, 26));

      assertThatThrownBy(() -> compile.getActions().getFirst().execute(compile))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining(":compileJava compiles with JDK 26");
      assertThatThrownBy(() -> test.getActions().getFirst().execute(test))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining(":test runs on JDK 26");
    }

    @Test
    @DisplayName("adds a JDK check to no run task, and to no task at all with preview off")
    void plugin_leavesRunTasksUnchecked_andEveryTaskWithPreviewOff() {
      applyPlugin();
      project.getTasks().register("run", JavaExec.class);
      evaluateProject();
      int ownActions = gradleTestTask().getActions().size();
      int runActions = project.getTasks().getByName("run").getActions().size();

      Project withPreview = ProjectBuilder.builder().build();
      withPreview.getPluginManager().apply(HKJPlugin.class);
      withPreview.getExtensions().getByType(HKJExtension.class).getPreview().set(true);
      withPreview.getTasks().register("run", JavaExec.class);
      ((ProjectInternal) withPreview).evaluate();

      // Preview adds one action, the check, to the test task, and none to the run task
      assertThat(withPreview.getTasks().getByName("test").getActions()).hasSize(ownActions + 1);
      assertThat(withPreview.getTasks().getByName("run").getActions()).hasSize(runActions);
    }

    @Test
    @DisplayName("says nothing about a JDK whose release Gradle cannot tell")
    void plugin_acceptsAnUnknownJdk_whenPreviewOn() {
      assertThatCode(() -> HKJPlugin.requirePreviewJdk(":test", "runs on", -1))
          .doesNotThrowAnyException();
    }

    // Gradle's Test task, which shares its simple name with JUnit's annotation
    private org.gradle.api.tasks.testing.Test gradleTestTask() {
      return (org.gradle.api.tasks.testing.Test) project.getTasks().getByName("test");
    }

    // A compiler or launcher of the given JDK release, as a toolchain would give
    private static <T> T stub(Class<T> tool, int jdk) {
      JavaInstallationMetadata metadata =
          (JavaInstallationMetadata)
              Proxy.newProxyInstance(
                  tool.getClassLoader(),
                  new Class<?>[] {JavaInstallationMetadata.class},
                  (proxy, method, args) ->
                      method.getName().equals("getLanguageVersion")
                          ? JavaLanguageVersion.of(jdk)
                          : null);
      return tool.cast(
          Proxy.newProxyInstance(
              tool.getClassLoader(),
              new Class<?>[] {tool},
              (proxy, method, args) -> method.getName().equals("getMetadata") ? metadata : null));
    }

    @Test
    @DisplayName("skips checker when pathTypeMismatch is disabled")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void plugin_skipsChecker_whenDisabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getChecks().getPathTypeMismatch().set(false);
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-checker"));
      assertThat(dependencyNotations("testAnnotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-checker"));

      assertThat(javaCompileTasks())
          .allSatisfy(
              task ->
                  assertThat(task.getOptions().getAllCompilerArgs())
                      .noneMatch(arg -> arg.startsWith("-Xplugin:")));
    }

    @Test
    @DisplayName("adds hkj-spring-boot-starter when spring is enabled")
    void plugin_addsSpringStarter_whenEnabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getSpring().set(true);
      evaluateProject();

      assertThat(dependencyNotations("implementation"))
          .anyMatch(dep -> dep.contains("hkj-spring-boot-starter"));
    }

    @Test
    @DisplayName("adds hkj-test to testImplementation only, at the library version, when enabled")
    void plugin_addsTestAssertions_whenEnabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getVersion().set("0.7.0");
      ext.getTestAssertions().set(true);
      evaluateProject();

      assertThat(dependencyNotations("testImplementation"))
          .contains("io.github.higher-kinded-j:hkj-test:0.7.0");
      assertThat(dependencyNotations("implementation"))
          .noneMatch(dep -> dep.contains(":hkj-test:"));
    }

    @Test
    @DisplayName(
        "adds the @HkjHttpClient processor to the main and test processors when spring is enabled")
    void plugin_addsClientProcessor_whenSpringEnabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getSpring().set(true);
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-spring-boot-client-processor"));
      assertThat(dependencyNotations("testAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-spring-boot-client-processor"));
    }

    @Test
    @DisplayName("checks(Action) DSL configures pathTypeMismatch")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void plugin_checksActionDSL_configuresPathTypeMismatch() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.checks(checks -> checks.getPathTypeMismatch().set(false));
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("checks extension is accessible and has correct defaults")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void plugin_checksExtension_hasCorrectDefaults() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);

      assertThat(ext.getChecks()).isNotNull();
      assertThat(ext.getChecks().getEnabled().get()).isTrue();
      assertThat(ext.getChecks().getPathTypeMismatch().isPresent()).isFalse();
    }

    @Test
    @DisplayName("skills defaults to false")
    void plugin_skillsDefaultsToFalse() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);

      assertThat(ext.getSkills().get()).isFalse();
    }

    @Test
    @DisplayName("registers hkjInstallSkills task in hkj group")
    void plugin_registersHKJInstallSkillsTask() {
      applyPlugin();

      Task installTask = project.getTasks().findByName("hkjInstallSkills");
      assertThat(installTask).isNotNull();
      assertThat(installTask.getGroup()).isEqualTo("hkj");
    }
  }

  @Nested
  @DisplayName("an -Xplugin argument the build writes")
  class BuildWrittenPluginArgument {

    @SuppressWarnings("unchecked") // a Groovy build script can add a GString
    private void addToEveryCompile(Object arg) {
      project
          .getTasks()
          .withType(JavaCompile.class)
          .configureEach(
              task -> ((List<Object>) (List<?>) task.getOptions().getCompilerArgs()).add(arg));
    }

    private void assertPluginArgs(String... expected) {
      assertThat(javaCompileTasks())
          .allSatisfy(task -> assertThat(pluginArgs(task)).containsExactly(expected));
    }

    private JavaCompile compileTask(String taskName) {
      return project.getTasks().named(taskName, JavaCompile.class).get();
    }

    private List<String> pluginArgs(String taskName) {
      return pluginArgs(compileTask(taskName));
    }

    /**
     * The task's -Xplugin arguments as javac receives them: its compiler args, with a GString
     * turned to text, then what each argument provider gives.
     */
    private static List<String> pluginArgs(JavaCompile task) {
      return task.getOptions().getAllCompilerArgs().stream()
          .filter(arg -> arg.startsWith("-Xplugin:"))
          .toList();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "-Xplugin:HKJChecker",
          "-Xplugin:HKJChecker severity=warn",
          "-Xplugin:HKJChecker\tdisable=raw-kind"
        })
    @DisplayName("naming the checker, with or without options, is the only checker argument")
    void plugin_addsNoCheckerArg_whenBuildNamesChecker(String handWritten) {
      applyPlugin();
      addToEveryCompile(handWritten);
      evaluateProject();

      assertPluginArgs(handWritten);
    }

    @Test
    @DisplayName("-parameters and an -implicit policy written as GStrings are not added again")
    void plugin_addsNoCompilerFlagTwice_whenBuildWritesThemInGStrings() {
      applyPlugin();
      addToEveryCompile(new GStringImpl(new Object[] {"parameters"}, new String[] {"-", ""}));
      addToEveryCompile(new GStringImpl(new Object[] {"none"}, new String[] {"-implicit:", ""}));
      evaluateProject();

      assertThat(javaCompileTasks())
          .allSatisfy(
              task ->
                  assertThat(task.getOptions().getAllCompilerArgs())
                      .filteredOn(arg -> arg.equals("-parameters") || arg.startsWith("-implicit:"))
                      .containsExactly("-parameters", "-implicit:none"));
    }

    @Test
    @DisplayName("naming the checker in a Groovy GString is the only checker argument")
    void plugin_addsNoCheckerArg_whenBuildNamesCheckerInGString() {
      applyPlugin();
      addToEveryCompile(
          new GStringImpl(
              new Object[] {"warn"}, new String[] {"-Xplugin:HKJChecker severity=", ""}));
      evaluateProject();

      assertPluginArgs("-Xplugin:HKJChecker severity=warn");
    }

    @Test
    @DisplayName(
        "naming the checker after the plugin configures the task is the only checker argument")
    void plugin_addsNoCheckerArg_whenBuildNamesCheckerLater() {
      applyPlugin();
      evaluateProject();
      // As an afterEvaluate registered after the plugin's, or a doFirst, would
      javaCompileTasks()
          .forEach(
              task -> task.getOptions().getCompilerArgs().add("-Xplugin:HKJChecker severity=warn"));

      assertPluginArgs("-Xplugin:HKJChecker severity=warn");
    }

    @Test
    @DisplayName("an argument provider naming the checker is the only checker argument")
    void plugin_addsNoCheckerArg_whenAProviderNamesChecker() {
      CommandLineArgumentProvider before = () -> List.of("-Xplugin:HKJChecker severity=warn");
      CommandLineArgumentProvider after = () -> List.of("-Xplugin:HKJChecker disable=raw-kind");
      applyPlugin();
      project
          .getTasks()
          .named(
              "compileJava",
              JavaCompile.class,
              task -> task.getOptions().getCompilerArgumentProviders().add(before));
      evaluateProject();
      // One provider ahead of the plugin's in the list, the other behind it
      compileTask("compileTestJava").getOptions().getCompilerArgumentProviders().add(after);

      assertThat(pluginArgs("compileJava")).containsExactly("-Xplugin:HKJChecker severity=warn");
      assertThat(pluginArgs("compileTestJava"))
          .containsExactly("-Xplugin:HKJChecker disable=raw-kind");
    }

    @Test
    @DisplayName(
        "an argument provider naming the checker in a Groovy GString is the only checker argument")
    void plugin_addsNoCheckerArg_whenAProviderNamesCheckerInGString() {
      // A Groovy provider's list holds its GStrings, whatever asArguments declares
      List<?> gstrings =
          List.of(
              new GStringImpl(
                  new Object[] {"warn"}, new String[] {"-Xplugin:HKJChecker severity=", ""}));
      @SuppressWarnings("unchecked") // the erasure a Groovy provider relies on
      Iterable<String> args = (Iterable<String>) gstrings;
      applyPlugin();
      evaluateProject();
      javaCompileTasks()
          .forEach(task -> task.getOptions().getCompilerArgumentProviders().add(() -> args));

      assertPluginArgs("-Xplugin:HKJChecker severity=warn");
    }

    @Test
    @DisplayName(
        "names the checker beside an argument provider that asks the others for theirs, as the"
            + " plugin's does")
    void plugin_namesChecker_besideAProviderThatAsksTheOthers() {
      applyPlugin();
      evaluateProject();
      JavaCompile task = compileTask("compileJava");
      List<CommandLineArgumentProvider> providers =
          task.getOptions().getCompilerArgumentProviders();
      providers.add(
          new CommandLineArgumentProvider() {
            @Override
            public Iterable<String> asArguments() {
              boolean named =
                  providers.stream()
                      .filter(provider -> provider != this)
                      .anyMatch(
                          provider ->
                              StreamSupport.stream(provider.asArguments().spliterator(), false)
                                  .anyMatch("-Xplugin:Other"::equals));
              return named ? List.of() : List.of("-Xplugin:Other");
            }
          });

      assertThat(pluginArgs(task)).containsExactly("-Xplugin:HKJChecker", "-Xplugin:Other");
    }

    @Test
    @DisplayName("an argument provider naming another plugin gets the checker's added beside it")
    void plugin_addsCheckerArg_besideAProviderOfAnotherPlugin() {
      applyPlugin();
      evaluateProject();
      javaCompileTasks()
          .forEach(
              task ->
                  task.getOptions()
                      .getCompilerArgumentProviders()
                      .add(() -> List.of("-Xplugin:ErrorProne")));

      assertPluginArgs("-Xplugin:HKJChecker", "-Xplugin:ErrorProne");
    }

    @Test
    @DisplayName("a task whose compiler args the build replaces still names the checker")
    void plugin_keepsCheckerArg_whenBuildReplacesCompilerArgs() {
      applyPlugin();
      evaluateProject();
      javaCompileTasks().forEach(task -> task.getOptions().setCompilerArgs(List.of("-Xlint:all")));

      assertPluginArgs("-Xplugin:HKJChecker");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "-Xplugin:ErrorProne -XepDisableAllChecks",
          "-Xplugin:HKJCheckerX",
          "-Xplugin: HKJChecker",
          "-Xplugin: "
        })
    @DisplayName("naming another plugin, as javac reads it, gets the checker's added beside it")
    void plugin_addsCheckerArg_besideAnotherPlugin(String other) {
      applyPlugin();
      addToEveryCompile(other);
      evaluateProject();

      assertPluginArgs(other, "-Xplugin:HKJChecker");
    }
  }

  @Nested
  @DisplayName("skills in a multi-project build")
  class MultiProjectSkills {

    private Project root;
    private Project app;
    private Project lib;

    @BeforeEach
    void setUp(@TempDir Path dir) {
      root = ProjectBuilder.builder().withProjectDir(dir.toFile()).withName("root").build();
      app = ProjectBuilder.builder().withParent(root).withName("app").build();
      lib = ProjectBuilder.builder().withParent(root).withName("lib").build();
      app.getPluginManager().apply("io.github.higher-kinded-j.hkj");
      lib.getPluginManager().apply("io.github.higher-kinded-j.hkj");
    }

    private Directory rootSkills() {
      return root.getLayout().getProjectDirectory().dir(".claude/skills");
    }

    @Test
    @DisplayName("every project that applies the plugin installs, at the root of the build")
    void everyProjectInstalls_atTheRoot() {
      for (Project module : List.of(app, lib)) {
        assertThat(module.getTasks().getByName("hkjInstallSkills"))
            .isInstanceOfSatisfying(
                HKJInstallSkillsTask.class,
                install -> assertThat(install.getOutputDirs().get()).containsExactly(rootSkills()));
      }
    }

    @Test
    @DisplayName(
        "skillsDirs names the folders at the root of the build that a project installs into")
    void skillsDirs_nameTheFoldersAtTheRoot() {
      app.getExtensions()
          .getByType(HKJExtension.class)
          .getSkillsDirs()
          .set(List.of(".claude/skills", ".agents/skills"));
      HKJInstallSkillsTask install =
          (HKJInstallSkillsTask) app.getTasks().getByName("hkjInstallSkills");

      assertThat(install.getOutputDirs().get())
          .containsExactly(
              rootSkills(), root.getLayout().getProjectDirectory().dir(".agents/skills"));
      assertThat(install.getInstallDirs())
          .containsExactly(
              rootSkills().getAsFile(),
              root.getLayout().getProjectDirectory().dir(".agents/skills").getAsFile());
    }

    @Test
    @SuppressWarnings("removal") // outputDir is deprecated, and still honoured
    @DisplayName(
        "the deprecated outputDir names the first folder, and setting it replaces that one")
    void deprecatedOutputDir_replacesTheFirstFolder() {
      app.getExtensions()
          .getByType(HKJExtension.class)
          .getSkillsDirs()
          .set(List.of(".claude/skills", ".agents/skills"));
      HKJInstallSkillsTask install =
          (HKJInstallSkillsTask) app.getTasks().getByName("hkjInstallSkills");
      assertThat(install.getOutputDir().get()).isEqualTo(rootSkills());

      Directory elsewhere = root.getLayout().getProjectDirectory().dir("elsewhere");
      install.getOutputDir().set(elsewhere);

      assertThat(install.getInstallDirs())
          .containsExactly(
              elsewhere.getAsFile(),
              root.getLayout().getProjectDirectory().dir(".agents/skills").getAsFile());

      // An outputDir with no value replaces no folder
      install.getOutputDir().set(app.getProviders().<Directory>provider(() -> null));
      assertThat(install.getInstallDirs())
          .containsExactly(
              rootSkills().getAsFile(),
              root.getLayout().getProjectDirectory().dir(".agents/skills").getAsFile());
    }

    @Test
    @DisplayName("skills = true in a project runs its own install before its classes")
    void skillsInAProject_runItsInstallBeforeItsClasses() {
      lib.getExtensions().getByType(HKJExtension.class).getSkills().set(true);
      ((ProjectInternal) app).evaluate();
      ((ProjectInternal) lib).evaluate();

      assertThat(dependenciesOf(lib.getTasks().getByName("classes")))
          .contains(lib.getTasks().getByName("hkjInstallSkills"));
      assertThat(dependenciesOf(app.getTasks().getByName("classes")))
          .doesNotContain(app.getTasks().getByName("hkjInstallSkills"));
    }

    private static Set<Task> dependenciesOf(Task task) {
      return Set.copyOf(task.getTaskDependencies().getDependencies(task));
    }

    @Test
    @DisplayName("an install task the build registers in a project defaults to the root too")
    void buildRegisteredTask_defaultsToTheRoot() {
      HKJInstallSkillsTask own =
          lib.getTasks().register("installOwn", HKJInstallSkillsTask.class).get();

      assertThat(own.getOutputDirs().get()).containsExactly(rootSkills());
    }
  }

  @Nested
  @DisplayName("custom source sets")
  class CustomSourceSets {

    @Test
    @DisplayName(
        "registers hkj-processor-plugins and hkj-checker on a custom source set's processor"
            + " classpath")
    void plugin_registersProcessors_onCustomSourceSet() {
      // Because -Xplugin:HKJChecker is applied to every JavaCompile task, any extra source
      // set (e.g., integrationTest) must also have the checker and processor JARs on its
      // annotation processor classpath. Using SourceSetContainer.all(...) in the plugin
      // ensures both existing and newly-created source sets are covered.
      applyPlugin();
      project.getExtensions().getByType(SourceSetContainer.class).create("integrationTest");
      evaluateProject();

      assertThat(dependencyNotations("integrationTestAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-processor-plugins"))
          .anyMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("skips hkj-checker on custom source set when checks are disabled")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void plugin_skipsCheckerOnCustomSourceSet_whenDisabled() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getChecks().getPathTypeMismatch().set(false);
      project.getExtensions().getByType(SourceSetContainer.class).create("integrationTest");
      evaluateProject();

      assertThat(dependencyNotations("integrationTestAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-processor-plugins"))
          .noneMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("adds the @HkjHttpClient processor to a custom source set when spring is enabled")
    void plugin_addsClientProcessor_onCustomSourceSet() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getSpring().set(true);
      project.getExtensions().getByType(SourceSetContainer.class).create("integrationTest");
      evaluateProject();

      assertThat(dependencyNotations("integrationTestAnnotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-spring-boot-client-processor"));
    }
  }

  @Nested
  @DisplayName("Javadoc release")
  class JavadocRelease {

    @TempDir Path dir;

    /** A javadoc tool that reports {@code version}, which differs from the JDK running the test. */
    private JavadocTool toolAt(int version) {
      Directory home = project.getLayout().getProjectDirectory();
      JavaInstallationMetadata metadata =
          new JavaInstallationMetadata() {
            @Override
            public JavaLanguageVersion getLanguageVersion() {
              return JavaLanguageVersion.of(version);
            }

            @Override
            public String getJavaRuntimeVersion() {
              return String.valueOf(version);
            }

            @Override
            public String getJvmVersion() {
              return String.valueOf(version);
            }

            @Override
            public String getVendor() {
              return "stub";
            }

            @Override
            public Directory getInstallationPath() {
              return home;
            }

            @Override
            public boolean isCurrentJvm() {
              return false;
            }
          };
      return new JavadocTool() {
        @Override
        public JavaInstallationMetadata getMetadata() {
          return metadata;
        }

        @Override
        public RegularFile getExecutablePath() {
          return home.file("javadoc");
        }
      };
    }

    private String writtenOptions(Javadoc task) throws IOException {
      Path file = dir.resolve(task.getName() + ".options");
      task.getOptions().write(file.toFile());
      return Files.readString(file);
    }

    @Test
    @DisplayName("passes --release at the javadoc tool's version, not Gradle's own")
    void addsTheToolsRelease() throws IOException {
      Javadoc task = project.getTasks().register("doc", Javadoc.class).get();
      task.getJavadocTool().set(toolAt(99));

      HKJPlugin.addReleaseUnlessSet(task);

      assertThat(writtenOptions(task)).contains("--release '99'");
    }

    @Test
    @DisplayName("passes no --release beside a -source the task sets")
    void keepsTheTasksSource() throws IOException {
      Javadoc task = project.getTasks().register("doc", Javadoc.class).get();
      task.getJavadocTool().set(toolAt(99));
      task.getOptions().setSource("25");

      HKJPlugin.addReleaseUnlessSet(task);

      assertThat(writtenOptions(task)).contains("-source '25'").doesNotContain("--release");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"source", "-source", "-release"})
    @DisplayName("keeps a -source or --release the task adds by name")
    void keepsALanguageLevelAddedByName(String option) throws IOException {
      Javadoc task = project.getTasks().register("doc", Javadoc.class).get();
      task.getJavadocTool().set(toolAt(99));
      ((StandardJavadocDocletOptions) task.getOptions()).addStringOption(option, "21");

      HKJPlugin.addReleaseUnlessSet(task);

      assertThat(writtenOptions(task)).contains("'21'").doesNotContain("'99'");
    }
  }

  @Nested
  @DisplayName("checks configuration")
  class ChecksConfigurationTests {

    @Test
    @DisplayName("has no public disable method")
    void checksExtension_hasNoDisableMethod() {
      boolean hasDisable =
          List.of(HKJChecksExtension.class.getMethods()).stream()
              .anyMatch(m -> m.getName().equals("disable"));
      assertThat(hasDisable).isFalse();
    }

    @Test
    @DisplayName("normalises global and per-check severity values case-insensitively")
    void severity_normalisesCaseInsensitively() {
      applyPlugin();
      HKJChecksExtension checks = project.getExtensions().getByType(HKJExtension.class).getChecks();

      checks.severity("WARNING");
      checks.severity("migration-nudge", "Off");
      checks.severity("discarded-effect", "Error");
      checks.severity("raw-kind", "WaRnInG");

      assertThat(checks.globalSeverityOrNull()).isEqualTo("warn");
      assertThat(checks.checkSeveritiesSnapshot())
          .containsEntry("migration-nudge", "off")
          .containsEntry("discarded-effect", "error")
          .containsEntry("raw-kind", "warn");
    }

    @Test
    @DisplayName("rejects off as global severity")
    void severity_rejectsGlobalOff() {
      applyPlugin();
      HKJChecksExtension checks = project.getExtensions().getByType(HKJExtension.class).getChecks();

      assertThatThrownBy(() -> checks.severity("off"))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("enabled = false");
      assertThatThrownBy(() -> checks.severity("OFF"))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("enabled = false");
    }

    @Test
    @DisplayName("rejects blank or invalid severities and blank check IDs")
    void severity_rejectsInvalidInputs() {
      applyPlugin();
      HKJChecksExtension checks = project.getExtensions().getByType(HKJExtension.class).getChecks();

      assertThatThrownBy(() -> checks.severity(" "))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("must not be blank");
      assertThatThrownBy(() -> checks.severity("info"))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("Invalid HKJ global check severity");
      assertThatThrownBy(() -> checks.severity(" ", "warn"))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("check ID must not be blank");
      assertThatThrownBy(() -> checks.severity("raw-kind", "info"))
          .isInstanceOf(GradleException.class)
          .hasMessageContaining("Invalid HKJ check severity");
    }

    @Test
    @DisplayName("enabled takes precedence over deprecated pathTypeMismatch")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void enabled_takesPrecedenceOverPathTypeMismatch() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getChecks().getEnabled().set(true);
      ext.getChecks().getPathTypeMismatch().set(false);
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .anyMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("falls back to deprecated pathTypeMismatch when enabled is absent")
    @SuppressWarnings("removal") // Tests deprecated compatibility property until removal in 0.8.0
    void pathTypeMismatch_fallbackWhenEnabledAbsent() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getChecks().getPathTypeMismatch().set(false);
      evaluateProject();

      assertThat(dependencyNotations("annotationProcessor"))
          .noneMatch(dep -> dep.contains("hkj-checker"));
    }

    @Test
    @DisplayName("fails on unknown check ID when version matches plugin version")
    void unknownCheckId_failsWhenVersionMatchesPlugin() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getChecks().severity("non-existent-check", "warn");

      assertThatThrownBy(HKJPluginTest.this::evaluateProject)
          .hasRootCauseInstanceOf(GradleException.class)
          .hasStackTraceContaining("Unknown HKJ check ID: non-existent-check")
          .hasStackTraceContaining("migration-nudge");
    }

    @Test
    @DisplayName("passes unknown check ID through when version differs from plugin version")
    void unknownCheckId_passesThroughWhenVersionDiffers() {
      applyPlugin();
      HKJExtension ext = project.getExtensions().getByType(HKJExtension.class);
      ext.getVersion().set("0.9.9-TEST");
      ext.getChecks().severity("future-check", "warn");
      evaluateProject();

      JavaCompile compileJava = project.getTasks().named("compileJava", JavaCompile.class).get();
      CheckerArgument provider =
          compileJava.getOptions().getCompilerArgumentProviders().stream()
              .filter(CheckerArgument.class::isInstance)
              .map(CheckerArgument.class::cast)
              .findFirst()
              .orElseThrow();
      assertThat(provider.asArguments())
          .containsExactly("-Xplugin:HKJChecker severity:future-check=warn");
    }

    @Test
    @DisplayName("CheckerArgument tracks configured options as @Input, not asArguments()")
    void checkerArgument_annotatesConfiguredOptionsNotAsArguments() throws NoSuchMethodException {
      assertThat(
              CheckerArgument.class.getMethod("getGlobalSeverity").isAnnotationPresent(Input.class))
          .isTrue();
      assertThat(
              CheckerArgument.class
                  .getMethod("getCheckSeverities")
                  .isAnnotationPresent(Input.class))
          .isTrue();
      assertThat(CheckerArgument.class.getMethod("asArguments").isAnnotationPresent(Input.class))
          .isFalse();
    }

    @Test
    @DisplayName("formatArgument emits disable and severity directives in deterministic order")
    void formatArgument_emitsDirectives() {
      assertThat(CheckerArgument.formatArgument(null, Map.of())).isEqualTo("-Xplugin:HKJChecker");
      assertThat(
              CheckerArgument.formatArgument(
                  "warn",
                  Map.of(
                      "migration-nudge", "off",
                      "raw-kind", "off",
                      "discarded-effect", "error")))
          .isEqualTo(
              "-Xplugin:HKJChecker severity=warn disable=migration-nudge,raw-kind"
                  + " severity:discarded-effect=error");
    }
  }
}
