// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import org.higherkindedj.book.SnippetExtractor.Expectation;
import org.higherkindedj.book.SnippetExtractor.Page;
import org.higherkindedj.book.SnippetExtractor.Snippet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Holds the gate to compiling the declaration a page wrote. The pages cover most of the extractor,
 * but not every shape a page could take, and a shape it rewrites wrongly passes silently.
 */
@DisplayName("SnippetExtractor")
class SnippetExtractorTest {

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          public class Shop { private record Sku(String value) {} }  | class Shop { private record Sku(String value) {} }
          class Shop { private record Sku(String value) {} }         | class Shop { private record Sku(String value) {} }
          @Deprecated public final class Shop { public enum Kind {} } | @Deprecated final class Shop { public enum Kind {} }
          """)
  @DisplayName("A top-level type loses its own access modifier, a nested one keeps it")
  void onlyTheDeclarationsOwnAccessGoes(String written, String compiled) {
    Snippet snippet =
        new Snippet(0, 1, written + "\n", new Expectation.Compiles(), OptionalInt.empty());
    Page page = new Page(Path.of("shop.md"), "shop", List.of(snippet));

    assertThat(SnippetExtractor.toCompilationUnit(page, snippet, "")).contains(compiled);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"rejects", "reports"})
  @DisplayName("A diagnostic marker may name an older Java level")
  void aMarkerMayNameAJavaLevel(String kind, @TempDir Path book) throws IOException {
    Path page = book.resolve("levels.md");
    Files.writeString(
        page,
        """
        <!-- verify:%s@8 "a quoted diagnostic" -->
        ```java
        final class Order {}
        ```
        <!-- verify:%s "a quoted diagnostic" -->
        ```java
        final class Order {}
        ```
        """
            .formatted(kind, kind));

    assertThat(SnippetExtractor.extract(page, book).snippets())
        .extracting(Snippet::release)
        .containsExactly(OptionalInt.of(8), OptionalInt.empty());
  }
}
