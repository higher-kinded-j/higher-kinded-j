// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.higherkindedj.hkt.maybe.Maybe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

/**
 * Renders {@code #maybe} through a Spring template engine, so each expression is evaluated by SpEL
 * as an application's template is. A new expression object's test follows the same shape.
 */
@DisplayName("#maybe in a template")
class MaybeExpressionsTest {

  /** A value a template reads through a {@code Maybe}. */
  public record Link(String title) {}

  private static final Maybe<Link> JUST = Maybe.just(new Link("Intro"));
  private static final Maybe<Link> NOTHING = Maybe.nothing();

  private final SpringTemplateEngine engine = engine();

  private static SpringTemplateEngine engine() {
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(new StringTemplateResolver());
    engine.addDialect(new HkjDialect());
    return engine;
  }

  private String render(String template, Maybe<Link> link) {
    Context context = new Context();
    context.setVariable("link", link);
    return engine.process(template, context).trim();
  }

  @Nested
  @DisplayName("isJust and isNothing")
  class IsJustAndIsNothing {

    @Test
    @DisplayName("isJust is true for a value and false for none")
    void isJust() {
      String template = "<b th:text=\"${#maybe.isJust(link)}\">x</b>";
      assertThat(render(template, JUST)).isEqualTo("<b>true</b>");
      assertThat(render(template, NOTHING)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isNothing is true for none and false for a value")
    void isNothing() {
      String template = "<b th:text=\"${#maybe.isNothing(link)}\">x</b>";
      assertThat(render(template, NOTHING)).isEqualTo("<b>true</b>");
      assertThat(render(template, JUST)).isEqualTo("<b>false</b>");
    }

    @Test
    @DisplayName("isJust guards an element in th:if")
    void guards() {
      String template = "<a th:if=\"${#maybe.isJust(link)}\">Back</a>";
      assertThat(render(template, JUST)).isEqualTo("<a>Back</a>");
      assertThat(render(template, NOTHING)).isEmpty();
    }
  }

  @Nested
  @DisplayName("orNull")
  class OrNull {

    @Test
    @DisplayName("Reads into the value with SpEL's ?.")
    void readsInto() {
      String template = "<b th:text=\"${#maybe.orNull(link)?.title}\">x</b>";
      assertThat(render(template, JUST)).isEqualTo("<b>Intro</b>");
      assertThat(render(template, NOTHING)).isEqualTo("<b></b>");
    }

    @Test
    @DisplayName("Binds the value once on an enclosing th:block, for th:if to test")
    void bindsOnce() {
      String template =
          "<th:block th:with=\"prev=${#maybe.orNull(link)}\">"
              + "<a th:if=\"${prev}\" th:text=\"${prev.title}\">Back</a>"
              + "</th:block>";
      assertThat(render(template, JUST)).isEqualTo("<a>Intro</a>");
      assertThat(render(template, NOTHING)).isEmpty();
    }

    @Test
    @DisplayName("Is not bound for a th:if on the same element, which Thymeleaf runs first")
    void thIfRunsBeforeThWith() {
      String template =
          "<a th:with=\"prev=${#maybe.orNull(link)}\" th:if=\"${prev}\""
              + " th:text=\"${prev.title}\">Back</a>";
      assertThat(render(template, JUST)).isEmpty();
    }
  }

  @Nested
  @DisplayName("orElse")
  class OrElse {

    @Test
    @DisplayName("Answers the value, or the fallback when there is none")
    void fallsBack() {
      String template = "<b th:text=\"${#maybe.orElse(link, 'none')}\">x</b>";
      assertThat(render(template, NOTHING)).isEqualTo("<b>none</b>");
      assertThat(render("<b th:text=\"${#maybe.orElse(link, 'none').title}\">x</b>", JUST))
          .isEqualTo("<b>Intro</b>");
    }

    @Test
    @DisplayName("Rejects a null fallback, pointing at orNull")
    void rejectsANullFallback() {
      assertThatThrownBy(() -> render("<b th:text=\"${#maybe.orElse(link, null)}\">x</b>", JUST))
          .isInstanceOf(TemplateProcessingException.class)
          .hasRootCauseInstanceOf(NullPointerException.class)
          .hasRootCauseMessage(
              "#maybe.orElse needs a fallback, not null: use #maybe.orNull for null");
    }
  }

  @Nested
  @DisplayName("A null in place of the Maybe")
  class NullMaybe {

    @Test
    @DisplayName("Is rejected by every method, naming it, with the template line")
    void isRejected() {
      for (String method : new String[] {"isJust", "isNothing", "orNull"}) {
        assertThatThrownBy(
                () -> render("<b th:text=\"${#maybe." + method + "(null)}\">x</b>", JUST))
            .isInstanceOf(TemplateProcessingException.class)
            .hasRootCauseInstanceOf(NullPointerException.class)
            .hasRootCauseMessage("#maybe." + method + " needs a Maybe, not null")
            .cause()
            .hasMessageContaining("line 1");
      }
      assertThatThrownBy(() -> render("<b th:text=\"${#maybe.orElse(null, 'none')}\">x</b>", JUST))
          .hasRootCauseMessage("#maybe.orElse needs a Maybe, not null");
    }
  }
}
