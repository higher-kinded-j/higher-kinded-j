// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.autoconfigure;

import org.higherkindedj.spring.thymeleaf.HkjDialect;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Auto-configuration that registers {@link HkjDialect}, so every Thymeleaf template can read
 * Higher-Kinded-J types.
 *
 * <p>Active when Thymeleaf's Spring integration is present, unless {@code hkj.thymeleaf.enabled} is
 * {@code false}. Spring Boot adds every dialect bean to the template engine it configures, servlet
 * and reactive alike, and the dialect joins {@code @WebMvcTest} and {@code @WebFluxTest} slices as
 * Spring Boot's Thymeleaf support does. An application that declares its own {@link HkjDialect}
 * bean keeps it, and one that builds its own template engine adds the dialect to it by hand.
 */
@AutoConfiguration
@ConditionalOnClass(SpringTemplateEngine.class)
@ConditionalOnBooleanProperty(name = "hkj.thymeleaf.enabled", matchIfMissing = true)
public class HkjThymeleafAutoConfiguration {

  /** Creates the auto-configuration. */
  public HkjThymeleafAutoConfiguration() {}

  /**
   * The dialect that gives every template the Higher-Kinded-J attributes and expression objects.
   *
   * @return the dialect
   */
  @Bean
  @ConditionalOnMissingBean
  public HkjDialect hkjDialect() {
    return new HkjDialect();
  }
}
