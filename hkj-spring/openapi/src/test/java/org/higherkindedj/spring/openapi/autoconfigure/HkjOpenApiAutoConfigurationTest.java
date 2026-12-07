// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.oas.models.SpecVersion;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.autoconfigure.HkjAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjJacksonAutoConfiguration;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.higherkindedj.spring.autoconfigure.HkjWebMvcAutoConfiguration;
import org.higherkindedj.spring.openapi.HkjModelConverter;
import org.higherkindedj.spring.openapi.HkjOperationCustomizer;
import org.higherkindedj.spring.openapi.HkjOperationCustomizer.HandlerAnswers;
import org.higherkindedj.spring.web.returnvalue.DefaultErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("HkjOpenApiAutoConfiguration")
class HkjOpenApiAutoConfigurationTest {

  private final WebApplicationContextRunner runner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  JacksonAutoConfiguration.class,
                  WebMvcAutoConfiguration.class,
                  HkjAutoConfiguration.class,
                  HkjJacksonAutoConfiguration.class,
                  HkjWebMvcAutoConfiguration.class,
                  SpringDocConfiguration.class,
                  SpringDocConfigProperties.class,
                  HkjOpenApiAutoConfiguration.class));

  @Test
  @DisplayName("Registers the customiser and the model converter")
  void registersBoth() {
    runner.run(
        context -> {
          assertThat(context).hasSingleBean(HkjOperationCustomizer.class);
          assertThat(context).hasSingleBean(HkjModelConverter.class);
        });
  }

  @Test
  @DisplayName("Registers nothing when hkj.openapi.enabled is false")
  void switchedOff() {
    runner
        .withPropertyValues("hkj.openapi.enabled=false")
        .run(
            context -> {
              assertThat(context).doesNotHaveBean(HkjOperationCustomizer.class);
              assertThat(context).doesNotHaveBean(HkjModelConverter.class);
            });
  }

  @Test
  @DisplayName("Registers nothing without springdoc")
  void withoutSpringdoc() {
    new WebApplicationContextRunner()
        .withClassLoader(new FilteredClassLoader(GlobalOperationComponentsCustomizer.class))
        .withConfiguration(
            AutoConfigurations.of(
                JacksonAutoConfiguration.class,
                HkjAutoConfiguration.class,
                HkjWebMvcAutoConfiguration.class,
                HkjOpenApiAutoConfiguration.class))
        .run(context -> assertThat(context).doesNotHaveBean(HkjOperationCustomizer.class));
  }

  @Test
  @DisplayName("Backs off when the application declares its own beans")
  void backsOff() {
    runner
        .withUserConfiguration(OwnBeans.class)
        .run(
            context -> {
              assertThat(context)
                  .getBean(HkjOperationCustomizer.class)
                  .isSameAs(OwnBeans.CUSTOMIZER);
              assertThat(context).getBean(HkjModelConverter.class).isSameAs(OwnBeans.CONVERTER);
            });
  }

  @Test
  @DisplayName("Warns about a resolver that cannot say which types it answers for")
  void warnsAboutALambdaResolver(CapturedOutput output) {
    runner
        .withUserConfiguration(Resolvers.class)
        .run(
            context -> {
              assertThat(context).hasSingleBean(HkjOperationCustomizer.class);
              assertThat(output)
                  .containsOnlyOnce("cannot say which error types it answers")
                  .contains("The ErrorStatusResolver bean 'lambdaResolver'")
                  .doesNotContain("'typedResolver'")
                  .doesNotContain("ErrorStatusCodeStrategy bean");
            });
  }

  @Test
  @DisplayName("Describes the wire shapes only while the Jackson module writes them")
  void wireShapesFollowTheJacksonSwitch() {
    AnnotatedType nonEmptyList = new AnnotatedType(NonEmptyList.class);
    runner
        .withPropertyValues("hkj.json.custom-serializers-enabled=false")
        .run(
            context -> {
              HkjModelConverter converter = context.getBean(HkjModelConverter.class);
              assertThat(
                      converter.resolve(
                          nonEmptyList,
                          new ModelConverterContextImpl(List.of(converter)),
                          Collections.emptyIterator()))
                  .isNull();
            });
    runner.run(
        context -> {
          HkjModelConverter converter = context.getBean(HkjModelConverter.class);
          assertThat(
                  converter.resolve(
                      nonEmptyList,
                      new ModelConverterContextImpl(List.of(converter)),
                      Collections.emptyIterator()))
              .isNotNull();
        });
  }

  @Test
  @DisplayName("Warns about a custom strategy that cannot say what status it gives a type")
  void warnsAboutACustomStrategy(CapturedOutput output) {
    runner
        .withUserConfiguration(CustomStrategy.class)
        .run(
            context -> {
              assertThat(context).hasSingleBean(HkjOperationCustomizer.class);
              assertThat(output)
                  .containsOnlyOnce("The ErrorStatusCodeStrategy bean customStrategy cannot say");
            });
  }

  @Test
  @DisplayName("Reads a proxied resolver by the class it proxies")
  void readsThroughAProxy(CapturedOutput output) {
    runner
        .withUserConfiguration(ProxiedResolver.class)
        .run(
            context ->
                assertThat(output)
                    .contains("The ErrorStatusResolver bean 'proxiedLambda' cannot say"));
  }

  @Configuration(proxyBeanMethods = false)
  static class ProxiedResolver {

    @Bean
    ErrorStatusResolver proxiedLambda() {
      ProxyFactory proxy = new ProxyFactory(new PassingResolver());
      proxy.setProxyTargetClass(true);
      return (ErrorStatusResolver) proxy.getProxy();
    }
  }

  /** A resolver class that keeps the default resolveType, as a lambda does. */
  static class PassingResolver implements ErrorStatusResolver {
    @Override
    public OptionalInt resolve(Object error) {
      return OptionalInt.empty();
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class CustomStrategy {

    @Bean
    ErrorStatusCodeStrategy customStrategy() {
      return (error, defaultStatus) -> 418;
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class OwnBeans {
    static final HandlerAnswers BODIES = new HandlerAnswers(_ -> true, _ -> false);
    static final HkjOperationCustomizer CUSTOMIZER =
        new HkjOperationCustomizer(
            new HkjProperties(),
            new DefaultErrorStatusCodeStrategy(null),
            List.of(),
            SpecVersion.V31,
            BODIES);
    static final HkjModelConverter CONVERTER =
        new HkjModelConverter(new HkjProperties(), SpecVersion.V31);

    @Bean
    HkjOperationCustomizer ownCustomizer() {
      return CUSTOMIZER;
    }

    @Bean
    HkjModelConverter ownConverter() {
      return CONVERTER;
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class Resolvers {

    @Bean
    ErrorStatusResolver lambdaResolver() {
      return error -> OptionalInt.empty();
    }

    @Bean
    ErrorStatusResolver typedResolver() {
      return ErrorStatusResolver.forType(IllegalStateException.class, 409);
    }
  }
}
