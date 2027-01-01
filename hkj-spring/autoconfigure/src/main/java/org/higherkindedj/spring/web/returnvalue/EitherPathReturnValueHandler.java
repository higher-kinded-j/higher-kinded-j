// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.higherkindedj.spring.http.ViewCarrier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.mvc.method.annotation.ModelAndViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewNameMethodReturnValueHandler;
import org.springframework.web.servlet.view.FragmentsRendering;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Return value handler that converts {@link EitherPath} and {@link Either} return values from
 * controller methods into appropriate HTTP responses.
 *
 * <p>This handler is part of the Effect Path API integration for Spring Boot. It provides
 * railway-oriented programming semantics at the controller layer, automatically converting success
 * and failure paths to HTTP responses.
 *
 * <p>Supports both:
 *
 * <ul>
 *   <li>{@link EitherPath} - The Effect Path API wrapper
 *   <li>{@link Either} - The raw HKT Either type
 * </ul>
 *
 * <p>Conversion rules:
 *
 * <ul>
 *   <li>{@code Right<A>} → HTTP 200 OK with value as JSON body (or the status declared by {@link
 *       org.springframework.web.bind.annotation.ResponseStatus @ResponseStatus} on the handler
 *       method/class)
 *   <li>{@code Left<E>} → HTTP 4xx/5xx with error as JSON body
 * </ul>
 *
 * <p>A {@code Left} that declares its own status, by implementing {@link HttpStatusCarrier} or
 * through {@link ErrorStatus @ErrorStatus} on its type, is written with it; a collection {@code
 * Left} takes the status every element declares, when they agree. Any other {@code Left} is placed
 * by the supplied {@link ErrorStatusCodeStrategy}. By default the auto-configuration puts the
 * {@link ErrorStatusResolver} beans in front of {@link DefaultErrorStatusCodeStrategy}, which
 * combines explicit {@code hkj.web.error-status-mappings} entries with the heuristics in {@link
 * ErrorStatusCodeMapper}.
 *
 * <p>If the {@code Left} value implements {@link HttpHeaderCarrier}, its headers are copied onto
 * the response before the body is written — this is how throttling errors surface a {@code
 * Retry-After} header, for example.
 *
 * <h2>View-returning handlers</h2>
 *
 * <p>A handler that renders a view, one with no {@code @ResponseBody} whose declared {@code Right}
 * type is one Spring renders as a view, renders a view instead of writing JSON:
 *
 * <ul>
 *   <li>{@code Right} renders the view it holds, exactly as the handler returning that value
 *       directly would, a redirect included;
 *   <li>{@code Left} is given its status in the same order as above, and its headers, then renders
 *       the view it names if it implements {@link ViewCarrier}, or else the configured error view
 *       ({@code hkj.web.either.error-view}, default {@code error}).
 * </ul>
 *
 * <p>The view a {@code Left} renders gets three model attributes, beside what the handler put in
 * the model, and in place of any it put there under the same names. {@value #LEFT_ATTRIBUTE} holds
 * the {@code Left} value itself, not a copy, and Spring does not bind it. A {@code Left} that is a
 * one-shot {@code Iterable}, such as a stream's iterator, has already been read for its status by
 * then, so give a view one it can read again. {@value #STATUS_ATTRIBUTE} holds the status as an
 * {@code int}, and {@value #ERROR_ATTRIBUTE} its reason phrase, as Spring Boot's own error page has
 * them, so the {@code error} view an application has for Spring Boot's errors renders a {@code
 * Left} too.
 *
 * <p>A {@code Left} whose view is a redirect is sent as that redirect, with its headers but without
 * its status or the attributes, since a redirect is itself the response.
 *
 * <h2>Metrics</h2>
 *
 * <p>Given an {@link HkjMetricsService}, the handler counts each {@code Either} it answers with,
 * whether as JSON or as a view: a {@code Right} as a success, and a {@code Left} as an error tagged
 * with the simple name of its class. An enum constant is tagged with its enum's name, even when the
 * constant has a body, and an anonymous class with its full name. The count is of what the
 * controller returned, not of the status, and is taken before the response is written. A failure to
 * record is logged, and leaves the response as it was.
 *
 * @see EitherPath
 * @see Either
 * @see ErrorStatusCodeStrategy
 * @see HttpHeaderCarrier
 * @see ViewCarrier
 */
public class EitherPathReturnValueHandler implements BodyWritingHandler {

  private static final Logger log = LoggerFactory.getLogger(EitherPathReturnValueHandler.class);

  /** What this handler answers, as {@link OutcomeRecorder} names it in the log. */
  private static final String SUBJECT = "an Either";

  /** The model attribute a view-returning handler's {@code Left} is rendered under. */
  public static final String LEFT_ATTRIBUTE = "left";

  /** The model attribute the status is rendered under, an {@code int}, as Spring Boot's. */
  public static final String STATUS_ATTRIBUTE = "status";

  /** The model attribute the status's reason phrase is rendered under, as Spring Boot's. */
  public static final String ERROR_ATTRIBUTE = "error";

  /** The error view used when none is configured, as Spring Boot names its own. */
  public static final String DEFAULT_ERROR_VIEW = "error";

  private final ObjectWriter objectWriter;
  private final int defaultErrorStatus;
  private final ErrorStatusCodeStrategy errorStatusCodeStrategy;
  private final String errorView;
  private final OutcomeRecorder outcomes;
  private final ViewNames viewNames = new ViewNames();
  private final HandlerMethodReturnValueHandler modelAndViews =
      new ModelAndViewMethodReturnValueHandler();
  private final HandlerMethodReturnValueHandler views = new ViewMethodReturnValueHandler();

  /**
   * Backward-compatible constructor preserved for programmatic adopters who built the handler
   * directly without going through the auto-configuration. Equivalent to constructing with a {@link
   * DefaultErrorStatusCodeStrategy} backed by an empty mapping table: a status the error declares,
   * then the heuristics.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for errors
   */
  public EitherPathReturnValueHandler(JsonMapper jsonMapper, int defaultErrorStatus) {
    this(jsonMapper, defaultErrorStatus, new DefaultErrorStatusCodeStrategy(Map.of()));
  }

  /**
   * Creates a new EitherPathReturnValueHandler with the specified settings.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for errors when no rule matches
   * @param errorStatusCodeStrategy the strategy that resolves the status code for an error
   */
  public EitherPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy) {
    this(jsonMapper, defaultErrorStatus, errorStatusCodeStrategy, DEFAULT_ERROR_VIEW);
  }

  /**
   * Creates a new EitherPathReturnValueHandler that renders {@code errorView} for a {@code Left} of
   * a view-returning handler when the {@code Left} names no view of its own.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for errors when no rule matches
   * @param errorStatusCodeStrategy the strategy that resolves the status code for an error
   * @param errorView the view a view-returning handler's {@code Left} renders when it is not a
   *     {@link ViewCarrier}; must not be blank
   * @throws IllegalArgumentException if {@code errorView} is blank
   */
  public EitherPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      String errorView) {
    this(
        jsonMapper,
        defaultErrorStatus,
        errorStatusCodeStrategy,
        errorView,
        new OutcomeRecorder(log, SUBJECT, null));
  }

  /**
   * Creates a new EitherPathReturnValueHandler that also counts each {@code Either} it answers
   * with.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for errors when no rule matches
   * @param errorStatusCodeStrategy the strategy that resolves the status code for an error
   * @param errorView the view a view-returning handler's {@code Left} renders when it is not a
   *     {@link ViewCarrier}; must not be blank
   * @param metricsService the metrics service that records each {@code Either}
   * @throws IllegalArgumentException if {@code errorView} is blank
   * @throws NullPointerException if {@code metricsService} is null; the constructor without it
   *     counts nothing
   */
  public EitherPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      String errorView,
      HkjMetricsService metricsService) {
    this(
        jsonMapper,
        defaultErrorStatus,
        errorStatusCodeStrategy,
        errorView,
        new OutcomeRecorder(
            log,
            SUBJECT,
            Objects.requireNonNull(metricsService, "metricsService must not be null")));
  }

  private EitherPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      String errorView,
      OutcomeRecorder outcomes) {
    Objects.requireNonNull(errorView, "errorView must not be null");
    if (errorView.isBlank()) {
      throw new IllegalArgumentException("errorView must name a view");
    }
    this.objectWriter = jsonMapper.writer();
    this.defaultErrorStatus = defaultErrorStatus;
    this.errorStatusCodeStrategy = errorStatusCodeStrategy;
    this.errorView = errorView;
    this.outcomes = outcomes;
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    Class<?> paramType = returnType.getParameterType();
    return EitherPath.class.isAssignableFrom(paramType) || Either.class.isAssignableFrom(paramType);
  }

  /**
   * Returns whether the {@code Either} is written as JSON, which it is unless the handler method
   * renders a view: one with no {@code @ResponseBody} whose declared {@code Right} is a type Spring
   * renders as a view.
   *
   * @param returnType the handler method's return type
   * @return whether this handler writes the response body
   */
  @Override
  public boolean writesBody(MethodParameter returnType) {
    return !rendersView(returnType);
  }

  /**
   * Returns whether a handler with this return type renders a view rather than writing JSON.
   *
   * <p>It does when the method and its class carry no {@link ResponseBody @ResponseBody} (so no
   * {@code @RestController} either), and the declared type is an {@link Either} or {@link
   * EitherPath} whose {@code Right} is a type Spring renders as a view: a view name ({@link
   * CharSequence}), a {@link ModelAndView}, a {@link View}, a {@link FragmentsRendering} or a
   * {@code Collection<ModelAndView>}. The decision is made from the declaration, as Spring makes it
   * for a handler that returns a {@code String}, so a {@code Left} renders a view too.
   *
   * @param returnType the handler method's return type
   * @return whether the {@code Either} is rendered as a view
   */
  static boolean rendersView(MethodParameter returnType) {
    if (returnType.getMethod() == null
        || returnType.hasMethodAnnotation(ResponseBody.class)
        || AnnotatedElementUtils.hasAnnotation(
            returnType.getContainingClass(), ResponseBody.class)) {
      return false;
    }
    ResolvableType declared = ResolvableType.forMethodParameter(returnType);
    Class<?> container =
        EitherPath.class.isAssignableFrom(declared.toClass()) ? EitherPath.class : Either.class;
    ResolvableType rightType = declared.as(container).getGeneric(1);
    Class<?> right = rightType.resolve();
    if (right == null) {
      return false;
    }
    Class<?> element = rightType.asCollection().resolveGeneric(0);
    return CharSequence.class.isAssignableFrom(right)
        || ModelAndView.class.isAssignableFrom(right)
        || View.class.isAssignableFrom(right)
        || FragmentsRendering.class.isAssignableFrom(right)
        || (Collection.class.isAssignableFrom(right)
            && element != null
            && ModelAndView.class.isAssignableFrom(element));
  }

  @Override
  public void handleReturnValue(
      @Nullable Object returnValue,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest) {

    if (!writesBody(returnType)) {
      Either<?, ?> either = extractEither(returnValue);
      HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);
      if (either == null || response == null) {
        mavContainer.setRequestHandled(true);
        return;
      }
      recordOutcome(either);
      switch (either) {
        case Either.Left<?, ?>(var error) -> renderErrorView(error, mavContainer, response);
        case Either.Right<?, ?>(var value) ->
            renderView(value, returnType, mavContainer, webRequest);
      }
      return;
    }

    mavContainer.setRequestHandled(true);
    HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);

    if (response == null) {
      return;
    }

    Either<?, ?> either = extractEither(returnValue);
    if (either == null) {
      return;
    }
    recordOutcome(either);

    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(returnType, HttpStatus.OK.value());

    // Fold to HTTP response
    either.fold(
        error -> {
          writeErrorResponse(error, returnType, response);
          return null;
        },
        value -> {
          writeSuccessResponse(value, response, successStatus);
          return null;
        });
  }

  /**
   * Records what the controller returned, before the response is written.
   *
   * @param either the controller's {@code Either}
   */
  private void recordOutcome(Either<?, ?> either) {
    outcomes.recording(
        metrics -> {
          switch (either) {
            case Either.Left<?, ?>(var error) ->
                metrics.recordEitherError(OutcomeRecorder.errorType(error));
            case Either.Right<?, ?> _ -> metrics.recordEitherSuccess();
          }
        });
  }

  /**
   * Extracts the Either from either an EitherPath or raw Either.
   *
   * @param returnValue the return value
   * @return the Either, or null if not supported
   */
  @Nullable
  private Either<?, ?> extractEither(@Nullable Object returnValue) {
    if (returnValue instanceof EitherPath<?, ?> path) {
      return path.run();
    } else if (returnValue instanceof Either<?, ?> either) {
      return either;
    }
    return null;
  }

  /**
   * Renders a view-returning handler's {@code Right} through the Spring handler for its type, so a
   * view name, a redirect, a {@link ModelAndView} with its own status and a {@link View} behave as
   * they would returned directly.
   *
   * @param value the {@code Right} value
   * @param returnType the handler method's return type
   * @param mavContainer the model and view of the request
   * @param webRequest the current request
   */
  private void renderView(
      Object value,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest) {
    HandlerMethodReturnValueHandler delegate =
        switch (value) {
          case CharSequence _ -> viewNames;
          case ModelAndView _, FragmentsRendering _, Collection<?> _ -> modelAndViews;
          case View _ -> views;
          default ->
              throw new IllegalStateException(
                  "A view-returning handler's Right must be a view name, a ModelAndView, a View"
                      + " or fragments, but "
                      + returnType.getMethod()
                      + " returned a "
                      + value.getClass().getName());
        };
    try {
      delegate.handleReturnValue(value, returnType, mavContainer, webRequest);
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      // Spring's view handlers declare Exception but throw only unchecked ones
      throw new IllegalStateException("Failed to render the view of " + returnType.getMethod(), e);
    }
  }

  /**
   * Renders a view-returning handler's {@code Left}: its status and headers, resolved as for a JSON
   * response, then the view it names or the configured error view.
   *
   * @param error the {@code Left} value
   * @param mavContainer the model and view of the request
   * @param response the HTTP response, which takes the error's headers
   */
  private void renderErrorView(
      Object error, ModelAndViewContainer mavContainer, HttpServletResponse response) {
    Object materialised = JsonResponses.materialiseErrors(error);
    int statusCode = statusCodeFor(error, materialised);
    ErrorResponseHeaders.applyTo(error, materialised, response);
    if (JsonResponses.isBodilessStatus(statusCode)) {
      response.setStatus(statusCode);
      mavContainer.setRequestHandled(true);
      return;
    }
    String viewName = viewNameFor(error);
    mavContainer.setViewName(viewName);
    if (viewNames.redirects(viewName)) {
      mavContainer.setRedirectModelScenario(true);
      return;
    }
    mavContainer.setStatus(HttpStatusCode.valueOf(statusCode));
    // Spring binds every model object that has no BindingResult, running each unnamed @InitBinder
    // on it; a Left is no form, so it gets an empty result of its own and is left unbound. The
    // result does not grow the Left's nested paths when a template reads one through it
    mavContainer.addAttribute(
        BindingResult.MODEL_KEY_PREFIX + LEFT_ATTRIBUTE,
        new BeanPropertyBindingResult(error, LEFT_ATTRIBUTE, false, 0));
    mavContainer.addAttribute(LEFT_ATTRIBUTE, error);
    mavContainer.addAttribute(STATUS_ATTRIBUTE, statusCode);
    mavContainer.addAttribute(ERROR_ATTRIBUTE, reasonPhrase(statusCode));
  }

  /**
   * Returns a status's reason phrase, as Spring Boot's error attributes give it.
   *
   * @param statusCode the status
   * @return its reason phrase, such as {@code Not Found}, or {@code Http Status 499} for a status
   *     without one
   */
  private static String reasonPhrase(int statusCode) {
    HttpStatus status = HttpStatus.resolve(statusCode);
    return status != null ? status.getReasonPhrase() : "Http Status " + statusCode;
  }

  /**
   * Returns the view a {@code Left} renders: the one it names, or the configured error view.
   *
   * @param error the {@code Left} value
   * @return the view name
   * @throws IllegalStateException if a {@link ViewCarrier} names a blank view
   */
  private String viewNameFor(Object error) {
    if (!(error instanceof ViewCarrier carrier)) {
      return errorView;
    }
    String viewName = carrier.viewName();
    if (viewName == null || viewName.isBlank()) {
      throw new IllegalStateException(
          error.getClass().getName() + " is a ViewCarrier but names no view");
    }
    return viewName;
  }

  /**
   * Resolves a {@code Left}'s status: the one it declares, else the strategy's answer.
   *
   * @param error the {@code Left} value as returned
   * @param materialised the same value, re-traversable
   * @return the status code
   * @throws IllegalStateException if the status is not from 100 to 999
   */
  private int statusCodeFor(Object error, Object materialised) {
    return ErrorResponseStatus.declaredBy(error, materialised)
        .orElseGet(
            () ->
                ErrorResponseStatus.checked(
                    errorStatusCodeStrategy.statusCodeFor(materialised, defaultErrorStatus),
                    "An ErrorStatusCodeStrategy",
                    materialised));
  }

  /**
   * Writes an error (Left) value to the HTTP response.
   *
   * @param error the error value
   * @param returnType the handler method's return type, which declares the error's type
   * @param response the HTTP response
   */
  private void writeErrorResponse(
      Object error, MethodParameter returnType, HttpServletResponse response) {
    try {
      // A one-shot Iterable Left would be exhausted by status resolution / header application and
      // reach the body writer empty; materialise it once (single errors and re-traversable
      // payloads pass through unchanged).
      Object materialised = JsonResponses.materialiseErrors(error);
      int statusCode = statusCodeFor(error, materialised);
      response.setStatus(statusCode);
      ErrorResponseHeaders.applyTo(error, materialised, response);
      if (JsonResponses.isBodilessStatus(statusCode)) {
        return;
      }
      JsonResponses.setJsonContentType(response);

      Map<String, Object> errorBody =
          Map.of(
              "success",
              false,
              "error",
              JsonResponses.errorTree(objectWriter, returnType, materialised));
      objectWriter.writeValue(response.getWriter(), errorBody);
    } catch (Exception e) {
      throw new RuntimeException("Failed to write error response", e);
    }
  }

  /**
   * Writes a success (Right) value to the HTTP response.
   *
   * @param value the success value
   * @param response the HTTP response
   * @param status the HTTP status code to set
   */
  private void writeSuccessResponse(Object value, HttpServletResponse response, int status) {
    try {
      response.setStatus(status);
      if (JsonResponses.hasSuccessBody(status, value)) {
        JsonResponses.setJsonContentType(response);
        objectWriter.writeValue(response.getWriter(), value);
      }
    } catch (Exception e) {
      throw new RuntimeException("Failed to write success response", e);
    }
  }

  /** Spring's view-name handler, with its redirect test opened to the {@code Left}'s view. */
  private static final class ViewNames extends ViewNameMethodReturnValueHandler {

    /**
     * Returns whether Spring follows this view name as a redirect.
     *
     * @param viewName the view name
     * @return whether it is a redirect
     */
    boolean redirects(String viewName) {
      return isRedirectViewName(viewName);
    }
  }
}
