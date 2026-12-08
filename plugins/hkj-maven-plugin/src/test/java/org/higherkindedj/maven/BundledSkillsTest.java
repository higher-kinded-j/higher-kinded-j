// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.maven;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Bundled skills")
class BundledSkillsTest {

  /** The longest description the skill format allows. */
  private static final int MAX_DESCRIPTION = 1024;

  @Test
  @DisplayName("ship only hkj-* skills, so a contributor skill stays out of consumer projects")
  void shipOnlyHkjSkills() throws IOException {
    assertThat(bundledFiles()).isNotEmpty().allMatch(file -> file.startsWith("hkj-"));
  }

  @Test
  @DisplayName("keep each skill's description within the skill format's limits")
  void descriptionsFitTheSkillFormat() throws IOException {
    Map<String, String> descriptions = new LinkedHashMap<>();
    for (String file : bundledFiles()) {
      if (file.endsWith("/SKILL.md")) {
        descriptions.put(file, descriptionOf(read(file)));
      }
    }
    assertThat(descriptions)
        .isNotEmpty()
        .allSatisfy(
            (file, description) ->
                assertThat(description)
                    .as(file)
                    .isNotBlank()
                    .hasSizeLessThanOrEqualTo(MAX_DESCRIPTION)
                    .doesNotContain("<", ">"));
  }

  private static List<String> bundledFiles() throws IOException {
    return read("manifest.txt").lines().filter(line -> !line.isBlank()).toList();
  }

  private static String read(String file) throws IOException {
    try (InputStream in =
        BundledSkillsTest.class.getResourceAsStream("/META-INF/hkj-skills/" + file)) {
      assertThat(in).as(file).isNotNull();
      return new String(in.readAllBytes(), UTF_8);
    }
  }

  /** The {@code description} in a skill's front matter, without its quotes. */
  private static String descriptionOf(String skill) {
    String value =
        skill
            .lines()
            .filter(line -> line.startsWith("description:"))
            .findFirst()
            .orElse("description:")
            .substring("description:".length())
            .strip();
    if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
      value = value.substring(1, value.length() - 1).replace("\\\"", "\"");
    }
    return value;
  }
}
