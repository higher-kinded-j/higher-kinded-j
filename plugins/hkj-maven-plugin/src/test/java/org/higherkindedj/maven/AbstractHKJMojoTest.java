// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.codehaus.plexus.component.configurator.BasicComponentConfigurator;
import org.codehaus.plexus.component.configurator.expression.DefaultExpressionEvaluator;
import org.codehaus.plexus.configuration.DefaultPlexusConfiguration;
import org.codehaus.plexus.configuration.PlexusConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("AbstractHKJMojo")
class AbstractHKJMojoTest {

  private static final List<String> SETTINGS =
      Arrays.stream(HKJConfiguration.class.getRecordComponents())
          .map(RecordComponent::getName)
          .toList();

  @Nested
  @DisplayName("shared configuration")
  class SharedConfiguration {

    @Test
    @DisplayName("the goals' fields are the configuration's settings")
    void fieldsMatchSettings() {
      List<String> fields =
          Arrays.stream(AbstractHKJMojo.class.getDeclaredFields())
              .filter(f -> !Modifier.isStatic(f.getModifiers()))
              .map(Field::getName)
              .toList();

      assertThat(fields).containsExactlyInAnyOrderElementsOf(SETTINGS);
    }

    @Test
    @DisplayName("every goal in the descriptor declares every setting")
    void descriptorDeclaresSettings() throws IOException {
      String descriptor;
      try (InputStream in =
          AbstractHKJMojoTest.class.getResourceAsStream("/META-INF/maven/plugin.xml")) {
        assertThat(in).isNotNull();
        descriptor = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      }

      Matcher mojo = Pattern.compile("<mojo>([\\s\\S]*?)</mojo>").matcher(descriptor);
      int goals = 0;
      while (mojo.find()) {
        goals++;
        List<String> parameters = new ArrayList<>();
        Matcher name = Pattern.compile("<parameter>\\s*<name>(\\w+)</name>").matcher(mojo.group(1));
        while (name.find()) {
          parameters.add(name.group(1));
        }
        assertThat(parameters).containsAll(SETTINGS);
      }
      assertThat(goals).isEqualTo(2);
    }

    @Test
    @DisplayName("every goal in the descriptor declares the values Maven injects into its class")
    void descriptorDeclaresInjectedValues() throws Exception {
      String descriptor;
      try (InputStream in =
          AbstractHKJMojoTest.class.getResourceAsStream("/META-INF/maven/plugin.xml")) {
        assertThat(in).isNotNull();
        descriptor = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      }

      // A field the descriptor does not declare is never injected, and is null when the goal runs.
      // This checks each goal's own fields; the settings it inherits are checked by the test above
      Matcher mojo = Pattern.compile("<mojo>([\\s\\S]*?)</mojo>").matcher(descriptor);
      while (mojo.find()) {
        String goal = mojo.group(1);
        Matcher implementation =
            Pattern.compile("<implementation>([\\w.]+)</implementation>").matcher(goal);
        assertThat(implementation.find()).isTrue();
        for (Field field : Class.forName(implementation.group(1)).getDeclaredFields()) {
          if (Modifier.isStatic(field.getModifiers())) {
            continue;
          }
          String name = field.getName();
          assertThat(goal)
              .as("%s's field %s", implementation.group(1), name)
              .contains("<name>" + name + "</name>")
              .contains(
                  "<%s implementation=\"%s\" default-value=\"${%s}\"/>"
                      .formatted(name, field.getType().getName(), name));
        }
      }
    }
  }

  @Nested
  @DisplayName("execution settings")
  class ExecutionSettings {

    private final List<String> warnings = new ArrayList<>();

    private SystemStreamLog capturing() {
      return new SystemStreamLog() {
        @Override
        public void warn(CharSequence content) {
          warnings.add(content.toString());
        }
      };
    }

    private HKJDiagnosticsMojo goalWith(String field, Object value)
        throws ReflectiveOperationException {
      HKJDiagnosticsMojo goal = new HKJDiagnosticsMojo();
      goal.setLog(capturing());
      Field setting = AbstractHKJMojo.class.getDeclaredField(field);
      setting.setAccessible(true);
      setting.set(goal, value);
      return goal;
    }

    @Test
    @DisplayName("warns about a setting that differs from the one the plugin reads")
    void warnsAboutDifferingSetting() throws ReflectiveOperationException {
      HKJConfiguration read = new HKJConfiguration("0.4.10", true, false, false, true);

      goalWith("skills", Boolean.TRUE).warnAboutExecutionSettings(read);

      assertThat(warnings)
          .singleElement()
          .asString()
          .contains("<skills>true</skills> on this execution is not read")
          .contains("where skills is false");
    }

    @Test
    @DisplayName("does not warn about skillsDirs that name the folders the plugin reads")
    void noWarning_forTheSameFolders() throws ReflectiveOperationException {
      HKJConfiguration read = new HKJConfiguration("0.4.10", true, false, false, true);

      goalWith("skillsDirs", List.of("./.claude/skills/", ".claude/skills", " "))
          .warnAboutExecutionSettings(read);

      assertThat(warnings).isEmpty();
    }

    @Test
    @DisplayName("warns about skillsDirs that name other folders than the plugin reads")
    void warnsAboutOtherFolders() throws ReflectiveOperationException {
      HKJConfiguration read = new HKJConfiguration("0.4.10", true, false, false, true);

      goalWith("skillsDirs", List.of(".agents/skills")).warnAboutExecutionSettings(read);

      assertThat(warnings)
          .singleElement()
          .asString()
          .contains("<skillsDirs>[.agents/skills]</skillsDirs> on this execution is not read");
    }

    @Test
    @DisplayName("install-skills warns about a differing setting too, and still installs")
    void installSkillsWarns(@TempDir Path dir) throws Exception {
      MavenProject project = Sessions.project(dir.toFile());
      Plugin plugin = new Plugin();
      plugin.setGroupId("io.github.higher-kinded-j");
      plugin.setArtifactId("hkj-maven-plugin");
      project.getBuild().addPlugin(plugin);

      HKJInstallSkillsMojo goal =
          HKJInstallSkillsMojoTest.goal(
              project, Sessions.session(dir.toFile(), project), capturing());
      Field skills = AbstractHKJMojo.class.getDeclaredField("skills");
      skills.setAccessible(true);
      skills.set(goal, Boolean.TRUE);

      goal.execute();

      assertThat(warnings)
          .singleElement()
          .asString()
          .contains("<skills>true</skills> on this execution is not read");
      assertThat(dir.resolve(".claude/skills")).isDirectoryContaining("glob:**/hkj-*");
    }

    @Test
    @DisplayName("is quiet about a setting that agrees, or one that was not given")
    void quietWhenAgreeingOrAbsent() throws ReflectiveOperationException {
      HKJConfiguration read = new HKJConfiguration("0.4.10", true, false, false, true);

      goalWith("version", "0.4.10").warnAboutExecutionSettings(read);
      goalWith("spring", null).warnAboutExecutionSettings(read);
      goalWith("checks", null).warnAboutExecutionSettings(read);

      assertThat(warnings).isEmpty();
    }

    @Test
    @DisplayName("does not warn when execution checks match plugin checks after normalisation")
    void noWarning_whenExecutionChecksMatchPluginChecks() throws ReflectiveOperationException {
      HKJConfiguration.ChecksConfiguration pluginChecks =
          new HKJConfiguration.ChecksConfiguration(
              true, "warn", Map.of("migration-nudge", "off"), List.of());
      HKJConfiguration read =
          new HKJConfiguration(
              "0.4.10",
              false,
              false,
              false,
              false,
              true,
              HKJConfiguration.DEFAULT_SKILLS_DIRS,
              pluginChecks);

      DefaultPlexusConfiguration checks = new DefaultPlexusConfiguration("checks");
      addChild(checks, "enabled", "true");
      addChild(checks, "severity", "WARNING");
      DefaultPlexusConfiguration severities = new DefaultPlexusConfiguration("severities");
      addChild(severities, "migration-nudge", "OFF");
      checks.addChild(severities);

      goalWith("checks", checks).warnAboutExecutionSettings(read);

      assertThat(warnings).isEmpty();
    }

    @Test
    @DisplayName("warns when execution checks differ in enabled, severity or per-check overrides")
    void warnsWhenExecutionChecksDiffer() throws ReflectiveOperationException {
      HKJConfiguration.ChecksConfiguration pluginChecks =
          new HKJConfiguration.ChecksConfiguration(
              true, "warn", Map.of("migration-nudge", "off"), List.of());
      HKJConfiguration read =
          new HKJConfiguration(
              "0.4.10",
              false,
              false,
              false,
              false,
              true,
              HKJConfiguration.DEFAULT_SKILLS_DIRS,
              pluginChecks);

      // Different enabled
      DefaultPlexusConfiguration diffEnabled = new DefaultPlexusConfiguration("checks");
      addChild(diffEnabled, "enabled", "false");
      addChild(diffEnabled, "severity", "warn");
      DefaultPlexusConfiguration sameSeverities = new DefaultPlexusConfiguration("severities");
      addChild(sameSeverities, "migration-nudge", "off");
      diffEnabled.addChild(sameSeverities);
      goalWith("checks", diffEnabled).warnAboutExecutionSettings(read);

      // Different global severity
      DefaultPlexusConfiguration diffGlobal = new DefaultPlexusConfiguration("checks");
      addChild(diffGlobal, "severity", "error");
      DefaultPlexusConfiguration sameSeverities2 = new DefaultPlexusConfiguration("severities");
      addChild(sameSeverities2, "migration-nudge", "off");
      diffGlobal.addChild(sameSeverities2);
      goalWith("checks", diffGlobal).warnAboutExecutionSettings(read);

      // Different per-check severity
      DefaultPlexusConfiguration diffCheck = new DefaultPlexusConfiguration("checks");
      addChild(diffCheck, "severity", "warn");
      DefaultPlexusConfiguration otherSeverities = new DefaultPlexusConfiguration("severities");
      addChild(otherSeverities, "raw-kind", "off");
      diffCheck.addChild(otherSeverities);
      goalWith("checks", diffCheck).warnAboutExecutionSettings(read);

      assertThat(warnings)
          .hasSize(3)
          .allSatisfy(
              w ->
                  assertThat(w)
                      .contains("<checks> on this execution is not read")
                      .contains("enabled=true, severity=warn, severities={migration-nudge=off}"));
    }

    @Test
    @DisplayName("warns without throwing when execution checks XML is malformed")
    void warnsWhenExecutionChecksMalformed() throws ReflectiveOperationException {
      HKJConfiguration read = new HKJConfiguration("0.4.10", false, false, false, true);

      DefaultPlexusConfiguration checks = new DefaultPlexusConfiguration("checks");
      addChild(checks, "disable", "migration-nudge");

      goalWith("checks", checks).warnAboutExecutionSettings(read);

      assertThat(warnings)
          .singleElement()
          .asString()
          .contains("<checks> on this execution is not read")
          .contains("<disable> is not supported");
    }

    @Test
    @DisplayName("injects checks XML via PlexusConfigurator and executes diagnostics goal")
    void plexusConfigurator_injectsChecksAndExecutesGoal(@TempDir Path dir) throws Exception {
      DefaultPlexusConfiguration config = new DefaultPlexusConfiguration("configuration");
      DefaultPlexusConfiguration checks = new DefaultPlexusConfiguration("checks");
      addChild(checks, "enabled", "true");
      addChild(checks, "severity", "warn");
      DefaultPlexusConfiguration severities = new DefaultPlexusConfiguration("severities");
      addChild(severities, "migration-nudge", "off");
      checks.addChild(severities);
      config.addChild(checks);

      StringBuilder info = new StringBuilder();
      HKJDiagnosticsMojo goal = new HKJDiagnosticsMojo();
      goal.setLog(
          new SystemStreamLog() {
            @Override
            public void info(CharSequence content) {
              info.append(content);
            }

            @Override
            public void warn(CharSequence content) {
              warnings.add(content.toString());
            }
          });

      ClassRealm realm = new ClassWorld().newRealm("test", getClass().getClassLoader());
      new BasicComponentConfigurator()
          .configureComponent(goal, config, new DefaultExpressionEvaluator(), realm);

      Field injected = AbstractHKJMojo.class.getDeclaredField("checks");
      injected.setAccessible(true);
      assertThat(injected.get(goal)).isInstanceOf(PlexusConfiguration.class);

      // Attach matching plugin configuration and execute diagnostics
      MavenProject project = Sessions.project(dir.toFile());
      Plugin plugin = new Plugin();
      plugin.setGroupId("io.github.higher-kinded-j");
      plugin.setArtifactId("hkj-maven-plugin");
      org.codehaus.plexus.util.xml.Xpp3Dom domConfig =
          new org.codehaus.plexus.util.xml.Xpp3Dom("configuration");
      org.codehaus.plexus.util.xml.Xpp3Dom domChecks =
          new org.codehaus.plexus.util.xml.Xpp3Dom("checks");
      domChecks.addChild(domChild("enabled", "true"));
      domChecks.addChild(domChild("severity", "warn"));
      org.codehaus.plexus.util.xml.Xpp3Dom domSev =
          new org.codehaus.plexus.util.xml.Xpp3Dom("severities");
      domSev.addChild(domChild("migration-nudge", "off"));
      domChecks.addChild(domSev);
      domConfig.addChild(domChecks);
      plugin.setConfiguration(domConfig);
      project.getBuild().addPlugin(plugin);
      project.setContextValue(HKJLifecycleParticipant.CONFIGURED, Boolean.TRUE);

      Field projectField = HKJDiagnosticsMojo.class.getDeclaredField("project");
      projectField.setAccessible(true);
      projectField.set(goal, project);

      goal.execute();

      assertThat(warnings).isEmpty();
      assertThat(info.toString())
          .contains("Checker: enabled")
          .contains("Global severity: warn")
          .contains("migration-nudge = off")
          .contains("-Xplugin:HKJChecker severity=warn disable=migration-nudge");
    }

    private org.codehaus.plexus.util.xml.Xpp3Dom domChild(String name, String value) {
      org.codehaus.plexus.util.xml.Xpp3Dom child = new org.codehaus.plexus.util.xml.Xpp3Dom(name);
      child.setValue(value);
      return child;
    }

    private void addChild(DefaultPlexusConfiguration parent, String name, String value) {
      DefaultPlexusConfiguration child = new DefaultPlexusConfiguration(name);
      child.setValue(value);
      parent.addChild(child);
    }
  }
}
