// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Renders {@code #validated} through a Spring template engine, so each expression is evaluated by
 * SpEL as an application's template is.
 */
@DisplayName("#validated in a template")
class ValidatedExpressionsTest {

  private static final Validated<NonEmptyList<String>, String> VALID =
      Validated.valid("ada@example.com");

  private static final Validated<NonEmptyList<String>, String> INVALID =
      Validated.invalid(NonEmptyList.of("needs an @", "needs a domain"));

  private final SpringTemplateEngine engine = Templates.withDialect();

  private String render(String template, @Nullable Validated<?, ?> validated) {
    return Templates.render(engine, template, "v", validated);
  }

  @Nested
  @DisplayName("isValid and isInvalid")
  class IsValidAndIsInvalid {

    @Test
    @DisplayName("isValid is true for Valid and false for Invalid")
    void isValid() {
      String template = "<b th:text=\"${#validated.isValid(v)}\">x</b>";

      assertThat(render(template, VALID)).isEqualTo("<b>true</b>");
      assertThat(render(template, INVALID)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isInvalid is true for Invalid and false for Valid")
    void isInvalid() {
      String template = "<b th:text=\"${#validated.isInvalid(v)}\">x</b>";

      assertThat(render(template, INVALID)).isEqualTo("<b>true</b>");
      assertThat(render(template, VALID)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isInvalid guards an element in th:if")
    void guards() {
      String template = "<a th:if=\"${#validated.isInvalid(v)}\">Invalid</a>";

      assertThat(render(template, INVALID)).isEqualTo("<a>Invalid</a>");
      assertThat(render(template, VALID)).isEmpty();
    }
  }

  @Nested
  @DisplayName("value")
  class Value {

    @Test
    @DisplayName("Reads the valid value through #maybe")
    void readsValidValue() {
      String template = "<b th:text=\"${#maybe.orElse(#validated.value(v), 'invalid')}\">x</b>";

      assertThat(render(template, VALID)).isEqualTo("<b>ada@example.com</b>");
    }

    @Test
    @DisplayName("Returns an empty Maybe for Invalid")
    void returnsEmptyForInvalid() {
      String template = "<b th:text=\"${#maybe.orElse(#validated.value(v), 'invalid')}\">x</b>";

      assertThat(render(template, INVALID)).isEqualTo("<b>invalid</b>");
    }
  }

  @Nested
  @DisplayName("error")
  class Error {

    @Test
    @DisplayName("Returns an empty Maybe for Valid")
    void returnsEmptyForValid() {
      String template = "<b th:text=\"${#maybe.orElse(#validated.error(v), 'no error')}\">x</b>";

      assertThat(render(template, VALID)).isEqualTo("<b>no error</b>");
    }

    @Test
    @DisplayName("Reads the error through #maybe for Invalid")
    void readsInvalidError() {
      String template = "<b th:text=\"${#maybe.orElse(#validated.error(v), 'no error')}\">x</b>";

      assertThat(render(template, INVALID))
          .isEqualTo("<b>NonEmptyList[needs an @, needs a domain]</b>");
    }
  }

  @Nested
  @DisplayName("th:each over errors")
  class EachError {

    @Test
    @DisplayName("Renders every error for Invalid")
    void rendersErrors() {
      String template =
          "<ul>"
              + "<li th:each=\"problem : ${#maybe.orNull(#validated.error(v))}\""
              + " th:text=\"${problem}\">error</li>"
              + "</ul>";

      assertThat(render(template, INVALID))
          .isEqualTo("<ul><li>needs an @</li><li>needs a domain</li></ul>");
    }

    @Test
    @DisplayName("Renders nothing for Valid")
    void rendersNothingForValid() {
      String template =
          "<ul>"
              + "<li th:each=\"problem : ${#maybe.orNull(#validated.error(v))}\""
              + " th:text=\"${problem}\">error</li>"
              + "</ul>";

      assertThat(render(template, VALID)).isEqualTo("<ul></ul>");
    }
  }

  @Nested
  @DisplayName("A null in place of the Validated")
  class NullValidated {

    @Test
    @DisplayName("Is rejected by every method, naming it, with the template line")
    void isRejected() {
      for (String method : new String[] {"isValid", "isInvalid", "value", "error"}) {
        assertThatThrownBy(
                () -> render("<b th:text=\"${#validated." + method + "(null)}\">x</b>", VALID))
            .isInstanceOf(TemplateProcessingException.class)
            .hasRootCauseInstanceOf(NullPointerException.class)
            .hasRootCauseMessage("#validated." + method + " needs a Validated, not null")
            .cause()
            .hasMessageMatching(Templates.NAMES_LINE_1);
      }
    }
  }
}
