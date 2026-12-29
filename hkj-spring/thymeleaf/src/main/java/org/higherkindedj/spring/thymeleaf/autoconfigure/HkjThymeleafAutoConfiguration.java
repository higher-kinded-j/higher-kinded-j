// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.autoconfigure;

import java.util.List;
import org.higherkindedj.spring.thymeleaf.HkjDialect;
import org.higherkindedj.spring.thymeleaf.htmx.PageOrFragment;
import org.higherkindedj.spring.thymeleaf.htmx.PageOrFragmentArgumentResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Auto-configuration that registers {@link HkjDialect}, so every Thymeleaf template can read
 * Higher-Kinded-J types, and lets a Spring MVC handler take a {@link PageOrFragment}, which says
 * whether a request wants the whole page or an htmx fragment of it.
 *
 * <p>Active when Thymeleaf's Spring integration is present. Spring Boot adds every dialect bean to
 * the template engine it configures, servlet and reactive alike, and the dialect joins
 * {@code @WebMvcTest} and {@code @WebFluxTest} slices as Spring Boot's Thymeleaf support does. An
 * application that declares its own {@link HkjDialect} bean keeps it, and one that builds its own
 * template engine adds the dialect to it by hand.
 *
 * <p>When {@code hkj.thymeleaf.enabled} is {@code false} the dialect is left out. {@link
 * PageOrFragment} is not, because a handler that takes one would then get {@code null}.
 */
@AutoConfiguration
@ConditionalOnClass(SpringTemplateEngine.class)
public class HkjThymeleafAutoConfiguration {

  /** Creates the auto-configuration. */
  public HkjThymeleafAutoConfiguration() {}

  /**
   * The dialect that gives every template the Higher-Kinded-J attributes and expression objects.
   *
   * @return the dialect
   */
  @Bean
  @ConditionalOnBooleanProperty(name = "hkj.thymeleaf.enabled", matchIfMissing = true)
  @ConditionalOnMissingBean
  public HkjDialect hkjDialect() {
    return new HkjDialect();
  }

  /**
   * Lets a Spring MVC handler take a {@link PageOrFragment}. A WebFlux application, or a servlet
   * one without Spring MVC, gets none of it.
   */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
  @ConditionalOnClass(WebMvcConfigurer.class)
  static class HtmxConfiguration {

    @Bean
    WebMvcConfigurer hkjPageOrFragment() {
      return new WebMvcConfigurer() {
        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
          resolvers.add(new PageOrFragmentArgumentResolver());
        }
      };
    }
  }
}
