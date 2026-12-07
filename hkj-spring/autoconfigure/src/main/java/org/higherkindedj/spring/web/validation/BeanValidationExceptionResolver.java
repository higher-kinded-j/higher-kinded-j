// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.validation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.web.returnvalue.BodyWritingHandler;
import org.higherkindedj.spring.web.returnvalue.ValidationPathReturnValueHandler;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.http.ResponseEntity;
import org.springframework.util.ClassUtils;
import org.springframework.validation.method.MethodValidationException;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.MatrixVariable;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MapMethodProcessor;
import org.springframework.web.method.annotation.ModelAttributeMethodProcessor;
import org.springframework.web.method.annotation.ModelMethodProcessor;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.handler.AbstractHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.HttpEntityMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.HttpHeadersReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ModelAndViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBodyReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewNameMethodReturnValueHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a failed {@code @Valid} parameter as the 422 that a returned {@code Invalid} of located
 * {@link FieldError}s gets, so an endpoint answers in one vocabulary whichever check failed.
 *
 * <p>Four Spring exceptions say a handler's parameters failed validation before the handler ran,
 * and each is turned into one {@code FieldError} per failure:
 *
 * <ul>
 *   <li>{@link MethodArgumentNotValidException}, from a {@code @Valid} {@code @RequestBody} or
 *       {@code @ModelAttribute}: each error is located by its field, as {@link BindingResults}
 *       locates it.
 *   <li>{@link HandlerMethodValidationException}, from Spring's own method validation of a
 *       constrained parameter such as {@code @RequestParam @Min(1) int page}: a body's errors are
 *       located by field, a request value's by the name the request gives it ({@code page}), and a
 *       container element's by its index or key as well.
 *   <li>{@link ConstraintViolationException}, from a controller annotated {@code @Validated}, which
 *       validates through a proxy instead, and {@link MethodValidationException}, which that proxy
 *       throws when Spring Boot's {@code spring.validation.method.adapt-constraint-violations} is
 *       set: located as above. Only failures of the handler method's own parameters are written;
 *       one raised by any other bean, such as a service or a repository, is left to the
 *       application, since it is not the client's to fix.
 * </ul>
 *
 * <p>The response is the one {@code ValidationPathReturnValueHandler} writes for an all-{@code
 * FieldError} {@code Invalid}, with the errors sorted {@link BindingResults#BY_PATH by path}: the
 * status {@code hkj.web.validation-field-error-status} (default 422), and the body {@code {"valid":
 * false, "errors": [{"path", "segments", "message"}, …], "errorCount": n}}.
 *
 * <p>The resolver answers only for a handler that writes a body, judged by the return-value handler
 * Spring MVC would choose for it, from the adapter that serves the handler. A starter handler says
 * so itself, as a {@link BodyWritingHandler}: an {@code Either} whose {@code Right} names a view
 * does not write one. Spring's handlers for a {@code ResponseEntity}, {@code HttpHeaders}, an
 * emitter or a streaming body write one, its handlers for a view, a model or a model attribute do
 * not, and any other, such as one for a {@code DeferredResult} or a {@code Mono}, writes one for a
 * {@code @ResponseBody} method (every {@code @RestController} method). A handler that renders a
 * view keeps Spring's handling, and so does a failure of a handler's return value, which is the
 * server's error rather than the client's.
 *
 * <p>The auto-configuration places the resolver after every {@code @ExceptionHandler}, so an
 * application's own handler for any of these exceptions, including an advice that extends {@code
 * ResponseEntityExceptionHandler}, and Spring Boot's problem-details handler when {@code
 * spring.mvc.problemdetails.enabled} is set, still win. It is on when Jakarta Bean Validation is on
 * the classpath; {@code hkj.web.bean-validation-bridge-enabled=false} turns it off.
 *
 * @see BindingResults
 * @see ValidationPathReturnValueHandler
 */
@NullMarked
public class BeanValidationExceptionResolver extends AbstractHandlerExceptionResolver {

  /** The annotations that give a request value its name, in Spring's order of precedence. */
  private static final List<Class<? extends Annotation>> NAMED_VALUES =
      List.of(
          CookieValue.class,
          MatrixVariable.class,
          PathVariable.class,
          RequestHeader.class,
          RequestParam.class,
          RequestPart.class);

  private final ValidationPathReturnValueHandler validationLeg;
  private final Function<
          ? super HandlerMethod, ? extends List<? extends HandlerMethodReturnValueHandler>>
      returnValueHandlers;

  /**
   * Creates a resolver that writes with the given mapper and status.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param fieldErrorStatus the status to write, as {@code hkj.web.validation-field-error-status}
   *     configures it
   * @param returnValueHandlers the return-value handlers Spring MVC consults for a handler method,
   *     in its order, read each time an exception arrives; the auto-configuration passes those of
   *     the request mapping adapter that serves the handler
   * @throws NullPointerException if {@code returnValueHandlers} is null
   */
  public BeanValidationExceptionResolver(
      JsonMapper jsonMapper,
      int fieldErrorStatus,
      Function<? super HandlerMethod, ? extends List<? extends HandlerMethodReturnValueHandler>>
          returnValueHandlers) {
    this.validationLeg =
        new ValidationPathReturnValueHandler(jsonMapper, fieldErrorStatus, fieldErrorStatus);
    this.returnValueHandlers =
        Objects.requireNonNull(returnValueHandlers, "returnValueHandlers must not be null");
  }

  @Override
  protected @Nullable ModelAndView doResolveException(
      HttpServletRequest request,
      HttpServletResponse response,
      @Nullable Object handler,
      Exception ex) {
    if (!(handler instanceof HandlerMethod handlerMethod) || response.isCommitted()) {
      return null;
    }
    Maybe<List<FieldError>> errors =
        switch (ex) {
          case MethodArgumentNotValidException e ->
              Maybe.just(BindingResults.fieldErrors(e.getBindingResult()));
          case HandlerMethodValidationException e -> fieldErrors(e, handlerMethod);
          case MethodValidationException e ->
              isOfHandler(e.getTarget(), e.getMethod(), handlerMethod)
                  ? fieldErrors(e, handlerMethod)
                  : Maybe.nothing();
          case ConstraintViolationException e -> fieldErrors(e, handlerMethod);
          default -> Maybe.nothing();
        };
    return errors
        .flatMap(NonEmptyList::fromList)
        .<@Nullable ModelAndView>fold(
            () -> null,
            located ->
                writesBody(handlerMethod)
                    ? write(located, handlerMethod, request, response, ex)
                    : null);
  }

  /**
   * Returns whether a handler method writes a body rather than rendering a view, judged by the
   * first return-value handler that supports its return type, as Spring MVC chooses one.
   *
   * @param handlerMethod the handler method
   * @return whether it writes a body
   */
  boolean writesBody(HandlerMethod handlerMethod) {
    MethodParameter returnType = handlerMethod.getReturnType();
    for (HandlerMethodReturnValueHandler candidate : returnValueHandlers.apply(handlerMethod)) {
      if (candidate.supportsReturnType(returnType)) {
        return writesBody(candidate, returnType);
      }
    }
    return false;
  }

  /**
   * Returns whether the return-value handler Spring MVC chose for a return type writes a body.
   *
   * @param chosen the first handler that supports the return type
   * @param returnType the handler method's return type
   * @return whether the response is a body
   */
  static boolean writesBody(HandlerMethodReturnValueHandler chosen, MethodParameter returnType) {
    return switch (chosen) {
      case BodyWritingHandler starter -> starter.writesBody(returnType);
      case ResponseEntityReturnValueHandler _,
          HttpEntityMethodProcessor _,
          HttpHeadersReturnValueHandler _,
          StreamingResponseBodyReturnValueHandler _ ->
          true;
      // The emitter handler also takes a reactive type, such as a Mono or, with Reactor present, a
      // CompletableFuture; a single value from one is rendered as any other return value would be
      case ResponseBodyEmitterReturnValueHandler _ when isEmitter(returnType) -> true;
      case ModelAndViewMethodReturnValueHandler _,
          ViewMethodReturnValueHandler _,
          ViewNameMethodReturnValueHandler _,
          ModelMethodProcessor _,
          MapMethodProcessor _,
          ModelAttributeMethodProcessor _ ->
          false;
      // Any other handler, an asynchronous one such as DeferredResult's included, writes a body
      // when the method or its class says so
      default ->
          returnType.hasMethodAnnotation(ResponseBody.class)
              || AnnotatedElementUtils.hasAnnotation(
                  returnType.getContainingClass(), ResponseBody.class);
    };
  }

  /** Returns whether a return type is an emitter, or a {@code ResponseEntity} that may hold one. */
  private static boolean isEmitter(MethodParameter returnType) {
    Class<?> type = returnType.getParameterType();
    return ResponseEntity.class.isAssignableFrom(type)
        || ResponseBodyEmitter.class.isAssignableFrom(type);
  }

  private @Nullable ModelAndView write(
      NonEmptyList<FieldError> errors,
      HandlerMethod handlerMethod,
      HttpServletRequest request,
      HttpServletResponse response,
      Exception ex) {
    try {
      validationLeg.handleReturnValue(
          Validated.invalid(errors),
          handlerMethod.getReturnType(),
          new ModelAndViewContainer(),
          new ServletWebRequest(request, response));
      return new ModelAndView();
    } catch (RuntimeException writeFailure) {
      // As Spring's own resolvers do: log it, and leave the original to the next resolver
      logger.warn("Failure while writing the validation response for " + ex, writeFailure);
      return null;
    }
  }

  /**
   * Returns whether a method validation is of the handler method itself, rather than of another
   * bean the handler called.
   */
  private static boolean isOfHandler(Object target, Method method, HandlerMethod handlerMethod) {
    Method handler = handlerMethod.getMethod();
    return isHandlerClass(target.getClass(), handlerMethod)
        && method.getName().equals(handler.getName())
        && Arrays.equals(method.getParameterTypes(), handler.getParameterTypes());
  }

  /**
   * Returns whether a class that a validation names is the handler's own: the type Spring MVC
   * mapped, or the class a proxy around the handler validates. A controller proxied through its
   * interfaces is mapped by the proxy's class, while its violations name the class behind it.
   *
   * @param candidate the class the validation names
   * @param handlerMethod the handler the request was mapped to
   * @return whether the class is the handler's
   */
  private static boolean isHandlerClass(Class<?> candidate, HandlerMethod handlerMethod) {
    Class<?> named = ClassUtils.getUserClass(candidate);
    return named == ClassUtils.getUserClass(handlerMethod.getBeanType())
        || named == ClassUtils.getUserClass(AopUtils.getTargetClass(handlerMethod.getBean()));
  }

  /**
   * Locates the failures a method validation reported, unless they are of the return value.
   *
   * @param result the method validation result
   * @param handlerMethod the handler the request was mapped to, whose parameters name the values
   * @return one error per failure, cross-parameter failures with an empty path; nothing for a
   *     return value's failure, which is the server's
   */
  private static Maybe<List<FieldError>> fieldErrors(
      MethodValidationResult result, HandlerMethod handlerMethod) {
    if (result.isForReturnValue()) {
      return Maybe.nothing();
    }
    MethodParameter[] parameters = handlerMethod.getMethodParameters();
    List<FieldError> located = new ArrayList<>();
    for (ParameterValidationResult parameterResult : result.getParameterValidationResults()) {
      List<String> prefix = new ArrayList<>();
      if (!(parameterResult instanceof ParameterErrors)) {
        prefix.addAll(
            nameSegment(parameters[parameterResult.getMethodParameter().getParameterIndex()]));
      }
      Integer index = parameterResult.getContainerIndex();
      Object key = parameterResult.getContainerKey();
      if (index != null) {
        prefix.add(index.toString());
      } else if (key != null) {
        prefix.add(key.toString());
      }
      if (parameterResult instanceof ParameterErrors errors) {
        located.addAll(BindingResults.located(prefix, errors));
      } else {
        for (MessageSourceResolvable error : parameterResult.getResolvableErrors()) {
          located.add(new FieldError(prefix, BindingResults.messageOf(error)));
        }
      }
    }
    for (MessageSourceResolvable error : result.getCrossParameterValidationResults()) {
      located.add(FieldError.of(BindingResults.messageOf(error)));
    }
    return Maybe.just(located.stream().sorted(BindingResults.BY_PATH).toList());
  }

  /**
   * Locates the violations a {@code @Validated} controller's proxy reported, when every one is of
   * the handler method's own parameters.
   *
   * @param exception the exception
   * @param handlerMethod the handler the request was mapped to
   * @return the errors; nothing when any violation is not of the handler's parameters, so the
   *     exception is left to the application
   */
  private static Maybe<List<FieldError>> fieldErrors(
      ConstraintViolationException exception, HandlerMethod handlerMethod) {
    Set<ConstraintViolation<?>> violations = exception.getConstraintViolations();
    if (violations == null || violations.isEmpty()) {
      return Maybe.nothing();
    }
    List<FieldError> located = new ArrayList<>();
    for (ConstraintViolation<?> violation : violations) {
      Maybe<List<String>> path = parameterPath(violation, handlerMethod);
      if (path.isNothing()) {
        return Maybe.nothing();
      }
      String message = violation.getMessage();
      located.add(
          new FieldError(
              path.get(),
              message == null || message.isBlank() ? BindingResults.FALLBACK_MESSAGE : message));
    }
    return Maybe.just(located.stream().sorted(BindingResults.BY_PATH).toList());
  }

  /**
   * Returns where a violation lies within the handler's parameters.
   *
   * @param violation the violation
   * @param handlerMethod the handler the request was mapped to
   * @return the path, or nothing when the violation is not of one of the handler's parameters
   */
  private static Maybe<List<String>> parameterPath(
      ConstraintViolation<?> violation, HandlerMethod handlerMethod) {
    Method method = handlerMethod.getMethod();
    if (!isHandlerClass(violation.getRootBeanClass(), handlerMethod)
        || violation.getExecutableParameters() == null) {
      return Maybe.nothing();
    }
    Iterator<Path.Node> nodes = violation.getPropertyPath().iterator();
    if (!nodes.hasNext() || !isMethod(nodes.next(), method) || !nodes.hasNext()) {
      return Maybe.nothing();
    }
    Path.Node target = nodes.next();
    List<String> path = new ArrayList<>();
    switch (target.getKind()) {
      case CROSS_PARAMETER -> {
        return Maybe.just(path);
      }
      case PARAMETER -> {
        int index = target.as(Path.ParameterNode.class).getParameterIndex();
        path.addAll(nameSegment(handlerMethod.getMethodParameters()[index]));
      }
      default -> {
        return Maybe.nothing();
      }
    }
    nodes.forEachRemaining(node -> addNode(path, node));
    return Maybe.just(path);
  }

  private static boolean isMethod(Path.Node node, Method method) {
    return node.getKind() == ElementKind.METHOD
        && method.getName().equals(node.getName())
        && node.as(Path.MethodNode.class)
            .getParameterTypes()
            .equals(Arrays.asList(method.getParameterTypes()));
  }

  private static void addNode(List<String> path, Path.Node node) {
    Integer index = node.getIndex();
    Object key = node.getKey();
    if (node.isInIterable()) {
      if (index != null) {
        path.add(index.toString());
      } else if (key != null) {
        path.add(key.toString());
      }
    }
    String name = node.getName();
    if (node.getKind() == ElementKind.PROPERTY && name != null) {
      path.add(name);
    }
  }

  /**
   * Returns the segment that names a parameter's value in the request, when the request names it.
   *
   * <p>A body or a form is the root its errors are located from, as a {@code
   * MethodArgumentNotValidException}'s are. A map of every request parameter, header or variable is
   * keyed by the names the request uses. Neither adds a segment; any other value is named as the
   * request names it.
   *
   * @param parameter the handler parameter
   * @return the segment, or no segment
   */
  static List<String> nameSegment(MethodParameter parameter) {
    Maybe<MergedAnnotation<?>> named = namedValue(parameter);
    Class<?> type = parameter.nestedIfOptional().getNestedParameterType();
    boolean valueMap =
        named.isJust()
            && named.get().getString("name").isEmpty()
            && Map.class.isAssignableFrom(type);
    if (valueMap || (named.isNothing() && isBound(parameter, type))) {
      return List.of();
    }
    return List.of(requestName(parameter));
  }

  /**
   * Returns whether a parameter that no request annotation names is an object Spring binds: a body,
   * a form, or a type that is not a simple value.
   */
  private static boolean isBound(MethodParameter parameter, Class<?> type) {
    return parameter.hasParameterAnnotation(RequestBody.class)
        || parameter.hasParameterAnnotation(ModelAttribute.class)
        || !BeanUtils.isSimpleProperty(type);
  }

  /**
   * Returns the name the request gives a parameter: the one its {@code @RequestParam}, {@code
   * PathVariable} or other request annotation names, else the parameter's own name.
   *
   * @param parameter the handler parameter
   * @return the name
   */
  static String requestName(MethodParameter parameter) {
    String declared = namedValue(parameter).fold(() -> "", named -> named.getString("name"));
    if (!declared.isEmpty()) {
      return declared;
    }
    String own = parameter.getParameterName();
    return own != null ? own : "arg" + parameter.getParameterIndex();
  }

  private static Maybe<MergedAnnotation<?>> namedValue(MethodParameter parameter) {
    MergedAnnotations annotations = MergedAnnotations.from(parameter.getParameterAnnotations());
    for (Class<? extends Annotation> type : NAMED_VALUES) {
      MergedAnnotation<?> annotation = annotations.get(type);
      if (annotation.isPresent()) {
        return Maybe.just(annotation);
      }
    }
    return Maybe.nothing();
  }
}
