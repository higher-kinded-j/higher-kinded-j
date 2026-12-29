// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.spring.thymeleaf.HkjDialect;
import org.higherkindedj.spring.thymeleaf.htmx.PageOrFragmentArgumentResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.thymeleaf.autoconfigure.ThymeleafAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

@DisplayName("HkjThymeleafAutoConfiguration")
class HkjThymeleafAutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  ThymeleafAutoConfiguration.class, HkjThymeleafAutoConfiguration.class));

  @Test
  @DisplayName("Registers the dialect, which Spring Boot adds to its template engine")
  void registersTheDialect() {
    runner.run(
        context -> {
          assertThat(context).hasSingleBean(HkjDialect.class);
          assertThat(context.getBean(SpringTemplateEngine.class).getDialects())
              .contains(context.getBean(HkjDialect.class));
        });
  }

  @Test
  @DisplayName("Gives a template from the application's templates folder #maybe")
  void rendersATemplate() {
    runner.run(
        context -> {
          SpringTemplateEngine engine = context.getBean(SpringTemplateEngine.class);
          assertThat(render(engine, Maybe.just("Intro"))).isEqualTo("<a>Intro</a>");
          assertThat(render(engine, Maybe.nothing())).isEmpty();
        });
  }

  private static String render(SpringTemplateEngine engine, Maybe<String> previous) {
    Context context = new Context();
    context.setVariable("previous", previous);
    return engine.process("previous", context).trim();
  }

  @Test
  @DisplayName("Registers no dialect when hkj.thymeleaf.enabled is false")
  void switchedOff() {
    runner
        .withPropertyValues("hkj.thymeleaf.enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(HkjDialect.class));
  }

  @Test
  @DisplayName("Registers nothing without Thymeleaf's Spring integration")
  void withoutThymeleaf() {
    new ApplicationContextRunner()
        .withClassLoader(new FilteredClassLoader(SpringTemplateEngine.class))
        .withConfiguration(AutoConfigurations.of(HkjThymeleafAutoConfiguration.class))
        .run(context -> assertThat(context).doesNotHaveBean(HkjDialect.class));
  }

  @Test
  @DisplayName("Keeps the application's own dialect bean")
  void backsOff() {
    runner
        .withUserConfiguration(OwnDialect.class)
        .run(context -> assertThat(context).getBean(HkjDialect.class).isSameAs(OwnDialect.DIALECT));
  }

  @Nested
  @DisplayName("PageOrFragment")
  class PageOrFragmentTests {

    @ParameterizedTest(name = "hkj.thymeleaf.enabled = {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("Joins Spring MVC's argument resolvers, with the dialect or without it")
    void joinsSpringMvc(boolean enabled) {
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  WebMvcAutoConfiguration.class, HkjThymeleafAutoConfiguration.class))
          .withPropertyValues("hkj.thymeleaf.enabled=" + enabled)
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(RequestMappingHandlerAdapter.class)
                              .getArgumentResolvers())
                      .hasAtLeastOneElementOfType(PageOrFragmentArgumentResolver.class));
    }

    @Test
    @DisplayName("Is left out of a WebFlux application, which still gets the dialect")
    void leftOutOfWebFlux() {
      new ReactiveWebApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(HkjThymeleafAutoConfiguration.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .hasSingleBean(HkjDialect.class)
                      .doesNotHaveBean(WebMvcConfigurer.class));
    }

    @Test
    @DisplayName("Is left out of a servlet application without Spring MVC")
    void leftOutWithoutSpringMvc() {
      new WebApplicationContextRunner()
          .withClassLoader(new FilteredClassLoader(WebMvcConfigurer.class))
          .withConfiguration(AutoConfigurations.of(HkjThymeleafAutoConfiguration.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .hasSingleBean(HkjDialect.class)
                      .doesNotHaveBean(WebMvcConfigurer.class));
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class OwnDialect {

    static final HkjDialect DIALECT = new HkjDialect();

    @Bean
    HkjDialect ownDialect() {
      return DIALECT;
    }
  }
}
