// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;

/** Posts the booking form, as a browser and htmx do, and reads each error beside its field. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("The booking form")
class BookingPagesTest {

  /** No name, a guest whose email address has no @, and a diet note over 20 characters. */
  private static final String WITH_ERRORS =
      "name=&email=ada@example.com"
          + "&guests[0].name=Bo&guests[0].email=bo-at-home"
          + "&guests[1].name=&guests[1].email="
          + "&notes[diet]=no onions and no garlic";

  /** Every field right, but both guests named: three seats, when two are left. */
  private static final String TOO_MANY =
      "name=Ada&email=ada@example.com"
          + "&guests[0].name=Bo&guests[0].email=bo@example.com"
          + "&guests[1].name=Cy&guests[1].email=cy@example.com"
          + "&notes[diet]=";

  @Autowired private MockMvcTester mvc;

  private MockMvcRequestBuilder post(String form) {
    return mvc.post()
        .uri("/bookings")
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .content(form);
  }

  @Test
  @DisplayName("The tour's seventh step links to it")
  void fromTheTour() {
    assertThat(mvc.get().uri("/steps/7"))
        .hasStatusOk()
        .bodyText()
        .contains("Showing a form&#39;s errors", "<a href=\"/bookings\">Book a table</a>");
  }

  @Test
  @DisplayName("A visit gets the empty form, with a row for each guest and no error")
  void emptyForm() {
    assertThat(mvc.get().uri("/bookings"))
        .hasStatusOk()
        .bodyText()
        .contains("<h1>Book a table</h1>", "name=\"guests[1].email\"", "name=\"notes[diet]\"")
        .doesNotContain("class=\"label error\"", "Your table is booked.");
  }

  @Nested
  @DisplayName("A form with errors comes back at 422")
  class WithErrors {

    @Test
    @DisplayName("As the whole page for a post without htmx, each error beside its field")
    void wholePage() {
      assertThat(post(WITH_ERRORS))
          .hasStatus(422)
          .bodyText()
          .contains("<h1>Book a table</h1>")
          .contains("<span class=\"label error\">must not be blank</span>")
          .contains(
              "value=\"bo-at-home\">",
              "<span class=\"label error\">expected an email address, such as ada@example.com</span>")
          .contains("value=\"ada@example.com\"");
    }

    @Test
    @DisplayName("As the form alone for htmx, which swaps a 422 in")
    void formAlone() {
      assertThat(
              post(WITH_ERRORS).header("HX-Request", "true").header("HX-Request-Type", "partial"))
          .hasStatus(422)
          .bodyText()
          .startsWith("<form id=\"booking\"")
          .contains("<span class=\"label error\">must not be blank</span>")
          .doesNotContain("<h1>");
    }

    @Test
    @DisplayName("messages.properties replaces the parser's message for one path")
    void messageForAPath() {
      assertThat(post(WITH_ERRORS))
          .bodyText()
          .contains("<span class=\"label error\">Keep the diet note to 20 characters</span>")
          .doesNotContain("at most 20 characters");
    }

    @Test
    @DisplayName("An error at a path the form does not have shows above the form, path first")
    void notAField() {
      assertThat(post(TOO_MANY).header("HX-Request", "true").header("HX-Request-Type", "partial"))
          .hasStatus(422)
          .bodyText()
          .contains("<li>seats: only 2 seats are left</li>")
          .doesNotContain("<span class=\"label error\">");
    }
  }

  @Nested
  @DisplayName("A form with no error redirects to a line that says the table is booked")
  class Booked {

    private static final String ONE_GUEST =
        TOO_MANY.replace("&guests[1].name=Cy", "&guests[1].name=");

    @Test
    @DisplayName("The post redirects")
    void redirects() {
      assertThat(post(ONE_GUEST)).hasStatus3xxRedirection().hasRedirectedUrl("/bookings/done");
    }

    @Test
    @DisplayName("A visit lands on the whole page, with the line in place of the form")
    void wholePage() {
      assertThat(mvc.get().uri("/bookings/done"))
          .hasStatusOk()
          .bodyText()
          .contains("<h1>Book a table</h1>", "Your table is booked.")
          .doesNotContain("<form");
    }

    @Test
    @DisplayName("htmx, which follows the redirect, gets the line alone")
    void lineAlone() {
      assertThat(
              mvc.get()
                  .uri("/bookings/done")
                  .header("HX-Request", "true")
                  .header("HX-Request-Type", "partial"))
          .hasStatusOk()
          .bodyText()
          .startsWith("<p class=\"panel\" id=\"booked\">")
          .contains("Your table is booked.")
          .doesNotContain("<h1>");
    }
  }
}
