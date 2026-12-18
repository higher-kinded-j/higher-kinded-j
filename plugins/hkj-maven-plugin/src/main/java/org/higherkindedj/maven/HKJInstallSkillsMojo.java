// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.stream.Stream;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/**
 * Installs the HKJ skills into each folder {@code <skillsDirs>} names, at the root of the build,
 * once per build: {@code .claude/skills} unless it names others.
 *
 * <p>The folders are those any project of the reactor names, so a module's own {@code <skillsDirs>}
 * is installed however the build runs the goal.
 *
 * <p>Skills are bundled as classpath resources in the plugin JAR under {@code
 * META-INF/hkj-skills/}. This goal reads the manifest listing all skill files and writes each one
 * whose content differs into each folder, then a stamp in each, {@value
 * InstalledSkills#STAMP_FILE}, naming the release they describe. It logs a line only when it
 * changes something. A reactor runs the goal in each of its projects, and only the first installs
 * into a folder, so a multi-module build holds one copy in each. When the goal cannot write to one
 * folder, it still installs into the others, then fails, naming each folder it could not write to.
 *
 * <p>Usage: {@code mvn hkj:install-skills}
 */
@Mojo(name = "install-skills", requiresProject = true)
public class HKJInstallSkillsMojo extends AbstractHKJMojo {

  /** Creates a new HKJInstallSkillsMojo. */
  public HKJInstallSkillsMojo() {}

  private static final String MANIFEST_RESOURCE = "/META-INF/hkj-skills/manifest.txt";
  private static final String SKILLS_RESOURCE_PREFIX = "/META-INF/hkj-skills/";

  /** The key, in the session's data, under which a build records each directory it installed. */
  private static final String INSTALLED_KEY = HKJInstallSkillsMojo.class.getName() + ".installed:";

  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  private MavenProject project;

  @Parameter(defaultValue = "${session}", readonly = true, required = true)
  private MavenSession session;

  @Override
  public void execute() throws MojoExecutionException {
    HKJConfiguration config = readConfiguration(project);
    String release =
        HKJConfiguration.bundledRelease()
            .orElseThrow(
                () ->
                    new MojoExecutionException(
                        "HKJ plugin release not found in plugin resources, so the skills cannot"
                            + " be stamped. The plugin may have been built without it."));
    Map<String, byte[]> files = null;
    SequencedMap<Path, IOException> failed = new LinkedHashMap<>();
    // Every folder a project of the reactor names, as the build reports on each
    List<String> folders =
        Stream.concat(
                config.skillsDirs().stream(), HKJLifecycleParticipant.skillsDirs(session).stream())
            .distinct()
            .toList();
    for (Path targetDir :
        folders.stream()
            .map(folder -> InstalledSkills.directory(session, project.getBasedir(), folder))
            .distinct()
            .toList()) {
      if (!claim(targetDir)) {
        getLog().debug("HKJ skills already installed into " + targetDir);
        continue;
      }
      boolean installed = false;
      try {
        if (files == null) {
          files = bundledFiles();
        }
        install(files, targetDir, release);
        installed = true;
      } catch (IOException e) {
        failed.put(targetDir, e); // each folder is an install of its own, so the rest go ahead
      } finally {
        if (!installed) {
          unclaim(targetDir);
        }
      }
    }
    if (!failed.isEmpty()) {
      throw InstalledSkills.installFailed(failed, MojoExecutionException::new);
    }
  }

  /**
   * Brings the skills in {@code targetDir} up to date with {@code files}, stamped {@code release}.
   */
  private void install(Map<String, byte[]> files, Path targetDir, String release)
      throws IOException {
    int changed = 0;
    for (Map.Entry<String, byte[]> file : files.entrySet()) {
      if (InstalledSkills.writeIfChanged(targetDir.resolve(file.getKey()), file.getValue())) {
        changed++;
      }
    }
    boolean stamped =
        InstalledSkills.writeIfChanged(
            targetDir.resolve(InstalledSkills.STAMP_FILE),
            InstalledSkills.stamp(release).getBytes(StandardCharsets.UTF_8));
    if (changed > 0) {
      getLog()
          .info(
              "Installed %d HKJ skill %s for Higher-Kinded-J %s into %s"
                  .formatted(changed, changed == 1 ? "file" : "files", release, targetDir));
    } else if (stamped) {
      getLog()
          .info(
              "Stamped the HKJ skills in %s with Higher-Kinded-J %s".formatted(targetDir, release));
    } else {
      getLog()
          .debug(
              "The HKJ skills in %s are up to date with Higher-Kinded-J %s"
                  .formatted(targetDir, release));
    }
  }

  /** Each skill file the plugin bundles, by its path under the skills folder. */
  private Map<String, byte[]> bundledFiles() throws MojoExecutionException {
    Map<String, byte[]> files = new LinkedHashMap<>();
    try (InputStream manifestStream =
        HKJInstallSkillsMojo.class.getResourceAsStream(MANIFEST_RESOURCE)) {
      if (manifestStream == null) {
        throw new MojoExecutionException(
            "HKJ skills manifest not found in plugin resources. "
                + "The plugin may have been built without skills bundled.");
      }
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(manifestStream, StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          String relativePath = line.trim();
          if (relativePath.isEmpty()) {
            continue;
          }
          String resourcePath = SKILLS_RESOURCE_PREFIX + relativePath;
          try (InputStream skillStream =
              HKJInstallSkillsMojo.class.getResourceAsStream(resourcePath)) {
            if (skillStream == null) {
              getLog().warn("Skill resource not found: " + resourcePath + "; skipping");
              continue;
            }
            files.put(relativePath, skillStream.readAllBytes());
          }
        }
      }
    } catch (IOException e) {
      throw new MojoExecutionException("Failed to read the HKJ skills: " + e.getMessage(), e);
    }
    return files;
  }

  /**
   * Claims the build's install into {@code targetDir}, and says whether this project holds it. The
   * session's data is shared by every project of the reactor, and setting it is atomic, so of the
   * projects that run the goal, in turn or in parallel, one installs.
   */
  private boolean claim(Path targetDir) {
    return session.getRepositorySession().getData().set(INSTALLED_KEY + targetDir, null, true);
  }

  /** Gives up a failed install's claim, so the next project that runs the goal installs. */
  private void unclaim(Path targetDir) {
    session.getRepositorySession().getData().set(INSTALLED_KEY + targetDir, true, null);
  }
}
