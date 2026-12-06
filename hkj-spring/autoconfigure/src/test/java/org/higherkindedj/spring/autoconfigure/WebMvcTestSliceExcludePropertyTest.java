// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * An exclusion named in {@code spring.autoconfigure.exclude} reaches a {@code @WebMvcTest} slice as
 * it reaches the application, so a project that leaves one of the starter's classes out of the
 * application through that property leaves it out of its slice tests too. The {@link HkjProperties}
 * check shows the slice read the imports file that lists the excluded class.
 */
@WebMvcTest(
    properties =
        "spring.autoconfigure.exclude="
            + "org.higherkindedj.spring.autoconfigure.HkjWebMvcAutoConfiguration")
@DisplayName("A @WebMvcTest slice honours spring.autoconfigure.exclude")
class WebMvcTestSliceExcludePropertyTest {

  @Configuration(proxyBeanMethods = false)
  static class SliceConfiguration {}

  @Autowired private ApplicationContext context;

  @Test
  @DisplayName("spring.autoconfigure.exclude drops the return-value handlers, not the properties")
  void propertyExcludeDropsWebMvcOnly() {
    assertThat(context.containsBean("hkjWebMvcRegistrations")).isFalse();
    assertThat(context.getBeanNamesForType(HkjProperties.class)).isNotEmpty();
  }
}
