// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.higherkindedj.hkt.maybe.Maybe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * What a template reads from a {@code Maybe} through Spring's SpEL alone, with no dialect added, as
 * the book's Thymeleaf page says.
 */
@DisplayName("A Maybe in a template without the dialect")
class SpelWithoutTheDialectTest {

  private final SpringTemplateEngine engine = Templates.withoutDialect();

  private String render(String template, Maybe<Link> link) {
    return Templates.render(engine, template, "link", link);
  }

  @Test
  @DisplayName("SpEL reads isJust() as the property just")
  void justAsAProperty() {
    String template = "<b th:text=\"${link.just}\">x</b>";
    assertThat(render(template, Maybe.just(new Link("Intro")))).isEqualTo("<b>true</b>");
    assertThat(render(template, Maybe.nothing())).isEqualTo("<b>false</b>");
  }

  @Test
  @DisplayName("SpEL's ?. and ?: unwrap the Optional that toOptional() gives")
  void optionalNavigation() {
    String template = "<b th:text=\"${link.toOptional()?.title ?: 'none'}\">x</b>";
    assertThat(render(template, Maybe.just(new Link("Intro")))).isEqualTo("<b>Intro</b>");
    assertThat(render(template, Maybe.nothing())).isEqualTo("<b>none</b>");
  }

  @Test
  @DisplayName("Without the dialect, #maybe is null, and SpEL says so without naming the dialect")
  void withoutTheDialect() {
    assertThatThrownBy(() -> render("<b th:text=\"${#maybe.isJust(link)}\">x</b>", Maybe.nothing()))
        .rootCause()
        .hasMessageContaining(
            "Method call: Attempted to call method isJust(org.higherkindedj.hkt.maybe.Nothing) on"
                + " null context object");
  }

  @Test
  @DisplayName("Without the dialect, hkj:just guards nothing, and reaches the page as written")
  void attributesGuardNothing() {
    assertThat(render("<b hkj:just=\"${link}\">next</b>", Maybe.nothing()))
        .isEqualTo("<b hkj:just=\"${link}\">next</b>");
  }

  @Test
  @DisplayName("Without the dialect, hkj:just binds nothing, and SpEL says the name is null")
  void attributesBindNothing() {
    String template = "<b hkj:just=\"next : ${link}\" th:text=\"${next.title}\">x</b>";

    assertThatThrownBy(() -> render(template, Maybe.just(new Link("Intro"))))
        .rootCause()
        .hasMessage("EL1007E: Property or field 'title' cannot be found on null");
  }
}
