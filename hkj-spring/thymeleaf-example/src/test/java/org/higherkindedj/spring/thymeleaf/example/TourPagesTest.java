// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.example;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Renders every page and panel of the tour, as a browser and htmx ask for them. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("The tour")
class TourPagesTest {

  private static final String PARTIAL = "HX-Request-Type";

  @Autowired private MockMvcTester mvc;

  @Test
  @DisplayName("Starts at the first step")
  void starts() {
    assertThat(mvc.get().uri("/")).hasStatus3xxRedirection().hasRedirectedUrl("/steps/1");
  }

  @Nested
  @DisplayName("A visit gets the whole page")
  class WholePage {

    @Test
    @DisplayName("The first step links on, and not back, and loads htmx 4 from its webjar")
    void firstStep() {
      assertThat(mvc.get().uri("/steps/1"))
          .hasStatusOk()
          .bodyText()
          .contains("<html lang=\"en\">", "Step 1 of 4", "A page that knows where it is")
          .containsPattern("src=\"/webjars/htmx\\.org/4\\.[0-9.]+/dist/htmx\\.min\\.js\"")
          .contains("href=\"/steps/2\" hx-get=\"/steps/2\"")
          .doesNotContain("class=\"previous\"");
    }

    @Test
    @DisplayName("A middle step links back and on")
    void middleStep() {
      assertThat(mvc.get().uri("/steps/2"))
          .hasStatusOk()
          .bodyText()
          .contains("Step 2 of 4")
          .contains("href=\"/steps/1\" hx-get=\"/steps/1\"")
          .contains("href=\"/steps/3\" hx-get=\"/steps/3\"");
    }

    @Test
    @DisplayName("The last step links back, and not on")
    void lastStep() {
      assertThat(mvc.get().uri("/steps/4"))
          .hasStatusOk()
          .bodyText()
          .contains("Step 4 of 4", "href=\"/steps/3\" hx-get=\"/steps/3\"")
          .doesNotContain("class=\"next\"");
    }

    @Test
    @DisplayName("A history restore, which htmx asks for in full, gets the whole page")
    void historyRestore() {
      assertThat(mvc.get().uri("/steps/3").header(PARTIAL, "full"))
          .hasStatusOk()
          .bodyText()
          .contains("<html lang=\"en\">", "Step 3 of 4");
    }
  }

  @Nested
  @DisplayName("htmx gets the panel alone")
  class Panel {

    @Test
    @DisplayName("A partial request gets only the panel")
    void panelAlone() {
      assertThat(mvc.get().uri("/steps/2").header(PARTIAL, "partial"))
          .hasStatusOk()
          .bodyText()
          .startsWith("<section id=\"panel\" class=\"panel\">")
          .contains("Step 2 of 4", "Reading a Maybe in a template")
          .doesNotContain("<html");
    }
  }

  @Nested
  @DisplayName("A step the tour does not have is a Left")
  class Missing {

    @Test
    @DisplayName("Rendered in the whole page at 404, the status its class name gives it")
    void wholePage() {
      assertThat(mvc.get().uri("/steps/9"))
          .hasStatus(404)
          .bodyText()
          .contains("<html lang=\"en\">", "404 Not Found", "There is no step 9");
    }

    @Test
    @DisplayName("Rendered in the panel alone for htmx, which swaps a 404 in")
    void panelAlone() {
      assertThat(mvc.get().uri("/steps/9").header(PARTIAL, "partial"))
          .hasStatus(404)
          .bodyText()
          .startsWith("<section id=\"panel\" class=\"panel\">")
          .contains("There is no step 9", "href=\"/steps/1\" hx-get=\"/steps/1\"")
          .doesNotContain("<html");
    }
  }

  @Test
  @DisplayName("Serves htmx 4 from its webjar, without the version in the path")
  void servesHtmx() {
    assertThat(mvc.get().uri("/webjars/htmx.org/dist/htmx.min.js"))
        .hasStatusOk()
        .bodyText()
        .contains("version=\"4.");
  }
}
