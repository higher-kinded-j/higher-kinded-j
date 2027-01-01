// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import javax.inject.Inject;
import org.gradle.api.Action;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/**
 * Extension DSL for the HKJ Gradle plugin.
 *
 * <pre>{@code
 * hkj {
 *     version = "0.3.7-SNAPSHOT"
 *     preview = false
 *     spring = false
 *     testAssertions = false
 *     skills = false
 *     skillsDirs = listOf(".claude/skills")
 *     checks {
 *         enabled = true
 *         severity("warn")
 *         severity("migration-nudge", "off")
 *     }
 * }
 * }</pre>
 */
public abstract class HKJExtension {

  private final HKJChecksExtension checks;

  /**
   * Creates the extension.
   *
   * @param objects the Gradle object factory for creating nested extensions
   */
  @Inject
  public HKJExtension(ObjectFactory objects) {
    this.checks = objects.newInstance(HKJChecksExtension.class);
  }

  /**
   * HKJ library version. Defaults to the plugin version.
   *
   * @return the version property
   */
  public abstract Property<String> getVersion();

  /**
   * Whether to run {@code Par}, {@code Scope} and the parallel stream operations on JDK 25's
   * preview {@code StructuredTaskScope}. When true, the plugin adds hkj-structured-jdk25 to {@code
   * implementation} and {@code --enable-preview} to the compile, test, run and Javadoc tasks, and
   * the build must compile with JDK 25. Defaults to false: the library needs no preview feature.
   *
   * @return the preview property
   */
  public abstract Property<Boolean> getPreview();

  /**
   * Whether to add hkj-spring-boot-starter to {@code implementation}, and
   * hkj-spring-boot-client-processor to every source set's annotation processor configuration so
   * that {@code @HkjHttpClient} clients are generated. Defaults to false.
   *
   * @return the spring integration property
   */
  public abstract Property<Boolean> getSpring();

  /**
   * Whether to add hkj-test, the AssertJ assertions for HKJ types such as {@code assertThatEither},
   * to {@code testImplementation}, at the same version as the library. Defaults to false: hkj-test
   * brings AssertJ with it, which can change the AssertJ version a build already uses. Only the
   * {@code test} source set gets it; a test suite the build adds, such as {@code integrationTest},
   * does not.
   *
   * @return the test assertions property
   */
  public abstract Property<Boolean> getTestAssertions();

  /**
   * Whether to install the HKJ skills into each folder {@link #getSkillsDirs()} names, at the root
   * of the build. Defaults to false. When enabled, the project's {@code hkjInstallSkills} runs
   * before its {@code classes}. It writes only the files that differ, so however many projects
   * enable it, the build holds one copy in each folder.
   *
   * @return the skills property
   */
  public abstract Property<Boolean> getSkills();

  /**
   * The folders, relative to the root of the build, that {@code hkjInstallSkills} installs the HKJ
   * skills into. Defaults to {@code .claude/skills}, which Claude Code, GitHub Copilot and Cursor
   * read. Codex, Gemini CLI and Antigravity read {@code .agents/skills} instead, so a team that
   * uses them names both. Each folder gets its own copy, with its own stamp naming the release.
   *
   * @return the skills folders property
   */
  public abstract ListProperty<String> getSkillsDirs();

  /**
   * Compile-time check configuration.
   *
   * @return the checks extension
   */
  public HKJChecksExtension getChecks() {
    return checks;
  }

  /**
   * Configures compile-time checks.
   *
   * @param action the configuration action
   */
  public void checks(Action<? super HKJChecksExtension> action) {
    action.execute(checks);
  }
}
