// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.util.List;
import java.util.Objects;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.configuration.PlexusConfiguration;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * A goal of the HKJ plugin, holding the plugin's shared {@code <configuration>} elements.
 *
 * <p>{@code META-INF/maven/plugin.xml} declares them for every goal, so Maven does not report them
 * as unknown, and injects them here. {@link HKJConfiguration} reads the values from the plugin's
 * own {@code <configuration>}, as the lifecycle participant does, so a value set on one execution
 * alone is not read; {@link #readConfiguration} says so.
 */
abstract class AbstractHKJMojo extends AbstractMojo {

  @Parameter private String version;

  @Parameter private Boolean preview;

  @Parameter private Boolean spring;

  @Parameter private Boolean testAssertions;

  @Parameter private Boolean skills;

  @Parameter private List<String> skillsDirs;

  @Parameter private Boolean pathTypeMismatch;

  @Parameter private PlexusConfiguration checks;

  /**
   * The plugin's configuration for {@code project}, read as the lifecycle participant reads it,
   * with a warning for each setting this goal was given that differs from it.
   */
  HKJConfiguration readConfiguration(MavenProject project) throws MojoExecutionException {
    HKJConfiguration config;
    try {
      config =
          HKJLifecycleParticipant.findPlugin(project, HKJLifecycleParticipant.PLUGIN_KEY)
              .map(HKJConfiguration::fromPlugin)
              .orElseGet(HKJConfiguration::defaults);
    } catch (IllegalStateException e) {
      throw new MojoExecutionException(e.getMessage(), e);
    }
    warnAboutExecutionSettings(config);
    for (String warning : config.checks().warnings()) {
      getLog().warn(warning);
    }
    return config;
  }

  /** Warns about each setting this goal was given that differs from the one the plugin reads. */
  void warnAboutExecutionSettings(HKJConfiguration config) {
    warnIfDiffers("version", version, config.version());
    warnIfDiffers("preview", preview, config.preview());
    warnIfDiffers("spring", spring, config.spring());
    warnIfDiffers("testAssertions", testAssertions, config.testAssertions());
    warnIfDiffers("skills", skills, config.skills());
    warnIfDiffers(
        "skillsDirs",
        skillsDirs == null ? null : HKJConfiguration.folders(skillsDirs),
        config.skillsDirs());
    warnIfDiffers("pathTypeMismatch", pathTypeMismatch, config.pathTypeMismatch());
    warnIfChecksDiffer(config);
  }

  private void warnIfChecksDiffer(HKJConfiguration config) {
    if (checks == null) {
      return;
    }
    HKJConfiguration.ChecksConfiguration pluginChecks = config.checks();
    HKJConfiguration.ChecksConfiguration executionChecks;
    try {
      executionChecks =
          HKJConfiguration.parseChecksNode(
              toXpp3Dom(checks), config.version(), pluginChecks.enabled());
    } catch (IllegalStateException e) {
      getLog()
          .warn(
              "<checks> on this execution is not read (the HKJ plugin reads its own"
                  + " <configuration>). Move the setting there. ("
                  + e.getMessage()
                  + ")");
      return;
    }
    if (executionChecks.enabled() != pluginChecks.enabled()
        || !Objects.equals(executionChecks.globalSeverity(), pluginChecks.globalSeverity())
        || !executionChecks.checkSeverities().equals(pluginChecks.checkSeverities())) {
      String message =
          "<checks> on this execution is not read: the HKJ plugin reads its own"
              + " <configuration>, where checks is %s. Move the setting there.";
      getLog().warn(message.formatted(formatChecksSummary(pluginChecks)));
    }
  }

  private static Xpp3Dom toXpp3Dom(PlexusConfiguration config) {
    Xpp3Dom dom = new Xpp3Dom(config.getName());
    dom.setValue(config.getValue());
    for (String attribute : config.getAttributeNames()) {
      dom.setAttribute(attribute, config.getAttribute(attribute));
    }
    for (PlexusConfiguration child : config.getChildren()) {
      dom.addChild(toXpp3Dom(child));
    }
    return dom;
  }

  private static String formatChecksSummary(HKJConfiguration.ChecksConfiguration checksConfig) {
    return "{enabled="
        + checksConfig.enabled()
        + ", severity="
        + (checksConfig.globalSeverity() != null ? checksConfig.globalSeverity() : "default")
        + ", severities="
        + checksConfig.checkSeverities()
        + "}";
  }

  private void warnIfDiffers(String name, Object given, Object read) {
    if (given != null && !given.equals(read)) {
      String message =
          "<%s>%s</%s> on this execution is not read: the HKJ plugin reads its own"
              + " <configuration>, where %s is %s. Move the setting there.";
      getLog().warn(message.formatted(name, given, name, name, read));
    }
  }
}
