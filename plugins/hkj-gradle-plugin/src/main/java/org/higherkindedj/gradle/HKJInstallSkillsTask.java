// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.Directory;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectories;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

/**
 * Task that installs the HKJ skills into each of {@link #getInstallDirs()}: by default the folders
 * the {@code hkj} block's {@code skillsDirs} names, at the root of the build, which are {@code
 * .claude/skills} unless it names others.
 *
 * <p>Skills are bundled as classpath resources in the plugin JAR under {@code
 * META-INF/hkj-skills/}. This task reads the manifest listing all skill files and writes each one
 * whose content differs into each folder, then a stamp in each, {@value
 * InstalledSkills#STAMP_FILE}, naming the release they describe. It logs a line only when it
 * changes something. Gradle creates each folder before the task runs, and fails the build if it
 * cannot. When the task cannot write into one folder, it still installs into the others, then
 * fails, naming each folder it could not write to.
 *
 * <p>The plugin registers one of these in every project that applies it, each writing to the same
 * folders. Gradle never runs two tasks with the same output at once, so in a multi-project build
 * the first brings the skills up to date and the others find nothing to do.
 *
 * <p>Gradle tracks no state for the task: it always runs, and compares each file itself. Another
 * project's install writes the same files, so state Gradle tracked for this task would miss an edit
 * made since, and the comparison costs little.
 */
@UntrackedTask(
    because =
        "Every project's install writes to the same folders at the root of the build, and each"
            + " compares the files itself")
public abstract class HKJInstallSkillsTask extends DefaultTask {

  private static final String MANIFEST_RESOURCE = "/META-INF/hkj-skills/manifest.txt";
  private static final String SKILLS_RESOURCE_PREFIX = "/META-INF/hkj-skills/";

  /** Creates a new install skills task. */
  public HKJInstallSkillsTask() {
    setGroup("hkj");
    setDescription(
        "Installs the HKJ skills into each folder hkj.skillsDirs names, at the root of the build");
    Directory root = getLayout().getSettingsDirectory();
    getOutputDirs().convention(List.of(root.dir(InstalledSkills.DEFAULT_FOLDER)));
    getOutputDir().convention(getOutputDirs().map(dirs -> dirs.isEmpty() ? null : dirs.getFirst()));
  }

  /**
   * Returns the directories to install the skills into. Unless the build sets them, these are the
   * folders the {@code hkj} block's {@code skillsDirs} names, at the root of the build: the
   * directory holding its settings file, whichever project the task belongs to. A build that sets
   * the deprecated {@link #getOutputDir()} installs there in place of the first of them, which this
   * list still names. {@link #getInstallDirs()}, the task's outputs, names the directories it
   * writes.
   *
   * <p>The build's reports on the skills check the folders {@code skillsDirs} names, not these. A
   * build that names its folders here, rather than there, gets no report on them, and still gets
   * one on each folder {@code skillsDirs} names.
   *
   * @return the directories to install the skills into
   */
  @Internal
  public abstract ListProperty<Directory> getOutputDirs();

  /**
   * Returns the first directory the skills are installed into. Setting it puts the skills there in
   * place of the first of {@link #getOutputDirs()}.
   *
   * <p>It is no longer one of the task's outputs, so a task that reads it names its dependency on
   * this one itself.
   *
   * @return the first directory the skills are installed into
   * @deprecated since 0.7.0, scheduled for removal in 0.8.0: name the folders with {@code
   *     skillsDirs} in the {@code hkj} block, or with {@link #getOutputDirs()}, and read {@link
   *     #getInstallDirs()} for every folder the task installs into
   */
  @Deprecated(since = "0.7.0", forRemoval = true)
  @Internal
  public abstract DirectoryProperty getOutputDir();

  /**
   * Returns the directories this install writes, which the task declares as its outputs: {@link
   * #getOutputDir()}, then the rest of {@link #getOutputDirs()}, each once.
   *
   * @return the directories this install writes
   */
  @OutputDirectories
  public List<File> getInstallDirs() {
    return installDirs().stream().map(Path::toFile).toList();
  }

  /**
   * Returns the layout of the project the task belongs to, which Gradle injects. The task reads the
   * build's root directory from it, since the configuration cache forbids reaching the project
   * while a task runs.
   *
   * @return the project's layout
   */
  @Inject
  protected abstract ProjectLayout getLayout();

  /**
   * Writes each skill file from the plugin's classpath resources that differs from the one in each
   * output directory, and stamps each with the plugin's release.
   */
  @TaskAction
  public void install() {
    List<Path> targets = installDirs();
    if (targets.isEmpty()) {
      throw new GradleException(InstalledSkills.NO_FOLDER);
    }
    String release = HKJPlugin.readPluginVersion();
    Map<String, byte[]> files = bundledFiles();
    boolean changedAny = false;
    SequencedMap<Path, IOException> failed = new LinkedHashMap<>();
    for (Path targetDir : targets) {
      try {
        changedAny |= install(files, targetDir, release);
      } catch (IOException e) {
        failed.put(targetDir, e); // each folder is an install of its own, so the rest go ahead
      }
    }
    setDidWork(changedAny);
    if (!failed.isEmpty()) {
      throw InstalledSkills.installFailed(failed, GradleException::new);
    }
  }

  /** Brings the skills in {@code targetDir} up to date, and says whether it changed anything. */
  private boolean install(Map<String, byte[]> files, Path targetDir, String release)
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
      getLogger()
          .lifecycle(
              "Installed {} HKJ skill {} for Higher-Kinded-J {} into {}",
              changed,
              changed == 1 ? "file" : "files",
              release,
              targetDir);
    } else if (stamped) {
      getLogger()
          .lifecycle("Stamped the HKJ skills in {} with Higher-Kinded-J {}", targetDir, release);
    } else {
      getLogger()
          .info("The HKJ skills in {} are up to date with Higher-Kinded-J {}", targetDir, release);
    }
    return changed > 0 || stamped;
  }

  /**
   * The directories to install into: {@link #getOutputDir()}, then the rest of {@link
   * #getOutputDirs()}, each once. An {@code outputDir} with no value replaces no folder.
   */
  private List<Path> installDirs() {
    Set<Path> dirs = new LinkedHashSet<>();
    Directory first = getOutputDir().getOrNull();
    if (first != null) {
      dirs.add(normalised(first));
    }
    getOutputDirs().get().stream()
        .skip(first == null ? 0 : 1)
        .map(HKJInstallSkillsTask::normalised)
        .forEach(dirs::add);
    return new ArrayList<>(dirs);
  }

  private static Path normalised(Directory dir) {
    return dir.getAsFile().toPath().toAbsolutePath().normalize();
  }

  /** Each skill file the plugin bundles, by its path under the skills folder. */
  private Map<String, byte[]> bundledFiles() {
    Map<String, byte[]> files = new LinkedHashMap<>();
    try (InputStream manifestStream =
        HKJInstallSkillsTask.class.getResourceAsStream(MANIFEST_RESOURCE)) {
      if (manifestStream == null) {
        throw new GradleException(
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
              HKJInstallSkillsTask.class.getResourceAsStream(resourcePath)) {
            if (skillStream == null) {
              getLogger().warn("Skill resource not found: {}; skipping", resourcePath);
              continue;
            }
            files.put(relativePath, skillStream.readAllBytes());
          }
        }
      }
    } catch (IOException e) {
      throw new GradleException("Failed to read the HKJ skills: " + e.getMessage(), e);
    }
    return files;
  }
}
