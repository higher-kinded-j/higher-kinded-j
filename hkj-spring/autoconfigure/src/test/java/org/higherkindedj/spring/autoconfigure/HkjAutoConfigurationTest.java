// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link HkjAutoConfiguration}.
 *
 * <p>Uses Spring Boot's ApplicationContextRunner to test auto-configuration behaviour with
 * different property combinations.
 */
@DisplayName("HkjAutoConfiguration Tests")
class HkjAutoConfigurationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  HkjAutoConfiguration.class,
                  HkjJacksonAutoConfiguration.class,
                  JacksonAutoConfiguration.class));

  @Nested
  @DisplayName("Properties Loading Tests")
  class PropertiesLoadingTests {

    @Test
    @DisplayName("Should load default properties when no configuration provided")
    void shouldLoadDefaultProperties() {
      contextRunner.run(
          context -> {
            assertThat(context).hasSingleBean(HkjProperties.class);

            HkjProperties properties = context.getBean(HkjProperties.class);

            // Verify web defaults (using new Path API property names)
            assertThat(properties.getWeb().isEitherPathEnabled()).isTrue();
            assertThat(properties.getWeb().isValidationPathEnabled()).isTrue();
            assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(400);

            // Verify JSON defaults
            assertThat(properties.getJson().isCustomSerializersEnabled()).isTrue();

            // Verify async defaults
            assertThat(properties.getAsync().getDefaultTimeoutMs()).isEqualTo(30000);

            // Verify effect-boundary defaults
            assertThat(properties.getEffectBoundary().isEnabled()).isTrue();
          });
    }

    @Test
    @DisplayName("Should load custom web properties")
    void shouldLoadCustomWebProperties() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either-path-enabled=false",
              "hkj.web.validation-path-enabled=false",
              "hkj.web.default-error-status=500",
              "hkj.web.error-status-mappings.UserNotFoundError=404",
              "hkj.web.error-status-mappings.ValidationError=400")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                assertThat(properties.getWeb().isEitherPathEnabled()).isFalse();
                assertThat(properties.getWeb().isValidationPathEnabled()).isFalse();
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(500);
                assertThat(properties.getWeb().getErrorStatusMappings())
                    .containsEntry("UserNotFoundError", 404)
                    .containsEntry("ValidationError", 400);
              });
    }

    @Test
    @DisplayName("Should load custom JSON properties")
    void shouldLoadCustomJsonProperties() {
      contextRunner
          .withPropertyValues("hkj.json.custom-serializers-enabled=false")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                assertThat(properties.getJson().isCustomSerializersEnabled()).isFalse();
              });
    }

    @Test
    @DisplayName("Should load custom async properties")
    void shouldLoadCustomAsyncProperties() {
      contextRunner
          .withPropertyValues("hkj.async.default-timeout-ms=60000")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                assertThat(properties.getAsync().getDefaultTimeoutMs()).isEqualTo(60000);
              });
    }

    @Test
    @DisplayName("Should load custom effect-boundary properties")
    void shouldLoadCustomEffectBoundaryProperties() {
      contextRunner
          .withPropertyValues("hkj.effect-boundary.enabled=false")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                assertThat(properties.getEffectBoundary().isEnabled()).isFalse();
              });
    }
  }

  @Nested
  @DisplayName("Bean Registration Tests")
  class BeanRegistrationTests {

    @Test
    @DisplayName("Should register HkjProperties bean")
    void shouldRegisterHkjPropertiesBean() {
      contextRunner.run(
          context -> {
            assertThat(context).hasSingleBean(HkjProperties.class);
          });
    }

    @Test
    @DisplayName("Should register JsonMapper when custom serialisers enabled")
    void shouldRegisterJsonMapperWithModule() {
      contextRunner
          .withPropertyValues("hkj.json.custom-serializers-enabled=true")
          .run(
              context -> {
                assertThat(context).hasSingleBean(JsonMapper.class);
              });
    }

    @Test
    @DisplayName("Should still have JsonMapper when custom serialisers disabled")
    void shouldHaveJsonMapperWhenDisabled() {
      contextRunner
          .withPropertyValues("hkj.json.custom-serializers-enabled=false")
          .run(
              context -> {
                // JsonMapper should still exist from JacksonAutoConfiguration
                assertThat(context).hasSingleBean(JsonMapper.class);
              });
    }
  }

  @Nested
  @DisplayName("Unit in a body")
  class UnitInABodyTests {

    record Outcome(String id, Either<String, Unit> result) {}

    @ParameterizedTest(name = "spring.jackson.use-jackson2-defaults={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("writes a nested Unit as null whatever spring.jackson.use-jackson2-defaults says")
    void writesNestedUnitAsNull(boolean useJackson2Defaults) {
      contextRunner
          .withPropertyValues("spring.jackson.use-jackson2-defaults=" + useJackson2Defaults)
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(JsonMapper.class)
                              .writeValueAsString(new Outcome("a1", Either.right(Unit.INSTANCE))))
                      .isEqualTo("{\"id\":\"a1\",\"result\":{\"isRight\":true,\"right\":null}}"));
    }
  }

  @Nested
  @DisplayName("Complete Configuration Tests")
  class CompleteConfigurationTests {

    @Test
    @DisplayName("Should load all properties from complete configuration")
    void shouldLoadCompleteConfiguration() {
      contextRunner
          .withPropertyValues(
              // Web (using new Path API property names)
              "hkj.web.either-path-enabled=true",
              "hkj.web.validation-path-enabled=true",
              "hkj.web.default-error-status=400",
              "hkj.web.error-status-mappings.UserNotFoundError=404",
              "hkj.web.error-status-mappings.ValidationError=400",
              "hkj.web.error-status-mappings.AuthorizationError=403",

              // JSON
              "hkj.json.custom-serializers-enabled=true",

              // Async
              "hkj.async.default-timeout-ms=30000")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                // Verify all properties are loaded correctly
                assertThat(properties.getWeb().isEitherPathEnabled()).isTrue();
                assertThat(properties.getWeb().isValidationPathEnabled()).isTrue();
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(400);
                assertThat(properties.getWeb().getErrorStatusMappings())
                    .hasSize(3)
                    .containsEntry("UserNotFoundError", 404);

                assertThat(properties.getJson().isCustomSerializersEnabled()).isTrue();

                assertThat(properties.getAsync().getDefaultTimeoutMs()).isEqualTo(30000);
              });
    }
  }

  @Nested
  @DisplayName("What forks carry")
  class PropagationTests {

    @Test
    @DisplayName("registers the MDC and Spring Security's context by default")
    void registersBoth() {
      contextRunner.run(
          context ->
              assertThat(context).hasBean("hkjMdcInForks").hasBean("hkjSecurityContextInForks"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"hkj.propagation.mdc", "hkj.propagation.security-context"})
    @DisplayName("a property turns each registration off")
    void aPropertyTurnsEachOff(String property) {
      contextRunner
          .withPropertyValues(property + "=false")
          .run(
              context -> {
                HkjProperties.Propagation propagation =
                    context.getBean(HkjProperties.class).getPropagation();
                boolean mdc = !property.endsWith("mdc");
                assertThat(propagation.isMdc()).isEqualTo(mdc);
                assertThat(propagation.isSecurityContext()).isEqualTo(!mdc);
                assertThat(context.containsBean("hkjMdcInForks")).isEqualTo(mdc);
                assertThat(context.containsBean("hkjSecurityContextInForks")).isEqualTo(!mdc);
              });
    }

    @Test
    @DisplayName("starts without SLF4J, and registers no MDC")
    void startsWithoutSlf4j() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(MDC.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .doesNotHaveBean("hkjMdcInForks")
                      .hasBean("hkjSecurityContextInForks"));
    }

    @Test
    @DisplayName("starts without Spring Security, and registers no security context")
    void startsWithoutSpringSecurity() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(SecurityContextHolder.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .hasBean("hkjMdcInForks")
                      .doesNotHaveBean("hkjSecurityContextInForks"));
    }
  }
}
