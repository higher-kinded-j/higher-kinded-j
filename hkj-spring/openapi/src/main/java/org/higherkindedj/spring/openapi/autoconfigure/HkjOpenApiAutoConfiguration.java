// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.autoconfigure;

import io.swagger.v3.oas.models.SpecVersion;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.higherkindedj.spring.autoconfigure.HkjWebMvcAutoConfiguration;
import org.higherkindedj.spring.openapi.HkjModelConverter;
import org.higherkindedj.spring.openapi.HkjOperationCustomizer;
import org.higherkindedj.spring.openapi.HkjOperationCustomizer.HandlerAnswers;
import org.higherkindedj.spring.web.returnvalue.BodyWritingHandler;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springdoc.core.customizers.GlobalOperationComponentsCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.util.ClassUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.handler.HandlerExceptionResolverComposite;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

/**
 * Auto-configuration that teaches springdoc-openapi what the Effect Path return-value handlers
 * write.
 *
 * <p>Active in a servlet web application when springdoc-openapi and the Higher-Kinded-J web
 * integration are both present, unless {@code hkj.openapi.enabled} is {@code false}. It contributes
 * two beans, each of which an application can replace by declaring its own:
 *
 * <ul>
 *   <li>{@link HkjOperationCustomizer}, which describes each handled controller method's responses:
 *       the unwrapped success body, and one response per status a failure can be written with;
 *   <li>{@link HkjModelConverter}, which describes {@code Either}, {@code Validated}, {@code
 *       EitherOrBoth}, {@code NonEmptyList} and {@code Unit} as the Jackson module writes them,
 *       wherever they appear in a body.
 * </ul>
 *
 * <p>The customiser reads the statuses from the beans the handlers are given: the {@link
 * ErrorStatusResolver} beans in {@code @Order}, in front of the {@link ErrorStatusCodeStrategy}
 * bean. When the application starts, it logs a warning naming each bean the document cannot read
 * for a type: a resolver written as a lambda, whose statuses the document gets wrong, and a custom
 * strategy without {@code statusCodeForType}, whose errors the document lists under {@code
 * default}. A lambda inside a rule {@link ErrorStatusResolver#firstOf} builds is not named.
 *
 * <p>It also asks Spring MVC what a handler method's declaration does not say. The request mapping
 * adapter's return-value handlers say whether the method writes a body, as {@link
 * BodyWritingHandler#writesBody(HandlerMethod, java.util.List)} judges it. The exception handlers
 * say whether the bean validation bridge writes a failed parameter: it does when Jakarta Bean
 * Validation is present, {@code hkj.web.bean-validation-bridge-enabled} is on, Spring validates a
 * parameter before the method runs, and no {@code ExceptionHandler} that applies to the controller,
 * Spring Boot's problem details included, takes every exception that validation can raise.
 */
@AutoConfiguration(
    after = HkjWebMvcAutoConfiguration.class,
    afterName = {
      "org.springdoc.core.properties.SpringDocConfigProperties",
      "org.springdoc.core.configuration.SpringDocConfiguration"
    })
@ConditionalOnClass({GlobalOperationComponentsCustomizer.class, DispatcherServlet.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty(name = "hkj.openapi.enabled", matchIfMissing = true)
@ConditionalOnBean({SpringDocConfigProperties.class, ErrorStatusCodeStrategy.class})
public class HkjOpenApiAutoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(HkjOpenApiAutoConfiguration.class);

  /**
   * The exceptions the bean validation bridge writes, as {@code BeanValidationExceptionResolver}
   * reads them; change both together. The last is Jakarta Bean Validation's own.
   */
  private static final List<String> PARAMETER_FAILURES =
      List.of(
          ParameterValidation.ARGUMENT_NOT_VALID,
          ParameterValidation.HANDLER_METHOD_VALIDATION,
          ParameterValidation.METHOD_VALIDATION,
          ParameterValidation.CONSTRAINT_VIOLATION);

  /** Creates the auto-configuration. */
  public HkjOpenApiAutoConfiguration() {}

  /**
   * The customiser that describes the handlers' responses.
   *
   * @param properties the HKJ configuration
   * @param errorStatusCodeStrategy the strategy that places a {@code Left} no earlier rule places
   * @param errorStatusResolvers the resolvers asked, in order, before the strategy
   * @param springDocProperties springdoc's configuration, for the OpenAPI version
   * @param beanFactory the bean factory, to name in a warning a bean the document cannot read
   * @param handlerAdapters the request mapping adapters, whose return-value handlers say whether a
   *     method writes a body
   * @param exceptionResolvers the exception resolvers, whose exception handlers say whether the
   *     bean validation bridge writes a failed parameter
   * @return the customiser
   */
  @Bean
  @ConditionalOnMissingBean
  public HkjOperationCustomizer hkjOperationCustomizer(
      HkjProperties properties,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      ObjectProvider<ErrorStatusResolver> errorStatusResolvers,
      SpringDocConfigProperties springDocProperties,
      ListableBeanFactory beanFactory,
      ObjectProvider<RequestMappingHandlerAdapter> handlerAdapters,
      ObjectProvider<HandlerExceptionResolver> exceptionResolvers) {
    beanFactory
        .getBeansOfType(ErrorStatusResolver.class)
        .forEach(
            (name, resolver) -> {
              if (keepsDefault(resolver, ErrorStatusResolver.class, "resolveType", Class.class)) {
                log.warn(
                    "The ErrorStatusResolver bean '{}' cannot say which error types it answers"
                        + " for, so the OpenAPI document shows the status the later rules give"
                        + " them, which may not be the status it writes. Build it with"
                        + " ErrorStatusResolver.forType, or implement resolveType(Class).",
                    name);
              }
            });
    if (keepsDefault(
        errorStatusCodeStrategy,
        ErrorStatusCodeStrategy.class,
        "statusCodeForType",
        Class.class,
        int.class)) {
      log.warn(
          "The ErrorStatusCodeStrategy bean {} cannot say what status it gives an error type, so"
              + " the OpenAPI document lists every error it places under the default response."
              + " Implement statusCodeForType(Class, int) to document them.",
          String.join(", ", beanFactory.getBeanNamesForType(ErrorStatusCodeStrategy.class)));
    }
    Map<String, Class<? extends Throwable>> bridged = parameterFailures(beanFactory);
    return new HkjOperationCustomizer(
        properties,
        errorStatusCodeStrategy,
        errorStatusResolvers.orderedStream().toList(),
        specVersion(springDocProperties),
        new HandlerAnswers(
            handlerMethod -> writesBody(handlerMethod, handlerAdapters),
            handlerMethod ->
                !bridged.isEmpty()
                    && properties.getWeb().isBeanValidationBridgeEnabled()
                    && ParameterValidation.failures(handlerMethod).stream()
                        .map(bridged::get)
                        .anyMatch(
                            failure ->
                                exceptionHandlers(exceptionResolvers)
                                    .noneMatch(
                                        handlers ->
                                            takesFirst(handlers, handlerMethod, failure)))));
  }

  /**
   * The exceptions the bean validation bridge writes, by name, or none when Jakarta Bean
   * Validation, and with it the bridge, is absent.
   */
  private static Map<String, Class<? extends Throwable>> parameterFailures(
      ListableBeanFactory beanFactory) {
    ClassLoader classLoader =
        beanFactory instanceof ConfigurableBeanFactory configurable
            ? configurable.getBeanClassLoader()
            : HkjOpenApiAutoConfiguration.class.getClassLoader();
    return PARAMETER_FAILURES.stream().allMatch(name -> ClassUtils.isPresent(name, classLoader))
        ? PARAMETER_FAILURES.stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    name -> name,
                    name ->
                        ClassUtils.resolveClassName(name, classLoader).asSubclass(Throwable.class)))
        : Map.of();
  }

  /**
   * Whether a handler method writes a body, judged from the request mapping adapter that serves it
   * as the bean validation bridge judges it. A method no adapter serves is taken to write one.
   */
  private static boolean writesBody(
      HandlerMethod handlerMethod, ObjectProvider<RequestMappingHandlerAdapter> handlerAdapters) {
    return handlerAdapters
        .orderedStream()
        .filter(adapter -> adapter.supports(handlerMethod))
        .findFirst()
        .map(RequestMappingHandlerAdapter::getReturnValueHandlers)
        .map(handlers -> BodyWritingHandler.writesBody(handlerMethod, handlers))
        .orElse(true);
  }

  /** The resolvers that run {@code @ExceptionHandler} methods, inside any composite. */
  private static Stream<ExceptionHandlerExceptionResolver> exceptionHandlers(
      ObjectProvider<HandlerExceptionResolver> exceptionResolvers) {
    return exceptionResolvers
        .orderedStream()
        .flatMap(HkjOpenApiAutoConfiguration::flattened)
        .filter(ExceptionHandlerExceptionResolver.class::isInstance)
        .map(ExceptionHandlerExceptionResolver.class::cast);
  }

  private static Stream<HandlerExceptionResolver> flattened(HandlerExceptionResolver resolver) {
    return resolver instanceof HandlerExceptionResolverComposite composite
        ? composite.getExceptionResolvers().stream().flatMap(HkjOpenApiAutoConfiguration::flattened)
        : Stream.of(resolver);
  }

  /**
   * Whether an {@code @ExceptionHandler} that applies to a handler method takes a failure before
   * the bridge sees it: one on the controller, or on an advice for it.
   */
  private static boolean takesFirst(
      ExceptionHandlerExceptionResolver handlers,
      HandlerMethod handlerMethod,
      Class<? extends Throwable> failure) {
    Class<?> beanType = handlerMethod.getBeanType();
    return new ExceptionHandlerMethodResolver(beanType).resolveMethodByExceptionType(failure)
            != null
        || handlers.getExceptionHandlerAdviceCache().entrySet().stream()
            .anyMatch(
                advice ->
                    advice.getKey().isApplicableToBeanType(beanType)
                        && advice.getValue().resolveMethodByExceptionType(failure) != null);
  }

  /**
   * The model converter that describes the Higher-Kinded-J types as the Jackson module writes them.
   *
   * @param properties the HKJ configuration, for whether the Jackson module is registered
   * @param springDocProperties springdoc's configuration, for the OpenAPI version
   * @return the converter, which springdoc registers with swagger-core
   */
  @Bean
  @ConditionalOnMissingBean
  public HkjModelConverter hkjModelConverter(
      HkjProperties properties, SpringDocConfigProperties springDocProperties) {
    return new HkjModelConverter(properties, specVersion(springDocProperties));
  }

  private static SpecVersion specVersion(SpringDocConfigProperties springDocProperties) {
    return springDocProperties.isOpenapi31() ? SpecVersion.V31 : SpecVersion.V30;
  }

  /**
   * Whether a bean keeps the interface's default for a method, which cannot answer for a type. The
   * bean's own class is read through any Spring proxy, whose class would declare the method.
   */
  private static boolean keepsDefault(
      Object bean, Class<?> declaringInterface, String method, Class<?>... parameters) {
    try {
      return AopProxyUtils.ultimateTargetClass(bean)
              .getMethod(method, parameters)
              .getDeclaringClass()
          == declaringInterface;
    } catch (NoSuchMethodException e) {
      return true;
    }
  }
}
