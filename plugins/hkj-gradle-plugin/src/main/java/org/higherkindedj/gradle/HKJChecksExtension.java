// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.inject.Inject;
import org.gradle.api.GradleException;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

/**
 * Configuration for HKJ compile-time checks.
 *
 * <pre>{@code
 * hkj {
 *     checks {
 *         enabled = true
 *         severity("warn")
 *         severity("migration-nudge", "off")
 *         severity("discarded-effect", "error")
 *     }
 * }
 * }</pre>
 */
public abstract class HKJChecksExtension {

  private static final Set<String> VALID_GLOBAL_LEVELS = Set.of("error", "warn", "warning");
  private static final Set<String> VALID_CHECK_LEVELS = Set.of("error", "warn", "warning", "off");

  private final Property<String> globalSeverity;
  private final MapProperty<String, String> checkSeverities;

  /**
   * Creates a new checks extension instance.
   *
   * @param objects the Gradle object factory for creating managed properties
   */
  @Inject
  public HKJChecksExtension(ObjectFactory objects) {
    this.globalSeverity = objects.property(String.class);
    this.checkSeverities = objects.mapProperty(String.class, String.class);
    this.checkSeverities.convention(Map.of());
  }

  /**
   * Adds the HKJ compile-time checker to the build. Its checks explain a rejected chain step and
   * report mistakes javac accepts. Defaults to {@code true}.
   *
   * @return the property that enables or disables the checker
   */
  public abstract Property<Boolean> getEnabled();

  /**
   * Adds the HKJ compile-time checker to the build.
   *
   * @return the deprecated compatibility property
   * @deprecated since 0.7.0, scheduled for removal in 0.8.0: use {@link #getEnabled()} instead.
   *     When {@code enabled} is explicitly configured it takes precedence over {@code
   *     pathTypeMismatch}.
   */
  @Deprecated(since = "0.7.0", forRemoval = true)
  public abstract Property<Boolean> getPathTypeMismatch();

  /**
   * Sets the global default severity for compile-time checks that do not have an individual
   * override or a warn-default built-in severity.
   *
   * <p>Global {@code error} does not promote the four warn-default checks ({@code
   * error-type-mismatch}, {@code map-nests-effect}, {@code migration-nudge}, {@code raw-kind}).
   * Override each individually with {@link #severity(String, String)} to report them as errors.
   *
   * <p>Accepted values (case-insensitive): {@code error}, {@code warn}, or {@code warning}
   * (normalised to {@code warn}). To disable the entire checker, set {@code enabled = false}.
   *
   * @param level the global severity level
   */
  public void severity(String level) {
    globalSeverity.set(normaliseLevel(level, true));
  }

  /**
   * Sets the severity for an individual compile-time check.
   *
   * <p>Accepted values (case-insensitive): {@code error}, {@code warn}, {@code warning} (normalised
   * to {@code warn}), or {@code off} (disables that individual check).
   *
   * @param checkId the check ID
   * @param level the severity level for the check
   */
  public void severity(String checkId, String level) {
    if (checkId == null || checkId.isBlank()) {
      throw new GradleException(
          "HKJ check ID must not be blank. Example: severity(\"migration-nudge\", \"off\").");
    }
    String trimmedId = checkId.trim();
    String normalisedLevel = normaliseLevel(level, false);
    checkSeverities.put(trimmedId, normalisedLevel);
  }

  String globalSeverityOrNull() {
    return globalSeverity.getOrNull();
  }

  Map<String, String> checkSeveritiesSnapshot() {
    Map<String, String> raw = checkSeverities.getOrElse(Map.of());
    if (raw.isEmpty()) {
      return Map.of();
    }
    return Collections.unmodifiableMap(new TreeMap<>(raw));
  }

  boolean hasSeverityConfiguration() {
    return globalSeverity.isPresent() || !checkSeverities.getOrElse(Map.of()).isEmpty();
  }

  private static String normaliseLevel(String level, boolean global) {
    if (level == null || level.isBlank()) {
      throw new GradleException(
          global
              ? "HKJ global check severity must not be blank. Use \"error\" or \"warn\"."
              : "HKJ check severity must not be blank. Use \"error\", \"warn\" or \"off\".");
    }
    String lower = level.trim().toLowerCase(Locale.ROOT);
    if (global && "off".equals(lower)) {
      throw new GradleException(
          "\"off\" is not a valid global severity for hkj.checks. Use enabled = false to disable"
              + " the entire checker, or severity(\"<check-id>\", \"off\") to disable a single"
              + " check.");
    }
    Set<String> valid = global ? VALID_GLOBAL_LEVELS : VALID_CHECK_LEVELS;
    if (!valid.contains(lower)) {
      throw new GradleException(
          "Invalid HKJ "
              + (global ? "global " : "")
              + "check severity \""
              + level
              + "\". Valid values are "
              + (global ? "\"error\" or \"warn\"." : "\"error\", \"warn\" or \"off\"."));
    }
    return "warning".equals(lower) ? "warn" : lower;
  }
}
