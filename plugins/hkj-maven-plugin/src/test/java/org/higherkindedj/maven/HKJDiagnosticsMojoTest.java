// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Plugin;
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
        .contains("manually supplied -Xplugin:HKJChecker overrides the checks block options")
        .contains("-Xplugin:HKJChecker severity=error");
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
