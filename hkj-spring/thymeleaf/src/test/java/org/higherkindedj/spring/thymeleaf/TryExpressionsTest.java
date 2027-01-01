// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Renders {@code #try} through a Spring template engine, so each expression is evaluated by SpEL as
 * an application's template is. It follows the shape of {@link MaybeExpressionsTest}.
 */
@DisplayName("#try in a template")
class TryExpressionsTest {

  private static final Try<Integer> SUCCESS = Try.success(7);
  private static final Try<Integer> FAILURE = Try.failure(new IllegalStateException("not loaded"));
  private static final Try<Integer> SILENT_FAILURE = Try.failure(new IllegalStateException());

  private final SpringTemplateEngine engine = Templates.withDialect();

  private String render(String template, Try<?> result) {
    return Templates.render(engine, template, "result", result);
  }

  @Nested
  @DisplayName("isSuccess and isFailure")
  class IsSuccessAndIsFailure {

    @Test
    @DisplayName("isSuccess is true for a success and false for a failure")
    void isSuccess() {
      String template = "<b th:text=\"${#try.isSuccess(result)}\">x</b>";
      assertThat(render(template, SUCCESS)).isEqualTo("<b>true</b>");
      assertThat(render(template, FAILURE)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isFailure is true for a failure and false for a success")
    void isFailure() {
      String template = "<b th:text=\"${#try.isFailure(result)}\">x</b>";
      assertThat(render(template, FAILURE)).isEqualTo("<b>true</b>");
      assertThat(render(template, SUCCESS)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isFailure guards an element in th:if")
    void guards() {
      String template = "<p th:if=\"${#try.isFailure(result)}\">Error</p>";
      assertThat(render(template, FAILURE)).isEqualTo("<p>Error</p>");
      assertThat(render(template, SUCCESS)).isEmpty();
    }
  }

  @Nested
  @DisplayName("value")
  class Value {

    @Test
    @DisplayName("Answers the success's value as a Maybe, read with #maybe")
    void readsTheValue() {
      String template = "<b th:text=\"${#maybe.orElse(#try.value(result), 'none')}\">x</b>";
      assertThat(render(template, SUCCESS)).isEqualTo("<b>7</b>");
    }

    @Test
    @DisplayName("Answers nothing for a failure")
    void nothingForAFailure() {
      String template = "<b th:text=\"${#maybe.orElse(#try.value(result), 'none')}\">x</b>";
      assertThat(render(template, FAILURE)).isEqualTo("<b>none</b>");
    }
  }

  @Nested
  @DisplayName("message")
  class Message {

    @Test
    @DisplayName("Answers the failure's message as a Maybe, read with #maybe")
    void readsTheMessage() {
      String template = "<b th:text=\"${#maybe.orElse(#try.message(result), 'none')}\">x</b>";
      assertThat(render(template, FAILURE)).isEqualTo("<b>not loaded</b>");
    }

    @Test
    @DisplayName("Answers nothing for a success")
    void nothingForASuccess() {
      String template = "<b th:text=\"${#maybe.orElse(#try.message(result), 'none')}\">x</b>";
      assertThat(render(template, SUCCESS)).isEqualTo("<b>none</b>");
    }

    @Test
    @DisplayName("Answers nothing for a failure whose exception has no message")
    void nothingForNoMessage() {
      String template = "<b th:text=\"${#maybe.orElse(#try.message(result), 'none')}\">x</b>";
      assertThat(render(template, SILENT_FAILURE)).isEqualTo("<b>none</b>");
    }
  }

  @Nested
  @DisplayName("A null in place of the Try")
  class NullTry {

    @Test
    @DisplayName("Is rejected by every method, naming it, with the template line")
    void isRejected() {
      for (String method : new String[] {"isSuccess", "isFailure", "value", "message"}) {
        assertThatThrownBy(
                () -> render("<b th:text=\"${#try." + method + "(null)}\">x</b>", SUCCESS))
            .isInstanceOf(TemplateProcessingException.class)
            .hasRootCauseInstanceOf(NullPointerException.class)
            .hasRootCauseMessage("#try." + method + " needs a Try, not null")
            .cause()
            .hasMessageMatching(Templates.NAMES_LINE_1);
      }
    }
  }
}
