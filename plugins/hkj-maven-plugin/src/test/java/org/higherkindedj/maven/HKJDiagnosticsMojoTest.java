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
  @DisplayName("says the plugin configures nothing where it is declared without extensions")
  void declaredWithoutExtensions() throws Exception {
    String report = report(null, false);

    assertThat(report).contains(HKJDiagnosticsMojo.NOT_CONFIGURING);
    assertThat(report).doesNotContain("Compiler args configured:");
    assertThat(warnings).containsExactly(HKJDiagnosticsMojo.NOT_CONFIGURING);
    // Still what the settings ask for, under a heading that does not claim it was done
    String heading = HKJDiagnosticsMojo.WOULD_CONFIGURE + "\n";
    assertThat(report.substring(report.indexOf(heading) + heading.length()).lines())
        .map(String::strip)
        .containsExactly("-parameters", "-Xplugin:HKJChecker");
  }

  @Test
  @DisplayName("gives no such warning where the plugin is an extension")
  void declaredAsAnExtension() throws Exception {
    assertThat(report(null)).doesNotContain("not configuring");
    assertThat(warnings).isEmpty();
  }

  private final List<String> warnings = new ArrayList<>();

  /** What the goal prints for a project whose HKJ plugin, an extension, has the configuration. */
  private String report(Xpp3Dom configuration) throws Exception {
    return report(configuration, true);
  }

  private String report(Xpp3Dom configuration, boolean extensions) throws Exception {
    Plugin plugin = new Plugin();
    plugin.setGroupId("io.github.higher-kinded-j");
    plugin.setArtifactId("hkj-maven-plugin");
    plugin.setConfiguration(configuration);
    plugin.setExtensions(extensions);
    MavenProject project = Sessions.project(dir);
    project.getBuild().addPlugin(plugin);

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
    String heading = "Compiler args configured:\n";
    assertThat(report).contains(heading);
    return report
        .substring(report.indexOf(heading) + heading.length())
        .lines()
        .map(String::strip)
        .toList();
  }
}
