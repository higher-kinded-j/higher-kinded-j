// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Plugin;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("HKJConfiguration")
class HKJConfigurationTest {

  /** The version the build bundles into the plugin, passed in by the test task. */
  private static final String EXPECTED_VERSION =
      Objects.requireNonNull(
          System.getProperty("hkj.expectedVersion"),
          "hkj.expectedVersion is set by the Gradle test task: run the tests through Gradle");

  private Plugin plugin;

  @BeforeEach
  void setUp() {
    plugin = new Plugin();
    plugin.setGroupId("io.github.higher-kinded-j");
    plugin.setArtifactId("hkj-maven-plugin");
  }

  @Nested
  @DisplayName("plugin version")
  class PluginVersion {

    @Test
    @DisplayName("uses the version bundled in the plugin when no version is configured")
    void usesBundledVersion_whenNoVersionConfigured() {
      plugin.setVersion("9.9.9");

      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.version()).isEqualTo(EXPECTED_VERSION);
    }

    @Test
    @DisplayName(
        "defaults() uses the bundled version and the same defaults as an empty declaration")
    void defaultsMatchAnEmptyDeclaration() {
      assertThat(HKJConfiguration.defaults())
          .isEqualTo(HKJConfiguration.fromPlugin(new Plugin()))
          .extracting(HKJConfiguration::version)
          .isEqualTo(EXPECTED_VERSION);
    }

    @Test
    @DisplayName("the plugin descriptor carries the plugin's version")
    void descriptorCarriesVersion() throws IOException {
      try (InputStream in =
          HKJConfiguration.class.getResourceAsStream("/META-INF/maven/plugin.xml")) {
        assertThat(in).isNotNull();
        String descriptor = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        assertThat(descriptor)
            .contains("<version>" + EXPECTED_VERSION + "</version>")
            .doesNotContain("@hkj.version@");
      }
    }

    @Test
    @DisplayName("prefers the bundled version to the declared one")
    void prefersBundledVersion_whenBothExist() {
      assertThat(HKJConfiguration.pluginVersion(Optional.of("1.0.0"), Optional.of("2.0.0")))
          .isEqualTo("1.0.0");
    }

    @Test
    @DisplayName("falls back to the version the POM declares for the plugin")
    void fallsBackToDeclaredVersion_whenNothingBundled() {
      assertThat(HKJConfiguration.pluginVersion(Optional.empty(), Optional.of("1.2.3")))
          .isEqualTo("1.2.3");
    }

    @Test
    @DisplayName("throws with a fix line when neither a bundled nor a declared version exists")
    void throwsWithFixLine_whenNeitherBundledNorDeclared() {
      assertThatThrownBy(() -> HKJConfiguration.pluginVersion(Optional.empty(), Optional.empty()))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "Could not determine the HKJ plugin version. Add <configuration><version>X</version>"
                  + "</configuration> to the hkj-maven-plugin, where X is the Higher-Kinded-J"
                  + " release to use.");
    }

    @Test
    @DisplayName("refuses a blank version")
    void refusesBlankVersion() {
      assertThatThrownBy(() -> new HKJConfiguration(" ", true, false, false, true))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  @DisplayName("default configuration")
  class DefaultConfiguration {

    @Test
    @DisplayName("preview defaults to false")
    void previewDefaultsToFalse() {
      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.preview()).isFalse();
      assertThat(HKJConfiguration.defaults().preview()).isFalse();
    }

    @Test
    @DisplayName("spring defaults to false")
    void springDefaultsToFalse() {
      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.spring()).isFalse();
    }

    @Test
    @DisplayName("testAssertions defaults to false")
    void testAssertionsDefaultsToFalse() {
      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.testAssertions()).isFalse();
    }

    @Test
    @DisplayName("pathTypeMismatch defaults to true")
    void pathTypeMismatchDefaultsToTrue() {
      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.pathTypeMismatch()).isTrue();
    }

    @Test
    @DisplayName("skills defaults to false")
    void skillsDefaultsToFalse() {
      HKJConfiguration config = HKJConfiguration.fromPlugin(plugin);

      assertThat(config.skills()).isFalse();
    }
  }

  @Nested
  @DisplayName("custom configuration")
  class CustomConfiguration {

    @Test
    @DisplayName("reads custom version")
    void readsCustomVersion() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "version", "0.3.7-SNAPSHOT");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.version()).isEqualTo("0.3.7-SNAPSHOT");
    }

    @Test
    @DisplayName("reads preview disabled")
    void readsPreviewDisabled() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "preview", "false");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.preview()).isFalse();
    }

    @Test
    @DisplayName("reads spring enabled")
    void readsSpringEnabled() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "spring", "true");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.spring()).isTrue();
    }

    @Test
    @DisplayName("reads testAssertions enabled")
    void readsTestAssertionsEnabled() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "testAssertions", "true");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.testAssertions()).isTrue();
    }

    @Test
    @DisplayName("reads pathTypeMismatch disabled")
    void readsPathTypeMismatchDisabled() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "pathTypeMismatch", "false");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.pathTypeMismatch()).isFalse();
    }

    @Test
    @DisplayName("installs the skills into .claude/skills when skillsDirs is left out")
    void skillsDirs_defaultToClaudeSkills() {
      plugin.setConfiguration(new Xpp3Dom("configuration"));

      assertThat(HKJConfiguration.fromPlugin(plugin).skillsDirs())
          .containsExactly(".claude/skills");
    }

    @Test
    @DisplayName("reads each folder skillsDirs names, once, whatever its element is called")
    void readsSkillsDirs() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom dirs = new Xpp3Dom("skillsDirs");
      addChild(dirs, "skillsDir", ".claude/skills");
      addChild(dirs, "skillsDir", " .agents/skills ");
      addChild(dirs, "folder", ".agents/skills");
      config.addChild(dirs);
      plugin.setConfiguration(config);

      assertThat(HKJConfiguration.fromPlugin(plugin).skillsDirs())
          .containsExactly(".claude/skills", ".agents/skills");
    }

    @Test
    @DisplayName("reads skillsDirs given as comma-separated text, each in a normal form")
    void readsCommaSeparatedSkillsDirs() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "skillsDirs", "./.claude/skills/, .agents/skills");
      plugin.setConfiguration(config);

      assertThat(HKJConfiguration.fromPlugin(plugin).skillsDirs())
          .containsExactly(".claude/skills", ".agents/skills");
    }

    @Test
    @DisplayName("refuses a skillsDirs that names no folder")
    void refusesEmptySkillsDirs() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom dirs = new Xpp3Dom("skillsDirs");
      addChild(dirs, "skillsDir", " ");
      config.addChild(dirs);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("<skillsDirs>")
          .hasMessageContaining("names no folder");
    }

    @Test
    @DisplayName("reads skills enabled")
    void readsSkillsEnabled() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "skills", "true");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.skills()).isTrue();
    }

    @Test
    @DisplayName("handles blank values as defaults")
    void handlesBlankValuesAsDefaults() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "version", "   ");
      addChild(config, "preview", "");
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.version()).isEqualTo(EXPECTED_VERSION);
      assertThat(result.preview()).isFalse();
    }
  }

  private void addChild(Xpp3Dom parent, String name, String value) {
    Xpp3Dom child = new Xpp3Dom(name);
    child.setValue(value);
    parent.addChild(child);
  }

  private Xpp3Dom dom(String name, String value, int line, int column) {
    Xpp3Dom node = new Xpp3Dom(name);
    if (value != null) {
      node.setValue(value);
    }
    InputSource source = new InputSource();
    source.setLocation("pom.xml");
    node.setInputLocation(new InputLocation(line, column, source));
    return node;
  }

  @Nested
  @DisplayName("checks configuration (A1)")
  class ChecksConfigurationTests {

    @Test
    @DisplayName("parses enabled, global severity and nested per-check severities")
    void parsesA1ChecksConfiguration() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      addChild(checks, "enabled", "true");
      addChild(checks, "severity", "WARNING");
      Xpp3Dom severities = new Xpp3Dom("severities");
      addChild(severities, "migration-nudge", "OFF");
      addChild(severities, "discarded-effect", "Error");
      addChild(severities, "raw-kind", "WaRnInG");
      checks.addChild(severities);
      config.addChild(checks);
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checksEnabled()).isTrue();
      assertThat(result.checks().globalSeverity()).isEqualTo("warn");
      assertThat(result.checks().checkSeverities())
          .containsEntry("migration-nudge", "off")
          .containsEntry("discarded-effect", "error")
          .containsEntry("raw-kind", "warn");
      assertThat(result.checks().formatCheckerArg())
          .isEqualTo(
              "-Xplugin:HKJChecker severity=warn disable=migration-nudge"
                  + " severity:discarded-effect=error severity:raw-kind=warn");
      assertThat(result.checks().warnings()).isEmpty();
    }

    @Test
    @DisplayName("rejects off as global severity with pom.xml line and column")
    void rejectsGlobalOffWithLocation() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      checks.addChild(dom("severity", "off", 42, 17));
      config.addChild(checks);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("pom.xml:42:17:")
          .hasMessageContaining("<enabled>false</enabled>");
    }

    @Test
    @DisplayName("rejects disable element inside checks")
    void rejectsDisableElement() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      checks.addChild(dom("disable", "migration-nudge", 15, 9));
      config.addChild(checks);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("pom.xml:15:9:")
          .hasMessageContaining("<disable> is not supported");
    }

    @Test
    @DisplayName("rejects duplicate check IDs inside severities")
    void rejectsDuplicateCheckIds() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      Xpp3Dom severities = new Xpp3Dom("severities");
      severities.addChild(dom("raw-kind", "warn", 20, 13));
      severities.addChild(dom("raw-kind", "off", 21, 13));
      checks.addChild(severities);
      config.addChild(checks);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("pom.xml:21:13:")
          .hasMessageContaining("Duplicate check ID <raw-kind>");
    }

    @Test
    @DisplayName("rejects duplicate direct elements inside checks")
    void rejectsDuplicateDirectElements() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      checks.addChild(dom("severity", "warn", 10, 9));
      checks.addChild(dom("severity", "error", 11, 9));
      config.addChild(checks);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("pom.xml:11:9:")
          .hasMessageContaining("Duplicate <severity>");
    }

    @Test
    @DisplayName("fails on unknown check ID when configured version matches plugin version")
    void failsUnknownCheckId_whenVersionMatchesPlugin() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      Xpp3Dom checks = new Xpp3Dom("checks");
      Xpp3Dom severities = new Xpp3Dom("severities");
      severities.addChild(dom("no-such-check", "warn", 30, 13));
      checks.addChild(severities);
      config.addChild(checks);
      plugin.setConfiguration(config);

      assertThatThrownBy(() -> HKJConfiguration.fromPlugin(plugin))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("pom.xml:30:13:")
          .hasMessageContaining("Unknown HKJ check ID \"no-such-check\"")
          .hasMessageContaining("migration-nudge");
    }

    @Test
    @DisplayName("warns and passes through unknown check ID when version differs from plugin")
    void warnsUnknownCheckId_whenVersionDiffers() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      addChild(config, "version", "0.9.9-TEST");
      Xpp3Dom checks = new Xpp3Dom("checks");
      Xpp3Dom severities = new Xpp3Dom("severities");
      severities.addChild(dom("future-check", "warn", 31, 13));
      checks.addChild(severities);
      config.addChild(checks);
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checks().checkSeverities()).containsEntry("future-check", "warn");
      assertThat(result.checks().formatCheckerArg())
          .isEqualTo("-Xplugin:HKJChecker severity:future-check=warn");
      assertThat(result.checks().warnings())
          .singleElement()
          .asString()
          .contains("pom.xml:31:13:")
          .contains("Unknown HKJ check ID \"future-check\"")
          .contains("Passing through to configured HKJ version 0.9.9-TEST");
    }

    @Test
    @DisplayName("enabled takes precedence over deprecated pathTypeMismatch and legacy warns")
    void enabledTakesPrecedenceOverLegacy() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      config.addChild(dom("pathTypeMismatch", "false", 9, 5));
      Xpp3Dom checks = new Xpp3Dom("checks");
      addChild(checks, "enabled", "true");
      config.addChild(checks);
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checksEnabled()).isTrue();
      assertThat(result.checks().warnings())
          .singleElement()
          .asString()
          .contains("pom.xml:9:5:")
          .contains("<pathTypeMismatch> is deprecated");
    }

    @Test
    @DisplayName("warns whenever deprecated pathTypeMismatch is explicitly set even to true")
    void warnsLegacyEvenWhenTrue() {
      Xpp3Dom config = new Xpp3Dom("configuration");
      config.addChild(dom("pathTypeMismatch", "true", 12, 5));
      plugin.setConfiguration(config);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checksEnabled()).isTrue();
      assertThat(result.checks().warnings())
          .singleElement()
          .asString()
          .contains("<pathTypeMismatch> is deprecated");
    }

    @Test
    @DisplayName("parent per-check severities survive when child overrides only global severity")
    void parentChildMerge_preservesPerCheckWhenChildOverridesGlobal() {
      Xpp3Dom parentConfig = new Xpp3Dom("configuration");
      Xpp3Dom parentChecks = new Xpp3Dom("checks");
      addChild(parentChecks, "severity", "warn");
      Xpp3Dom parentSeverities = new Xpp3Dom("severities");
      addChild(parentSeverities, "migration-nudge", "off");
      addChild(parentSeverities, "discarded-effect", "error");
      parentChecks.addChild(parentSeverities);
      parentConfig.addChild(parentChecks);

      Xpp3Dom childConfig = new Xpp3Dom("configuration");
      Xpp3Dom childChecks = new Xpp3Dom("checks");
      addChild(childChecks, "severity", "error");
      childConfig.addChild(childChecks);

      Xpp3Dom merged = Xpp3DomUtils.mergeXpp3Dom(childConfig, parentConfig);
      plugin.setConfiguration(merged);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checks().globalSeverity()).isEqualTo("error");
      assertThat(result.checks().checkSeverities())
          .containsEntry("migration-nudge", "off")
          .containsEntry("discarded-effect", "error");
    }

    @Test
    @DisplayName("parent per-check severities survive when child overrides one check")
    void parentChildMerge_preservesOtherChecksWhenChildOverridesOne() {
      Xpp3Dom parentConfig = new Xpp3Dom("configuration");
      Xpp3Dom parentChecks = new Xpp3Dom("checks");
      addChild(parentChecks, "severity", "warn");
      Xpp3Dom parentSeverities = new Xpp3Dom("severities");
      addChild(parentSeverities, "migration-nudge", "off");
      addChild(parentSeverities, "discarded-effect", "error");
      parentChecks.addChild(parentSeverities);
      parentConfig.addChild(parentChecks);

      Xpp3Dom childConfig = new Xpp3Dom("configuration");
      Xpp3Dom childChecks = new Xpp3Dom("checks");
      Xpp3Dom childSeverities = new Xpp3Dom("severities");
      addChild(childSeverities, "discarded-effect", "warn");
      childChecks.addChild(childSeverities);
      childConfig.addChild(childChecks);

      Xpp3Dom merged = Xpp3DomUtils.mergeXpp3Dom(childConfig, parentConfig);
      plugin.setConfiguration(merged);

      HKJConfiguration result = HKJConfiguration.fromPlugin(plugin);

      assertThat(result.checks().globalSeverity()).isEqualTo("warn");
      assertThat(result.checks().checkSeverities())
          .containsEntry("migration-nudge", "off")
          .containsEntry("discarded-effect", "warn");
    }
  }
}
