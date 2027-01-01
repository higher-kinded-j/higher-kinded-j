// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("HKJDiagnosticsMojo")
class HKJDiagnosticsMojoTest {

  @TempDir File dir;

  private final List<String> warnings = new ArrayList<>();

  @Test
  @DisplayName("lists -parameters and the checker with the default settings")
  void defaultSettings() throws Exception {
    assertThat(compilerArgs(report(null))).containsExactly("-parameters", "-Xplugin:HKJChecker");
  }

  @Test
  @DisplayName("still lists -parameters with the checks switched off")
  void checksSwitchedOff() throws Exception {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom pathTypeMismatch = new Xpp3Dom("pathTypeMismatch");
    pathTypeMismatch.setValue("false");
    configuration.addChild(pathTypeMismatch);

    assertThat(compilerArgs(report(configuration))).containsExactly("-parameters");
  }

  @Test
  @DisplayName("says the plugin has configured nothing where it is declared and not an extension")
  void declaredAndNotConfigured() throws Exception {
    String report = report(null, false);

    assertThat(warnings).containsExactly(HKJDiagnosticsMojo.NOT_CONFIGURED);
    assertThat(report)
        .contains("Build configured:   no, declare it with <extensions>true</extensions>");
    assertThat(report).doesNotContain(HKJDiagnosticsMojo.ARGS_CONFIGURED);
    // Still what the settings ask for, under a heading that does not claim it was done
    assertThat(compilerArgs(report, HKJDiagnosticsMojo.ARGS_WOULD_ADD))
        .containsExactly("-parameters", "-Xplugin:HKJChecker");
  }

  @Test
  @DisplayName("says the same where the project does not declare the plugin at all")
  void notDeclared() throws Exception {
    String report = printedFor(Sessions.project(dir));

    assertThat(warnings).containsExactly(HKJDiagnosticsMojo.NOT_CONFIGURED);
    assertThat(compilerArgs(report, HKJDiagnosticsMojo.ARGS_WOULD_ADD))
        .containsExactly("-parameters", "-Xplugin:HKJChecker");
  }

  @Test
  @DisplayName("gives no such warning for a project the plugin has configured")
  void configured() throws Exception {
    String report = report(null);

    assertThat(warnings).isEmpty();
    assertThat(report).contains("Build configured:   yes");
    assertThat(report).doesNotContain(HKJDiagnosticsMojo.ARGS_WOULD_ADD);
  }

  @Test
  @DisplayName("shows whether testAssertions is on")
  void testAssertions() throws Exception {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom testAssertions = new Xpp3Dom("testAssertions");
    testAssertions.setValue("true");
    configuration.addChild(testAssertions);

    assertThat(report(configuration)).contains("Test assertions:    enabled");
    assertThat(report(null)).contains("Test assertions:    disabled");
  }

  @Test
  @DisplayName("disabled checker note states configured severities are not used")
  void disabledCheckerNote() throws Exception {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom checks = new Xpp3Dom("checks");
    Xpp3Dom enabled = new Xpp3Dom("enabled");
    enabled.setValue("false");
    checks.addChild(enabled);
    Xpp3Dom severity = new Xpp3Dom("severity");
    severity.setValue("warn");
    checks.addChild(severity);
    configuration.addChild(checks);

    String output = report(configuration);
    assertThat(output)
        .contains("Checker: disabled")
        .contains("configured check severities are not used while the checker is disabled");
  }

  @Test
  @DisplayName("reports when manual checker argument overrides checks block options")
  void manualCheckerArgOverridesBlock() throws Exception {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom checks = new Xpp3Dom("checks");
    Xpp3Dom severity = new Xpp3Dom("severity");
    severity.setValue("warn");
    checks.addChild(severity);
    configuration.addChild(checks);

    Plugin hkj = new Plugin();
    hkj.setGroupId("io.github.higher-kinded-j");
    hkj.setArtifactId("hkj-maven-plugin");
    hkj.setConfiguration(configuration);

    Plugin compiler = new Plugin();
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    Xpp3Dom compilerConfig = new Xpp3Dom("configuration");
    Xpp3Dom args = new Xpp3Dom("compilerArgs");
    Xpp3Dom arg = new Xpp3Dom("arg");
    arg.setValue("-Xplugin:HKJChecker severity=error");
    args.addChild(arg);
    compilerConfig.addChild(args);
    compiler.setConfiguration(compilerConfig);

    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(hkj);
    project.getBuild().addPlugin(compiler);
    project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

    String output = printedFor(project);
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options on all"
                + " compiles.")
        .contains("<compilerArgs>: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName(
      "manual checker arg in only compilerArgs keeps block arg when testCompilerArgs exists")
  void manualCheckerArgInOnlyOneSlot_keepsBlockArgAndNamesSlot() throws Exception {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom checks = new Xpp3Dom("checks");
    Xpp3Dom severity = new Xpp3Dom("severity");
    severity.setValue("warn");
    checks.addChild(severity);
    configuration.addChild(checks);

    Plugin hkj = new Plugin();
    hkj.setGroupId("io.github.higher-kinded-j");
    hkj.setArtifactId("hkj-maven-plugin");
    hkj.setConfiguration(configuration);

    Plugin compiler = new Plugin();
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    compiler.setVersion("3.14.0");
    Xpp3Dom compilerConfig = new Xpp3Dom("configuration");
    Xpp3Dom mainArgs = new Xpp3Dom("compilerArgs");
    Xpp3Dom manualArg = new Xpp3Dom("arg");
    manualArg.setValue("-Xplugin:HKJChecker severity=error");
    mainArgs.addChild(manualArg);
    compilerConfig.addChild(mainArgs);
    compilerConfig.addChild(new Xpp3Dom("testCompilerArgs"));
    compiler.setConfiguration(compilerConfig);

    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(hkj);
    project.getBuild().addPlugin(compiler);

    HKJLifecycleParticipant participant = new HKJLifecycleParticipant();
    HKJConfiguration hkjConfig = HKJConfiguration.fromPlugin(hkj);
    participant.configureCompilerPlugin(project, hkjConfig);
    project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

    // Verify actual effective compiler args on both slots
    Xpp3Dom configured = (Xpp3Dom) compiler.getConfiguration();
    assertThat(List.of(configured.getChild("compilerArgs").getChildren()))
        .extracting(Xpp3Dom::getValue)
        .containsExactly("-Xplugin:HKJChecker severity=error", "-parameters");
    assertThat(List.of(configured.getChild("testCompilerArgs").getChildren()))
        .extracting(Xpp3Dom::getValue)
        .containsExactly("-parameters", "-Xplugin:HKJChecker severity=warn");

    String output = printedFor(project);
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options in"
                + " <compilerArgs>; other compiles still use the checks block options.")
        .contains("-Xplugin:HKJChecker severity=warn")
        .contains("<compilerArgs>: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName("manual checker arg in only one execution keeps block arg and names that execution")
  void manualArgInOneExecutionOnly_keepsBlockArgAndNamesExecution() throws Exception {
    Plugin hkj = hkjPluginWithSeverity("warn");

    Plugin compiler = compilerPlugin();
    PluginExecution mainExec =
        executionWithArg("default-compile", "compilerArgs", "-Xplugin:HKJChecker severity=error");
    PluginExecution testExec = new PluginExecution();
    testExec.setId("default-testCompile");
    compiler.addExecution(mainExec);
    compiler.addExecution(testExec);

    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(hkj);
    project.getBuild().addPlugin(compiler);

    new HKJLifecycleParticipant()
        .configureCompilerPlugin(project, HKJConfiguration.fromPlugin(hkj));
    project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

    // Effective args: main keeps manual arg; test execution receives block-generated arg
    assertThat(slotValues((Xpp3Dom) mainExec.getConfiguration(), "compilerArgs"))
        .containsExactly("-Xplugin:HKJChecker severity=error", "-parameters");
    assertThat(slotValues((Xpp3Dom) testExec.getConfiguration(), "compilerArgs"))
        .containsExactly("-parameters", "-Xplugin:HKJChecker severity=warn");

    String output = printedFor(project);
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options in"
                + " default-compile <compilerArgs>; other compiles still use the checks block"
                + " options.")
        .contains("-Xplugin:HKJChecker severity=warn")
        .contains("default-compile <compilerArgs>: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName("manual checker arg in only testCompilerArgs keeps block arg and names slot")
  void manualCheckerArgInTestCompilerArgsOnly_keepsBlockArgAndNamesSlot() throws Exception {
    Plugin hkj = hkjPluginWithSeverity("warn");

    Plugin compiler = compilerPlugin();
    Xpp3Dom compilerConfig = new Xpp3Dom("configuration");
    compilerConfig.addChild(new Xpp3Dom("compilerArgs"));
    Xpp3Dom testArgs = new Xpp3Dom("testCompilerArgs");
    Xpp3Dom manualArg = new Xpp3Dom("arg");
    manualArg.setValue("-Xplugin:HKJChecker severity=error");
    testArgs.addChild(manualArg);
    compilerConfig.addChild(testArgs);
    compiler.setConfiguration(compilerConfig);

    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(hkj);
    project.getBuild().addPlugin(compiler);

    new HKJLifecycleParticipant()
        .configureCompilerPlugin(project, HKJConfiguration.fromPlugin(hkj));
    project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

    Xpp3Dom configured = (Xpp3Dom) compiler.getConfiguration();
    assertThat(slotValues(configured, "compilerArgs"))
        .containsExactly("-parameters", "-Xplugin:HKJChecker severity=warn");
    assertThat(slotValues(configured, "testCompilerArgs"))
        .containsExactly("-Xplugin:HKJChecker severity=error", "-parameters");

    String output = printedFor(project);
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options in"
                + " <testCompilerArgs>; other compiles still use the checks block options.")
        .contains("-Xplugin:HKJChecker severity=warn")
        .contains("<testCompilerArgs>: -Xplugin:HKJChecker severity=error");
  }

  @Test
  @DisplayName("manual checker args in all executions omit block arg and name every execution")
  void manualCheckerArgInAllExecutions_omitsBlockArg() throws Exception {
    Plugin hkj = hkjPluginWithSeverity("warn");

    Plugin compiler = compilerPlugin();
    PluginExecution mainExec =
        executionWithArg("default-compile", "compilerArgs", "-Xplugin:HKJChecker severity=error");
    PluginExecution testExec =
        executionWithArg("default-testCompile", "compilerArgs", "-Xplugin:HKJChecker severity=off");
    compiler.addExecution(mainExec);
    compiler.addExecution(testExec);

    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(hkj);
    project.getBuild().addPlugin(compiler);

    new HKJLifecycleParticipant()
        .configureCompilerPlugin(project, HKJConfiguration.fromPlugin(hkj));
    project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

    String output = printedFor(project);
    assertThat(output)
        .contains("Checker: enabled")
        .contains(
            "manually supplied -Xplugin:HKJChecker overrides the checks block options on all"
                + " compiles.")
        .doesNotContain("severity=warn")
        .contains("default-compile <compilerArgs>: -Xplugin:HKJChecker severity=error")
        .contains("default-testCompile <compilerArgs>: -Xplugin:HKJChecker severity=off");
  }

  private static Plugin hkjPluginWithSeverity(String severityValue) {
    Xpp3Dom configuration = new Xpp3Dom("configuration");
    Xpp3Dom checks = new Xpp3Dom("checks");
    Xpp3Dom severity = new Xpp3Dom("severity");
    severity.setValue(severityValue);
    checks.addChild(severity);
    configuration.addChild(checks);

    Plugin hkj = new Plugin();
    hkj.setGroupId("io.github.higher-kinded-j");
    hkj.setArtifactId("hkj-maven-plugin");
    hkj.setConfiguration(configuration);
    return hkj;
  }

  private static Plugin compilerPlugin() {
    Plugin compiler = new Plugin();
    compiler.setGroupId("org.apache.maven.plugins");
    compiler.setArtifactId("maven-compiler-plugin");
    compiler.setVersion("3.14.0");
    return compiler;
  }

  private static PluginExecution executionWithArg(String id, String slot, String value) {
    PluginExecution exec = new PluginExecution();
    exec.setId(id);
    Xpp3Dom cfg = new Xpp3Dom("configuration");
    Xpp3Dom args = new Xpp3Dom(slot);
    Xpp3Dom arg = new Xpp3Dom("arg");
    arg.setValue(value);
    args.addChild(arg);
    cfg.addChild(args);
    exec.setConfiguration(cfg);
    return exec;
  }

  private static List<String> slotValues(Xpp3Dom config, String slot) {
    return List.of(config.getChild(slot).getChildren()).stream().map(Xpp3Dom::getValue).toList();
  }

  /** What the goal prints for a project the plugin has configured with the configuration. */
  private String report(Xpp3Dom configuration) throws Exception {
    return report(configuration, true);
  }

  /** What the goal prints for a project that declares the plugin, configured by it or not. */
  private String report(Xpp3Dom configuration, boolean configured) throws Exception {
    Plugin plugin = new Plugin();
    plugin.setGroupId("io.github.higher-kinded-j");
    plugin.setArtifactId("hkj-maven-plugin");
    plugin.setConfiguration(configuration);
    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(plugin);
    if (configured) {
      // As the lifecycle participant leaves a project it has configured
      project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);
    }
    return printedFor(project);
  }

  /** What the goal prints for a project, with its warnings kept apart. */
  private String printedFor(MavenProject project) throws Exception {
    StringBuilder printed = new StringBuilder();
    HKJDiagnosticsMojo goal = new HKJDiagnosticsMojo();
    goal.setLog(
        new SystemStreamLog() {
          @Override
          public void info(CharSequence content) {
            printed.append(content);
          }

          @Override
          public void warn(CharSequence content) {
            warnings.add(content.toString());
          }
        });
    Field field = HKJDiagnosticsMojo.class.getDeclaredField("project");
    field.setAccessible(true);
    field.set(goal, project);

    goal.execute();

    return printed.toString();
  }

  /** The lines under "Compiler args configured:", the last section of the report. */
  private static List<String> compilerArgs(String report) {
    return compilerArgs(report, HKJDiagnosticsMojo.ARGS_CONFIGURED);
  }

  /** The lines under the given heading, the last section of the report. */
  private static List<String> compilerArgs(String report, String section) {
    String heading = section + "\n";
    assertThat(report).contains(heading);
    return report
        .substring(report.indexOf(heading) + heading.length())
        .lines()
        .map(String::strip)
        .toList();
  }
}
