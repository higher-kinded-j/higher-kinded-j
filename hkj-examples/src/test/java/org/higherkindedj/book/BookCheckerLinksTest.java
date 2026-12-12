// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Holds the HKJ checker's documentation links to the book.
 *
 * <p>Each diagnostic in hkj-checker's {@code DiagnosticMessages} ends with a link to the page that
 * explains it, printed into users' builds. A link that names a heading must name one the page pins
 * with an explicit {@code {#id}}: mdBook generates every other anchor from the heading's text, so
 * rewording the heading would leave the link landing at the top of the page, and nothing would say
 * so. This test fails instead.
 */
@DisplayName("The checker's links land on the book")
class BookCheckerLinksTest {

  /** A doc link as DiagnosticMessages writes it: {@code withDocLink(body, "effect/x.html#id")}. */
  private static final Pattern DOC_LINK =
      Pattern.compile("withDocLink\\(\\s*body,\\s*\"([^\"#]+)\\.html(?:#([^\"]+))?\"\\s*\\)");

  /** Fewer links than this means the pattern has stopped matching, not that the links are gone. */
  private static final int MINIMUM_LINKS = 7;

  record Link(String page, String fragment) {
    @Override
    public String toString() {
      return fragment == null ? page + ".html" : page + ".html#" + fragment;
    }
  }

  static List<Link> links() throws IOException {
    String property = "hkj.checker.messages";
    String value = System.getProperty(property);
    if (value == null) {
      throw new IllegalStateException(
          "System property '%s' is not set. Run this via Gradle: `gradle :hkj-examples:bookVerify`."
              .formatted(property));
    }
    Matcher matcher = DOC_LINK.matcher(Files.readString(Path.of(value)));
    Stream.Builder<Link> found = Stream.builder();
    while (matcher.find()) {
      found.add(new Link(matcher.group(1), matcher.group(2)));
    }
    return found.build().distinct().toList();
  }

  @Test
  @DisplayName("the checker's messages are read")
  void theMessagesAreRead() throws IOException {
    assertThat(links()).hasSizeGreaterThanOrEqualTo(MINIMUM_LINKS);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("links")
  @DisplayName("each link names a page, and any heading it names is pinned there")
  void eachLinkLands(Link link) throws IOException {
    Path page = BookFiles.book().resolve(link.page() + ".md");
    assertThat(page).as("the page %s links to", link).exists();
    if (link.fragment() != null) {
      Pattern pinned =
          Pattern.compile("(?m)^#{1,6} .*\\{#" + Pattern.quote(link.fragment()) + "\\}\\s*$");
      assertThat(pinned.matcher(Files.readString(page)).find())
          .as(
              "%s names a heading the page does not pin with {#%s}. Pin it on the heading, as"
                  + " mdBook's generated anchors change when the heading is reworded.",
              link, link.fragment())
          .isTrue();
    }
  }
}
