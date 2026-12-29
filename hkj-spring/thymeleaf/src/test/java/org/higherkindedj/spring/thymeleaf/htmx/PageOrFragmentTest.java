// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.htmx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("PageOrFragment")
class PageOrFragmentTest {

  @Test
  @DisplayName("A page renders the template")
  void page() {
    assertThat(PageOrFragment.PAGE.view("tour", "panel")).isEqualTo("tour");
  }

  @Test
  @DisplayName("A fragment renders the fragment of the template")
  void fragment() {
    assertThat(PageOrFragment.FRAGMENT.view("tour", "panel")).isEqualTo("tour :: panel");
  }

  @Test
  @DisplayName("Refuses a null template or fragment, naming which")
  void refusesNull() {
    assertThatNullPointerException()
        .isThrownBy(() -> PageOrFragment.PAGE.view(null, "panel"))
        .withMessage("PageOrFragment.view needs a template, not null");
    assertThatNullPointerException()
        .isThrownBy(() -> PageOrFragment.PAGE.view("tour", null))
        .withMessage("PageOrFragment.view needs a fragment, not null");
  }
}
