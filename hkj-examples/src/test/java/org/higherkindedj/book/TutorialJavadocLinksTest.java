// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

  /** A target in either quote style, without its fragment: no scheme, bare anchor or root path. */
  private static final Pattern RELATIVE_LINK =
      Pattern.compile(
          "href\\s*=\\s*([\"'])(?![a-z][a-z0-9+.-]*:|[#/])(.+?)(?:#.*?)?\\1",
          Pattern.CASE_INSENSITIVE);

  @Test
  @DisplayName("every relative link in a tutorial or its solution names a file that exists")
  void relativeLinksReachAFile() throws IOException {
    List<String> broken = new ArrayList<>();
    int links = 0;
    for (Path tutorial : javaFiles()) {
      for (String link : relativeLinks(BookFiles.read(tutorial))) {
        links++;
        if (!Files.isRegularFile(tutorial.resolveSibling(link).normalize())) {
          broken.add(tutorial.getFileName() + ": " + link);
        }
      }
    }

    assertThat(broken).as("tutorial links that reach no file").isEmpty();
    assertThat(links).as("relative links found").isGreaterThanOrEqualTo(MINIMUM_LINKS);
  }

  @Test
  @DisplayName("reads each form of relative link, and leaves a web address or an anchor alone")
  void readsEachFormOfRelativeLink() {
    String javadoc =
        """
        <a href="../up.md">, <a href='../single.md#part'>
        <a href="beside.md">, <a HREF = "./here.md">
        <a href="https://example.com/page.md">, <a href='mailto:someone'>, <a href="#part">
        """;

    assertThat(relativeLinks(javadoc))
        .containsExactly("../up.md", "../single.md", "beside.md", "./here.md");
  }

  private static List<String> relativeLinks(String source) {
    return RELATIVE_LINK.matcher(source).results().map(link -> link.group(2)).toList();
  }

  private static List<Path> javaFiles() throws IOException {
    try (Stream<Path> files = Files.walk(TutorialHintLadderTest.tutorials().toAbsolutePath())) {
      return files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
    }
  }
}
