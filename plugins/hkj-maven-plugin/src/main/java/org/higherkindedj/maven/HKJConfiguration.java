// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.stream.Stream;
import org.apache.maven.model.Plugin;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * Reads and holds the HKJ Maven plugin configuration.
 *
 * <p>Configuration is read from the plugin's {@code <configuration>} block in the POM, and every
 * element is optional:
 *
 * <pre>{@code
 * <configuration>
 *     <version>0.4.11</version>
 *     <preview>false</preview>
 *     <spring>false</spring>
 *     <testAssertions>false</testAssertions>
 *     <skills>false</skills>
 *     <skillsDirs>
 *         <skillsDir>.claude/skills</skillsDir>
 *     </skillsDirs>
 *     <pathTypeMismatch>true</pathTypeMismatch>
 * </configuration>
 * }</pre>
 *
 * <p>{@code <skillsDirs>} names the folders, relative to the root of the build, that the skills are
 * installed into: {@code .claude/skills} unless it names others.
 *
 * <p>Without a {@code <version>}, the library version is the plugin's own: the version bundled in
 * the plugin jar, or failing that the version the POM declares for the plugin. The consuming
 * project's version is never used, since it names a different artifact.
 */
record HKJConfiguration(
    String version,
    boolean preview,
    boolean spring,
    boolean testAssertions,
    boolean skills,
    boolean pathTypeMismatch,
    List<String> skillsDirs) {

  /** The folder the skills go into unless the build names others: the one Claude Code reads. */
  static final List<String> DEFAULT_SKILLS_DIRS = List.of(".claude/skills");

  static final String NO_VERSION_MESSAGE =
      "Could not determine the HKJ plugin version. Add <configuration><version>X</version>"
          + "</configuration> to the hkj-maven-plugin, where X is the Higher-Kinded-J release to"
          + " use.";

  private static final Optional<String> BUNDLED_VERSION = bundledVersion();

  HKJConfiguration {
    Objects.requireNonNull(version, "version");
    if (version.isBlank()) {
      throw new IllegalArgumentException("version must not be blank");
    }
    skillsDirs = List.copyOf(skillsDirs);
    if (skillsDirs.isEmpty()) {
      throw new IllegalArgumentException("skillsDirs must name a folder");
    }
  }

  /** A configuration that installs the skills into the default folder. */
  HKJConfiguration(
      String version, boolean preview, boolean spring, boolean skills, boolean pathTypeMismatch) {
    this(version, preview, spring, false, skills, pathTypeMismatch, DEFAULT_SKILLS_DIRS);
  }

  /**
   * Reads configuration from the plugin declaration, applying defaults for missing values.
   *
   * @throws IllegalStateException with {@link #NO_VERSION_MESSAGE} when no version can be found
   */
  static HKJConfiguration fromPlugin(Plugin plugin) {
    Xpp3Dom config = (Xpp3Dom) plugin.getConfiguration();

    String version =
        readString(config, "version")
            .orElseGet(() -> pluginVersion(BUNDLED_VERSION, nonBlank(plugin.getVersion())));
    boolean preview = readBoolean(config, "preview", false);
    boolean spring = readBoolean(config, "spring", false);
    boolean testAssertions = readBoolean(config, "testAssertions", false);
    boolean skills = readBoolean(config, "skills", false);
    boolean pathTypeMismatch = readBoolean(config, "pathTypeMismatch", true);
    List<String> skillsDirs = readSkillsDirs(config);

    return new HKJConfiguration(
        version, preview, spring, testAssertions, skills, pathTypeMismatch, skillsDirs);
  }

  /**
   * The defaults, for a build that runs a goal without declaring the plugin.
   *
   * @throws IllegalStateException with {@link #NO_VERSION_MESSAGE} when no version is bundled
   */
  static HKJConfiguration defaults() {
    return new HKJConfiguration(
        pluginVersion(BUNDLED_VERSION, Optional.empty()), false, false, false, true);
  }

  /**
   * The release this plugin was built with, which is also the release of the skills it bundles, or
   * empty when the plugin jar does not say.
   */
  static Optional<String> bundledRelease() {
    return BUNDLED_VERSION;
  }

  /** Whether the configured version is the release this plugin was built with. */
  boolean usesPluginRelease() {
    return BUNDLED_VERSION.map(version::equals).orElse(false);
  }

  // Package-private for tests.
  static String pluginVersion(Optional<String> bundled, Optional<String> declared) {
    return bundled
        .or(() -> declared)
        .orElseThrow(() -> new IllegalStateException(NO_VERSION_MESSAGE));
  }

  private static Optional<String> bundledVersion() {
    try (InputStream in = HKJConfiguration.class.getResourceAsStream("/hkj-version.properties")) {
      if (in == null) {
        return Optional.empty();
      }
      Properties props = new Properties();
      props.load(in);
      return nonBlank(props.getProperty("version"));
    } catch (IOException _) {
      return Optional.empty(); // unreadable: fall back to the declared version
    }
  }

  private static Optional<String> nonBlank(String value) {
    return Optional.ofNullable(value).map(String::trim).filter(v -> !v.isEmpty());
  }

  private static Optional<String> readString(Xpp3Dom config, String name) {
    return Optional.ofNullable(config)
        .map(c -> c.getChild(name))
        .flatMap(child -> nonBlank(child.getValue()));
  }

  private static boolean readBoolean(Xpp3Dom config, String name, boolean defaultValue) {
    return readString(config, name).map(Boolean::parseBoolean).orElse(defaultValue);
  }

  /**
   * The folders {@code <skillsDirs>} names, whatever its children's element names, or as
   * comma-separated text, or the default when the configuration has none.
   *
   * @throws IllegalStateException when {@code <skillsDirs>} is there but names no folder
   */
  private static List<String> readSkillsDirs(Xpp3Dom config) {
    Xpp3Dom dirs = config == null ? null : config.getChild("skillsDirs");
    if (dirs == null) {
      return DEFAULT_SKILLS_DIRS;
    }
    Stream<String> named =
        dirs.getChildCount() > 0
            ? Arrays.stream(dirs.getChildren()).map(Xpp3Dom::getValue).filter(Objects::nonNull)
            : Stream.ofNullable(dirs.getValue()).flatMap(text -> Arrays.stream(text.split(",")));
    List<String> folders = folders(named.toList());
    if (folders.isEmpty()) {
      throw new IllegalStateException(
          "<skillsDirs> in the hkj-maven-plugin's configuration names no folder to install the HKJ"
              + " skills into. Name each in an element of its own, such as"
              + " <skillsDir>.claude/skills</skillsDir>, or leave <skillsDirs> out to install into"
              + " .claude/skills.");
    }
    return folders;
  }

  /**
   * The folders {@code named} names, each once: stripped, without a blank one, and in a normal
   * form, so that {@code ./.claude/skills} and {@code .claude/skills/} are {@code .claude/skills}.
   */
  static List<String> folders(List<String> named) {
    return named.stream()
        .map(String::strip)
        .filter(folder -> !folder.isEmpty())
        .map(folder -> Path.of(folder.replace('\\', '/')).normalize().toString().replace('\\', '/'))
        // "." and "a/.." name the root of the build itself, which holds no skills
        .filter(folder -> !folder.isEmpty())
        .distinct()
        .toList();
  }
}
