// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.spring.thymeleafexample.tour.Tour;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Renders every page and panel of the tour, as a browser and htmx ask for them. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("The tour")
class TourPagesTest {

  private static final String REQUEST_TYPE = "HX-Request-Type";

  @Autowired private MockMvcTester mvc;

  @Autowired private Tour tour;

  private String of() {
    return " of " + tour.size();
  }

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
          .contains("<html lang=\"en\">", "Step 1" + of(), "A page that knows where it is")
          .contains("<h1>A tour in " + tour.size() + " steps</h1>")
          .containsPattern("src=\"/webjars/htmx\\.org/4\\.[0-9.]+/dist/htmx\\.min\\.js\"")
          .contains("href=\"/steps/2\" hx-get=\"/steps/2\"")
          .doesNotContain("class=\"previous\"", "class=\"demo\"");
    }

    @Test
    @DisplayName("A middle step links back and on, and shows its demo")
    void middleStep() {
      assertThat(mvc.get().uri("/steps/2"))
          .hasStatusOk()
          .bodyText()
          .contains("Step 2" + of())
          .contains("href=\"/steps/1\" hx-get=\"/steps/1\"")
          .contains("href=\"/steps/3\" hx-get=\"/steps/3\"")
          .contains("<div class=\"demo\"><dl>")
          .contains("<dd>Ada</dd>", "<dd>no nickname</dd>", "<dd>true</dd>");
    }

    @Test
    @DisplayName("The step for #try shows a success's value and a failure's message")
    void tryStep() {
      assertThat(mvc.get().uri("/steps/4"))
          .hasStatusOk()
          .bodyText()
          .contains("Step 4" + of(), "Reading a Try in a template")
          .contains("<div class=\"demo\"><dl>")
          .contains("<dd>7</dd>", "<dd>the notes are not loaded</dd>", "<dd>true</dd>");
    }

    @Test
    @DisplayName("The validated step shows a valid value and its errors")
    void validatedStep() {
      int validatedStep = 5;

      assertThat(mvc.get().uri("/steps/{n}", validatedStep))
          .hasStatusOk()
          .bodyText()
          .contains(
              "Step " + validatedStep + of(),
              "Reading a Validated in a template",
              "<dd>ada@example.com</dd>",
              "<li>needs an @</li>",
              "<li>needs a domain</li>",
              "<dd>true</dd>");
    }

    @Test
    @DisplayName("The step for the hkj: attributes renders one element of each pair")
    void branchesStep() {
      assertThat(mvc.get().uri("/steps/6"))
          .hasStatusOk()
          .bodyText()
          .contains("Step 6" + of(), "Rendering one branch of a value")
          .contains("<span>no nickname</span>", "<span>born in 1815</span>")
          .contains("<span>not a year: 18x5</span>")
          .containsOnlyOnce("born in")
          .doesNotContain("<span>Ada</span>", "<span>not a year</span>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/steps/1", "/steps/2", "/steps/6", "/steps/99"})
    @DisplayName("No page carries an attribute or a namespace of the template's own")
    void leavesNoAttributeBehind(String page) {
      assertThat(mvc.get().uri(page)).bodyText().doesNotContain("hkj:just=", "th:", "xmlns");
    }

    @Test
    @DisplayName("The last step links back, and not on")
    void lastStep() {
      int last = tour.size();
      assertThat(mvc.get().uri("/steps/{n}", last))
          .hasStatusOk()
          .bodyText()
          .contains("Step " + last + of())
          .contains("href=\"/steps/" + (last - 1) + "\" hx-get=\"/steps/" + (last - 1) + "\"")
          .doesNotContain("class=\"next\"");
    }

    @Test
    @DisplayName("Offers the step after the last, which the tour does not have")
    void offersAMissingStep() {
      int missing = tour.size() + 1;
      assertThat(mvc.get().uri("/steps/1"))
          .bodyText()
          .contains("href=\"/steps/" + missing + "\" hx-get=\"/steps/" + missing + "\"")
          .contains(">step " + missing + "</a>");
    }

    @Test
    @DisplayName("A history restore, which htmx asks for in full, gets the whole page")
    void historyRestore() {
      assertThat(
              mvc.get().uri("/steps/3").header("HX-Request", "true").header(REQUEST_TYPE, "full"))
          .hasStatusOk()
          .bodyText()
          .contains("<html lang=\"en\">", "Step 3" + of());
    }
  }

  @Nested
  @DisplayName("htmx gets the panel alone")
  class Panel {

    @Test
    @DisplayName("A partial request gets only the panel, which varies with the htmx headers")
    void panelAlone() {
      assertThat(
              mvc.get()
                  .uri("/steps/2")
                  .header("HX-Request", "true")
                  .header(REQUEST_TYPE, "partial"))
          .hasStatusOk()
          .hasHeader(HttpHeaders.VARY, "HX-Request")
          .bodyText()
          .startsWith("<section id=\"panel\" class=\"panel\">")
          .contains("Step 2" + of(), "Reading a Maybe in a template", "<dd>Ada</dd>")
          .doesNotContain("<html");
    }

    @Test
    @DisplayName("A partial request for the validated step gets its demo")
    void validatedPanelAlone() {
      int validatedStep = 5;

      assertThat(
              mvc.get()
                  .uri("/steps/{n}", validatedStep)
                  .header("HX-Request", "true")
                  .header(REQUEST_TYPE, "partial"))
          .hasStatusOk()
          .bodyText()
          .startsWith("<section id=\"panel\" class=\"panel\">")
          .contains(
              "Reading a Validated in a template",
              "<dd>ada@example.com</dd>",
              "<li>needs an @</li>",
              "<li>needs a domain</li>")
          .doesNotContain("<html");
    }
  }

  @Nested
  @DisplayName("A step the tour does not have is a Left")
  class Missing {

    @Test
    @DisplayName("Rendered in the whole page at 404, the status its class name gives it")
    void wholePage() {
      int missing = tour.size() + 1;
      assertThat(mvc.get().uri("/steps/{n}", missing))
          .hasStatus(404)
          .bodyText()
          .contains("<html lang=\"en\">", "404 Not Found", "There is no step " + missing);
    }

    @Test
    @DisplayName("Rendered in the panel alone for htmx, which swaps a 404 in")
    void panelAlone() {
      int missing = tour.size() + 1;
      assertThat(
              mvc.get()
                  .uri("/steps/{n}", missing)
                  .header("HX-Request", "true")
                  .header(REQUEST_TYPE, "partial"))
          .hasStatus(404)
          .bodyText()
          .startsWith("<section id=\"panel\" class=\"panel\">")
          .contains("There is no step " + missing, "href=\"/steps/1\" hx-get=\"/steps/1\"")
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
