// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.spring.thymeleafexample.tour.Tour;
import org.higherkindedj.spring.thymeleafexample.tour.TourController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Renders the tour in a {@code @WebMvcTest} slice, which has the dialect and the starter's view
 * handling as the running application does.
 */
@WebMvcTest(TourController.class)
@Import(Tour.class)
@DisplayName("The tour in a @WebMvcTest slice")
class TourSliceTest {

  @Autowired private MockMvcTester mvc;

  @Test
  @DisplayName("Renders a step whose template reads a Maybe with hkj:just and #maybe")
  void rendersMaybe() {
    assertThat(mvc.get().uri("/steps/2"))
        .hasStatusOk()
        .bodyText()
        .contains("href=\"/steps/1\" hx-get=\"/steps/1\"", "<dd>Ada</dd>");
  }

  @Test
  @DisplayName("Renders a Left at 404, in the view it names")
  void rendersALeft() {
    assertThat(
            mvc.get()
                .uri("/steps/99")
                .header("HX-Request", "true")
                .header("HX-Request-Type", "partial"))
        .hasStatus(404)
        .bodyText()
        .startsWith("<section id=\"panel\" class=\"panel\">")
        .contains("There is no step 99");
  }
}
