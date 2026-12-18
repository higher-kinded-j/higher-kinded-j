// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.inject.Inject;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.build.event.BuildEventsListenerRegistry;
import org.gradle.tooling.events.FinishEvent;
import org.gradle.tooling.events.OperationCompletionListener;

/**
 * The report a build gives, once its tasks have run, on a folder of HKJ skills.
 *
 * <p>For a folder at the root of the build, it warns when the skills there describe another release
 * than the plugin's, and logs a line when they do not say. Checked after the tasks, it says nothing
 * once any install has brought them up to date. For the same folder in a project's own directory,
 * unless the project's {@code skillsDirs} names that directory from the root too, it logs a line
 * for skills of another release or none: a copy the build no longer updates. So it does for the
 * root's {@code .claude/skills} when the project names other folders, since an older plugin
 * installed there and agents still read it.
 *
 * <p>Each project's reports follow its own {@code skillsDirs}: Gradle gives a plugin no safe way to
 * read another project's {@code hkj} block, under isolated projects least of all. A build whose
 * projects name different folders may therefore hear from one project that the build no longer
 * updates a folder another project installs into.
 *
 * <p>Each report is a shared build service that listens for the build's tasks, so Gradle keeps it
 * for every build, one that reuses a configuration cache entry included, and closes it when the
 * build ends. The build registers one report on each folder at the root, whichever projects apply
 * the plugin and through whichever classloaders, and one on each other project's own copy of it.
 */
abstract class SkillsReport
    implements BuildService<SkillsReport.Parameters>, OperationCompletionListener, AutoCloseable {

  /**
   * The start of a root report's name, which the folder completes, the same in every classloader
   * the plugin loads in. Gradle registers a service by its name alone, so a project whose
   * classloader did not register the report gets the one that did, and the build gives one report
   * on each folder.
   */
  private static final String ROOT_REPORT = "hkjSkillsReport:";

  private static final Logger LOGGER = Logging.getLogger(SkillsReport.class);

  /** What a report checks. */
  interface Parameters extends BuildServiceParameters {

    /** The directory of skills the report checks. */
    DirectoryProperty getSkills();

    /** Which copy the directory holds. */
    Property<Copy> getCopy();

    /** The plugin's release, which is the skills' release. */
    Property<String> getRelease();
  }

  /** Which copy of the skills a report checks. */
  enum Copy {
    /** A folder at the root of the build that the build installs into. */
    INSTALLED,
    /** The root's {@code .claude/skills}, when the build installs into other folders. */
    DROPPED,
    /**
     * A folder in a project's own directory, other than the root, and other than one the project
     * names from the root.
     */
    PROJECT,
    /** A project's own {@code .claude/skills}, when the build installs into other folders. */
    PROJECT_DROPPED
  }

  /** Creates the report, as Gradle does once per build. */
  public SkillsReport() {}

  /**
   * Registers the build's report on each of {@code folders} at the root, unless a project has
   * already, through this classloader or another, and the report on {@code project}'s own copy of
   * each, unless the build reports on that directory at the root.
   */
  static void register(Project project, List<String> folders) {
    Directory root = project.getLayout().getSettingsDirectory();
    Directory own = project.getLayout().getProjectDirectory();
    // Folders written two ways that resolve to one directory share a report
    Map<File, Directory> installed = new LinkedHashMap<>();
    for (String folder : folders) {
      Directory dir = root.dir(folder);
      installed.putIfAbsent(dir.getAsFile(), dir);
    }
    installed
        .values()
        .forEach(dir -> register(project, ROOT_REPORT + key(root, dir), dir, Copy.INSTALLED));
    // An older plugin installed into .claude/skills alone, and agents still read a copy there
    Directory older = root.dir(InstalledSkills.DEFAULT_FOLDER);
    boolean dropped = !installed.containsKey(older.getAsFile());
    if (dropped) {
      register(
          project, ROOT_REPORT + InstalledSkills.DEFAULT_FOLDER + ":dropped", older, Copy.DROPPED);
    }
    Set<File> atRoot = new HashSet<>(installed.keySet());
    atRoot.add(older.getAsFile());
    for (String folder : folders) {
      registerProjectCopy(project, own.dir(folder), atRoot, folder, Copy.PROJECT);
    }
    // A project's own .claude/skills is checked however the build names the root's
    if (!folders.contains(InstalledSkills.DEFAULT_FOLDER)) {
      registerProjectCopy(
          project,
          own.dir(InstalledSkills.DEFAULT_FOLDER),
          atRoot,
          InstalledSkills.DEFAULT_FOLDER,
          dropped ? Copy.PROJECT_DROPPED : Copy.PROJECT);
    }
  }

  /** The name a root report takes for {@code dir}: its path from the root, or its own path. */
  private static String key(Directory root, Directory dir) {
    Path rootPath = root.getAsFile().toPath().toAbsolutePath().normalize();
    Path path = dir.getAsFile().toPath().toAbsolutePath().normalize();
    return (path.startsWith(rootPath) ? rootPath.relativize(path) : path)
        .toString()
        .replace('\\', '/');
  }

  /**
   * Registers the report on {@code project}'s own copy of {@code folder}, {@code dir}, unless it is
   * one of {@code atRoot}, the directories the build reports on at the root.
   */
  private static void registerProjectCopy(
      Project project, Directory dir, Set<File> atRoot, String folder, Copy copy) {
    // An absolute folder, one in the root project, or one the build also names from the root, such
    // as app/.agents/skills for project app, is a folder the build installs into or reports on
    if (!atRoot.contains(dir.getAsFile())) {
      register(project, "hkjProjectSkillsReport" + project.getPath() + ":" + folder, dir, copy);
    }
  }

  private static void register(Project project, String name, Directory skills, Copy copy) {
    // A report another classloader registered is another class, so it is held only as a
    // listener, whose interface every classloader shares
    Provider<? extends OperationCompletionListener> report =
        project
            .getGradle()
            .getSharedServices()
            .registerIfAbsent(
                name,
                SkillsReport.class,
                spec -> {
                  Parameters parameters = spec.getParameters();
                  parameters.getSkills().set(skills);
                  parameters.getCopy().set(copy);
                  parameters.getRelease().set(HKJPlugin.readPluginVersion());
                });
    project.getObjects().newInstance(Listeners.class).getRegistry().onTaskCompletion(report);
  }

  /** Reaches the build's listener registry, which Gradle injects into the objects it creates. */
  abstract static class Listeners {

    /** Creates the helper, as Gradle does when the plugin asks for one. */
    public Listeners() {}

    /**
     * Returns the build's listener registry.
     *
     * @return the registry
     */
    @Inject
    public abstract BuildEventsListenerRegistry getRegistry();
  }

  @Override
  public void onFinish(FinishEvent event) {
    // The report waits for the build to end
  }

  @Override
  public void close() {
    Parameters parameters = getParameters();
    Path dir = parameters.getSkills().get().getAsFile().toPath();
    String release = parameters.getRelease().get();
    InstalledSkills.check(stamp(dir), InstalledSkills.holdsHkjSkills(dir), release)
        .ifPresent(
            notice -> {
              switch (parameters.getCopy().get()) {
                case PROJECT -> LOGGER.lifecycle(InstalledSkills.strayCopy(dir));
                case PROJECT_DROPPED -> LOGGER.lifecycle(InstalledSkills.leftCopy(dir));
                case DROPPED -> LOGGER.lifecycle(InstalledSkills.droppedCopy(dir));
                case INSTALLED -> {
                  String message = InstalledSkills.message(notice, release, dir);
                  switch (notice) {
                    case InstalledSkills.Notice.OtherRelease _ -> LOGGER.warn(message);
                    case InstalledSkills.Notice.Unstamped _ -> LOGGER.lifecycle(message);
                  }
                }
              }
            });
  }

  private static Optional<String> stamp(Path dir) {
    Path file = dir.resolve(InstalledSkills.STAMP_FILE);
    try {
      return Files.isRegularFile(file)
          ? Optional.of(Files.readString(file, StandardCharsets.UTF_8))
          : Optional.empty();
    } catch (IOException _) {
      return Optional.empty(); // unreadable: it says no more than a missing stamp
    }
  }
}
