// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.DispatcherType;
import jakarta.validation.ConstraintViolationException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.web.returnvalue.DefaultErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.EitherPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.higherkindedj.spring.web.returnvalue.RequestThreadFilter;
import org.higherkindedj.spring.web.returnvalue.VStreamPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ValidationPathReturnValueHandler;
import org.higherkindedj.spring.web.validation.BeanValidationExceptionResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.annotation.ModelMethodProcessor;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.handler.HandlerExceptionResolverComposite;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link HkjWebMvcAutoConfiguration}.
 *
 * <p>Uses Spring Boot's WebApplicationContextRunner to test web MVC auto-configuration behaviour
 * with different property combinations.
 */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("HkjWebMvcAutoConfiguration Tests")
class HkjWebMvcAutoConfigurationTest {

  private final WebApplicationContextRunner contextRunner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  DispatcherServletAutoConfiguration.class,
                  WebMvcAutoConfiguration.class,
                  JacksonAutoConfiguration.class,
                  HkjAutoConfiguration.class,
                  HkjWebMvcAutoConfiguration.class));

  @Nested
  @DisplayName("Beside other Spring MVC setup")
  class BesideOtherSetupTests {

    @Test
    @DisplayName("puts its handlers first in the adapter another WebMvcRegistrations bean supplies")
    void besideAnotherRegistrationsBean() {
      RequestMappingHandlerAdapter theirs = new RequestMappingHandlerAdapter();
      contextRunner
          .withBean(
              "theirRegistrations",
              WebMvcRegistrations.class,
              () ->
                  new WebMvcRegistrations() {
                    @Override
                    public RequestMappingHandlerAdapter getRequestMappingHandlerAdapter() {
                      return theirs;
                    }
                  })
          .run(
              context -> {
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                assertThat(adapter).isSameAs(theirs);
                assertThat(adapter.getReturnValueHandlers())
                    .first()
                    .isInstanceOf(EitherPathReturnValueHandler.class);
              });
    }

    @Test
    @DisplayName("puts its handlers first in the adapter @EnableWebMvc supplies")
    void besideEnableWebMvc() {
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class)
          .run(
              context -> {
                assertThat(context).doesNotHaveBean(WebMvcAutoConfiguration.class);
                assertThat(
                        context
                            .getBean(RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .first()
                    .isInstanceOf(EitherPathReturnValueHandler.class);
              });
    }

    @Test
    @DisplayName("leaves a second adapter, such as Spring Data REST's, alone")
    void leavesASecondAdapterAlone() {
      contextRunner
          .withBean("secondAdapter", RequestMappingHandlerAdapter.class)
          .run(
              context -> {
                assertThat(
                        context
                            .getBean("secondAdapter", RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .isNotEmpty()
                    .noneMatch(EitherPathReturnValueHandler.class::isInstance);
                assertThat(
                        context
                            .getBean(
                                "requestMappingHandlerAdapter", RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .first()
                    .isInstanceOf(EitherPathReturnValueHandler.class);
              });
    }

    @Test
    @DisplayName("lets a handler that an application's BeanPostProcessor puts in front stay there")
    void anApplicationsPostProcessorGoesInFront() {
      HandlerMethodReturnValueHandler theirs = new ModelMethodProcessor();
      contextRunner
          .withBean("theirsFirst", TheirsFirst.class, () -> new TheirsFirst(theirs))
          .run(
              context -> {
                List<HandlerMethodReturnValueHandler> handlers =
                    context.getBean(RequestMappingHandlerAdapter.class).getReturnValueHandlers();
                assertThat(handlers).first().isSameAs(theirs);
                assertThat(handlers).element(1).isInstanceOf(EitherPathReturnValueHandler.class);
              });
    }

    @ParameterizedTest(name = "hkj.web.either-path-enabled = {0}")
    @CsvSource({"true, false", "false, true"})
    @DisplayName("answers ahead of an application's own handler, until its property is false")
    void anApplicationsOwnHandlerAnswersOnceOursIsOff(String enabled, boolean theirsAnswers) {
      HandlerMethodReturnValueHandler theirs = new OwnEitherPathHandler();
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class)
          .withBean(
              "theirConfigurer",
              WebMvcConfigurer.class,
              () ->
                  new WebMvcConfigurer() {
                    @Override
                    public void addReturnValueHandlers(
                        List<HandlerMethodReturnValueHandler> handlers) {
                      handlers.add(theirs);
                    }
                  })
          .withPropertyValues("hkj.web.either-path-enabled=" + enabled)
          .run(
              context -> {
                MethodParameter eitherPath =
                    new MethodParameter(OwnEitherPathHandler.class.getMethod("eitherPath"), -1);
                assertThat(
                        context
                            .getBean(RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .filteredOn(handler -> handler.supportsReturnType(eitherPath))
                    .first()
                    .matches(handler -> (handler == theirs) == theirsAnswers);
              });
    }

    @Test
    @DisplayName("puts its handlers in an adapter another BeanPostProcessor asks for early")
    void adapterCreatedEarly() {
      contextRunner
          .withUserConfiguration(AsksForTheAdapterConfig.class)
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(RequestMappingHandlerAdapter.class)
                              .getReturnValueHandlers())
                      .first()
                      .isInstanceOf(EitherPathReturnValueHandler.class));
    }

    @ParameterizedTest
    @ValueSource(classes = {PriorityOrderedAsksConfig.class, FactoryAsksConfig.class})
    @DisplayName("warns when the adapter was created before the starter's post-processor")
    void warnsOfAnAdapterCreatedTooEarly(Class<?> configuration, CapturedOutput output) {
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class, configuration)
          .run(
              context -> {
                assertThat(
                        context
                            .getBean(RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .noneMatch(EitherPathReturnValueHandler.class::isInstance);
                assertThat(output.getAll())
                    .containsOnlyOnce("created before hkjReturnValueHandlers");
              });
    }

    @Test
    @DisplayName("does not warn when the adapter has the starter's handlers")
    void doesNotWarnOfAnAdapterWithHandlers(CapturedOutput output) {
      contextRunner.run(
          context -> {
            assertThat(context.getBean(RequestMappingHandlerAdapter.class).getReturnValueHandlers())
                .anyMatch(EitherPathReturnValueHandler.class::isInstance);
            assertThat(output.getAll()).doesNotContain("created before hkjReturnValueHandlers");
          });
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class, AsksForTheAdapterConfig.class)
          .run(
              context -> {
                assertThat(
                        context
                            .getBean(RequestMappingHandlerAdapter.class)
                            .getReturnValueHandlers())
                    .anyMatch(EitherPathReturnValueHandler.class::isInstance);
                assertThat(output.getAll()).doesNotContain("created before hkjReturnValueHandlers");
              });
    }

    @Test
    @DisplayName("does not warn when all the starter's handlers are disabled")
    void doesNotWarnWhenAllHandlersAreOff(CapturedOutput output) {
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class, PriorityOrderedAsksConfig.class)
          .withPropertyValues(
              "hkj.web.either-path-enabled=false",
              "hkj.web.maybe-path-enabled=false",
              "hkj.web.try-path-enabled=false",
              "hkj.web.validation-path-enabled=false",
              "hkj.web.either-or-both-path-enabled=false",
              "hkj.web.io-path-enabled=false",
              "hkj.web.completable-future-path-enabled=false",
              "hkj.web.vtask-path-enabled=false",
              "hkj.web.vstream-path-enabled=false",
              "hkj.web.free-path-enabled=false")
          .run(
              context -> {
                assertThat(context).hasNotFailed();
                assertThat(output.getAll()).doesNotContain("created before hkjReturnValueHandlers");
              });
    }

    @Test
    @DisplayName("leaves the adapter uncreated under lazy initialisation")
    void leavesTheAdapterUncreatedWhenLazy(CapturedOutput output) {
      contextRunner
          .withUserConfiguration(OwnWebMvcConfig.class)
          .withInitializer(
              context ->
                  context.addBeanFactoryPostProcessor(
                      new LazyInitializationBeanFactoryPostProcessor()))
          .run(
              context -> {
                assertThat(context).hasNotFailed();
                assertThat(
                        context
                            .getSourceApplicationContext()
                            .getBeanFactory()
                            .containsSingleton("requestMappingHandlerAdapter"))
                    .isFalse();
                assertThat(output.getAll()).doesNotContain("created before hkjReturnValueHandlers");
              });
    }

    @Test
    @DisplayName(
        "creates nothing early, so every BeanPostProcessor sees the beans its handlers need")
    void createsNothingEarly() {
      List<String> processed = new ArrayList<>();
      contextRunner
          .withBean("registry", MeterRegistry.class, SimpleMeterRegistry::new)
          .withBean(HkjMetricsService.class)
          .withBean(
              "recordEveryBean",
              BeanPostProcessor.class,
              () ->
                  new BeanPostProcessor() {
                    @Override
                    public Object postProcessAfterInitialization(Object bean, String name) {
                      processed.add(name);
                      return bean;
                    }
                  })
          .run(
              context ->
                  assertThat(
                          List.of(
                              HkjWebMvcAutoConfiguration.class,
                              HkjProperties.class,
                              JsonMapper.class,
                              MeterRegistry.class,
                              HkjMetricsService.class,
                              ErrorStatusCodeStrategy.class))
                      .flatExtracting(type -> List.of(context.getBeanNamesForType(type)))
                      .filteredOn(name -> !processed.contains(name))
                      .as("made before an application's BeanPostProcessor could see them")
                      .isEmpty());
    }
  }

  @Nested
  @DisplayName("The filter that says when the request's thread has left")
  class RequestThreadFilterTests {

    @Test
    @DisplayName("is registered outermost, for the request, async and error dispatches")
    void isRegisteredOutermost() {
      contextRunner.run(
          context -> {
            FilterRegistrationBean<?> registration =
                context.getBean("hkjRequestThreadFilter", FilterRegistrationBean.class);

            assertThat(registration.getFilter()).isInstanceOf(RequestThreadFilter.class);
            assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
            assertThat(registration.determineDispatcherTypes())
                .containsExactlyInAnyOrder(
                    DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
          });
    }

    @Test
    @DisplayName("steps aside for a bean of its name")
    void stepsAsideForABeanOfItsName() {
      contextRunner
          .withUserConfiguration(OwnRequestThreadFilterConfig.class)
          .run(
              context ->
                  assertThat(context.getBean("hkjRequestThreadFilter"))
                      .isSameAs(OwnRequestThreadFilterConfig.REGISTRATION));
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class OwnRequestThreadFilterConfig {

    static final FilterRegistrationBean<RequestThreadFilter> REGISTRATION =
        new FilterRegistrationBean<>(new RequestThreadFilter());

    @Bean
    FilterRegistrationBean<RequestThreadFilter> hkjRequestThreadFilter() {
      return REGISTRATION;
    }
  }

  @Nested
  @DisplayName("Return Value Handler Registration Tests")
  class HandlerRegistrationTests {

    @Test
    @DisplayName("Should register both handlers by default")
    void shouldRegisterBothHandlersByDefault() {
      contextRunner.run(
          context -> {
            assertThat(context).hasSingleBean(RequestMappingHandlerAdapter.class);

            RequestMappingHandlerAdapter adapter =
                context.getBean(RequestMappingHandlerAdapter.class);
            List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

            assertThat(handlers).isNotNull();

            // Verify both handlers are registered
            boolean hasEitherHandler =
                handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
            boolean hasValidatedHandler =
                handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

            assertThat(hasEitherHandler).isTrue();
            assertThat(hasValidatedHandler).isTrue();
          });
    }

    @Test
    @DisplayName("Should register only EitherPathReturnValueHandler when Validation is disabled")
    void shouldRegisterOnlyEitherHandlerWhenValidationDisabled() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either-path-enabled=true", "hkj.web.validation-path-enabled=false")
          .run(
              context -> {
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

                assertThat(handlers).isNotNull();

                boolean hasEitherHandler =
                    handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
                boolean hasValidatedHandler =
                    handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

                assertThat(hasEitherHandler).isTrue();
                assertThat(hasValidatedHandler).isFalse();
              });
    }

    @Test
    @DisplayName("Should register only ValidationPathReturnValueHandler when Either is disabled")
    void shouldRegisterOnlyValidatedHandlerWhenEitherDisabled() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either-path-enabled=false", "hkj.web.validation-path-enabled=true")
          .run(
              context -> {
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

                assertThat(handlers).isNotNull();

                boolean hasEitherHandler =
                    handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
                boolean hasValidatedHandler =
                    handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

                assertThat(hasEitherHandler).isFalse();
                assertThat(hasValidatedHandler).isTrue();
              });
    }

    @Test
    @DisplayName("Should register no custom handlers when both are disabled")
    void shouldRegisterNoHandlersWhenBothDisabled() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either-path-enabled=false", "hkj.web.validation-path-enabled=false")
          .run(
              context -> {
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

                assertThat(handlers).isNotNull();

                boolean hasEitherHandler =
                    handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
                boolean hasValidatedHandler =
                    handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

                assertThat(hasEitherHandler).isFalse();
                assertThat(hasValidatedHandler).isFalse();
              });
    }
  }

  @Nested
  @DisplayName("Handler Precedence Tests")
  class HandlerPrecedenceTests {

    @Test
    @DisplayName("Should register custom handlers before Spring's default handlers")
    void shouldRegisterCustomHandlersFirst() {
      contextRunner.run(
          context -> {
            RequestMappingHandlerAdapter adapter =
                context.getBean(RequestMappingHandlerAdapter.class);
            List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

            assertThat(handlers).isNotNull().isNotEmpty();

            // Find positions of our handlers
            int eitherHandlerIndex = -1;
            int validatedHandlerIndex = -1;

            for (int i = 0; i < handlers.size(); i++) {
              HandlerMethodReturnValueHandler handler = handlers.get(i);
              if (handler instanceof EitherPathReturnValueHandler) {
                eitherHandlerIndex = i;
              } else if (handler instanceof ValidationPathReturnValueHandler) {
                validatedHandlerIndex = i;
              }
            }

            // Both handlers should be found
            assertThat(eitherHandlerIndex).isGreaterThanOrEqualTo(0);
            assertThat(validatedHandlerIndex).isGreaterThanOrEqualTo(0);

            // Our handlers should be early in the list (within first 10 positions)
            // This ensures they have precedence over Spring's default handlers
            assertThat(eitherHandlerIndex).isLessThan(10);
            assertThat(validatedHandlerIndex).isLessThan(10);
          });
    }
  }

  @Nested
  @DisplayName("Configuration Property Integration Tests")
  class PropertyIntegrationTests {

    @Test
    @DisplayName("Should pass default-error-status to EitherPathReturnValueHandler")
    void shouldPassDefaultErrorStatusToHandler() {
      contextRunner
          .withPropertyValues("hkj.web.default-error-status=500")
          .run(
              context -> {
                // Verify properties are loaded
                HkjProperties properties = context.getBean(HkjProperties.class);
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(500);

                // Verify handler is registered (actual status checking would require
                // reflection or integration tests)
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

                boolean hasEitherHandler =
                    handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);

                assertThat(hasEitherHandler).isTrue();
              });
    }

    @Test
    @DisplayName("Should bind nested hkj.web.either.default-error-status (issue #490)")
    void shouldBindNestedEitherDefaultErrorStatus() {
      contextRunner
          .withPropertyValues("hkj.web.either.default-error-status=500")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                // Nested accessor returns the configured value
                assertThat(properties.getWeb().getEither().getDefaultErrorStatus()).isEqualTo(500);

                // Legacy flat accessor resolves to the same value
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(500);
              });
    }

    @Test
    @DisplayName("Legacy flat path should still bind and be visible on nested accessor")
    void legacyFlatPathShouldBindToNestedAccessor() {
      contextRunner
          .withPropertyValues("hkj.web.default-error-status=422")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                // Legacy flat path still works
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(422);

                // And is visible through the nested accessor since both share the same field
                assertThat(properties.getWeb().getEither().getDefaultErrorStatus()).isEqualTo(422);
              });
    }

    @Test
    @DisplayName("validation-field-error-status defaults to 422 Unprocessable Content")
    void fieldErrorStatusDefaultsTo422() {
      contextRunner.run(
          context -> {
            HkjProperties properties = context.getBean(HkjProperties.class);
            assertThat(properties.getWeb().getValidationFieldErrorStatus()).isEqualTo(422);

            RequestMappingHandlerAdapter adapter =
                context.getBean(RequestMappingHandlerAdapter.class);
            boolean hasValidatedHandler =
                adapter.getReturnValueHandlers().stream()
                    .anyMatch(h -> h instanceof ValidationPathReturnValueHandler);
            assertThat(hasValidatedHandler).isTrue();
          });
    }

    @Test
    @DisplayName("hkj.web.validation-field-error-status binds an override")
    void fieldErrorStatusBindsOverride() {
      contextRunner
          .withPropertyValues("hkj.web.validation-field-error-status=400")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);
                assertThat(properties.getWeb().getValidationFieldErrorStatus()).isEqualTo(400);

                // The generic invalid status is independent of the FieldError knob
                assertThat(properties.getWeb().getValidationInvalidStatus()).isEqualTo(400);
              });
    }

    @Test
    @DisplayName("validation-field-error-status and validation-invalid-status bind independently")
    void fieldErrorAndValidationInvalidStatusesBindIndependently() {
      contextRunner
          .withPropertyValues(
              "hkj.web.validation-invalid-status=422", "hkj.web.validation-field-error-status=400")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);
                assertThat(properties.getWeb().getValidationInvalidStatus()).isEqualTo(422);
                assertThat(properties.getWeb().getValidationFieldErrorStatus()).isEqualTo(400);
              });
    }

    @Test
    @DisplayName("Should load error status mappings")
    void shouldLoadErrorStatusMappings() {
      contextRunner
          .withPropertyValues(
              "hkj.web.error-status-mappings.UserNotFoundError=404",
              "hkj.web.error-status-mappings.ValidationError=400",
              "hkj.web.error-status-mappings.AuthorizationError=403")
          .run(
              context -> {
                HkjProperties properties = context.getBean(HkjProperties.class);

                assertThat(properties.getWeb().getErrorStatusMappings())
                    .hasSize(3)
                    .containsEntry("UserNotFoundError", 404)
                    .containsEntry("ValidationError", 400)
                    .containsEntry("AuthorizationError", 403);
              });
    }
  }

  @Nested
  @DisplayName("Web Application Context Tests")
  class WebApplicationContextTests {

    @Test
    @DisplayName("Should only activate in servlet web application")
    void shouldOnlyActivateInServletWebApp() {
      contextRunner.run(
          context -> {
            // Should have RequestMappingHandlerAdapter in servlet web context
            assertThat(context).hasSingleBean(RequestMappingHandlerAdapter.class);
          });
    }
  }

  @Nested
  @DisplayName("Complete Configuration Tests")
  class CompleteConfigurationTests {

    @Test
    @DisplayName("Should work with complete web configuration")
    void shouldWorkWithCompleteWebConfiguration() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either-path-enabled=true",
              "hkj.web.validation-path-enabled=true",
              "hkj.web.default-error-status=400",
              "hkj.web.completable-future-path-enabled=true",
              "hkj.web.error-status-mappings.UserNotFoundError=404",
              "hkj.web.error-status-mappings.ValidationError=400",
              "hkj.web.error-status-mappings.AuthorizationError=403",
              "hkj.web.error-status-mappings.AuthenticationError=401")
          .run(
              context -> {
                // Verify properties
                HkjProperties properties = context.getBean(HkjProperties.class);
                assertThat(properties.getWeb().isEitherPathEnabled()).isTrue();
                assertThat(properties.getWeb().isValidationPathEnabled()).isTrue();
                assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(400);
                assertThat(properties.getWeb().getErrorStatusMappings()).hasSize(4);

                // Verify handlers are registered
                RequestMappingHandlerAdapter adapter =
                    context.getBean(RequestMappingHandlerAdapter.class);
                List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

                boolean hasEitherHandler =
                    handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
                boolean hasValidatedHandler =
                    handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

                assertThat(hasEitherHandler).isTrue();
                assertThat(hasValidatedHandler).isTrue();
              });
    }

    @Test
    @DisplayName("Should work with minimal configuration (all defaults)")
    void shouldWorkWithMinimalConfiguration() {
      contextRunner.run(
          context -> {
            // Verify beans exist
            assertThat(context).hasSingleBean(HkjProperties.class);
            assertThat(context).hasSingleBean(RequestMappingHandlerAdapter.class);

            // Verify default properties
            HkjProperties properties = context.getBean(HkjProperties.class);
            assertThat(properties.getWeb().isEitherPathEnabled()).isTrue();
            assertThat(properties.getWeb().isValidationPathEnabled()).isTrue();
            assertThat(properties.getWeb().getDefaultErrorStatus()).isEqualTo(400);

            // Verify handlers are registered with defaults
            RequestMappingHandlerAdapter adapter =
                context.getBean(RequestMappingHandlerAdapter.class);
            List<HandlerMethodReturnValueHandler> handlers = adapter.getReturnValueHandlers();

            boolean hasEitherHandler =
                handlers.stream().anyMatch(h -> h instanceof EitherPathReturnValueHandler);
            boolean hasValidatedHandler =
                handlers.stream().anyMatch(h -> h instanceof ValidationPathReturnValueHandler);

            assertThat(hasEitherHandler).isTrue();
            assertThat(hasValidatedHandler).isTrue();
          });
    }
  }

  @Nested
  @DisplayName("ErrorStatusCodeStrategy bean wiring")
  class ErrorStatusCodeStrategyBeanTests {

    @Test
    @DisplayName("Default DefaultErrorStatusCodeStrategy is registered when no user bean exists")
    void defaultStrategyRegistered() {
      contextRunner.run(
          context -> {
            assertThat(context).hasSingleBean(ErrorStatusCodeStrategy.class);
            assertThat(context.getBean(ErrorStatusCodeStrategy.class))
                .isInstanceOf(DefaultErrorStatusCodeStrategy.class);
          });
    }

    @Test
    @DisplayName("Default strategy is seeded from hkj.web.error-status-mappings")
    void defaultStrategySeededFromProperties() {
      contextRunner
          .withPropertyValues(
              "hkj.web.error-status-mappings.MfaAlreadyEnrolledError=409",
              "hkj.web.error-status-mappings.MfaThrottledError=429")
          .run(
              context -> {
                DefaultErrorStatusCodeStrategy strategy =
                    context.getBean(DefaultErrorStatusCodeStrategy.class);
                assertThat(strategy.mappings())
                    .containsEntry("MfaAlreadyEnrolledError", 409)
                    .containsEntry("MfaThrottledError", 429);
              });
    }

    @Test
    @DisplayName("User-supplied ErrorStatusCodeStrategy bean replaces the default")
    void userStrategyReplacesDefault() {
      contextRunner
          .withUserConfiguration(CustomStrategyConfig.class)
          .run(
              context -> {
                assertThat(context).hasSingleBean(ErrorStatusCodeStrategy.class);
                ErrorStatusCodeStrategy strategy = context.getBean(ErrorStatusCodeStrategy.class);
                assertThat(strategy).isNotInstanceOf(DefaultErrorStatusCodeStrategy.class);
                assertThat(strategy.statusCodeFor(new Object(), 400)).isEqualTo(418);
              });
    }
  }

  @Nested
  @DisplayName("ErrorStatusResolver beans")
  class ErrorStatusResolverBeanTests {

    @Test
    @DisplayName("Resolver beans answer in @Order before the default strategy")
    void resolversAnswerInOrderBeforeTheDefault() {
      contextRunner
          .withUserConfiguration(ResolverConfig.class)
          .withPropertyValues("hkj.web.error-status-mappings.MissingError=410")
          .run(
              context -> {
                assertThat(statusWritten(context, new MissingError("x"))).isEqualTo(404);
                assertThat(statusWritten(context, new ThrottledError(90))).isEqualTo(503);
                assertThat(statusWritten(context, new ThrottledError(30))).isEqualTo(429);
              });
    }

    @Test
    @DisplayName("An error no resolver answers falls through to the mapping table")
    void unansweredErrorReachesTheMappingTable() {
      contextRunner
          .withUserConfiguration(ResolverConfig.class)
          .withPropertyValues("hkj.web.error-status-mappings.OtherError=422")
          .run(context -> assertThat(statusWritten(context, new OtherError())).isEqualTo(422));
    }

    @Test
    @DisplayName("Resolver beans answer before a custom strategy too")
    void resolversAnswerBeforeACustomStrategy() {
      contextRunner
          .withUserConfiguration(ResolverConfig.class, CustomStrategyConfig.class)
          .run(
              context -> {
                assertThat(statusWritten(context, new MissingError("x"))).isEqualTo(404);
                assertThat(statusWritten(context, new OtherError())).isEqualTo(418);
              });
    }

    @Test
    @DisplayName("Resolver beans reach the EitherOrBothPath handler too")
    void resolversReachTheEitherOrBothHandler() {
      contextRunner
          .withUserConfiguration(ResolverConfig.class)
          .run(
              context ->
                  assertThat(eitherOrBothStatusWritten(context, new MissingError("x")))
                      .isEqualTo(404));
    }

    @Test
    @DisplayName("hkj.web.warnings-header-max-bytes reaches the EitherOrBothPath handler")
    void warningsLimitReachesTheEitherOrBothHandler() {
      contextRunner
          .withPropertyValues("hkj.web.warnings-header-max-bytes=5")
          .run(
              context ->
                  assertThat(
                          written(
                                  context,
                                  EitherOrBothPathReturnValueHandler.class,
                                  EitherOrBoth.both("abcd", 7))
                              .getHeader("X-Hkj-Warnings-Omitted"))
                      .isEqualTo("1"));
    }

    @Test
    @DisplayName("A status the Left declares for itself wins over every resolver")
    void declaredStatusWinsOverResolvers() {
      contextRunner
          .withUserConfiguration(ResolverConfig.class)
          .run(context -> assertThat(statusWritten(context, new GoneError())).isEqualTo(410));
    }
  }

  /** Writes {@code Left(error)} through the registered Either handler and returns its status. */
  private static int statusWritten(ApplicationContext context, Object error) throws Exception {
    return written(context, EitherPathReturnValueHandler.class, Path.left(error)).getStatus();
  }

  /**
   * Writes {@code Left(error)} through the registered EitherOrBoth handler and returns its status.
   */
  private static int eitherOrBothStatusWritten(ApplicationContext context, Object error)
      throws Exception {
    return written(context, EitherOrBothPathReturnValueHandler.class, EitherOrBoth.left(error))
        .getStatus();
  }

  /** Returns the resolvers Spring MVC consults for an exception, in order. */
  private static List<HandlerExceptionResolver> exceptionResolvers(ApplicationContext context) {
    return ((HandlerExceptionResolverComposite)
            context.getBean("handlerExceptionResolver", HandlerExceptionResolver.class))
        .getExceptionResolvers();
  }

  /** Writes {@code returnValue} through the registered handler of type {@code handlerType}. */
  private static MockHttpServletResponse written(
      ApplicationContext context,
      Class<? extends HandlerMethodReturnValueHandler> handlerType,
      Object returnValue)
      throws Exception {
    HandlerMethodReturnValueHandler handler =
        context.getBean(RequestMappingHandlerAdapter.class).getReturnValueHandlers().stream()
            .filter(handlerType::isInstance)
            .findFirst()
            .orElseThrow();
    MockHttpServletResponse response = new MockHttpServletResponse();
    handler.handleReturnValue(
        returnValue,
        new MethodParameter(Endpoints.class.getMethod("left"), -1),
        new ModelAndViewContainer(),
        new ServletWebRequest(new MockHttpServletRequest(), response));
    return response;
  }

  record MissingError(String id) {}

  record ThrottledError(int retryAfterSeconds) {}

  record OtherError() {}

  @Nested
  @DisplayName("Configured status checks")
  class ConfiguredStatusTests {

    @ParameterizedTest(name = "{0} = {1}")
    @CsvSource({
      "hkj.web.either.default-error-status, 4000",
      "hkj.web.maybe-nothing-status, 4000",
      "hkj.web.try-failure-status, 4000",
      "hkj.web.validation-invalid-status, 4000",
      "hkj.web.validation-field-error-status, 4000",
      "hkj.web.io-failure-status, 4000",
      "hkj.web.async-failure-status, 4000",
      "hkj.web.vtask-failure-status, 4000",
      "hkj.web.vstream-failure-status, 4000",
      "hkj.web.free-path-failure-status, 4000"
    })
    @DisplayName("fails the context when a property's status is outside 100 to 999, naming the key")
    void failsOnAPropertyStatusOutsideTheRange(String key, int status) {
      contextRunner
          .withPropertyValues(key + "=" + status)
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .hasMessage(
                          key
                              + " is "
                              + status
                              + ", but a status code is a three-digit number from 100 to 999"));
    }

    @Test
    @DisplayName("the legacy flat default-error-status is checked too, under the preferred key")
    void checksTheLegacyFlatAliasUnderThePreferredKey() {
      contextRunner
          .withPropertyValues("hkj.web.default-error-status=4000")
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .hasMessage(
                          "hkj.web.either.default-error-status is 4000, but a status code is a"
                              + " three-digit number from 100 to 999"));
    }

    @Test
    @DisplayName("a mapping entry outside 100 to 999 fails the context, naming the entry")
    void failsOnAMappingEntryOutsideTheRange() {
      contextRunner
          .withPropertyValues("hkj.web.error-status-mappings.CardDeclined=4220")
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .hasMessage(
                          "hkj.web.error-status-mappings.CardDeclined is 4220, but a status code"
                              + " is a three-digit number from 100 to 999"));
    }

    @ParameterizedTest(name = "{0} = {1}")
    @CsvSource({
      "hkj.web.try-failure-status, 4000",
      "hkj.web.error-status-mappings.CardDeclined, 4220",
      "hkj.web.either.error-view, ' '"
    })
    @DisplayName("fails the context at startup under lazy initialisation too, naming the key")
    void failsAtStartUpWhenLazy(String key, String value) {
      contextRunner
          .withInitializer(
              context ->
                  context.addBeanFactoryPostProcessor(
                      new LazyInitializationBeanFactoryPostProcessor()))
          .withPropertyValues(key + "=" + value)
          .run(context -> assertThat(context).getFailure().hasStackTraceContaining(key + " is "));
    }

    @Test
    @DisplayName("fails the context at startup under lazy initialisation with no JsonMapper")
    void failsAtStartUpWhenLazyWithNoJsonMapper() {
      // Without Bean Validation, whose bridge would ask for the JsonMapper at startup itself
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  DispatcherServletAutoConfiguration.class,
                  WebMvcAutoConfiguration.class,
                  HkjAutoConfiguration.class,
                  HkjWebMvcAutoConfiguration.class))
          .withClassLoader(new FilteredClassLoader(ConstraintViolationException.class))
          .withInitializer(
              context ->
                  context.addBeanFactoryPostProcessor(
                      new LazyInitializationBeanFactoryPostProcessor()))
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .isInstanceOf(NoSuchBeanDefinitionException.class)
                      .hasMessageContaining(JsonMapper.class.getName()));
    }

    @Test
    @DisplayName("the ends of the range start cleanly")
    void endsOfTheRangeStartCleanly() {
      contextRunner
          .withPropertyValues(
              "hkj.web.either.default-error-status=100",
              "hkj.web.try-failure-status=999",
              "hkj.web.error-status-mappings.CardDeclined=999")
          .run(context -> assertThat(context).hasNotFailed());
    }
  }

  @Nested
  @DisplayName("Open streams as the application closes")
  class OpenStreamsTests {

    @Test
    @DisplayName("Ends an open stream when the application context closes")
    void endsAnOpenStream() {
      contextRunner.run(
          context -> {
            AtomicBoolean finalised = openStream(context);

            context.close();

            await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
          });
    }

    @Test
    @DisplayName("Leaves it open when a child context closes")
    void leavesItOpenWhenAChildContextCloses() {
      contextRunner.run(
          context -> {
            AtomicBoolean finalised = openStream(context);
            GenericApplicationContext child = new GenericApplicationContext(context);
            child.refresh();

            child.close();

            await().during(Duration.ofMillis(100)).untilFalse(finalised);
          });
    }

    @Test
    @DisplayName("Leaves it open when hkj.virtual-threads.end-streams-on-shutdown is false")
    void leavesItOpenWhenTurnedOff() {
      contextRunner
          .withPropertyValues("hkj.virtual-threads.end-streams-on-shutdown=false")
          .run(
              context -> {
                AtomicBoolean finalised = openStream(context);

                context.close();

                await().during(Duration.ofMillis(100)).untilFalse(finalised);
              });
    }

    /** Opens a stream that waits for ever, and gives what its finaliser sets. */
    private static AtomicBoolean openStream(ApplicationContext context) throws Exception {
      CountDownLatch waiting = new CountDownLatch(1);
      AtomicBoolean finalised = new AtomicBoolean();
      VStreamPath<Integer> stream =
          Path.vstream(
              VStream.of(1)
                  .onFinalize(VTask.exec(() -> finalised.set(true)))
                  .mapTask(
                      n ->
                          VTask.of(
                              () -> {
                                waiting.countDown();
                                new CountDownLatch(1).await();
                                return n;
                              })));
      MockHttpServletRequest request = new MockHttpServletRequest();
      request.setAsyncSupported(true);
      MockHttpServletResponse response = new MockHttpServletResponse();
      ServletWebRequest webRequest = new ServletWebRequest(request, response);
      WebAsyncUtils.getAsyncManager(webRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(request, response));
      MethodParameter returnType =
          new MethodParameter(OpenStreamsTests.class.getDeclaredMethod("numbers"), -1);

      context.getBean(RequestMappingHandlerAdapter.class).getReturnValueHandlers().stream()
          .filter(VStreamPathReturnValueHandler.class::isInstance)
          .findFirst()
          .orElseThrow()
          .handleReturnValue(stream, returnType, new ModelAndViewContainer(), webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();
      return finalised;
    }

    @SuppressWarnings("unused")
    private static VStreamPath<Integer> numbers() {
      throw new UnsupportedOperationException("read for its return type, never called");
    }
  }

  @Nested
  @DisplayName("Bean validation bridge")
  class BeanValidationBridgeTests {

    @Test
    @DisplayName("is registered when Jakarta Bean Validation is on the classpath")
    void registeredByDefault() {
      contextRunner.run(context -> assertThat(context).hasBean("hkjBeanValidationBridge"));
    }

    @Test
    @DisplayName("joins no resolver list when hkj.web.bean-validation-bridge-enabled is false")
    void turnedOff() {
      contextRunner
          .withPropertyValues("hkj.web.bean-validation-bridge-enabled=false")
          .run(
              context ->
                  assertThat(exceptionResolvers(context))
                      .noneMatch(BeanValidationExceptionResolver.class::isInstance));
    }

    @Test
    @DisplayName("joins no resolver list when the flag is turned off on the properties in code")
    void turnedOffInCode() {
      contextRunner
          .withBean(
              "turnOffTheBridge",
              BeanPostProcessor.class,
              () ->
                  new BeanPostProcessor() {
                    @Override
                    public Object postProcessAfterInitialization(Object bean, String name) {
                      if (bean instanceof HkjProperties properties) {
                        properties.getWeb().setBeanValidationBridgeEnabled(false);
                      }
                      return bean;
                    }
                  })
          .run(
              context ->
                  assertThat(exceptionResolvers(context))
                      .noneMatch(BeanValidationExceptionResolver.class::isInstance));
    }

    @Test
    @DisplayName("is not registered without Jakarta Bean Validation")
    void withoutJakartaValidation() {
      contextRunner
          .withClassLoader(new FilteredClassLoader(ConstraintViolationException.class))
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .hasBean("hkjReturnValueHandlers")
                      .doesNotHaveBean("hkjBeanValidationBridge"));
    }

    @Test
    @DisplayName("goes after @ExceptionHandler methods and before Spring's defaults")
    void placedBeforeSpringDefaults() {
      contextRunner.run(
          context -> {
            List<HandlerExceptionResolver> resolvers = exceptionResolvers(context);
            assertThat(resolvers)
                .extracting(resolver -> (Object) resolver.getClass())
                .containsExactly(
                    ExceptionHandlerExceptionResolver.class,
                    BeanValidationExceptionResolver.class,
                    ResponseStatusExceptionResolver.class,
                    DefaultHandlerExceptionResolver.class);
          });
    }

    @Test
    @DisplayName("goes last when the application has replaced Spring's defaults")
    void lastWithoutSpringDefaults() {
      HandlerExceptionResolver own = (request, response, handler, ex) -> null;
      List<HandlerExceptionResolver> resolvers = List.of(own, own);

      assertThat(
              HkjWebMvcAutoConfiguration.BeanValidationBridgeConfiguration.beforeSpringDefaults(
                  resolvers))
          .isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("Error view")
  class ErrorViewTests {

    @Test
    @DisplayName("a blank hkj.web.either.error-view fails the context")
    void blankErrorView() {
      contextRunner
          .withPropertyValues("hkj.web.either.error-view= ")
          .run(
              context ->
                  assertThat(context)
                      .getFailure()
                      .rootCause()
                      .hasMessage("hkj.web.either.error-view is blank, but it must name a view"));
    }

    @Test
    @DisplayName("defaults to error, Spring Boot's error view")
    void defaultErrorView() {
      contextRunner.run(
          context ->
              assertThat(context.getBean(HkjProperties.class).getWeb().getEither().getErrorView())
                  .isEqualTo("error"));
    }
  }

  @ErrorStatus(410)
  record GoneError() {}

  /** Supplies a method for the handler's return-type parameter. */
  @RestController
  static class Endpoints {
    public EitherPath<Object, String> left() {
      return Path.left("unused");
    }
  }

  @Configuration
  @EnableWebMvc
  static class OwnWebMvcConfig {}

  /** An application's own answer for an {@link EitherPath}. */
  static class OwnEitherPathHandler implements HandlerMethodReturnValueHandler {
    public EitherPath<String, String> eitherPath() {
      return Path.right("order");
    }

    @Override
    public boolean supportsReturnType(MethodParameter returnType) {
      return EitherPath.class.isAssignableFrom(returnType.getParameterType());
    }

    @Override
    public void handleReturnValue(
        Object value, MethodParameter type, ModelAndViewContainer model, NativeWebRequest request) {
      throw new UnsupportedOperationException("only asked which types it supports");
    }
  }

  /** Puts a handler in front, as early as an application's post-processor usually can. */
  record TheirsFirst(HandlerMethodReturnValueHandler theirs)
      implements BeanPostProcessor, PriorityOrdered {
    @Override
    public int getOrder() {
      return 0;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
      if (bean instanceof RequestMappingHandlerAdapter adapter) {
        List<HandlerMethodReturnValueHandler> handlers =
            new ArrayList<>(adapter.getReturnValueHandlers());
        handlers.addFirst(theirs);
        adapter.setReturnValueHandlers(handlers);
      }
      return bean;
    }
  }

  @Configuration
  static class AsksForTheAdapterConfig {
    @Bean
    static BeanPostProcessor asksForTheAdapter(RequestMappingHandlerAdapter adapter) {
      return new BeanPostProcessor() {};
    }
  }

  @Configuration
  static class PriorityOrderedAsksConfig {
    @Bean
    static PriorityOrderedAsks priorityOrderedAsks(RequestMappingHandlerAdapter adapter) {
      return new PriorityOrderedAsks();
    }
  }

  static class PriorityOrderedAsks implements BeanPostProcessor, PriorityOrdered {
    @Override
    public int getOrder() {
      return 0;
    }
  }

  @Configuration
  static class FactoryAsksConfig {
    @Bean
    static BeanFactoryPostProcessor factoryAsks() {
      return factory -> factory.getBean("requestMappingHandlerAdapter");
    }
  }

  @Configuration
  static class ResolverConfig {
    // Declared before the @Order(1) bean, so registration order alone would put it first
    @Bean
    @Order(2)
    ErrorStatusResolver laterRuleForMissing() {
      return error -> error instanceof MissingError ? OptionalInt.of(409) : OptionalInt.empty();
    }

    @Bean
    @Order(1)
    ErrorStatusResolver missing() {
      return ErrorStatusResolver.forType(MissingError.class, 404);
    }

    @Bean
    ErrorStatusResolver goneAsConflict() {
      return ErrorStatusResolver.forType(GoneError.class, 409);
    }

    @Bean
    ErrorStatusResolver throttling() {
      return ErrorStatusResolver.forType(
          ThrottledError.class, t -> t.retryAfterSeconds() > 60 ? 503 : 429);
    }
  }

  @Configuration
  static class CustomStrategyConfig {
    @Bean
    ErrorStatusCodeStrategy errorStatusCodeStrategy() {
      return (error, defaultStatus) -> 418;
    }
  }
}
