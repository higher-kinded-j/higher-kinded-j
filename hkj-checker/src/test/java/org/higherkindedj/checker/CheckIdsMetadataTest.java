// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("META-INF/hkj-checks.txt")
class CheckIdsMetadataTest {

  private static final String RESOURCE_PATH = "/META-INF/hkj-checks.txt";

  @Test
  @DisplayName("matches the check-ID constants in CheckerConfig excluding SUPPRESS_ALL")
  void metadataFile_matchesCheckerConfigConstants() throws IOException, IllegalAccessException {
    List<String> lines;
    try (InputStream in = CheckIdsMetadataTest.class.getResourceAsStream(RESOURCE_PATH)) {
      assertThat(in).as("resource %s", RESOURCE_PATH).isNotNull();
      lines =
          new String(in.readAllBytes(), StandardCharsets.UTF_8)
              .lines()
              .map(String::trim)
              .filter(line -> !line.isEmpty())
              .toList();
    }

    Set<String> expected =
        Arrays.stream(CheckerConfig.class.getDeclaredFields())
            .filter(
                field -> {
                  int modifiers = field.getModifiers();
                  return Modifier.isPublic(modifiers)
                      && Modifier.isStatic(modifiers)
                      && Modifier.isFinal(modifiers)
                      && field.getType() == String.class
                      && !field.getName().equals("SUPPRESS_ALL");
                })
            .map(CheckIdsMetadataTest::readStaticString)
            .collect(Collectors.toSet());

    assertThat(lines).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
    assertThat(lines).doesNotContain(CheckerConfig.SUPPRESS_ALL);
  }

  private static String readStaticString(Field field) {
    try {
      return (String) field.get(null);
    } catch (IllegalAccessException e) {
      throw new AssertionError("Could not read " + field.getName(), e);
    }
  }
}
