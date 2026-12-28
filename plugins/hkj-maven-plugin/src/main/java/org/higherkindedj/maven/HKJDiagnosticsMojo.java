// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/**
 * Prints the current HKJ configuration for diagnostics and troubleshooting.
 *
 * <p>Usage: {@code mvn hkj:diagnostics}
 */
@Mojo(name = "diagnostics", requiresProject = true)
public class HKJDiagnosticsMojo extends AbstractHKJMojo {

  /** Creates a new HKJDiagnosticsMojo. */
  public HKJDiagnosticsMojo() {}

  private static final String GROUP_ID = "io.github.higher-kinded-j";

  /** What the report says of a build the plugin is declared in and does not configure. */
  static final String NOT_CONFIGURING =
      "The HKJ plugin is not configuring this build: it is declared without"
          + " <extensions>true</extensions>, so it adds no dependency, compiler argument or"
          + " processor. Add <extensions>true</extensions> to its <plugin> declaration.";

  /** The heading of the compiler arguments in such a build, in place of "configured". */
  static final String WOULD_CONFIGURE = "Compiler args it would configure, as an extension:";

  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  private MavenProject project;

  @Override
  public void execute() throws MojoExecutionException {
    HKJConfiguration config = readConfiguration(project);

    List<String> depsAdded = new ArrayList<>();
    for (Dependency dep : project.getDependencies()) {
      if (GROUP_ID.equals(dep.getGroupId())) {
        depsAdded.add(
            dep.getScope()
                + ": "
                + dep.getGroupId()
                + ":"
                + dep.getArtifactId()
                + ":"
                + dep.getVersion());
      }
    }

    List<String> compilerArgs = new ArrayList<>(List.of("-parameters"));
    if (config.preview()) {
      compilerArgs.add("--enable-preview");
    }
    if (config.pathTypeMismatch()) {
      compilerArgs.add("-Xplugin:HKJChecker");
    }

    boolean configuring = configuresTheBuild(project);
    StringBuilder sb = new StringBuilder();
    sb.append("HKJ Configuration:\n");
    if (!configuring) {
      getLog().warn(NOT_CONFIGURING);
      sb.append("  ").append(NOT_CONFIGURING).append("\n");
    }
    sb.append("  Version:            ").append(config.version()).append("\n");
    sb.append("  Preview features:   ")
        .append(config.preview() ? "enabled" : "disabled")
        .append("\n");
    sb.append("  Scope engine:       ")
        .append(
            declaresStructuredModule(project)
                ? "StructuredTaskScope ("
                    + HKJLifecycleParticipant.STRUCTURED_MODULE
                    + ", JDK "
                    + HKJLifecycleParticipant.PREVIEW_JDK
                    + " only)"
                : "built in (the default)")
        .append("\n");
    sb.append("  Spring integration: ")
        .append(config.spring() ? "enabled" : "disabled")
        .append("\n");
    sb.append("  HKJ skills:         ")
        .append(
            config.skills()
                ? "enabled, into " + String.join(", ", config.skillsDirs())
                : "disabled")
        .append("\n");
    sb.append("  Compile-time checks:\n");
    sb.append("    Path type mismatch: ")
        .append(config.pathTypeMismatch() ? "enabled" : "disabled")
        .append("\n");

    if (!depsAdded.isEmpty()) {
      sb.append("  Dependencies found:\n");
      for (String dep : depsAdded) {
        sb.append("    ").append(dep).append("\n");
      }
    }

    sb.append(configuring ? "  Compiler args configured:\n" : "  " + WOULD_CONFIGURE + "\n");
    for (String arg : compilerArgs) {
      sb.append("    ").append(arg).append("\n");
    }

    getLog().info(sb.toString().stripTrailing());
  }

  /**
   * Whether the plugin's lifecycle participant runs for the project, which is what adds the
   * dependencies and the compiler arguments. Maven loads it only for a plugin declared with {@code
   * <extensions>true</extensions>}; a goal run by its coordinates alone has no declaration at all.
   */
  static boolean configuresTheBuild(MavenProject project) {
    return project.getBuildPlugins().stream()
        .filter(plugin -> PLUGIN_KEY.equals(plugin.getKey()))
        .anyMatch(Plugin::isExtensions);
  }

  /**
   * Whether the project has the opt-in module among its dependencies, through {@code preview} or by
   * hand, in a scope that reaches the class path its code runs on.
   */
  static boolean declaresStructuredModule(MavenProject project) {
    return project.getDependencies().stream()
        .anyMatch(
            dep ->
                GROUP_ID.equals(dep.getGroupId())
                    && HKJLifecycleParticipant.STRUCTURED_MODULE.equals(dep.getArtifactId())
                    && HKJLifecycleParticipant.reachesTheRunClassPath(dep));
  }
}
