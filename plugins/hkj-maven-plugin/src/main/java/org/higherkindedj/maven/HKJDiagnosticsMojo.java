// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.util.ArrayList;
import java.util.List;
import org.apache.maven.model.Dependency;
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

  /** The warning for a project the plugin has not configured, whether or not it declares it. */
  static final String NOT_CONFIGURED =
      "The HKJ plugin has not configured this project, so it has added no dependency, compiler"
          + " argument or processor. Declare it in this project's <build><plugins> with"
          + " <extensions>true</extensions>.";

  /** The heading of the compiler arguments the plugin has given the project. */
  static final String ARGS_CONFIGURED = "Compiler args configured:";

  /** The heading of the same arguments in a project it has not configured. */
  static final String ARGS_WOULD_ADD = "Compiler args it would add as an extension:";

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

    boolean configured = hasConfigured(project);
    if (!configured) {
      getLog().warn(NOT_CONFIGURED);
    }
    StringBuilder sb = new StringBuilder();
    sb.append("HKJ Configuration:\n");
    sb.append("  Build configured:   ")
        .append(configured ? "yes" : "no, declare it with <extensions>true</extensions>")
        .append("\n");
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
    sb.append("  Test assertions:    ")
        .append(config.testAssertions() ? "enabled" : "disabled")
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

    sb.append("  ").append(configured ? ARGS_CONFIGURED : ARGS_WOULD_ADD).append("\n");
    for (String arg : compilerArgs) {
      sb.append("    ").append(arg).append("\n");
    }

    getLog().info(sb.toString().stripTrailing());
  }

  /**
   * Whether the plugin's lifecycle participant configured the project: added its dependencies and
   * its compiler arguments. Maven runs the participant only where the plugin is loaded as an
   * extension, and it then configures every project of the build that declares the plugin, so the
   * goal reads what the participant recorded and does not judge by the declaration.
   */
  static boolean hasConfigured(MavenProject project) {
    return Boolean.TRUE.equals(project.getContextValue(HKJLifecycleParticipant.CONFIGURED));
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
