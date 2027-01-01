// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.maven.model.InputLocation;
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
 *     <checks>
 *         <enabled>true</enabled>
 *         <severity>warn</severity>
 *         <severities>
 *             <migration-nudge>off</migration-nudge>
 *             <discarded-effect>error</discarded-effect>
 *         </severities>
 *     </checks>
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
    List<String> skillsDirs,
    ChecksConfiguration checks) {

  /** The folder the skills go into unless the build names others: the one Claude Code reads. */
  static final List<String> DEFAULT_SKILLS_DIRS = List.of(".claude/skills");

  static final String NO_VERSION_MESSAGE =
      "Could not determine the HKJ plugin version. Add <configuration><version>X</version>"
          + "</configuration> to the hkj-maven-plugin, where X is the Higher-Kinded-J release to"
          + " use.";

  private static final String CHECK_IDS_RESOURCE = "/META-INF/hkj-checks.txt";
  private static final Set<String> VALID_GLOBAL_LEVELS = Set.of("error", "warn", "warning");
  private static final Set<String> VALID_CHECK_LEVELS = Set.of("error", "warn", "warning", "off");
  private static final Set<String> ALLOWED_CHECKS_CHILDREN =
      Set.of("enabled", "severity", "severities");

  private static final Optional<String> BUNDLED_VERSION = bundledVersion();

  /** Parsed compile-time checks configuration from {@code <checks>}. */
  record ChecksConfiguration(
      boolean enabled,
      String globalSeverity,
      Map<String, String> checkSeverities,
      List<String> warnings) {

    ChecksConfiguration {
      checkSeverities =
          checkSeverities == null || checkSeverities.isEmpty()
              ? Map.of()
              : Collections.unmodifiableMap(new TreeMap<>(checkSeverities));
      warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    static ChecksConfiguration ofEnabled(boolean enabled) {
      return new ChecksConfiguration(enabled, null, Map.of(), List.of());
    }

    /** Formats the {@code -Xplugin:HKJChecker} compiler argument for this configuration. */
    String formatCheckerArg() {
      StringBuilder sb = new StringBuilder("-Xplugin:HKJChecker");
      if (globalSeverity != null) {
        sb.append(" severity=").append(globalSeverity);
      }
      if (!checkSeverities.isEmpty()) {
        List<String> disabled = new ArrayList<>();
        List<String> overrides = new ArrayList<>();
        for (Map.Entry<String, String> entry : checkSeverities.entrySet()) {
          if ("off".equals(entry.getValue())) {
            disabled.add(entry.getKey());
          } else {
            overrides.add("severity:" + entry.getKey() + "=" + entry.getValue());
          }
        }
        if (!disabled.isEmpty()) {
          sb.append(" disable=").append(String.join(",", disabled));
        }
        for (String override : overrides) {
          sb.append(" ").append(override);
        }
      }
      return sb.toString();
    }

    boolean hasSeverityConfiguration() {
      return globalSeverity != null || !checkSeverities.isEmpty();
    }
  }

  HKJConfiguration {
    Objects.requireNonNull(version, "version");
    if (version.isBlank()) {
      throw new IllegalArgumentException("version must not be blank");
    }
    skillsDirs = List.copyOf(skillsDirs);
    if (skillsDirs.isEmpty()) {
      throw new IllegalArgumentException("skillsDirs must name a folder");
    }
    checks = checks == null ? ChecksConfiguration.ofEnabled(pathTypeMismatch) : checks;
  }

  /** A configuration with default checks settings and the given enabled state. */
  HKJConfiguration(
      String version,
      boolean preview,
      boolean spring,
      boolean testAssertions,
      boolean skills,
      boolean pathTypeMismatch,
      List<String> skillsDirs) {
    this(
        version,
        preview,
        spring,
        testAssertions,
        skills,
        pathTypeMismatch,
        skillsDirs,
        ChecksConfiguration.ofEnabled(pathTypeMismatch));
  }

  /** A configuration that installs the skills into the default folder. */
  HKJConfiguration(
      String version, boolean preview, boolean spring, boolean skills, boolean pathTypeMismatch) {
    this(version, preview, spring, false, skills, pathTypeMismatch, DEFAULT_SKILLS_DIRS);
  }

  /**
   * Reads configuration from the plugin declaration, applying defaults for missing values.
   *
   * @throws IllegalStateException with {@link #NO_VERSION_MESSAGE} when no version can be found, or
   *     when {@code <checks>} contains invalid configuration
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
    ChecksConfiguration checks = readChecks(config, version);
    List<String> skillsDirs = readSkillsDirs(config);

    return new HKJConfiguration(
        version, preview, spring, testAssertions, skills, checks.enabled(), skillsDirs, checks);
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

  /** Whether the compile-time checker is enabled. */
  boolean checksEnabled() {
    return checks.enabled();
  }

  // Package-private for tests.
  static String pluginVersion(Optional<String> bundled, Optional<String> declared) {
    return bundled
        .or(() -> declared)
        .orElseThrow(() -> new IllegalStateException(NO_VERSION_MESSAGE));
  }

  static Set<String> readKnownCheckIds() {
    try (InputStream in = HKJConfiguration.class.getResourceAsStream(CHECK_IDS_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("Missing bundled check-ID list: " + CHECK_IDS_RESOURCE);
      }
      return new TreeSet<>(
          new String(in.readAllBytes(), StandardCharsets.UTF_8)
              .lines()
              .map(String::trim)
              .filter(line -> !line.isEmpty())
              .collect(Collectors.toSet()));
    } catch (IOException e) {
      throw new IllegalStateException("Could not read " + CHECK_IDS_RESOURCE, e);
    }
  }

  private static ChecksConfiguration readChecks(Xpp3Dom config, String configuredVersion) {
    List<String> warnings = new ArrayList<>();
    Boolean legacyEnabled = null;
    if (config != null) {
      Xpp3Dom ptmNode = config.getChild("pathTypeMismatch");
      if (ptmNode != null) {
        warnings.add(
            formatLocation(ptmNode)
                + "<pathTypeMismatch> is deprecated and will be removed in a future release."
                + " Use <checks><enabled> instead.");
        Optional<String> ptmValue = nonBlank(ptmNode.getValue());
        if (ptmValue.isPresent()) {
          legacyEnabled = parseBooleanStrict(ptmNode, ptmValue.get(), "<pathTypeMismatch>");
        }
      }
    }

    Xpp3Dom checksNode = config == null ? null : config.getChild("checks");
    if (checksNode == null) {
      boolean effectiveEnabled = legacyEnabled != null ? legacyEnabled : true;
      return new ChecksConfiguration(effectiveEnabled, null, Map.of(), warnings);
    }

    return readChecksNode(
        checksNode, configuredVersion, legacyEnabled != null ? legacyEnabled : true, warnings);
  }

  /**
   * Parses a standalone {@code <checks>} element for comparison with the plugin-level effective
   * configuration (without mutating {@code checksNode}'s parent).
   */
  static ChecksConfiguration parseChecksNode(
      Xpp3Dom checksNode, String configuredVersion, boolean defaultEnabled) {
    return readChecksNode(checksNode, configuredVersion, defaultEnabled, new ArrayList<>());
  }

  private static ChecksConfiguration readChecksNode(
      Xpp3Dom checksNode, String configuredVersion, boolean defaultEnabled, List<String> warnings) {
    Set<String> seenDirectChildren = new HashSet<>();
    Boolean explicitEnabled = null;
    String globalSeverity = null;
    Map<String, String> checkSeverities = new TreeMap<>();
    Set<String> knownIds = readKnownCheckIds();
    boolean matchesPluginRelease = BUNDLED_VERSION.map(configuredVersion::equals).orElse(false);

    for (Xpp3Dom child : checksNode.getChildren()) {
      String name = child.getName();
      if ("disable".equals(name)) {
        throw new IllegalStateException(
            formatLocation(child)
                + "<disable> is not supported inside <checks>. Use <enabled>false</enabled> to"
                + " disable the entire checker, or <severities><check-id>off</check-id>"
                + "</severities> to disable a single check.");
      }
      if (!ALLOWED_CHECKS_CHILDREN.contains(name)) {
        throw new IllegalStateException(
            formatLocation(child)
                + "Unknown element <"
                + name
                + "> inside <checks>. Allowed elements are <enabled>, <severity> and"
                + " <severities>.");
      }
      if (!seenDirectChildren.add(name)) {
        throw new IllegalStateException(
            formatLocation(child)
                + "Duplicate <"
                + name
                + "> element inside <checks>. Specify <"
                + name
                + "> only once.");
      }

      switch (name) {
        case "enabled" -> {
          ensureNoChildren(child, "<checks><enabled>");
          String value = requireNonBlankValue(child, "<checks><enabled>");
          explicitEnabled = parseBooleanStrict(child, value, "<checks><enabled>");
        }
        case "severity" -> {
          ensureNoChildren(child, "<checks><severity>");
          String value = requireNonBlankValue(child, "<checks><severity>");
          globalSeverity = normaliseLevel(child, value, true);
        }
        case "severities" ->
            readSeverities(
                child,
                checkSeverities,
                knownIds,
                matchesPluginRelease,
                configuredVersion,
                warnings);
        default -> throw new IllegalStateException("Unexpected element: " + name);
      }
    }

    boolean effectiveEnabled = explicitEnabled != null ? explicitEnabled : defaultEnabled;
    return new ChecksConfiguration(effectiveEnabled, globalSeverity, checkSeverities, warnings);
  }

  private static void readSeverities(
      Xpp3Dom severitiesNode,
      Map<String, String> checkSeverities,
      Set<String> knownIds,
      boolean matchesPluginRelease,
      String configuredVersion,
      List<String> warnings) {
    Set<String> seenIds = new HashSet<>();
    for (Xpp3Dom entry : severitiesNode.getChildren()) {
      String checkId = entry.getName();
      if (!seenIds.add(checkId)) {
        throw new IllegalStateException(
            formatLocation(entry)
                + "Duplicate check ID <"
                + checkId
                + "> inside <checks><severities>. Specify each check ID only once.");
      }
      ensureNoChildren(entry, "<checks><severities><" + checkId + ">");
      String rawLevel = requireNonBlankValue(entry, "<checks><severities><" + checkId + ">");
      String level = normaliseLevel(entry, rawLevel, false);

      if (!knownIds.contains(checkId)) {
        if (matchesPluginRelease) {
          throw new IllegalStateException(
              formatLocation(entry)
                  + "Unknown HKJ check ID \""
                  + checkId
                  + "\". Known check IDs for HKJ "
                  + BUNDLED_VERSION.orElse(configuredVersion)
                  + ": "
                  + String.join(", ", knownIds)
                  + ".");
        }
        warnings.add(
            formatLocation(entry)
                + "Unknown HKJ check ID \""
                + checkId
                + "\" for plugin version "
                + BUNDLED_VERSION.orElse("unknown")
                + ". Passing through to configured HKJ version "
                + configuredVersion
                + ".");
      }
      checkSeverities.put(checkId, level);
    }
  }

  private static void ensureNoChildren(Xpp3Dom node, String label) {
    if (node.getChildCount() > 0) {
      throw new IllegalStateException(
          formatLocation(node) + label + " must contain a text value, not nested XML elements.");
    }
  }

  private static String requireNonBlankValue(Xpp3Dom node, String label) {
    return nonBlank(node.getValue())
        .orElseThrow(
            () -> new IllegalStateException(formatLocation(node) + label + " must not be blank."));
  }

  private static boolean parseBooleanStrict(Xpp3Dom node, String value, String label) {
    String lower = value.toLowerCase(Locale.ROOT);
    if ("true".equals(lower)) {
      return true;
    }
    if ("false".equals(lower)) {
      return false;
    }
    throw new IllegalStateException(
        formatLocation(node)
            + "Invalid value \""
            + value
            + "\" for "
            + label
            + ". Expected \"true\" or \"false\".");
  }

  private static String normaliseLevel(Xpp3Dom node, String value, boolean global) {
    String lower = value.toLowerCase(Locale.ROOT);
    if (global && "off".equals(lower)) {
      throw new IllegalStateException(
          formatLocation(node)
              + "\"off\" is not a valid global severity for <checks><severity>. Use"
              + " <enabled>false</enabled> to disable the entire checker, or"
              + " <severities><check-id>off</check-id></severities> to disable a single check.");
    }
    Set<String> valid = global ? VALID_GLOBAL_LEVELS : VALID_CHECK_LEVELS;
    if (!valid.contains(lower)) {
      throw new IllegalStateException(
          formatLocation(node)
              + "Invalid HKJ "
              + (global ? "global " : "")
              + "check severity \""
              + value
              + "\". Valid values are "
              + (global ? "\"error\" or \"warn\"." : "\"error\", \"warn\" or \"off\"."));
    }
    return "warning".equals(lower) ? "warn" : lower;
  }

  static String formatLocation(Xpp3Dom node) {
    if (node == null || !(node.getInputLocation() instanceof InputLocation loc)) {
      return "";
    }
    String source =
        loc.getSource() != null && loc.getSource().getLocation() != null
            ? loc.getSource().getLocation()
            : "pom.xml";
    int line = loc.getLineNumber();
    int col = loc.getColumnNumber();
    if (line > 0 && col > 0) {
      return source + ":" + line + ":" + col + ": ";
    }
    if (line > 0) {
      return source + ":" + line + ": ";
    }
    return "";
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
