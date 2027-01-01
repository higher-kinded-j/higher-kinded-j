// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("HKJLifecycleParticipant")
class HKJLifecycleParticipantTest {

  private static final String COMPILER_PLUGIN_KEY =
      "org.apache.maven.plugins:maven-compiler-plugin";

  private HKJLifecycleParticipant participant;
  private MavenProject project;
  private HKJConfiguration previewConfig;

  @BeforeEach
  void setUp() {
    participant = new HKJLifecycleParticipant();
    project = new MavenProject();
    project.setBuild(new Build());
    previewConfig = new HKJConfiguration("0.3.7", true, false, false, true);
  }

  /** Links {@code link} to {@code target}, skipping the test where the system refuses. */
  private static Path link(Path link, Path target) throws IOException {
    try {
      return Files.createSymbolicLink(link, target);
    } catch (UnsupportedOperationException | FileSystemException refused) {
      return Assumptions.abort(
          "no symbolic link can be made here (Windows needs Developer Mode or an administrator): "
              + refused);
    }
  }

  private Plugin compilerPlugin() {
    for (Plugin plugin : project.getBuildPlugins()) {
      if (COMPILER_PLUGIN_KEY.equals(plugin.getKey())) {
        return plugin;
      }
    }
    throw new AssertionError("maven-compiler-plugin was not registered");
  }

  private Plugin addCompilerPlugin(Xpp3Dom config, PluginExecution... executions) {
    Plugin plugin = new Plugin();
    plugin.setGroupId("org.apache.maven.plugins");
    plugin.setArtifactId("maven-compiler-plugin");
    if (config != null) {
      plugin.setConfiguration(config);
    }
    for (PluginExecution execution : executions) {
      plugin.addExecution(execution);
    }
    project.getBuild().addPlugin(plugin);
    return plugin;
  }

  private Xpp3Dom pluginConfig() {
    return (Xpp3Dom) compilerPlugin().getConfiguration();
  }

  private static PluginExecution execution(String id) {
    PluginExecution execution = new PluginExecution();
    execution.setId(id);
    return execution;
  }

  private static Xpp3Dom dom(String name) {
    return new Xpp3Dom(name);
  }

  private static Xpp3Dom path(String artifactId, String version) {
    Xpp3Dom path = dom("path");
    child(path, "groupId", "com.example");
    child(path, "artifactId", artifactId);
    child(path, "version", version);
    return path;
  }

  private static Xpp3Dom arg(String value) {
    Xpp3Dom arg = dom("arg");
    arg.setValue(value);
    return arg;
  }

  private static void child(Xpp3Dom parent, String name, String value) {
    Xpp3Dom c = dom(name);
    c.setValue(value);
    parent.addChild(c);
  }

  private static List<String> processorArtifactIds(Xpp3Dom parent, String childName) {
    Xpp3Dom child = parent.getChild(childName);
    if (child == null) {
      return List.of();
    }
    return Arrays.stream(child.getChildren("path"))
        .map(p -> p.getChild("artifactId").getValue())
        .toList();
  }

  private static List<String> argValues(Xpp3Dom parent, String childName) {
    Xpp3Dom child = parent.getChild(childName);
    if (child == null) {
      return List.of();
    }
    // Maven reads every child, whatever its element name.
    return Arrays.stream(child.getChildren()).map(Xpp3Dom::getValue).toList();
  }

  @Nested
  @DisplayName("plugin-level configuration")
  class PluginLevel {

    @Test
    @DisplayName("creates annotationProcessorPaths and compilerArgs when absent")
    void createsDefaults_whenAbsent() {
      addCompilerPlugin(null);

      participant.configureCompilerPlugin(project, previewConfig);

      Xpp3Dom cfg = (Xpp3Dom) compilerPlugin().getConfiguration();
      assertThat(processorArtifactIds(cfg, "annotationProcessorPaths"))
          .contains("hkj-processor-plugins", "hkj-checker");
      assertThat(argValues(cfg, "compilerArgs")).contains("-Xplugin:HKJChecker", "-parameters");
    }

    @Test
    @DisplayName(
        "leaves testAnnotationProcessorPaths alone, which maven-compiler-plugin does not read")
    void leavesTestAnnotationProcessorPaths() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom testPaths = dom("testAnnotationProcessorPaths");
      testPaths.addChild(path("user-test-processor", "1.0"));
      cfg.addChild(testPaths);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(processorArtifactIds(pluginConfig(), "testAnnotationProcessorPaths"))
          .containsExactly("user-test-processor");
    }

    @Test
    @DisplayName("appends -Xplugin:HKJChecker to pre-existing testCompilerArgs")
    void patchesTestCompilerArgs_whenUserDeclared() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom testArgs = dom("testCompilerArgs");
      testArgs.addChild(arg("--user-test-arg"));
      cfg.addChild(testArgs);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, previewConfig);

      Xpp3Dom finalCfg = (Xpp3Dom) compilerPlugin().getConfiguration();
      assertThat(argValues(finalCfg, "testCompilerArgs"))
          .containsExactlyInAnyOrder("--user-test-arg", "-Xplugin:HKJChecker", "-parameters");
    }

    @Test
    @DisplayName("adds no -Xplugin:HKJChecker beside one the build writes with options")
    void keepsHandWrittenCheckerArg() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom args = dom("compilerArgs");
      args.addChild(arg("-Xplugin:HKJChecker severity=warn"));
      cfg.addChild(args);
      Xpp3Dom testArgs = dom("testCompilerArgs");
      testArgs.addChild(arg("-Xplugin:HKJChecker\tdisable=raw-kind"));
      cfg.addChild(testArgs);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(argValues(pluginConfig(), "compilerArgs"))
          .containsExactly("-Xplugin:HKJChecker severity=warn", "-parameters");
      assertThat(argValues(pluginConfig(), "testCompilerArgs"))
          .containsExactly("-Xplugin:HKJChecker\tdisable=raw-kind", "-parameters");
    }

    @Test
    @DisplayName("counts an argument under any element name, so none is added twice")
    void readsAnyArgElementName() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom args = dom("compilerArgs");
      child(args, "compilerArg", "-Xplugin:HKJChecker severity=warn");
      child(args, "compilerArg", "-parameters");
      cfg.addChild(args);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(argValues(pluginConfig(), "compilerArgs"))
          .containsExactly("-Xplugin:HKJChecker severity=warn", "-parameters");
    }

    @Test
    @DisplayName("adds -Xplugin:HKJChecker beside an argument javac reads as another plugin's")
    void addsCheckerBesideAnotherPlugin() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom args = dom("compilerArgs");
      args.addChild(arg("-Xplugin:ErrorProne -XepDisableAllChecks"));
      args.addChild(arg("-Xplugin:HKJCheckerX"));
      args.addChild(arg("-Xplugin: "));
      cfg.addChild(args);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(argValues(pluginConfig(), "compilerArgs"))
          .containsExactly(
              "-Xplugin:ErrorProne -XepDisableAllChecks",
              "-Xplugin:HKJCheckerX",
              "-Xplugin: ",
              "-parameters",
              "-Xplugin:HKJChecker");
    }

    @Test
    @DisplayName("does not create testCompilerArgs, which would replace compilerArgs for tests")
    void doesNotCreateTestCompilerArgs_whenAbsent() {
      addCompilerPlugin(null);

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(pluginConfig().getChild("testCompilerArgs")).isNull();
      assertThat(pluginConfig().getChild("testAnnotationProcessorPaths")).isNull();
    }
  }

  @Nested
  @DisplayName("execution-level configuration")
  class ExecutionLevel {

    @Test
    @DisplayName("appends -Xplugin:HKJChecker to execution-level compilerArgs override")
    void patchesExecutionCompilerArgs() {
      Xpp3Dom execConfig = dom("configuration");
      Xpp3Dom args = dom("compilerArgs");
      args.addChild(arg("--user-arg"));
      execConfig.addChild(args);

      PluginExecution execution = new PluginExecution();
      execution.setId("default-compile");
      execution.setConfiguration(execConfig);

      addCompilerPlugin(null, execution);

      participant.configureCompilerPlugin(project, previewConfig);

      Xpp3Dom finalExecConfig =
          (Xpp3Dom) compilerPlugin().getExecutions().get(0).getConfiguration();
      assertThat(argValues(finalExecConfig, "compilerArgs"))
          .containsExactlyInAnyOrder("--user-arg", "-Xplugin:HKJChecker", "-parameters");
    }

    @Test
    @DisplayName("configures lifecycle executions that carry no configuration of their own")
    void configuresExecutionsWithoutConfig() {
      // Maven's lifecycle injection gives default-compile and default-testCompile no
      // configuration, and they then read nothing from the plugin level.
      addCompilerPlugin(null, execution("default-compile"), execution("default-testCompile"));

      participant.configureCompilerPlugin(project, previewConfig);

      for (PluginExecution execution : compilerPlugin().getExecutions()) {
        Xpp3Dom cfg = (Xpp3Dom) execution.getConfiguration();
        assertThat(cfg).as(execution.getId()).isNotNull();
        assertThat(cfg.getChild("release").getValue()).isEqualTo("25");
        assertThat(cfg.getChild("enablePreview").getValue()).isEqualTo("true");
        assertThat(processorArtifactIds(cfg, "annotationProcessorPaths"))
            .containsExactlyInAnyOrder("hkj-processor-plugins", "hkj-checker");
        assertThat(argValues(cfg, "compilerArgs"))
            .containsExactlyInAnyOrder("-parameters", "-Xplugin:HKJChecker");
      }
    }
  }

  @Nested
  @DisplayName("checks disabled")
  class ChecksDisabled {

    private HKJConfiguration disabledConfig() {
      return new HKJConfiguration("0.3.7", true, false, false, false);
    }

    @Test
    @DisplayName("does not add hkj-checker or -Xplugin:HKJChecker anywhere")
    void doesNotAddChecker_whenDisabled() {
      Xpp3Dom cfg = dom("configuration");
      cfg.addChild(dom("testCompilerArgs"));
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, disabledConfig());

      Xpp3Dom finalCfg = (Xpp3Dom) compilerPlugin().getConfiguration();
      assertThat(processorArtifactIds(finalCfg, "annotationProcessorPaths"))
          .contains("hkj-processor-plugins")
          .doesNotContain("hkj-checker");
      assertThat(argValues(finalCfg, "testCompilerArgs"))
          .contains("-parameters")
          .doesNotContain("-Xplugin:HKJChecker");
      assertThat(argValues(finalCfg, "compilerArgs"))
          .contains("-parameters")
          .doesNotContain("-Xplugin:HKJChecker");
    }
  }

  @Nested
  @DisplayName("spring integration")
  class SpringIntegration {

    private HKJConfiguration springConfig() {
      return new HKJConfiguration("0.3.7", true, true, false, true);
    }

    @Test
    @DisplayName("adds the @HkjHttpClient processor to the compile and testCompile executions")
    void addsClientProcessor_whenSpringEnabled() {
      addCompilerPlugin(null, execution("default-compile"), execution("default-testCompile"));

      participant.configureCompilerPlugin(project, springConfig());

      assertThat(processorArtifactIds(pluginConfig(), "annotationProcessorPaths"))
          .containsExactlyInAnyOrder(
              "hkj-processor-plugins", "hkj-checker", "hkj-spring-boot-client-processor");
      for (PluginExecution execution : compilerPlugin().getExecutions()) {
        assertThat(
                processorArtifactIds(
                    (Xpp3Dom) execution.getConfiguration(), "annotationProcessorPaths"))
            .as(execution.getId())
            .containsExactlyInAnyOrder(
                "hkj-processor-plugins", "hkj-checker", "hkj-spring-boot-client-processor");
      }
    }

    @Test
    @DisplayName("keeps a processor path the user already declares, without a duplicate")
    void keepsUserClientProcessor_withoutDuplicate() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom paths = dom("annotationProcessorPaths");
      Xpp3Dom userPath = dom("path");
      child(userPath, "groupId", "io.github.higher-kinded-j");
      child(userPath, "artifactId", "hkj-spring-boot-client-processor");
      child(userPath, "version", "0.4.7");
      paths.addChild(userPath);
      cfg.addChild(paths);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(project, springConfig());

      assertThat(processorArtifactIds(pluginConfig(), "annotationProcessorPaths"))
          .containsExactlyInAnyOrder(
              "hkj-spring-boot-client-processor", "hkj-processor-plugins", "hkj-checker");
      assertThat(
              pluginConfig()
                  .getChild("annotationProcessorPaths")
                  .getChildren("path")[0]
                  .getChild("version")
                  .getValue())
          .isEqualTo("0.4.7");
    }

    @Test
    @DisplayName("adds no @HkjHttpClient processor when spring is disabled")
    void addsNoClientProcessor_whenSpringDisabled() {
      addCompilerPlugin(null, execution("default-compile"));

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(processorArtifactIds(pluginConfig(), "annotationProcessorPaths"))
          .doesNotContain("hkj-spring-boot-client-processor");
      assertThat(
              processorArtifactIds(
                  (Xpp3Dom) compilerPlugin().getExecutions().get(0).getConfiguration(),
                  "annotationProcessorPaths"))
          .doesNotContain("hkj-spring-boot-client-processor");
    }
  }

  @Nested
  @DisplayName("test assertions")
  class TestAssertions {

    private final HKJConfiguration on =
        new HKJConfiguration(
            "0.3.7", true, false, true, false, true, HKJConfiguration.DEFAULT_SKILLS_DIRS);

    private List<Dependency> hkjTest() {
      return project.getDependencies().stream()
          .filter(dep -> "hkj-test".equals(dep.getArtifactId()))
          .toList();
    }

    @Test
    @DisplayName("adds hkj-test in test scope at the plugin's version")
    void addsHkjTest_whenEnabled() {
      participant.configureDependencies(project, on);

      assertThat(hkjTest())
          .hasSize(1)
          .first()
          .satisfies(
              dep -> {
                assertThat(dep.getGroupId()).isEqualTo("io.github.higher-kinded-j");
                assertThat(dep.getScope()).isEqualTo("test");
                assertThat(dep.getVersion()).isEqualTo("0.3.7");
              });
    }

    @Test
    @DisplayName("adds no hkj-test by default")
    void addsNoHkjTest_byDefault() {
      participant.configureDependencies(project, previewConfig);

      assertThat(hkjTest()).isEmpty();
    }

    @Test
    @DisplayName("keeps an hkj-test the build declares itself, version and all")
    void keepsDeclaredHkjTest() {
      Dependency declared = new Dependency();
      declared.setGroupId("io.github.higher-kinded-j");
      declared.setArtifactId("hkj-test");
      declared.setVersion("0.3.1");
      declared.setScope("test");
      project.getDependencies().add(declared);

      participant.configureDependencies(project, on);

      assertThat(hkjTest()).containsExactly(declared);
      assertThat(declared.getVersion()).isEqualTo("0.3.1");
    }
  }

  @Nested
  @DisplayName("named processors")
  class NamedProcessors {

    /** The plugin's own release, which the build passes to the tests. */
    private static final String RELEASE =
        Objects.requireNonNull(
            System.getProperty("hkj.expectedVersion"),
            "hkj.expectedVersion is set by the Gradle test task: run the tests through Gradle");

    private static final String LENS = "org.higherkindedj.optics.processing.LensProcessor";
    private static final String COMPANION =
        "org.higherkindedj.optics.processing.CompanionAnnotationProcessor";
    private static final String CLIENT =
        "org.higherkindedj.spring.client.processor.HkjHttpClientProcessor";

    private List<String> processorNames(Xpp3Dom cfg) {
      return Arrays.stream(cfg.getChild("annotationProcessors").getChildren("annotationProcessor"))
          .map(Xpp3Dom::getValue)
          .toList();
    }

    private Xpp3Dom namingConfig(String... names) {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom processors = dom("annotationProcessors");
      for (String name : names) {
        child(processors, "annotationProcessor", name);
      }
      cfg.addChild(processors);
      return cfg;
    }

    @Test
    @DisplayName("adds HKJ's processors to a build that names its processors")
    void addsHkjProcessors_toNamedList() {
      addCompilerPlugin(namingConfig("lombok.launch.AnnotationProcessorHider$AnnotationProcessor"));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig()))
          .startsWith("lombok.launch.AnnotationProcessorHider$AnnotationProcessor")
          .contains(LENS, COMPANION)
          .doesNotContain(CLIENT)
          .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName(
        "adds the core and @HkjHttpClient processors with spring, repeating none the build names")
    void addsClientProcessors_whenSpringEnabled() {
      addCompilerPlugin(namingConfig(LENS));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, true, false, true));

      assertThat(processorNames(pluginConfig()))
          .contains(
              LENS,
              COMPANION,
              CLIENT,
              "org.higherkindedj.spring.client.processor.CompanionAnnotationProcessor")
          .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("adds no core name while the processor path pins hkj-processor at another release")
    void addsNoCoreNames_whenPathPinsAnotherRelease() {
      Xpp3Dom cfg = namingConfig(LENS);
      Xpp3Dom paths = dom("annotationProcessorPaths");
      Xpp3Dom pinned = dom("path");
      child(pinned, "groupId", "io.github.higher-kinded-j");
      child(pinned, "artifactId", "hkj-processor-plugins");
      child(pinned, "version", "0.4.10");
      paths.addChild(pinned);
      cfg.addChild(paths);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig())).containsExactly(LENS);
    }

    private Xpp3Dom versionlessPath(boolean useDepMgmt) {
      Xpp3Dom cfg = namingConfig(LENS);
      if (useDepMgmt) {
        child(cfg, "annotationProcessorPathsUseDepMgmt", "true");
      }
      Xpp3Dom paths = dom("annotationProcessorPaths");
      Xpp3Dom path = dom("path");
      child(path, "groupId", "io.github.higher-kinded-j");
      child(path, "artifactId", "hkj-processor-plugins");
      paths.addChild(path);
      cfg.addChild(paths);
      return cfg;
    }

    private void manage(String artifactId, String version) {
      if (project.getModel().getDependencyManagement() == null) {
        project.getModel().setDependencyManagement(new DependencyManagement());
      }
      Dependency managed = new Dependency();
      managed.setGroupId("io.github.higher-kinded-j");
      managed.setArtifactId(artifactId);
      managed.setVersion(version);
      project.getModel().getDependencyManagement().addDependency(managed);
    }

    @Test
    @DisplayName(
        "takes a versionless path's version from dependency management, as the compiler does")
    void addsNames_whenManagedVersionIsTheRelease() {
      manage("hkj-processor-plugins", RELEASE);
      addCompilerPlugin(versionlessPath(true));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig())).contains(LENS, COMPANION);
    }

    @Test
    @DisplayName("adds no core name when dependency management pins a versionless path elsewhere")
    void addsNoCoreNames_whenManagedVersionIsAnotherRelease() {
      manage("hkj-processor-plugins", "0.4.10");
      addCompilerPlugin(versionlessPath(true));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig())).containsExactly(LENS);
    }

    @Test
    @DisplayName("adds no core name when a versionless path's version cannot be established")
    void addsNoCoreNames_whenVersionUnknown() {
      addCompilerPlugin(versionlessPath(false));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig())).containsExactly(LENS);
    }

    @Test
    @DisplayName("adds no core name when dependency management pins hkj-processor elsewhere")
    void addsNoCoreNames_whenTransitiveProcessorManagedElsewhere() {
      manage("hkj-processor", "0.4.10");
      Xpp3Dom cfg = namingConfig(LENS);
      child(cfg, "annotationProcessorPathsUseDepMgmt", "true");
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(processorNames(pluginConfig())).containsExactly(LENS);
    }

    @Test
    @DisplayName("counts a processor under any element name, so none is added twice")
    void readsAnyElementName() {
      Xpp3Dom cfg = dom("configuration");
      Xpp3Dom processors = dom("annotationProcessors");
      child(processors, "processor", LENS);
      cfg.addChild(processors);
      addCompilerPlugin(cfg);

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, false, false, true));

      assertThat(
              Arrays.stream(pluginConfig().getChild("annotationProcessors").getChildren())
                  .map(Xpp3Dom::getValue)
                  .filter(LENS::equals))
          .hasSize(1);
    }

    @Test
    @DisplayName("leaves a named list alone when the build pins another release")
    void leavesNamedList_whenAnotherReleasePinned() {
      addCompilerPlugin(namingConfig(LENS));

      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(processorNames(pluginConfig())).containsExactly(LENS);
    }

    @Test
    @DisplayName("names no processor when the build names none, so javac discovers them")
    void namesNothing_whenBuildNamesNone() {
      addCompilerPlugin(null);

      participant.configureCompilerPlugin(
          project, new HKJConfiguration(RELEASE, true, true, false, true));

      assertThat(pluginConfig().getChild("annotationProcessors")).isNull();
    }
  }

  @Nested
  @DisplayName("skills")
  class Skills {

    private Plugin hkjPlugin() {
      Plugin plugin = new Plugin();
      plugin.setGroupId("io.github.higher-kinded-j");
      plugin.setArtifactId("hkj-maven-plugin");
      return plugin;
    }

    @Test
    @DisplayName("binds install-skills into the build")
    void bindsInstallSkills() {
      Plugin plugin = hkjPlugin();

      participant.bindInstallSkills(plugin);
      participant.bindInstallSkills(plugin);

      assertThat(plugin.getExecutions())
          .singleElement()
          .satisfies(
              execution -> {
                assertThat(execution.getGoals()).containsExactly("install-skills");
                assertThat(execution.getPhase()).isEqualTo("generate-resources");
              });
    }

    @Test
    @DisplayName("binds the install into the reactor's root")
    void installsIntoReactorRoot() {
      MavenProject parent = Sessions.project(new File("/repo"));
      MavenProject module = Sessions.project(new File("/repo/module"));

      assertThat(HKJLifecycleParticipant.skillsHome(List.of(module, parent), new File("/repo")))
          .containsSame(parent);
    }

    @Test
    @DisplayName("binds the install into the first project that asks when the root does not")
    void installsIntoFirstProject_whenRootDoesNotAsk() {
      MavenProject module = Sessions.project(new File("/repo/module"));
      MavenProject other = Sessions.project(new File("/repo/other"));

      assertThat(HKJLifecycleParticipant.skillsHome(List.of(module, other), new File("/repo")))
          .containsSame(module);
      assertThat(HKJLifecycleParticipant.skillsHome(List.of(), new File("/repo"))).isEmpty();
    }

    @Nested
    @DisplayName("installed skills")
    class InstalledSkillsReport {

      private static final String RELEASE = HKJConfiguration.bundledRelease().orElseThrow();

      private final List<String> warnings = new ArrayList<>();
      private final List<String> infos = new ArrayList<>();

      private void report(Path skills) {
        HKJLifecycleParticipant.reportInstalledSkills(skills, warnings::add, infos::add);
      }

      @Test
      @DisplayName(
          "at the root are reported once the build has run, if a project applies the plugin")
      void reportedAfterTheSession_whenAProjectAppliesThePlugin(@TempDir Path repo)
          throws IOException {
        MavenProject root = Sessions.project(repo.toFile());
        MavenProject module = Sessions.project(repo.resolve("module").toFile());
        Path skills = InstalledSkills.skillsIn(repo.toFile(), ".claude/skills");
        Files.createDirectories(skills.resolve("hkj-guide"));

        HKJLifecycleParticipant.reportAfterSession(
            Sessions.session(repo.toFile(), root, module), warnings::add, infos::add);
        assertThat(infos).isEmpty();

        module.getBuild().addPlugin(hkjPlugin());
        HKJLifecycleParticipant.reportAfterSession(
            Sessions.session(repo.toFile(), root, module), warnings::add, infos::add);
        assertThat(infos)
            .singleElement()
            .asString()
            .contains(skills + " do not say which Higher-Kinded-J release they describe");
      }

      @Test
      @DisplayName("in each folder skillsDirs names are reported, each on its own")
      void reportedInEachFolder(@TempDir Path repo) throws IOException {
        MavenProject root = Sessions.project(repo.toFile());
        Plugin plugin = hkjPlugin();
        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom dirs = new Xpp3Dom("skillsDirs");
        for (String folder : List.of(".claude/skills", ".agents/skills")) {
          Xpp3Dom dir = new Xpp3Dom("skillsDir");
          dir.setValue(folder);
          dirs.addChild(dir);
        }
        config.addChild(dirs);
        plugin.setConfiguration(config);
        root.getBuild().addPlugin(plugin);
        Path claude = repo.resolve(".claude/skills");
        Path agents = repo.resolve(".agents/skills");
        Files.createDirectories(claude.resolve("hkj-guide"));
        Files.writeString(
            claude.resolve(InstalledSkills.STAMP_FILE), InstalledSkills.stamp(RELEASE));
        Files.createDirectories(agents.resolve("hkj-guide"));
        Files.writeString(agents.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");

        HKJLifecycleParticipant.reportAfterSession(
            Sessions.session(repo.toFile(), root), warnings::add, infos::add);

        assertThat(warnings)
            .singleElement()
            .asString()
            .contains(agents + " describe Higher-Kinded-J 0.0.1");
        assertThat(infos).isEmpty();
      }

      @Test
      @DisplayName("left in .claude/skills, when the build names other folders, are reported")
      void leftInClaudeSkills_whenTheBuildNamesOthers(@TempDir Path repo) throws IOException {
        MavenProject root = Sessions.project(repo.toFile());
        MavenProject module = Sessions.project(repo.resolve("module").toFile());
        Plugin plugin = hkjPlugin();
        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom dirs = new Xpp3Dom("skillsDirs");
        dirs.setValue(".agents/skills");
        config.addChild(dirs);
        plugin.setConfiguration(config);
        root.getBuild().addPlugin(plugin);
        Path left = repo.resolve(".claude/skills");
        Files.createDirectories(left.resolve("hkj-guide"));
        Files.writeString(left.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
        Path inModule = repo.resolve("module/.claude/skills");
        Files.createDirectories(inModule.resolve("hkj-guide"));
        MavenSession session = Sessions.session(repo.toFile(), root, module);

        HKJLifecycleParticipant.reportAfterSession(session, warnings::add, infos::add);
        HKJLifecycleParticipant.reportStrayCopies(session, infos::add);

        assertThat(warnings).isEmpty();
        assertThat(infos)
            .hasSize(2)
            .anySatisfy(
                line ->
                    assertThat(line)
                        .contains(left + " are a copy this build no longer updates")
                        .contains("<skillsDir>.claude/skills</skillsDir>"))
            .anySatisfy(
                line ->
                    assertThat(line)
                        .contains(inModule + " are a copy this build no longer updates")
                        .contains("Remove the hkj-* directories")
                        .doesNotContain("Run mvn hkj:install-skills"));
      }

      @Test
      @DisplayName(
          "in a module's folder the build names from the root are to reinstall, not remove")
      void inAModulesFolderTheBuildNames_areToReinstall(@TempDir Path repo) throws IOException {
        MavenProject root = Sessions.project(repo.toFile());
        MavenProject module = Sessions.project(repo.resolve("module").toFile());
        MavenProject other = Sessions.project(repo.resolve("other").toFile());
        Plugin plugin = hkjPlugin();
        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom dirs = new Xpp3Dom("skillsDirs");
        dirs.setValue(".agents/skills,module/.agents/skills,module/.claude/skills");
        config.addChild(dirs);
        plugin.setConfiguration(config);
        root.getBuild().addPlugin(plugin);
        List<Path> installed =
            List.of(repo.resolve("module/.agents/skills"), repo.resolve("module/.claude/skills"));
        Path left = repo.resolve("other/.agents/skills");
        for (Path dir : Stream.concat(installed.stream(), Stream.of(left)).toList()) {
          Files.createDirectories(dir.resolve("hkj-guide"));
          Files.writeString(dir.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");
        }
        MavenSession session = Sessions.session(repo.toFile(), root, module, other);

        HKJLifecycleParticipant.reportAfterSession(session, warnings::add, infos::add);
        HKJLifecycleParticipant.reportStrayCopies(session, infos::add);

        // The module's folders are ones to reinstall, and only the other copy is one to remove
        assertThat(warnings)
            .hasSize(2)
            .anySatisfy(line -> assertThat(line).contains(installed.getFirst() + " describe"))
            .anySatisfy(line -> assertThat(line).contains(installed.getLast() + " describe"));
        assertThat(infos)
            .singleElement()
            .asString()
            .contains(left + " are a copy this build no longer updates");
      }

      @Test
      @DisplayName("of another release give one warning, naming both releases and the goal")
      void otherRelease_warns(@TempDir Path skills) throws IOException {
        Files.createDirectory(skills.resolve("hkj-guide"));
        Files.writeString(skills.resolve(InstalledSkills.STAMP_FILE), "version=0.0.1\n");

        report(skills);

        assertThat(warnings)
            .singleElement()
            .asString()
            .contains("describe Higher-Kinded-J 0.0.1, but this build's HKJ plugin is " + RELEASE)
            .contains("mvn hkj:install-skills");
        assertThat(infos).isEmpty();
      }

      @Test
      @DisplayName(
          "in a module, of another release or none, are a copy the build no longer updates")
      void inAModule_areAStrayCopy(@TempDir Path repo) throws IOException {
        List<MavenProject> applying = new ArrayList<>();
        for (String dir : List.of("", "app", "lib", "web", "current")) {
          applying.add(Sessions.project(repo.resolve(dir).toFile()));
        }
        Path skills = InstalledSkills.skillsIn(repo.toFile(), ".claude/skills");
        Files.createDirectories(skills.resolve("hkj-guide"));
        Files.createDirectories(repo.resolve("app/.claude/skills/hkj-guide"));
        Files.createDirectories(repo.resolve("lib/.claude/skills/my-own-skill"));
        Files.createDirectories(repo.resolve("web/.claude/skills/hkj-guide"));
        Files.writeString(repo.resolve("web/.claude/skills/.hkj-skills-version"), "version=0.0.1");
        // A copy stamped with this release is one an install keeps current, wherever it is
        Files.createDirectories(repo.resolve("current/.claude/skills/hkj-guide"));
        Files.writeString(
            repo.resolve("current/.claude/skills/.hkj-skills-version"),
            InstalledSkills.stamp(RELEASE));

        HKJLifecycleParticipant.reportStrayCopies(
            applying, List.of(skills), ".claude/skills", RELEASE, infos::add);

        assertThat(infos)
            .hasSize(2)
            .anySatisfy(
                line ->
                    assertThat(line)
                        .contains(repo.resolve("app/.claude/skills") + " are a copy this build"))
            .anySatisfy(
                line ->
                    assertThat(line)
                        .contains(repo.resolve("web/.claude/skills") + " are a copy this build"));
      }

      @Test
      @DisplayName("in any project of the reactor are reported, if a project applies the plugin")
      void inAnyProject_areReported_ifAProjectAppliesThePlugin(@TempDir Path repo)
          throws IOException {
        MavenProject root = Sessions.project(repo.toFile());
        MavenProject app = Sessions.project(repo.resolve("app").toFile());
        // mvn hkj:install-skills, run over the reactor, installed into a project that does not
        // apply the plugin too
        MavenProject lib = Sessions.project(repo.resolve("lib").toFile());
        Files.createDirectories(repo.resolve("lib/.claude/skills/hkj-guide"));

        HKJLifecycleParticipant.reportStrayCopies(
            Sessions.session(repo.toFile(), root, app, lib), infos::add);
        assertThat(infos).isEmpty();

        app.getBuild().addPlugin(hkjPlugin());
        HKJLifecycleParticipant.reportStrayCopies(
            Sessions.session(repo.toFile(), root, app, lib), infos::add);
        assertThat(infos)
            .singleElement()
            .asString()
            .contains(
                repo.resolve("lib/.claude/skills") + " are a copy this build no longer updates");
      }

      @Test
      @DisplayName("at the root, reached through a symbolic link, are not a copy in a module")
      void atTheRoot_throughALink_areNotAStrayCopy(@TempDir Path dir) throws IOException {
        Path repo = Files.createDirectory(dir.resolve("repo"));
        Path link = link(dir.resolve("link"), repo);
        Files.createDirectories(repo.resolve(".claude/skills/hkj-guide"));

        HKJLifecycleParticipant.reportStrayCopies(
            List.of(Sessions.project(link.toFile())),
            List.of(InstalledSkills.skillsIn(repo.toFile(), ".claude/skills")),
            ".claude/skills",
            RELEASE,
            infos::add);

        assertThat(infos).isEmpty();
      }

      @Test
      @DisplayName("without a stamp get an info line, and stamped with this release nothing")
      void unstamped_getAnInfoLine_andCurrentNothing(@TempDir Path skills) throws IOException {
        Files.createDirectory(skills.resolve("hkj-guide"));

        report(skills);
        assertThat(infos)
            .singleElement()
            .asString()
            .contains("do not say which Higher-Kinded-J release they describe");

        infos.clear();
        Files.writeString(
            skills.resolve(InstalledSkills.STAMP_FILE), InstalledSkills.stamp(RELEASE));
        report(skills);
        assertThat(warnings).isEmpty();
        assertThat(infos).isEmpty();
      }
    }

    @Test
    @DisplayName("keeps an install-skills execution the build declares")
    void keepsDeclaredExecution() {
      Plugin plugin = hkjPlugin();
      PluginExecution declared = execution("my-skills");
      declared.addGoal("install-skills");
      declared.setPhase("validate");
      plugin.addExecution(declared);

      participant.bindInstallSkills(plugin);

      assertThat(plugin.getExecutions()).containsExactly(declared);
    }
  }

  @Nested
  @DisplayName("preview")
  class Preview {

    private List<String> hkjArtifacts() {
      return hkjArtifacts(project);
    }

    private static List<String> hkjArtifacts(MavenProject project) {
      return project.getDependencies().stream()
          .filter(dep -> "io.github.higher-kinded-j".equals(dep.getGroupId()))
          .map(dep -> dep.getArtifactId() + ":" + dep.getVersion() + ":" + dep.getScope())
          .toList();
    }

    @Test
    @DisplayName("adds hkj-structured-jdk25 when preview is on, and not when it is off")
    void addsTheStructuredModule_whenPreviewOn() {
      participant.configureDependencies(
          project, new HKJConfiguration("0.3.7", false, false, false, true));
      assertThat(hkjArtifacts()).noneMatch(dep -> dep.startsWith("hkj-structured-jdk25"));

      participant.configureDependencies(
          project, new HKJConfiguration("0.3.7", true, false, false, true));
      assertThat(hkjArtifacts()).contains("hkj-structured-jdk25:0.3.7:compile");
    }

    @Test
    @DisplayName("accepts preview on JDK 25, and refuses any other JDK with what to do")
    void refusesAnotherJdk_whenPreviewOn() {
      HKJConfiguration on = new HKJConfiguration("0.3.7", true, false, false, true);
      HKJConfiguration off = new HKJConfiguration("0.3.7", false, false, false, true);

      assertThatCode(() -> HKJLifecycleParticipant.requirePreviewJdk(on, 25))
          .doesNotThrowAnyException();
      assertThatCode(() -> HKJLifecycleParticipant.requirePreviewJdk(off, 26))
          .doesNotThrowAnyException();
      assertThatThrownBy(() -> HKJLifecycleParticipant.requirePreviewJdk(on, 26))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("hkj-structured-jdk25, which runs only on JDK 25")
          .hasMessageContaining("Maven is running on JDK 26")
          .hasMessageContaining("JAVA_HOME")
          .hasMessageContaining("<preview>false</preview>")
          .hasMessageContaining("surefire's argLine");
    }

    @TempDir File root;

    private Plugin hkjPlugin(String preview) {
      Plugin plugin = new Plugin();
      plugin.setGroupId("io.github.higher-kinded-j");
      plugin.setArtifactId("hkj-maven-plugin");
      plugin.setVersion("0.3.7");
      Xpp3Dom config = dom("configuration");
      Xpp3Dom version = dom("version");
      version.setValue("0.3.7");
      config.addChild(version);
      Xpp3Dom previewNode = dom("preview");
      previewNode.setValue(preview);
      config.addChild(previewNode);
      plugin.setConfiguration(config);
      return plugin;
    }

    @Test
    @DisplayName("a project with preview on stops the build on another JDK, before it is changed")
    void stopsTheBuild_onAnotherJdk() {
      MavenProject refused = Sessions.project(root);
      refused.getBuild().addPlugin(hkjPlugin("true"));

      assertThatThrownBy(() -> participant.configureProjects(Sessions.session(root, refused), 26))
          .isInstanceOf(MavenExecutionException.class)
          .hasMessageContaining("Maven is running on JDK 26");
      assertThat(hkjArtifacts(refused)).isEmpty();
    }

    @Test
    @DisplayName("a project with preview on is configured on JDK 25, and with preview off anywhere")
    void configuresTheProject_onJdk25OrWithPreviewOff() throws MavenExecutionException {
      MavenProject onJdk25 = Sessions.project(root);
      onJdk25.getBuild().addPlugin(hkjPlugin("true"));
      participant.configureProjects(Sessions.session(root, onJdk25), 25);
      assertThat(hkjArtifacts(onJdk25)).contains("hkj-structured-jdk25:0.3.7:compile");

      MavenProject plain = Sessions.project(root);
      plain.getBuild().addPlugin(hkjPlugin("false"));
      participant.configureProjects(Sessions.session(root, plain), 26);
      assertThat(plain.getDependencies())
          .extracting(dep -> dep.getArtifactId())
          .contains("hkj-core")
          .doesNotContain("hkj-structured-jdk25");
    }

    @Test
    @DisplayName("a build that names its own compiler JDK is not judged by the JDK running Maven")
    void skipsTheJdkCheck_whenTheBuildNamesItsOwn() throws MavenExecutionException {
      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(project)).isFalse();

      Plugin toolchains = new Plugin();
      toolchains.setGroupId("org.apache.maven.plugins");
      toolchains.setArtifactId("maven-toolchains-plugin");
      MavenProject withToolchain = Sessions.project(root);
      withToolchain.getBuild().addPlugin(toolchains);
      withToolchain.getBuild().addPlugin(hkjPlugin("true"));

      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(withToolchain)).isTrue();
      participant.configureProjects(Sessions.session(root, withToolchain), 26);
      assertThat(hkjArtifacts(withToolchain)).contains("hkj-structured-jdk25:0.3.7:compile");
    }

    private MavenProject withCompiler(Xpp3Dom pluginConfig, PluginExecution... executions) {
      MavenProject own = Sessions.project(root);
      Plugin compiler = new Plugin();
      compiler.setGroupId("org.apache.maven.plugins");
      compiler.setArtifactId("maven-compiler-plugin");
      compiler.setConfiguration(pluginConfig);
      for (PluginExecution execution : executions) {
        compiler.addExecution(execution);
      }
      own.getBuild().addPlugin(compiler);
      return own;
    }

    private static Xpp3Dom configuration(String... settings) {
      Xpp3Dom config = dom("configuration");
      for (int i = 0; i < settings.length; i += 2) {
        Xpp3Dom child = dom(settings[i]);
        child.setValue(settings[i + 1]);
        config.addChild(child);
      }
      return config;
    }

    @Test
    @DisplayName("a compiler names its own JDK with a jdkToolchain, or an executable it forks")
    void namesItsOwnJdk_whenTheCompilerDoes() {
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("jdkToolchain", ""))))
          .isTrue();
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("executable", "/jdk25/bin/javac", "fork", "true"))))
          .isTrue();
      // An executable is used only by a compiler that forks
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("executable", "/jdk25/bin/javac"))))
          .isFalse();
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("executable", "/jdk25/bin/javac", "fork", "false"))))
          .isFalse();
      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(withCompiler(null))).isFalse();
    }

    @Test
    @DisplayName("a compiler names its own JDK through the maven.compiler properties too")
    void namesItsOwnJdk_whenPropertiesDo() {
      MavenProject fromProperties = Sessions.project(root);
      fromProperties.getProperties().setProperty("maven.compiler.executable", "/jdk25/bin/javac");
      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(fromProperties)).isFalse();
      fromProperties.getProperties().setProperty("maven.compiler.fork", "true");
      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(fromProperties)).isTrue();

      // The command line's properties count, and the configuration wins over a property
      Properties commandLine = new Properties();
      commandLine.setProperty("maven.compiler.fork", "true");
      commandLine.setProperty("maven.compiler.executable", "/jdk25/bin/javac");
      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(Sessions.project(root), commandLine))
          .isTrue();
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("fork", "false")), commandLine))
          .isFalse();
      assertThat(
              HKJLifecycleParticipant.choosesItsOwnJdk(
                  withCompiler(configuration("executable", "/jdk25/bin/javac")), commandLine))
          .isTrue();
    }

    @Test
    @DisplayName("preview keeps a module the build declares in a narrower scope, as it is")
    void keepsANarrowerDeclaration_whenPreviewIsOn() {
      MavenProject own = Sessions.project(root);
      Dependency testOnly = new Dependency();
      testOnly.setGroupId("io.github.higher-kinded-j");
      testOnly.setArtifactId("hkj-structured-jdk25");
      testOnly.setVersion("0.3.7");
      testOnly.setScope("test");
      own.getDependencies().add(testOnly);

      participant.configureDependencies(
          own, new HKJConfiguration("0.3.7", true, false, false, true));

      assertThat(hkjArtifacts(own)).contains("hkj-structured-jdk25:0.3.7:test");
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(own)).isFalse();
    }

    @Test
    @DisplayName("a compiler execution that names its own JDK counts, as the plugin's does")
    void namesItsOwnJdk_whenAnExecutionDoes() {
      PluginExecution compile = execution("default-compile");
      compile.setConfiguration(configuration("jdkToolchain", ""));

      assertThat(HKJLifecycleParticipant.choosesItsOwnJdk(withCompiler(null, compile))).isTrue();
    }

    @Test
    @DisplayName(
        "diagnostics sees the module, from preview or added by hand, but not in test scope")
    void diagnosticsSeesTheModule_whenItReachesTheRunClassPath() {
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(project)).isFalse();

      Dependency testOnly = new Dependency();
      testOnly.setGroupId("io.github.higher-kinded-j");
      testOnly.setArtifactId("hkj-structured-jdk25");
      testOnly.setScope("test");
      project.getDependencies().add(testOnly);
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(project)).isFalse();
      testOnly.setScope("provided");
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(project)).isFalse();
      testOnly.setScope("system");
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(project)).isFalse();
      testOnly.setScope("runtime");
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(project)).isTrue();
      testOnly.setScope("test");

      MavenProject withPreview = Sessions.project(root);
      participant.configureDependencies(
          withPreview, new HKJConfiguration("0.3.7", true, false, false, true));
      assertThat(HKJDiagnosticsMojo.declaresStructuredModule(withPreview)).isTrue();
    }
  }

  @Nested
  @DisplayName("release")
  class Release {

    @Test
    @DisplayName("sets release 25 without preview when the build names no release")
    void setsRelease_whenPreviewOffAndNoneNamed() {
      addCompilerPlugin(null, execution("default-compile"));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration("0.3.7", false, false, false, true));

      Xpp3Dom executionConfig =
          (Xpp3Dom) compilerPlugin().getExecutions().get(0).getConfiguration();
      assertThat(executionConfig.getChild("release").getValue()).isEqualTo("25");
      assertThat(executionConfig.getChild("enablePreview")).isNull();
    }

    @Test
    @DisplayName("keeps the build's own release when preview is off")
    void keepsNamedRelease_whenPreviewOff() {
      project.getProperties().setProperty("maven.compiler.release", "26");
      addCompilerPlugin(null, execution("default-compile"));

      participant.configureCompilerPlugin(
          project, new HKJConfiguration("0.3.7", false, false, false, true));

      Xpp3Dom executionConfig =
          (Xpp3Dom) compilerPlugin().getExecutions().get(0).getConfiguration();
      assertThat(executionConfig.getChild("release")).isNull();
    }

    @Test
    @DisplayName("leaves an execution's own release, and its preview, alone")
    void keepsExecutionsOwnRelease() {
      Xpp3Dom multiRelease = dom("configuration");
      child(multiRelease, "release", "17");
      PluginExecution java17 = execution("java17");
      java17.setConfiguration(multiRelease);
      addCompilerPlugin(null, execution("default-compile"), java17);

      participant.configureCompilerPlugin(project, previewConfig);

      Xpp3Dom java17Config = (Xpp3Dom) compilerPlugin().getExecutions().get(1).getConfiguration();
      assertThat(java17Config.getChild("release").getValue()).isEqualTo("17");
      assertThat(java17Config.getChild("enablePreview")).isNull();
      assertThat(processorArtifactIds(java17Config, "annotationProcessorPaths"))
          .contains("hkj-processor-plugins");
      Xpp3Dom defaultCompile = (Xpp3Dom) compilerPlugin().getExecutions().get(0).getConfiguration();
      assertThat(defaultCompile.getChild("release").getValue()).isEqualTo("25");
    }

    @Test
    @DisplayName("adds no compiler to a project that has none, such as a pom")
    void addsNoCompiler_whenAbsent() {
      participant.configureCompilerPlugin(project, previewConfig);

      assertThat(project.getBuildPlugins()).isEmpty();
    }
  }

  @Nested
  @DisplayName("surefire")
  class Surefire {

    private Plugin addSurefire(Xpp3Dom config, PluginExecution... executions) {
      Plugin surefire = new Plugin();
      surefire.setGroupId("org.apache.maven.plugins");
      surefire.setArtifactId("maven-surefire-plugin");
      if (config != null) {
        surefire.setConfiguration(config);
      }
      for (PluginExecution execution : executions) {
        surefire.addExecution(execution);
      }
      project.getBuild().addPlugin(surefire);
      return surefire;
    }

    @Test
    @DisplayName("adds --enable-preview to the argLine property, writing no element")
    void addsEnablePreview_toArgLineProperty() {
      Plugin surefire = addSurefire(null, execution("default-test"));

      participant.configureSurefirePlugin(project, previewConfig);

      assertThat(project.getProperties().getProperty("argLine")).isEqualTo("--enable-preview");
      assertThat(surefire.getConfiguration()).isNull();
      assertThat(surefire.getExecutions().get(0).getConfiguration()).isNull();
    }

    @Test
    @DisplayName("keeps what another plugin put in the argLine property, such as JaCoCo's agent")
    void keepsArgLinePropertyValue() {
      project.getProperties().setProperty("argLine", "-javaagent:jacoco.jar");

      participant.configureSurefirePlugin(project, previewConfig);

      assertThat(project.getProperties().getProperty("argLine"))
          .isEqualTo("-javaagent:jacoco.jar --enable-preview");
    }

    @Test
    @DisplayName("adds --enable-preview once to an <argLine> the build writes")
    void appendsToExplicitArgLine_once() {
      Xpp3Dom cfg = dom("configuration");
      child(cfg, "argLine", "-Xmx1g");
      Plugin surefire = addSurefire(cfg);

      participant.configureSurefirePlugin(project, previewConfig);
      participant.configureSurefirePlugin(project, previewConfig);

      assertThat(((Xpp3Dom) surefire.getConfiguration()).getChild("argLine").getValue())
          .isEqualTo("-Xmx1g --enable-preview");
      assertThat(project.getProperties().getProperty("argLine")).isEqualTo("--enable-preview");
    }

    @Test
    @DisplayName("leaves the argLine alone when preview is off")
    void leavesArgLine_whenPreviewOff() {
      participant.configureSurefirePlugin(
          project, new HKJConfiguration("0.3.7", false, false, false, true));

      assertThat(project.getProperties().getProperty("argLine")).isNull();
    }
  }

  @Nested
  @DisplayName("what it tells the diagnostics goal")
  class Marks {

    @TempDir File root;

    private Plugin declared() {
      Plugin plugin = new Plugin();
      plugin.setGroupId("io.github.higher-kinded-j");
      plugin.setArtifactId("hkj-maven-plugin");
      return plugin;
    }

    @Test
    @DisplayName("marks each project it configures, whichever of them loaded the extension")
    void marksEachProjectItConfigures() throws MavenExecutionException {
      MavenProject extension = Sessions.project(root);
      Plugin loaded = declared();
      loaded.setExtensions(true);
      extension.getBuild().addPlugin(loaded);
      // Declared without <extensions>, and configured all the same once a sibling has loaded it
      MavenProject sibling = Sessions.project(root);
      sibling.getBuild().addPlugin(declared());
      MavenProject without = Sessions.project(root);

      participant.configureProjects(Sessions.session(root, extension, sibling, without), 26);

      assertThat(HKJDiagnosticsMojo.hasConfigured(extension)).isTrue();
      assertThat(HKJDiagnosticsMojo.hasConfigured(sibling)).isTrue();
      assertThat(sibling.getDependencies())
          .extracting(dependency -> dependency.getArtifactId())
          .contains("hkj-core");
      assertThat(HKJDiagnosticsMojo.hasConfigured(without)).isFalse();
    }
  }

  @Nested
  @DisplayName("checks configuration")
  class ChecksWiring {

    @Test
    @DisplayName("adds checker dependency, processor path and formatted compiler arg when enabled")
    void addsCheckerAndFormattedArgWhenEnabled() {
      HKJConfiguration.ChecksConfiguration checks =
          new HKJConfiguration.ChecksConfiguration(
              true,
              "warn",
              java.util.Map.of("migration-nudge", "off", "discarded-effect", "error"),
              List.of());
      HKJConfiguration config =
          new HKJConfiguration(
              "0.3.7",
              false,
              false,
              false,
              false,
              true,
              HKJConfiguration.DEFAULT_SKILLS_DIRS,
              checks);

      compilerPlugin();
      participant.configureDependencies(project, config);
      participant.configureCompilerPlugin(project, config);

      assertThat(project.getDependencies())
          .extracting(d -> d.getArtifactId() + ":" + d.getScope())
          .contains("hkj-checker:provided");
      assertThat(annotationProcessorPaths(compilerConfig()))
          .contains("io.github.higher-kinded-j:hkj-checker:0.3.7");
      assertThat(compilerArgs(compilerConfig()))
          .contains(
              "-parameters",
              "-Xplugin:HKJChecker severity=warn disable=migration-nudge"
                  + " severity:discarded-effect=error");
    }

    @Test
    @DisplayName("omits checker dependency, processor path and compiler arg when disabled")
    void omitsCheckerWhenDisabled() {
      HKJConfiguration.ChecksConfiguration checks =
          new HKJConfiguration.ChecksConfiguration(
              false, "warn", java.util.Map.of("discarded-effect", "error"), List.of());
      HKJConfiguration config =
          new HKJConfiguration(
              "0.3.7",
              false,
              false,
              false,
              false,
              false,
              HKJConfiguration.DEFAULT_SKILLS_DIRS,
              checks);

      compilerPlugin();
      participant.configureDependencies(project, config);
      participant.configureCompilerPlugin(project, config);

      assertThat(project.getDependencies())
          .extracting(d -> d.getArtifactId())
          .doesNotContain("hkj-checker");
      assertThat(annotationProcessorPaths(compilerConfig()))
          .noneMatch(p -> p.contains("hkj-checker"));
      assertThat(compilerArgs(compilerConfig()))
          .contains("-parameters")
          .noneMatch(a -> a.contains("-Xplugin:HKJChecker"));
    }

    @Test
    @DisplayName("leaves a manually supplied checker argument alone and does not duplicate it")
    void preservesManualCheckerArg() {
      Xpp3Dom compilerCfg = dom("configuration");
      Xpp3Dom args = dom("compilerArgs");
      Xpp3Dom manual = dom("arg");
      manual.setValue("-Xplugin:HKJChecker severity=error");
      args.addChild(manual);
      compilerCfg.addChild(args);
      compilerPlugin().setConfiguration(compilerCfg);

      HKJConfiguration.ChecksConfiguration checks =
          new HKJConfiguration.ChecksConfiguration(true, "warn", java.util.Map.of(), List.of());
      HKJConfiguration config =
          new HKJConfiguration(
              "0.3.7",
              false,
              false,
              false,
              false,
              true,
              HKJConfiguration.DEFAULT_SKILLS_DIRS,
              checks);

      participant.configureCompilerPlugin(project, config);

      assertThat(compilerArgs(compilerConfig()))
          .filteredOn(a -> a.startsWith("-Xplugin:HKJChecker"))
          .containsExactly("-Xplugin:HKJChecker severity=error");
      assertThat(HKJLifecycleParticipant.manualCheckerArgs(project))
          .containsExactly("-Xplugin:HKJChecker severity=error");
    }

    private Plugin compilerPlugin() {
      return HKJLifecycleParticipant.findPlugin(
              project, "org.apache.maven.plugins:maven-compiler-plugin")
          .orElseGet(
              () -> {
                Plugin compiler = new Plugin();
                compiler.setGroupId("org.apache.maven.plugins");
                compiler.setArtifactId("maven-compiler-plugin");
                compiler.setVersion("3.14.0");
                project.getBuild().addPlugin(compiler);
                return compiler;
              });
    }

    private Xpp3Dom compilerConfig() {
      return (Xpp3Dom) compilerPlugin().getConfiguration();
    }

    private List<String> annotationProcessorPaths(Xpp3Dom config) {
      Xpp3Dom paths = config.getChild("annotationProcessorPaths");
      if (paths == null) {
        return List.of();
      }
      return java.util.Arrays.stream(paths.getChildren("path"))
          .map(
              p ->
                  p.getChild("groupId").getValue()
                      + ":"
                      + p.getChild("artifactId").getValue()
                      + ":"
                      + p.getChild("version").getValue())
          .toList();
    }

    private List<String> compilerArgs(Xpp3Dom config) {
      Xpp3Dom args = config.getChild("compilerArgs");
      if (args == null) {
        return List.of();
      }
      return java.util.Arrays.stream(args.getChildren()).map(Xpp3Dom::getValue).toList();
    }
  }
}
