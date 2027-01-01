// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.web.returnvalue.BodyWritingHandler;
import org.higherkindedj.spring.web.returnvalue.CompletableFuturePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.DefaultErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.EitherPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusCodeStrategy;
import org.higherkindedj.spring.web.returnvalue.ErrorStatusResolver;
import org.higherkindedj.spring.web.returnvalue.FreePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.IOPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.MaybePathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.RequestThreadFilter;
import org.higherkindedj.spring.web.returnvalue.TryPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.VStreamPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.VTaskPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.ValidationPathReturnValueHandler;
import org.higherkindedj.spring.web.validation.BeanValidationExceptionResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.GenericApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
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
 *   <li>{@link FreePathReturnValueHandler} - Handles FreePath through the EffectBoundary bean
 * </ul>
 *
 * <p>Puts these handlers in front of Spring's own on the {@link RequestMappingHandlerAdapter}, so
 * they take precedence, whoever supplied the adapter: Spring Boot, a {@link WebMvcRegistrations}
 * bean of the application or another library, or {@code @EnableWebMvc}. Each has an {@code
 * hkj.web.*-path-enabled} switch.
 *
 * <p>Registers {@link RequestThreadFilter} as the outermost servlet filter. The three handlers that
 * can answer on another thread wait for the request's thread to leave it.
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
  private static final String REQUEST_MAPPING_HANDLER_ADAPTER = "requestMappingHandlerAdapter";

  /** Creates a new HkjWebMvcAutoConfiguration. */
  public HkjWebMvcAutoConfiguration() {}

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
   * The outermost filter, which tells a handler that answers on a thread of its own when the
   * request's thread has left the filters, and with them the response. A filter ordered at {@link
   * Ordered#HIGHEST_PRECEDENCE} too may sit outside it, and is not waited for.
   *
   * <p>Declare a {@link FilterRegistrationBean} named {@code hkjRequestThreadFilter} to register
   * the filter another way, and this one steps aside. Give it the three dispatches set here, since
   * a registration takes the request dispatch alone by default, and a handler that runs in a later
   * dispatch would then not wait. Its {@code setEnabled(false)} takes the filter out.
   *
   * @return the filter's registration, for the request, async and error dispatches
   */
  @Bean
  @ConditionalOnMissingBean(name = "hkjRequestThreadFilter")
  public FilterRegistrationBean<RequestThreadFilter> hkjRequestThreadFilter() {
    FilterRegistrationBean<RequestThreadFilter> registration =
        new FilterRegistrationBean<>(new RequestThreadFilter());
    registration.setDispatcherTypes(
        DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }

  /**
   * Puts the Effect Path return-value handlers in front of Spring's default handlers on the {@code
   * requestMappingHandlerAdapter} bean, once that bean is initialised.
   *
   * <p>The starter declares no {@link WebMvcRegistrations} bean, because Spring Boot ignores such
   * beans when it finds two and neither is primary: one here would switch off an application's or
   * another library's. A post-processor also reaches the adapter of {@code @EnableWebMvc}, which
   * reads no such bean.
   *
   * <p>The method is {@code static}, and what the handlers need is looked up only when the adapter
   * is ready, so creating the post-processor early, as Spring does, creates nothing else early. The
   * return type is the class itself because Spring reads a post-processor's order from it.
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
   *   <li>hkj.web.free-path-enabled - controls FreePathReturnValueHandler
   * </ul>
   *
   * @param hkjProperties the HKJ configuration properties
   * @param jsonMappers the Jackson 3.x JsonMapper for JSON serialisation
   * @param applicationContext the application context
   * @param strategies the strategy that maps an error value to an HTTP status code
   * @param errorStatusResolvers the resolvers asked, in order, before the strategy
   * @param metrics the metrics service for recording handler invocations, if there is one
   * @return the post-processor
   */
  @Bean
  static HandlersFirst hkjReturnValueHandlers(
      ObjectProvider<HkjProperties> hkjProperties,
      ObjectProvider<JsonMapper> jsonMappers,
      ApplicationContext applicationContext,
      ObjectProvider<ErrorStatusCodeStrategy> strategies,
      ObjectProvider<ErrorStatusResolver> errorStatusResolvers,
      ObjectProvider<HkjMetricsService> metrics) {
    return new HandlersFirst(
        hkjProperties, jsonMappers, applicationContext, strategies, errorStatusResolvers, metrics);
  }

  /**
   * Fails the context at startup when a status or the error view under {@code hkj.web} is not
   * usable, or there is no {@link JsonMapper} for the handlers to write with. Creating the adapter
   * makes the same checks, but under lazy initialisation that waits for the first request. Spring
   * Boot never makes a {@link SmartInitializingSingleton} lazy.
   *
   * @param properties the HKJ configuration properties
   * @param strategies the strategy that maps an error value to an HTTP status code
   * @param jsonMappers the Jackson 3.x JsonMapper for JSON serialisation
   * @param handlersFirst the starter's return-value handler post-processor
   * @param beanFactory the factory checked for an already-created adapter
   * @return the check
   */
  @Bean
  SmartInitializingSingleton hkjWebSettingsCheck(
      HkjProperties properties,
      ObjectProvider<ErrorStatusCodeStrategy> strategies,
      ObjectProvider<JsonMapper> jsonMappers,
      HandlersFirst handlersFirst,
      ConfigurableListableBeanFactory beanFactory) {
    return () -> {
      requireUsableSettings(properties.getWeb());
      // The default strategy checks its mapping table when it is created
      strategies.getObject();
      jsonMappers.getObject();
      warnIfAdapterMissedHandlers(handlersFirst, beanFactory);
    };
  }

  private static void warnIfAdapterMissedHandlers(
      HandlersFirst handlersFirst, ConfigurableListableBeanFactory beanFactory) {
    // Do not create a lazy adapter just to inspect it.
    if (beanFactory.containsSingleton(REQUEST_MAPPING_HANDLER_ADAPTER)
        && beanFactory.getSingleton(REQUEST_MAPPING_HANDLER_ADAPTER)
            instanceof RequestMappingHandlerAdapter adapter
        && Objects.requireNonNullElse(adapter.getReturnValueHandlers(), List.of()).stream()
            .noneMatch(BodyWritingHandler.class::isInstance)
        && !handlersFirst.pathHandlers().isEmpty()) {
      log.warn(
          "requestMappingHandlerAdapter was created before hkjReturnValueHandlers was registered."
              + " Controllers returning Effect Paths will not be handled by the starter. Check"
              + " for a BeanPostProcessor or BeanFactoryPostProcessor that requests the adapter"
              + " or a bean that depends on it.");
    }
  }

  /**
   * Puts the Effect Path handlers in front of the {@code requestMappingHandlerAdapter} bean's own.
   *
   * <p>It has the highest precedence, so an application's post-processor sees the adapter with the
   * handlers in place, and one that puts a handler of its own in front keeps it there. It matches
   * the adapter by name, leaving a second adapter, such as Spring Data REST's, alone.
   *
   * <p>An adapter created before this post-processor is registered is left without the handlers.
   * That takes {@code @EnableWebMvc} and a {@code PriorityOrdered} post-processor, or a bean
   * factory post-processor, that asks for the adapter. The startup settings check warns when the
   * adapter has missed the starter's handlers.
   */
  record HandlersFirst(
      ObjectProvider<HkjProperties> hkjProperties,
      ObjectProvider<JsonMapper> jsonMappers,
      ApplicationContext applicationContext,
      ObjectProvider<ErrorStatusCodeStrategy> strategies,
      ObjectProvider<ErrorStatusResolver> errorStatusResolvers,
      ObjectProvider<HkjMetricsService> metrics)
      implements BeanPostProcessor, PriorityOrdered {

    @Override
    public int getOrder() {
      return HIGHEST_PRECEDENCE;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
      if (REQUEST_MAPPING_HANDLER_ADAPTER.equals(beanName)
          && bean instanceof RequestMappingHandlerAdapter adapter) {
        List<HandlerMethodReturnValueHandler> handlers = pathHandlers();
        handlers.addAll(adapter.getReturnValueHandlers());
        adapter.setReturnValueHandlers(handlers);
      }
      return bean;
    }

    private List<HandlerMethodReturnValueHandler> pathHandlers() {
      HkjProperties properties = hkjProperties.getObject();
      JsonMapper jsonMapper = jsonMappers.getObject();
      ErrorStatusCodeStrategy errorStatusCodeStrategy = strategies.getObject();
      HkjMetricsService metricsService = metrics.getIfAvailable();
      // Here too, before a handler's constructor refuses a blank view without naming the property
      requireUsableSettings(properties.getWeb());

      // Every resolver bean answers before the strategy, the default or a custom one. The
      // OpenAPI module composes them the same way, and documents the handlers in the order
      // and behind the switches below; change both together.
      List<ErrorStatusResolver> resolvers = errorStatusResolvers.orderedStream().toList();
      ErrorStatusCodeStrategy statusStrategy =
          resolvers.isEmpty()
              ? errorStatusCodeStrategy
              : ErrorStatusResolver.firstOf(resolvers).orElse(errorStatusCodeStrategy);

      List<HandlerMethodReturnValueHandler> handlers = new ArrayList<>();
      HkjProperties.Web webConfig = properties.getWeb();

      // Register Path handlers in order of specificity
      if (webConfig.isEitherPathEnabled()) {
        int errorStatus = webConfig.getDefaultErrorStatus();
        String errorView = webConfig.getEither().getErrorView();
        handlers.add(
            metricsService == null
                ? new EitherPathReturnValueHandler(
                    jsonMapper, errorStatus, statusStrategy, errorView)
                : new EitherPathReturnValueHandler(
                    jsonMapper, errorStatus, statusStrategy, errorView, metricsService));
      }

      if (webConfig.isMaybePathEnabled()) {
        handlers.add(
            new MaybePathReturnValueHandler(jsonMapper, webConfig.getMaybeNothingStatus()));
      }

      if (webConfig.isTryPathEnabled()) {
        handlers.add(
            new TryPathReturnValueHandler(
                jsonMapper,
                webConfig.getTryFailureStatus(),
                webConfig.isTryIncludeExceptionDetails()));
      }

      if (webConfig.isValidationPathEnabled()) {
        int invalidStatus = webConfig.getValidationInvalidStatus();
        int fieldErrorStatus = webConfig.getValidationFieldErrorStatus();
        handlers.add(
            metricsService == null
                ? new ValidationPathReturnValueHandler(jsonMapper, invalidStatus, fieldErrorStatus)
                : new ValidationPathReturnValueHandler(
                    jsonMapper, invalidStatus, fieldErrorStatus, metricsService));
      }

      if (webConfig.isEitherOrBothPathEnabled()) {
        handlers.add(
            new EitherOrBothPathReturnValueHandler(
                jsonMapper,
                webConfig.getDefaultErrorStatus(),
                statusStrategy,
                webConfig.getWarningsHeaderMaxBytes()));
      }

      if (webConfig.isIoPathEnabled()) {
        handlers.add(
            new IOPathReturnValueHandler(
                jsonMapper,
                webConfig.getIoFailureStatus(),
                webConfig.isIoIncludeExceptionDetails()));
      }

      if (webConfig.isCompletableFuturePathEnabled()) {
        handlers.add(
            new CompletableFuturePathReturnValueHandler(
                jsonMapper,
                webConfig.getAsyncFailureStatus(),
                webConfig.isAsyncIncludeExceptionDetails(),
                properties.getAsync().getDefaultTimeoutMs()));
      }

      // Virtual thread handlers
      HkjProperties.VirtualThreads vtConfig = properties.getVirtualThreads();

      if (webConfig.isVtaskPathEnabled()) {
        handlers.add(
            new VTaskPathReturnValueHandler(
                jsonMapper,
                webConfig.getVtaskFailureStatus(),
                webConfig.isVtaskIncludeExceptionDetails(),
                vtConfig.getDefaultTimeoutMs(),
                metricsService));
      }

      if (webConfig.isVstreamPathEnabled()) {
        VStreamPathReturnValueHandler streams =
            new VStreamPathReturnValueHandler(
                jsonMapper,
                webConfig.getVstreamFailureStatus(),
                webConfig.isVstreamIncludeExceptionDetails(),
                vtConfig.getStreamTimeoutMs(),
                metricsService);
        handlers.add(streams);
        if (vtConfig.isEndStreamsOnShutdown()) {
          endWithApplication(streams, applicationContext);
        }
      }

      // FreePath handler (effect boundary interpretation)
      if (webConfig.isFreePathEnabled()) {
        handlers.add(
            new FreePathReturnValueHandler(
                jsonMapper,
                webConfig.getFreePathFailureStatus(),
                webConfig.isFreePathIncludeExceptionDetails(),
                applicationContext));
      }

      return handlers;
    }
  }

  /**
   * Ends the open streams when the application starts to close, which is before its web server
   * waits for the requests in progress: a stream that never ends would hold that wait to its time
   * limit.
   */
  private static void endWithApplication(
      VStreamPathReturnValueHandler streams, ApplicationContext applicationContext) {
    if (applicationContext instanceof ConfigurableApplicationContext context) {
      context.addApplicationListener(
          GenericApplicationListener.forEventType(
              ContextClosedEvent.class,
              closed -> {
                // A child context, such as the actuator's on a port of its own, reports here too
                if (closed.getApplicationContext() == applicationContext) {
                  streams.endOpenStreams();
                }
              }));
    }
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

  private static void requireUsableSettings(HkjProperties.Web web) {
    requireConfiguredStatuses(web);
    requireErrorView(web);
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
