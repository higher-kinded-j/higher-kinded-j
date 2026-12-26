// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.web.returnvalue.CompletableFuturePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.DefaultErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.EitherPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.higherkindedj.spring.web.returnvalue.FreePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.IOPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.MaybePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.TryPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.VStreamPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.VTaskPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ValidationPathReturnValueHandler;
import org.higherkindedj.spring.web.validation.BeanValidationExceptionResolver;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.annotation.ResponseStatusExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * Auto-configuration for higher-kinded-j Effect Path API Spring Web MVC integration.
 *
 * <p>This configuration is activated when:
 *
 * <ul>
 *   <li>{@link Kind} is on the classpath (higher-kinded-j core)
 *   <li>{@link DispatcherServlet} is on the classpath (Spring Web MVC)
 *   <li>The application is a servlet-based web application
 * </ul>
 *
 * <p>Registers return value handlers for Effect Path types:
 *
 * <ul>
 *   <li>{@link EitherPathReturnValueHandler} - Handles EitherPath return types
 *   <li>{@link MaybePathReturnValueHandler} - Handles MaybePath return types
 *   <li>{@link TryPathReturnValueHandler} - Handles TryPath return types
 *   <li>{@link ValidationPathReturnValueHandler} - Handles ValidationPath with error accumulation
 *   <li>{@link EitherOrBothPathReturnValueHandler} - Handles EitherOrBothPath
 *       (success-with-warnings)
 *   <li>{@link IOPathReturnValueHandler} - Handles IOPath deferred execution
 *   <li>{@link CompletableFuturePathReturnValueHandler} - Handles async CompletableFuturePath
 *   <li>{@link VTaskPathReturnValueHandler} - Handles VTaskPath virtual thread execution
 *   <li>{@link VStreamPathReturnValueHandler} - Handles VStreamPath SSE streaming on virtual
 *       threads
 * </ul>
 *
 * <p>Uses {@link WebMvcRegistrations} to customise the {@link RequestMappingHandlerAdapter} and
 * inject our handlers BEFORE Spring's default handlers, ensuring they take precedence.
 *
 * <p>When Jakarta Bean Validation is on the classpath, also registers {@link
 * BeanValidationExceptionResolver}, which writes a failed {@code @Valid} parameter as the {@code
 * FieldError} 422 ({@code hkj.web.bean-validation-bridge-enabled}).
 *
 * <p>Uses Jackson 3 ({@code tools.jackson}).
 */
@AutoConfiguration(after = HkjAutoConfiguration.class)
@ConditionalOnClass({DispatcherServlet.class, Kind.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class HkjWebMvcAutoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(HkjWebMvcAutoConfiguration.class);

  /** Creates a new HkjWebMvcAutoConfiguration. */
  public HkjWebMvcAutoConfiguration() {}

  /**
   * Detects a silent conflict: Spring Boot consumes {@link WebMvcRegistrations} via {@code
   * getIfUnique()}, so if the application defines its own bean alongside {@code
   * hkjWebMvcRegistrations}, <em>both</em> are ignored without any error and every HKJ Path
   * return-value handler vanishes (controllers returning Path types would then be serialised as raw
   * objects). This check makes that failure mode loud.
   *
   * @param applicationContext the application context
   * @return a callback that logs a warning when more than one registrations bean exists
   */
  @Bean
  public SmartInitializingSingleton hkjWebMvcRegistrationsConflictCheck(
      ApplicationContext applicationContext) {
    return () -> {
      String[] names = applicationContext.getBeanNamesForType(WebMvcRegistrations.class);
      if (names.length > 1) {
        log.warn(
            "Multiple WebMvcRegistrations beans found: {}. Spring Boot resolves"
                + " WebMvcRegistrations with getIfUnique(), so ALL of them are silently ignored —"
                + " including the HKJ Path return-value handlers. Controllers returning Path types"
                + " will be serialised as raw objects. Merge your customisation into a single"
                + " WebMvcRegistrations bean, or exclude HkjWebMvcAutoConfiguration through"
                + " spring.autoconfigure.exclude, which @WebMvcTest slices also read.",
            Arrays.toString(names));
      }
    };
  }

  /**
   * Default {@link ErrorStatusCodeStrategy} that combines the {@code hkj.web.error-status-mappings}
   * property table with the heuristics in {@code ErrorStatusCodeMapper}. To place a few errors,
   * declare {@link ErrorStatusResolver} beans, which answer before this strategy; to replace the
   * whole table-and-heuristic resolution, declare a bean of type {@link ErrorStatusCodeStrategy},
   * and the {@code @ConditionalOnMissingBean} guard lets it win.
   *
   * @param properties the HKJ configuration properties
   * @return the default error status code strategy
   */
  @Bean
  @ConditionalOnMissingBean
  public ErrorStatusCodeStrategy hkjErrorStatusCodeStrategy(HkjProperties properties) {
    return new DefaultErrorStatusCodeStrategy(properties.getWeb().getErrorStatusMappings());
  }

  /**
   * Customises the RequestMappingHandlerAdapter to add Effect Path return value handlers before
   * Spring's default handlers.
   *
   * <p>Handlers are conditionally registered based on configuration properties:
   *
   * <ul>
   *   <li>hkj.web.either-path-enabled - controls EitherPathReturnValueHandler
   *   <li>hkj.web.maybe-path-enabled - controls MaybePathReturnValueHandler
   *   <li>hkj.web.try-path-enabled - controls TryPathReturnValueHandler
   *   <li>hkj.web.validation-path-enabled - controls ValidationPathReturnValueHandler
   *       (hkj.web.validation-field-error-status sets the status for FieldError-shaped Invalid
   *       payloads)
   *   <li>hkj.web.either-or-both-path-enabled - controls EitherOrBothPathReturnValueHandler
   *   <li>hkj.web.io-path-enabled - controls IOPathReturnValueHandler
   *   <li>hkj.web.completable-future-path-enabled - controls
   *       CompletableFuturePathReturnValueHandler
   *   <li>hkj.web.vtask-path-enabled - controls VTaskPathReturnValueHandler
   *   <li>hkj.web.vstream-path-enabled - controls VStreamPathReturnValueHandler
   * </ul>
   *
   * @param properties The HKJ configuration properties
   * @param jsonMapper The Jackson 3.x JsonMapper bean for JSON serialisation
   * @param applicationContext The application context
   * @param errorStatusCodeStrategy The strategy that maps an error value to an HTTP status code
   * @param errorStatusResolvers The resolvers asked, in order, before the strategy
   * @param metricsService The metrics service for recording handler invocations (may be null)
   * @return WebMvcRegistrations that customise the handler adapter
   */
  @Bean
  public WebMvcRegistrations hkjWebMvcRegistrations(
      HkjProperties properties,
      JsonMapper jsonMapper,
      ApplicationContext applicationContext,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      ObjectProvider<ErrorStatusResolver> errorStatusResolvers,
      @Autowired(required = false) @Nullable HkjMetricsService metricsService) {
    requireConfiguredStatuses(properties.getWeb());
    requireErrorView(properties.getWeb());
    return new WebMvcRegistrations() {
      @Override
      public RequestMappingHandlerAdapter getRequestMappingHandlerAdapter() {
        return new RequestMappingHandlerAdapter() {
          @Override
          public void afterPropertiesSet() {
            super.afterPropertiesSet();

            // Every resolver bean answers before the strategy, the default or a custom one. The
            // OpenAPI module composes them the same way, and documents the handlers in the order
            // and behind the switches below; change both together.
            List<ErrorStatusResolver> resolvers = errorStatusResolvers.orderedStream().toList();
            ErrorStatusCodeStrategy statusStrategy =
                resolvers.isEmpty()
                    ? errorStatusCodeStrategy
                    : ErrorStatusResolver.firstOf(resolvers).orElse(errorStatusCodeStrategy);

            // Get the current list of handlers
            List<HandlerMethodReturnValueHandler> originalHandlers =
                new ArrayList<>(getReturnValueHandlers());

            // Create new list with our handlers first (if enabled)
            List<HandlerMethodReturnValueHandler> newHandlers = new ArrayList<>();
            HkjProperties.Web webConfig = properties.getWeb();

            // Register Path handlers in order of specificity
            if (webConfig.isEitherPathEnabled()) {
              newHandlers.add(
                  new EitherPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getDefaultErrorStatus(),
                      statusStrategy,
                      webConfig.getEither().getErrorView()));
            }

            if (webConfig.isMaybePathEnabled()) {
              newHandlers.add(
                  new MaybePathReturnValueHandler(jsonMapper, webConfig.getMaybeNothingStatus()));
            }

            if (webConfig.isTryPathEnabled()) {
              newHandlers.add(
                  new TryPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getTryFailureStatus(),
                      webConfig.isTryIncludeExceptionDetails()));
            }

            if (webConfig.isValidationPathEnabled()) {
              newHandlers.add(
                  new ValidationPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getValidationInvalidStatus(),
                      webConfig.getValidationFieldErrorStatus()));
            }

            if (webConfig.isEitherOrBothPathEnabled()) {
              newHandlers.add(
                  new EitherOrBothPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getDefaultErrorStatus(),
                      statusStrategy,
                      webConfig.getWarningsHeaderMaxBytes()));
            }

            if (webConfig.isIoPathEnabled()) {
              newHandlers.add(
                  new IOPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getIoFailureStatus(),
                      webConfig.isIoIncludeExceptionDetails()));
            }

            if (webConfig.isCompletableFuturePathEnabled()) {
              newHandlers.add(
                  new CompletableFuturePathReturnValueHandler(
                      jsonMapper,
                      webConfig.getAsyncFailureStatus(),
                      webConfig.isAsyncIncludeExceptionDetails(),
                      properties.getAsync().getDefaultTimeoutMs()));
            }

            // Virtual thread handlers
            HkjProperties.VirtualThreads vtConfig = properties.getVirtualThreads();

            if (webConfig.isVtaskPathEnabled()) {
              newHandlers.add(
                  new VTaskPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getVtaskFailureStatus(),
                      webConfig.isVtaskIncludeExceptionDetails(),
                      vtConfig.getDefaultTimeoutMs(),
                      metricsService));
            }

            if (webConfig.isVstreamPathEnabled()) {
              newHandlers.add(
                  new VStreamPathReturnValueHandler(
                      jsonMapper,
                      webConfig.getVstreamFailureStatus(),
                      webConfig.isVstreamIncludeExceptionDetails(),
                      vtConfig.getStreamTimeoutMs(),
                      metricsService));
            }

            // FreePath handler (effect boundary interpretation)
            if (webConfig.isFreePathEnabled()) {
              newHandlers.add(
                  new FreePathReturnValueHandler(
                      jsonMapper,
                      webConfig.getFreePathFailureStatus(),
                      webConfig.isFreePathIncludeExceptionDetails(),
                      applicationContext));
            }

            newHandlers.addAll(originalHandlers);

            // Set the new list
            setReturnValueHandlers(newHandlers);
          }
        };
      }
    };
  }

  /**
   * Registers the bean validation bridge when Jakarta Bean Validation is on the classpath. It joins
   * Spring MVC's exception resolvers unless {@code hkj.web.bean-validation-bridge-enabled} is
   * {@code false}, read from {@link HkjProperties} as the handler flags are, so a value set on the
   * properties in code counts as one set in configuration does.
   */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(name = "jakarta.validation.ConstraintViolationException")
  static class BeanValidationBridgeConfiguration {

    /** Creates a new BeanValidationBridgeConfiguration. */
    BeanValidationBridgeConfiguration() {}

    /**
     * Adds {@link BeanValidationExceptionResolver} to Spring MVC's exception resolvers, after the
     * one that runs {@code @ExceptionHandler} methods and before Spring's defaults. An
     * application's own handler for a validation exception therefore still wins, and Spring's 400
     * is the answer only for a handler the bridge leaves alone.
     *
     * @param properties the HKJ configuration properties
     * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
     * @param handlerAdapters the request mapping adapters, whose return-value handlers tell the
     *     bridge which handlers write a body
     * @return the configurer that adds the resolver
     */
    @Bean
    WebMvcConfigurer hkjBeanValidationBridge(
        HkjProperties properties,
        JsonMapper jsonMapper,
        ObjectProvider<RequestMappingHandlerAdapter> handlerAdapters) {
      return new WebMvcConfigurer() {
        @Override
        public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
          HkjProperties.Web web = properties.getWeb();
          if (web.isBeanValidationBridgeEnabled()) {
            resolvers.add(
                beforeSpringDefaults(resolvers),
                new BeanValidationExceptionResolver(
                    jsonMapper,
                    web.getValidationFieldErrorStatus(),
                    handlerMethod -> returnValueHandlersFor(handlerMethod, handlerAdapters)));
          }
        }
      };
    }

    /**
     * Returns the return-value handlers of the request mapping adapter that serves a handler
     * method, chosen as the dispatcher chooses one: the first in order that supports it. An
     * application can have more than one, such as the one Spring Data REST adds for its own
     * controllers.
     *
     * @param handlerMethod the handler method an exception came from
     * @param handlerAdapters the adapters, looked up when an exception arrives
     * @return the handlers, in Spring MVC's order; empty when no adapter serves the method
     */
    static List<HandlerMethodReturnValueHandler> returnValueHandlersFor(
        HandlerMethod handlerMethod, ObjectProvider<RequestMappingHandlerAdapter> handlerAdapters) {
      return handlerAdapters
          .orderedStream()
          .filter(adapter -> adapter.supports(handlerMethod))
          .findFirst()
          .map(RequestMappingHandlerAdapter::getReturnValueHandlers)
          .orElse(List.of());
    }

    /**
     * Returns where the bridge goes: before the first of Spring's default resolvers, which would
     * otherwise answer a validation exception with 400, or at the end when the application has
     * replaced them.
     *
     * @param resolvers the exception resolvers Spring MVC will consult, in order
     * @return the index to insert the bridge at
     */
    static int beforeSpringDefaults(List<HandlerExceptionResolver> resolvers) {
      for (int i = 0; i < resolvers.size(); i++) {
        if (resolvers.get(i) instanceof ResponseStatusExceptionResolver
            || resolvers.get(i) instanceof DefaultHandlerExceptionResolver) {
          return i;
        }
      }
      return resolvers.size();
    }
  }

  /**
   * Fails the context when a property that holds one HTTP status is not a three-digit code, naming
   * the key and the value. Each handler passes its status straight to {@code
   * HttpServletResponse.setStatus}, so a typo such as {@code try-failure-status: 4000} would
   * otherwise start cleanly and nothing would report it until that response was first written.
   *
   * <p>The mapping table is checked where it is read instead, by {@link
   * DefaultErrorStatusCodeStrategy}, which also refuses an entry outside the range at startup.
   *
   * @param web the web configuration to check
   * @throws IllegalStateException if a configured status is not from 100 to 999
   */
  private static void requireConfiguredStatuses(HkjProperties.Web web) {
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getDefaultErrorStatus(), "hkj.web.either.default-error-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getMaybeNothingStatus(), "hkj.web.maybe-nothing-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getTryFailureStatus(), "hkj.web.try-failure-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getValidationInvalidStatus(), "hkj.web.validation-invalid-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getValidationFieldErrorStatus(), "hkj.web.validation-field-error-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getIoFailureStatus(), "hkj.web.io-failure-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getAsyncFailureStatus(), "hkj.web.async-failure-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getVtaskFailureStatus(), "hkj.web.vtask-failure-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getVstreamFailureStatus(), "hkj.web.vstream-failure-status");
    DefaultErrorStatusCodeStrategy.requireStatusCode(
        web.getFreePathFailureStatus(), "hkj.web.free-path-failure-status");
  }

  /**
   * Fails the context when {@code hkj.web.either.error-view} names no view, naming the key.
   *
   * @param web the web configuration to check
   * @throws IllegalStateException if the error view is blank
   */
  private static void requireErrorView(HkjProperties.Web web) {
    String errorView = web.getEither().getErrorView();
    if (errorView == null || errorView.isBlank()) {
      throw new IllegalStateException(
          "hkj.web.either.error-view is blank, but it must name a view");
    }
  }
}
