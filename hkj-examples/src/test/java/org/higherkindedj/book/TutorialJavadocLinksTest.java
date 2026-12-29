// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks that a tutorial's relative links reach a file. A tutorial and its solution sit at
 * different depths, so a link copied from one to the other climbs the wrong number of folders.
 */
@DisplayName("a tutorial's links reach the book")
class TutorialJavadocLinksTest {

  /** Links the pattern stopped finding would otherwise drop out of the check unnoticed. */
  private static final int MINIMUM_LINKS = 60;

  private static final Pattern RELATIVE_LINK = Pattern.compile("href=\"(\\.\\./[^\"#]*)[^\"]*\"");

  @Test
  @DisplayName("every relative link in a tutorial or its solution names a file that exists")
  void relativeLinksReachAFile() throws IOException {
    List<String> broken = new ArrayList<>();
    int links = 0;
    for (Path tutorial : javaFiles()) {
      Matcher link = RELATIVE_LINK.matcher(BookFiles.read(tutorial));
      while (link.find()) {
        links++;
        if (!Files.isRegularFile(tutorial.resolveSibling(link.group(1)).normalize())) {
          broken.add(tutorial.getFileName() + ": " + link.group(1));
        }
      }
    }

    assertThat(broken).as("tutorial links that reach no file").isEmpty();
    assertThat(links).as("relative links found").isGreaterThanOrEqualTo(MINIMUM_LINKS);
  }

  private static List<Path> javaFiles() throws IOException {
    try (Stream<Path> files = Files.walk(TutorialHintLadderTest.tutorials().toAbsolutePath())) {
      return files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
    }
  }
}
