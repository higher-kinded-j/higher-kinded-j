// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.inject.Named;
import javax.inject.Singleton;
import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.ConfigurationContainer;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maven lifecycle participant that configures HKJ dependencies and compile-time checks, and, when
 * asked, the opt-in engine that needs JDK 25's preview features.
 *
 * <p>This extension runs early in the Maven build lifecycle (before dependency resolution),
 * allowing it to add dependencies and configure compiler settings automatically.
 *
 * <p>It also reports on the build's HKJ skills, in each folder {@code <skillsDirs>} names: once the
 * projects are read, on each copy a module holds that the build no longer updates, and once the
 * build has run, on the copy at the root of the build when it describes another release than the
 * plugin's, or does not say.
 *
 * <p>Activated when the {@code hkj-maven-plugin} is declared with {@code
 * <extensions>true</extensions>}.
 */
@Named("hkj")
@Singleton
public class HKJLifecycleParticipant extends AbstractMavenLifecycleParticipant {

  /** Creates a new HKJLifecycleParticipant. */
  public HKJLifecycleParticipant() {}

  private static final String GROUP_ID = "io.github.higher-kinded-j";
  static final String PLUGIN_KEY = GROUP_ID + ":hkj-maven-plugin";

  /**
   * The context value a project carries once this participant has configured it, for a goal to
   * read. A string key and a {@code Boolean}, so that it reads the same from the plugin's own class
   * loader as from the extension's.
   */
  static final String CONFIGURED = "org.higherkindedj.maven.configured";

  /** The checker compiler argument this participant added, if it added one. */
  static final String ADDED_CHECKER_ARG = "org.higherkindedj.maven.addedCheckerArg";

  /** The one JDK release whose preview features the opt-in module is built with. */
  static final int PREVIEW_JDK = 25;

  /** The opt-in module that runs the parallel operations on the preview StructuredTaskScope. */
  static final String STRUCTURED_MODULE = "hkj-structured-jdk" + PREVIEW_JDK;

  private static final String TOOLCHAINS_PLUGIN_KEY =
      "org.apache.maven.plugins:maven-toolchains-plugin";

  private static final String COMPILER_PLUGIN_KEY =
      "org.apache.maven.plugins:maven-compiler-plugin";
  private static final String SUREFIRE_PLUGIN_KEY =
      "org.apache.maven.plugins:maven-surefire-plugin";

  /**
   * An argument naming the checker, with or without options: javac takes the first word after
   * {@code -Xplugin:} as the plugin's name and the rest as its options.
   */
  private static final Pattern CHECKER_ARG =
      Pattern.compile("-Xplugin:HKJChecker(\\s.*)?", Pattern.DOTALL);

  /** The processors HKJ's jars register, bundled at build time. */
  private static final List<String> CORE_PROCESSORS;

  private static final List<String> SPRING_PROCESSORS;

  static {
    Properties registered = loadRegisteredProcessors();
    CORE_PROCESSORS = registeredProcessors(registered, "core");
    SPRING_PROCESSORS = registeredProcessors(registered, "spring");
  }

  @Override
  public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
    configureProjects(session, Runtime.version().feature());
  }

  // Package-private for testing with a JDK other than the one the tests run on
  void configureProjects(MavenSession session, int jdk) throws MavenExecutionException {
    Logger log = LoggerFactory.getLogger(HKJLifecycleParticipant.class);
    List<MavenProject> wantSkills = new ArrayList<>();
    for (MavenProject project : session.getProjects()) {
      Optional<Plugin> hkjPlugin = findPlugin(project, PLUGIN_KEY);
      if (hkjPlugin.isEmpty()) {
        continue;
      }

      HKJConfiguration config;
      try {
        config = HKJConfiguration.fromPlugin(hkjPlugin.get());
        for (String warning : config.checks().warnings()) {
          log.warn("HKJ: {}", warning);
        }
        if (!config.preview() || !choosesItsOwnJdk(project, session.getUserProperties())) {
          requirePreviewJdk(config, jdk);
        } else if (jdk != PREVIEW_JDK) {
          log.info(
              "HKJ: preview is on and Maven runs on JDK {}; the build names its own compiler JDK,"
                  + " which must be JDK {}, as must the JDK its tests run on",
              jdk,
              PREVIEW_JDK);
        }
      } catch (IllegalStateException e) {
        throw new MavenExecutionException(e.getMessage(), project.getFile());
      }
      configureDependencies(project, config);
      configureCompilerPlugin(project, config);
      configureSurefirePlugin(project, config);
      project.setContextValue(CONFIGURED, Boolean.TRUE);
      if (config.skills()) {
        wantSkills.add(project);
      }
    }
    skillsHome(wantSkills, session.getRequest().getMultiModuleProjectDirectory())
        .flatMap(home -> findPlugin(home, PLUGIN_KEY))
        .ifPresent(this::bindInstallSkills);
    reportStrayCopies(session, log::info);
  }

  /**
   * Reports on the skills at the root of the build once it has run. Checked after the build, the
   * report says nothing once an install has brought them up to date, however the build ran it.
   */
  @Override
  public void afterSessionEnd(MavenSession session) {
    Logger log = LoggerFactory.getLogger(HKJLifecycleParticipant.class);
    reportAfterSession(session, log::warn, log::info);
  }

  /**
   * Reports on the skills in each folder at the root of {@code session}'s build, if any of its
   * projects applies the plugin.
   */
  static void reportAfterSession(
      MavenSession session, Consumer<String> warn, Consumer<String> info) {
    firstApplying(session)
        .ifPresent(
            project -> {
              List<Path> installed = installedDirectories(session, project, skillsDirs(session));
              installed.forEach(dir -> reportInstalledSkills(dir, warn, info));
              // An older plugin installed into .claude/skills alone, and agents still read it
              Path older = olderDirectory(session, project);
              if (installed.stream().noneMatch(dir -> InstalledSkills.sameDirectory(dir, older))) {
                HKJConfiguration.bundledRelease()
                    .flatMap(release -> InstalledSkills.inspect(older, release))
                    .ifPresent(_ -> info.accept(InstalledSkills.droppedCopy(older)));
              }
            });
  }

  /**
   * The directories at the root of {@code session}'s build that it installs into, those of {@code
   * folders}, the folders its projects name, each once however many ways they name it.
   */
  private static List<Path> installedDirectories(
      MavenSession session, MavenProject project, List<String> folders) {
    List<Path> dirs = new ArrayList<>();
    for (String folder : folders) {
      Path dir = InstalledSkills.directory(session, project.getBasedir(), folder);
      if (dirs.stream().noneMatch(seen -> InstalledSkills.sameDirectory(seen, dir))) {
        dirs.add(dir);
      }
    }
    return dirs;
  }

  /** The root's {@code .claude/skills}, the only folder an older plugin installed into. */
  private static Path olderDirectory(MavenSession session, MavenProject project) {
    return InstalledSkills.directory(
        session, project.getBasedir(), HKJConfiguration.DEFAULT_SKILLS_DIRS.getFirst());
  }

  /**
   * Reports each copy of the HKJ skills that a project of {@code session}'s reactor holds and the
   * build no longer updates, in each folder, if any of its projects applies the plugin. It checks
   * every project of the reactor, since an older {@code mvn hkj:install-skills}, run over a
   * reactor, ran in each. A project's own folder that the build installs into, such as {@code
   * module/.agents/skills} named from the root, is not such a copy.
   */
  static void reportStrayCopies(MavenSession session, Consumer<String> info) {
    firstApplying(session)
        .ifPresent(
            project ->
                HKJConfiguration.bundledRelease()
                    .ifPresent(
                        release -> {
                          List<String> folders = skillsDirs(session);
                          List<Path> installed = installedDirectories(session, project, folders);
                          for (String folder : folders) {
                            reportStrayCopies(
                                session.getProjects(), installed, folder, release, info);
                          }
                          // A module's own .claude/skills is checked however the build names the
                          // root's, since an older plugin installed there
                          String olderFolder = HKJConfiguration.DEFAULT_SKILLS_DIRS.getFirst();
                          if (!folders.contains(olderFolder)) {
                            Path older = olderDirectory(session, project);
                            boolean dropped =
                                installed.stream()
                                    .noneMatch(dir -> InstalledSkills.sameDirectory(dir, older));
                            reportCopies(
                                session.getProjects(),
                                Stream.concat(installed.stream(), Stream.of(older)).toList(),
                                olderFolder,
                                release,
                                dir ->
                                    info.accept(
                                        dropped
                                            ? InstalledSkills.leftCopy(dir)
                                            : InstalledSkills.strayCopy(dir)));
                          }
                        }));
  }

  /**
   * Each folder a project of {@code session}'s reactor that applies the plugin names in {@code
   * <skillsDirs>}, once, in the order the projects name them. A project whose configuration cannot
   * be read names the default.
   */
  static List<String> skillsDirs(MavenSession session) {
    return session.getProjects().stream()
        .flatMap(project -> findPlugin(project, PLUGIN_KEY).stream())
        .flatMap(
            plugin -> {
              try {
                return HKJConfiguration.fromPlugin(plugin).skillsDirs().stream();
              } catch (IllegalStateException _) {
                return HKJConfiguration.DEFAULT_SKILLS_DIRS.stream();
              }
            })
        .distinct()
        .toList();
  }

  /** The first project of {@code session}'s reactor that applies the plugin. */
  private static Optional<MavenProject> firstApplying(MavenSession session) {
    return session.getProjects().stream()
        .filter(project -> findPlugin(project, PLUGIN_KEY).isPresent())
        .findFirst();
  }

  /**
   * The one project whose build runs {@code install-skills}: the reactor's root, or else the first
   * project that asks for the skills. A module inheriting {@code <skills>} from its parent would
   * otherwise run it too. Whichever project runs it, the skills go to the root of the build.
   */
  static Optional<MavenProject> skillsHome(List<MavenProject> wantSkills, File root) {
    return wantSkills.stream()
        .filter(project -> root != null && root.equals(project.getBasedir()))
        .findFirst()
        .or(() -> wantSkills.stream().findFirst());
  }

  /**
   * Tells each of {@code projects} whose own {@code folder} is none of {@code installed}, the
   * directories the build installs into, that the HKJ skills there, stamped with another release
   * than {@code release} or none, are a copy the build no longer updates. The plugin deletes
   * nothing, so a copy an older plugin installed into a module stays until its owner removes it.
   */
  static void reportStrayCopies(
      List<MavenProject> projects,
      List<Path> installed,
      String folder,
      String release,
      Consumer<String> info) {
    reportCopies(
        projects, installed, folder, release, dir -> info.accept(InstalledSkills.strayCopy(dir)));
  }

  /**
   * Hands {@code report} each of {@code projects}' own {@code folder}, other than those in {@code
   * kept}, whose HKJ skills are stamped with another release than {@code release}, or none.
   */
  private static void reportCopies(
      List<MavenProject> projects,
      List<Path> kept,
      String folder,
      String release,
      Consumer<Path> report) {
    projects.stream()
        .map(project -> InstalledSkills.skillsIn(project.getBasedir(), folder))
        .distinct()
        .filter(
            dir -> kept.stream().noneMatch(skills -> InstalledSkills.sameDirectory(dir, skills)))
        .filter(dir -> InstalledSkills.inspect(dir, release).isPresent())
        .forEach(report);
  }

  /**
   * Tells the build when the skills in {@code dir} describe another release than the plugin's, with
   * a warning, or do not say, with an info line.
   */
  static void reportInstalledSkills(Path dir, Consumer<String> warn, Consumer<String> info) {
    HKJConfiguration.bundledRelease()
        .ifPresent(
            release ->
                InstalledSkills.inspect(dir, release)
                    .ifPresent(
                        notice -> {
                          String message = InstalledSkills.message(notice, release, dir);
                          switch (notice) {
                            case InstalledSkills.Notice.OtherRelease _ -> warn.accept(message);
                            case InstalledSkills.Notice.Unstamped _ -> info.accept(message);
                          }
                        }));
  }

  static Optional<Plugin> findPlugin(MavenProject project, String pluginKey) {
    return project.getBuildPlugins().stream().filter(p -> pluginKey.equals(p.getKey())).findFirst();
  }

  void configureDependencies(MavenProject project, HKJConfiguration config) {
    addDependency(project, "hkj-core", config.version(), "compile");
    addDependency(project, "hkj-processor-plugins", config.version(), "provided");

    if (config.checksEnabled()) {
      addDependency(project, "hkj-checker", config.version(), "provided");
    }

    if (config.preview()) {
      warnIfTheModuleStopsShortOfTheRunClassPath(project);
      addDependency(project, STRUCTURED_MODULE, config.version(), "compile");
    }

    if (config.spring()) {
      addDependency(project, "hkj-spring-boot-starter", config.version(), "compile");
    }

    if (config.testAssertions()) {
      addDependency(project, "hkj-test", config.version(), "test");
    }
  }

  /**
   * Refuses {@code preview} when Maven runs on a JDK it cannot serve: hkj-structured-jdk25 is built
   * with JDK 25's preview features, so its classes load on that release alone. The JDK that runs
   * Maven is the one that compiles and tests unless the build chooses another, which {@link
   * #choosesItsOwnJdk} looks for.
   *
   * @throws IllegalStateException when preview is on and {@code jdk} is not the release it needs
   */
  static void requirePreviewJdk(HKJConfiguration config, int jdk) {
    if (config.preview() && jdk != PREVIEW_JDK) {
      throw new IllegalStateException(
          "<preview>true</preview> adds "
              + STRUCTURED_MODULE
              + ", which runs only on JDK "
              + PREVIEW_JDK
              + ", but Maven is running on JDK "
              + jdk
              + ". Run Maven on JDK "
              + PREVIEW_JDK
              + " (JAVA_HOME), compile and test through a JDK "
              + PREVIEW_JDK
              + " toolchain, or set <preview>false</preview>: Higher-Kinded-J needs no preview"
              + " feature, and a build that wants one of its own can set <enablePreview> on the"
              + " compiler and add --enable-preview to surefire's argLine itself.");
    }
  }

  /**
   * Whether the build names the JDK that compiles: a toolchain, or an executable the compiler
   * forks. The JDK that runs Maven then says nothing about the one preview needs, so it is not
   * judged.
   */
  static boolean choosesItsOwnJdk(MavenProject project) {
    return choosesItsOwnJdk(project, new Properties());
  }

  /**
   * As {@link #choosesItsOwnJdk(MavenProject)}, also reading the properties given on the command
   * line. The compiler takes {@code fork} and {@code executable} from {@code maven.compiler.fork}
   * and {@code maven.compiler.executable} where its configuration names neither.
   */
  static boolean choosesItsOwnJdk(MavenProject project, Properties userProperties) {
    if (findPlugin(project, TOOLCHAINS_PLUGIN_KEY).isPresent()) {
      return true;
    }
    UnaryOperator<String> property =
        name -> userProperties.getProperty(name, project.getProperties().getProperty(name));
    // An execution reads its own configuration, into which Maven has merged the plugin's
    List<Xpp3Dom> configurations =
        findPlugin(project, COMPILER_PLUGIN_KEY).stream()
            .flatMap(
                compiler ->
                    Stream.concat(
                        Stream.of(compiler.getConfiguration()),
                        compiler.getExecutions().stream().map(PluginExecution::getConfiguration)))
            .filter(Xpp3Dom.class::isInstance)
            .map(Xpp3Dom.class::cast)
            .toList();
    // A compiler with no configuration still reads the properties
    return configurations.isEmpty()
        ? namesACompilerJdk(new Xpp3Dom("configuration"), property)
        : configurations.stream().anyMatch(node -> namesACompilerJdk(node, property));
  }

  // The compiler uses an executable only when it forks
  private static boolean namesACompilerJdk(Xpp3Dom node, UnaryOperator<String> property) {
    return node.getChild("jdkToolchain") != null
        || setting(node, "executable", property) != null
            && Boolean.parseBoolean(setting(node, "fork", property));
  }

  // What the compiler reads for a parameter: its configuration, else the maven.compiler property
  private static String setting(Xpp3Dom node, String name, UnaryOperator<String> property) {
    Xpp3Dom child = node.getChild(name);
    return child != null ? child.getValue() : property.apply("maven.compiler." + name);
  }

  /** Whether a dependency's scope puts it on the class path the application runs on. */
  static boolean reachesTheRunClassPath(Dependency dep) {
    String scope = dep.getScope();
    return scope == null || "compile".equals(scope) || "runtime".equals(scope);
  }

  // A declaration the build already has is kept as it is, so preview cannot widen its scope
  private void warnIfTheModuleStopsShortOfTheRunClassPath(MavenProject project) {
    project.getDependencies().stream()
        .filter(dep -> GROUP_ID.equals(dep.getGroupId()))
        .filter(dep -> STRUCTURED_MODULE.equals(dep.getArtifactId()))
        .filter(dep -> !reachesTheRunClassPath(dep))
        .findFirst()
        .ifPresent(
            dep ->
                LoggerFactory.getLogger(HKJLifecycleParticipant.class)
                    .warn(
                        "HKJ: preview is on, but the build declares {} in {} scope, so the application"
                            + " runs on the default engine. Remove the declaration, or give it compile"
                            + " scope.",
                        STRUCTURED_MODULE,
                        dep.getScope()));
  }

  private void addDependency(
      MavenProject project, String artifactId, String version, String scope) {
    // Check if already declared
    for (Dependency dep : project.getDependencies()) {
      if (GROUP_ID.equals(dep.getGroupId()) && artifactId.equals(dep.getArtifactId())) {
        return;
      }
    }

    Dependency dep = new Dependency();
    dep.setGroupId(GROUP_ID);
    dep.setArtifactId(artifactId);
    dep.setVersion(version);
    dep.setScope(scope);
    project.getDependencies().add(dep);
  }

  void configureCompilerPlugin(MavenProject project, HKJConfiguration config) {
    // Only a compiler the build already has: a packaging that compiles nothing (pom) has none,
    // and one added here would carry no version.
    Optional<Plugin> found = findPlugin(project, COMPILER_PLUGIN_KEY);
    if (found.isEmpty()) {
      return;
    }
    Plugin compilerPlugin = found.get();

    // The plugin-level configuration serves a goal invoked directly (mvn compiler:compile). By
    // the time a lifecycle participant runs, Maven has already merged it into each execution,
    // and a lifecycle-bound execution (default-compile, default-testCompile) reads only its own,
    // so every execution is configured too.
    Xpp3Dom pluginNode = getOrCreateConfiguration(compilerPlugin);
    Optional<String> pluginRelease = childValue(pluginNode, "release");
    configureCompilerNode(pluginNode, project, config, /* ownRelease= */ false);
    for (PluginExecution execution : compilerPlugin.getExecutions()) {
      Xpp3Dom executionNode = getOrCreateConfiguration(execution);
      // A release that differs from the plugin's was set on the execution on purpose, as for a
      // multi-release jar, so that execution keeps its release and preview settings.
      Optional<String> executionRelease = childValue(executionNode, "release");
      boolean ownRelease = executionRelease.isPresent() && !executionRelease.equals(pluginRelease);
      configureCompilerNode(executionNode, project, config, ownRelease);
    }
  }

  private void configureCompilerNode(
      Xpp3Dom configNode, MavenProject project, HKJConfiguration config, boolean ownRelease) {
    // hkj-core is compiled for Java 25. Preview features tie a compile to the JDK's own release,
    // which hkj-structured-jdk25 fixes at 25; without preview, a release the build names is kept.
    if (!ownRelease) {
      if (config.preview()) {
        setChildValue(configNode, "release", String.valueOf(PREVIEW_JDK));
        setChildValue(configNode, "enablePreview", "true");
      } else if (childValue(configNode, "release").isEmpty()
          && project.getProperties().getProperty("maven.compiler.release") == null) {
        setChildValue(configNode, "release", "25");
      }
    }
    // testCompile reads annotationProcessorPaths and compilerArgs too.
    addHkjProcessorPaths(configNode, "annotationProcessorPaths", config, /* create= */ true);
    addHkjCompilerArgs(project, configNode, "compilerArgs", config, /* create= */ true);
    // maven-compiler-plugin 4 reads <testCompilerArgs> in place of <compilerArgs> when it is set,
    // so HKJ joins an existing one; creating it would drop the user's <compilerArgs> from tests.
    addHkjCompilerArgs(project, configNode, "testCompilerArgs", config, /* create= */ false);
    addHkjProcessorNames(configNode, project, config);
  }

  private void addHkjProcessorNames(
      Xpp3Dom configNode, MavenProject project, HKJConfiguration config) {
    // <annotationProcessors> names the processors javac runs, and javac then discovers no other,
    // so HKJ's join a list the build already has. The plugin knows the processors of its own
    // release only, so it adds them only while the processors on the path are that release.
    Xpp3Dom names = configNode.getChild("annotationProcessors");
    if (names == null || !config.usesPluginRelease()) {
      return;
    }
    if (pathsAtRelease(
        project, configNode, config.version(), "hkj-processor", "hkj-processor-plugins")) {
      CORE_PROCESSORS.forEach(name -> addProcessorName(names, name));
    }
    if (config.spring()
        && pathsAtRelease(
            project, configNode, config.version(), "hkj-spring-boot-client-processor")) {
      SPRING_PROCESSORS.forEach(name -> addProcessorName(names, name));
    }
  }

  /**
   * Whether the processors {@code artifactIds} name resolve to {@code version}. A processor path
   * without a version, and under {@code annotationProcessorPathsUseDepMgmt} every processor jar,
   * takes its version from the project's dependency management, as maven-compiler-plugin does; a
   * version that cannot be established counts as another release.
   */
  private static boolean pathsAtRelease(
      MavenProject project, Xpp3Dom configNode, String version, String... artifactIds) {
    List<String> ids = List.of(artifactIds);
    boolean useDepMgmt =
        childValue(configNode, "annotationProcessorPathsUseDepMgmt")
            .map(Boolean::parseBoolean)
            .orElse(false);
    if (useDepMgmt
        && ids.stream()
            .map(id -> managedVersion(project, GROUP_ID, id))
            .flatMap(Optional::stream)
            .anyMatch(managed -> !managed.equals(version))) {
      return false;
    }
    Xpp3Dom paths = configNode.getChild("annotationProcessorPaths");
    if (paths == null) {
      return true;
    }
    return Arrays.stream(paths.getChildren("path"))
        .filter(path -> childValue(path, "artifactId").filter(ids::contains).isPresent())
        .allMatch(
            path ->
                childValue(path, "version")
                    .or(() -> useDepMgmt ? managedVersion(project, path) : Optional.empty())
                    .map(version::equals)
                    .orElse(false));
  }

  private static Optional<String> managedVersion(MavenProject project, Xpp3Dom path) {
    return managedVersion(
        project,
        childValue(path, "groupId").orElse(GROUP_ID),
        childValue(path, "artifactId").orElse(""));
  }

  private static Optional<String> managedVersion(
      MavenProject project, String groupId, String artifactId) {
    return Optional.ofNullable(project.getDependencyManagement()).stream()
        .flatMap(management -> management.getDependencies().stream())
        .filter(d -> groupId.equals(d.getGroupId()) && artifactId.equals(d.getArtifactId()))
        .map(Dependency::getVersion)
        .flatMap(v -> Optional.ofNullable(v).stream())
        .findFirst();
  }

  private static List<String> registeredProcessors(Properties registered, String group) {
    return Arrays.stream(registered.getProperty(group, "").split(","))
        .map(String::trim)
        .filter(name -> !name.isEmpty())
        .toList();
  }

  private static Properties loadRegisteredProcessors() {
    Properties properties = new Properties();
    try (InputStream in =
        HKJLifecycleParticipant.class.getResourceAsStream("/hkj-processors.properties")) {
      if (in != null) {
        properties.load(in);
      }
    } catch (IOException _) {
      // unreadable: a named-processor list is left as the build wrote it
    }
    return properties;
  }

  private void addProcessorName(Xpp3Dom names, String name) {
    // Maven reads every child of <annotationProcessors>, whatever its element name.
    for (Xpp3Dom existing : names.getChildren()) {
      if (name.equals(existing.getValue())) {
        return;
      }
    }
    Xpp3Dom processor = new Xpp3Dom("annotationProcessor");
    processor.setValue(name);
    names.addChild(processor);
  }

  void bindInstallSkills(Plugin hkjPlugin) {
    // As the Gradle plugin's skills = true does, install the skills during every build.
    boolean bound =
        hkjPlugin.getExecutions().stream().anyMatch(e -> e.getGoals().contains("install-skills"));
    if (bound) {
      return;
    }
    PluginExecution execution = new PluginExecution();
    execution.setId("hkj-install-skills");
    execution.setPhase("generate-resources");
    execution.addGoal("install-skills");
    hkjPlugin.addExecution(execution);
  }

  private void addHkjProcessorPaths(
      Xpp3Dom configNode, String childName, HKJConfiguration config, boolean create) {
    Xpp3Dom paths =
        create ? getOrCreateChild(configNode, childName) : configNode.getChild(childName);
    if (paths == null) {
      return;
    }
    addAnnotationProcessorPath(paths, "hkj-processor-plugins", config.version());
    if (config.checksEnabled()) {
      addAnnotationProcessorPath(paths, "hkj-checker", config.version());
    }
    // A dependency never adds to the processor path, so the starter cannot bring the processor
    // that generates @HkjHttpClient clients.
    if (config.spring()) {
      addAnnotationProcessorPath(paths, "hkj-spring-boot-client-processor", config.version());
    }
  }

  private void addHkjCompilerArgs(
      MavenProject project,
      Xpp3Dom configNode,
      String childName,
      HKJConfiguration config,
      boolean create) {
    Xpp3Dom args =
        create ? getOrCreateChild(configNode, childName) : configNode.getChild(childName);
    if (args == null) {
      return;
    }
    // -parameters is unconditional (matching the Gradle plugin); the checker arg only
    // applies when the checks are enabled.
    addArgIfMissing(args, "-parameters");
    if (config.checksEnabled() && !requestsChecker(args)) {
      String checkerArg = config.checks().formatCheckerArg();
      addArg(args, checkerArg);
      project.setContextValue(ADDED_CHECKER_ARG, checkerArg);
    }
  }

  /**
   * Manual {@code -Xplugin:HKJChecker} arguments discovered on {@code maven-compiler-plugin}, keyed
   * by plugin-level slot ({@code <compilerArgs>} / {@code <testCompilerArgs>}) or execution slot
   * ({@code <execution-id> <compilerArgs>} / {@code <execution-id> <testCompilerArgs>}).
   */
  record CompilerCheckerState(
      boolean allCompilesManual, Map<String, List<String>> manualArgsByTarget) {
    boolean hasManualArgs() {
      return !manualArgsByTarget.isEmpty();
    }
  }

  /**
   * Returns any manual {@code -Xplugin:HKJChecker} arguments declared on {@code project}'s {@code
   * maven-compiler-plugin} configuration or executions, excluding an argument added by this
   * participant.
   */
  static List<String> manualCheckerArgs(MavenProject project) {
    List<String> found = new ArrayList<>();
    for (List<String> slotArgs : compilerCheckerState(project).manualArgsByTarget().values()) {
      for (String arg : slotArgs) {
        if (!found.contains(arg)) {
          found.add(arg);
        }
      }
    }
    return List.copyOf(found);
  }

  /**
   * Inspects plugin-level configuration and every execution of {@code maven-compiler-plugin} to
   * record manual checker arguments at their actual configuration/execution level.
   */
  static CompilerCheckerState compilerCheckerState(MavenProject project) {
    String addedByPlugin =
        project.getContextValue(ADDED_CHECKER_ARG) instanceof String s ? s : null;
    Map<String, List<String>> byTarget = new LinkedHashMap<>();
    Optional<Plugin> found = findPlugin(project, COMPILER_PLUGIN_KEY);
    if (found.isEmpty()) {
      return new CompilerCheckerState(false, byTarget);
    }
    Plugin compiler = found.get();
    boolean pluginManual =
        collectTargetManualArgs(compiler.getConfiguration(), null, addedByPlugin, byTarget);
    List<PluginExecution> executions = compiler.getExecutions();
    if (executions.isEmpty()) {
      return new CompilerCheckerState(pluginManual, byTarget);
    }
    boolean allExecutionsManual = true;
    for (PluginExecution execution : executions) {
      String id = execution.getId();
      String label = (id == null || id.isBlank()) ? "execution" : id;
      boolean execManual =
          collectTargetManualArgs(execution.getConfiguration(), label, addedByPlugin, byTarget);
      if (!execManual) {
        allExecutionsManual = false;
      }
    }
    return new CompilerCheckerState(allExecutionsManual, byTarget);
  }

  private static boolean hasChild(Object configuration, String childName) {
    return configuration instanceof Xpp3Dom config && config.getChild(childName) != null;
  }

  private static boolean collectTargetManualArgs(
      Object configuration,
      String executionLabel,
      String addedByPlugin,
      Map<String, List<String>> byTarget) {
    if (!(configuration instanceof Xpp3Dom config)) {
      return false;
    }
    boolean compilerManual =
        collectSlotArgs(config, "compilerArgs", executionLabel, addedByPlugin, byTarget);
    boolean hasTestArgs = hasChild(config, "testCompilerArgs");
    boolean testManual =
        hasTestArgs
            && collectSlotArgs(config, "testCompilerArgs", executionLabel, addedByPlugin, byTarget);
    return compilerManual && (!hasTestArgs || testManual);
  }

  private static boolean collectSlotArgs(
      Xpp3Dom config,
      String childName,
      String executionLabel,
      String addedByPlugin,
      Map<String, List<String>> byTarget) {
    Xpp3Dom args = config.getChild(childName);
    if (args == null) {
      return false;
    }
    String targetKey =
        executionLabel == null ? "<" + childName + ">" : executionLabel + " <" + childName + ">";
    boolean foundManual = false;
    for (Xpp3Dom arg : args.getChildren()) {
      String value = arg.getValue();
      if (value != null && CHECKER_ARG.matcher(value).matches() && !value.equals(addedByPlugin)) {
        foundManual = true;
        List<String> slotArgs = byTarget.computeIfAbsent(targetKey, _ -> new ArrayList<>());
        if (!slotArgs.contains(value)) {
          slotArgs.add(value);
        }
      }
    }
    return foundManual;
  }

  /**
   * Whether the build already names the checker. javac reports a second request for the checker
   * with other options as a plugin not found, so the plugin adds none beside the build's own.
   */
  private static boolean requestsChecker(Xpp3Dom compilerArgs) {
    // Maven reads every child of <compilerArgs>, whatever its element name.
    return Arrays.stream(compilerArgs.getChildren())
        .map(Xpp3Dom::getValue)
        .filter(Objects::nonNull)
        .anyMatch(arg -> CHECKER_ARG.matcher(arg).matches());
  }

  void configureSurefirePlugin(MavenProject project, HKJConfiguration config) {
    if (!config.preview()) {
      return;
    }

    // Surefire reads the argLine property unless the build writes an <argLine> element, and
    // other plugins, such as JaCoCo's prepare-agent, extend that property. The flag joins the
    // property, so an element is never introduced to shadow it.
    Properties properties = project.getProperties();
    properties.setProperty("argLine", withEnablePreview(properties.getProperty("argLine")));

    // An <argLine> element the build writes itself replaces the property, in whichever
    // execution it reaches, so the flag joins it there too.
    findPlugin(project, SUREFIRE_PLUGIN_KEY)
        .ifPresent(
            surefire -> {
              appendToArgLine(surefire);
              surefire.getExecutions().forEach(this::appendToArgLine);
            });
  }

  private void appendToArgLine(ConfigurationContainer container) {
    if (container.getConfiguration() instanceof Xpp3Dom config
        && config.getChild("argLine") instanceof Xpp3Dom argLine) {
      argLine.setValue(withEnablePreview(argLine.getValue()));
    }
  }

  private static String withEnablePreview(String argLine) {
    if (argLine == null || argLine.isBlank()) {
      return "--enable-preview";
    }
    return argLine.contains("--enable-preview") ? argLine : argLine + " --enable-preview";
  }

  private Xpp3Dom getOrCreateConfiguration(ConfigurationContainer container) {
    if (container.getConfiguration() instanceof Xpp3Dom config) {
      return config;
    }
    Xpp3Dom config = new Xpp3Dom("configuration");
    container.setConfiguration(config);
    return config;
  }

  private Xpp3Dom getOrCreateChild(Xpp3Dom parent, String name) {
    Xpp3Dom child = parent.getChild(name);
    if (child == null) {
      child = new Xpp3Dom(name);
      parent.addChild(child);
    }
    return child;
  }

  private static Optional<String> childValue(Xpp3Dom parent, String name) {
    return Optional.ofNullable(parent.getChild(name))
        .map(Xpp3Dom::getValue)
        .map(String::trim)
        .filter(v -> !v.isEmpty());
  }

  private void setChildValue(Xpp3Dom parent, String name, String value) {
    Xpp3Dom child = getOrCreateChild(parent, name);
    child.setValue(value);
  }

  private void addAnnotationProcessorPath(Xpp3Dom parent, String artifactId, String version) {
    // Check if already present
    for (Xpp3Dom path : parent.getChildren("path")) {
      Xpp3Dom aid = path.getChild("artifactId");
      if (aid != null && artifactId.equals(aid.getValue())) {
        return;
      }
    }

    Xpp3Dom path = new Xpp3Dom("path");
    setChildValue(path, "groupId", GROUP_ID);
    setChildValue(path, "artifactId", artifactId);
    setChildValue(path, "version", version);
    parent.addChild(path);
  }

  private void addArgIfMissing(Xpp3Dom compilerArgs, String arg) {
    for (Xpp3Dom child : compilerArgs.getChildren()) {
      if (arg.equals(child.getValue())) {
        return;
      }
    }
    addArg(compilerArgs, arg);
  }

  private void addArg(Xpp3Dom compilerArgs, String arg) {
    Xpp3Dom argElement = new Xpp3Dom("arg");
    argElement.setValue(arg);
    compilerArgs.addChild(argElement);
  }
}
