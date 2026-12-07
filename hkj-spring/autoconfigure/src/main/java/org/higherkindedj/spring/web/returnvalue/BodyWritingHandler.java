// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MapMethodProcessor;
import org.springframework.web.method.annotation.ModelAttributeMethodProcessor;
import org.springframework.web.method.annotation.ModelMethodProcessor;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.HttpEntityMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.HttpHeadersReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ModelAndViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBodyReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewNameMethodReturnValueHandler;

/**
 * A return-value handler that says, for a return type it supports, whether it writes the response
 * body or renders a view.
 *
 * <p>Every handler the starter registers implements it, and an architecture rule keeps it so. Code
 * that must treat the two kinds of response differently asks the handler that will write the
 * response, rather than keeping a list of types of its own, through {@link
 * #writesBody(HandlerMethod, List)}. The bean validation bridge asks it, to answer a failed
 * {@code @Valid} request with JSON only where the handler would have written JSON, and
 * hkj-spring-boot-openapi, to describe only the responses that are bodies.
 *
 * <p>Most handlers always write a body. {@link EitherPathReturnValueHandler} renders a view for a
 * handler method without {@code @ResponseBody} whose declared {@code Right} type is one Spring
 * renders as a view, and then for a {@code Left} too.
 *
 * <p>Implement it on a return-value handler of your own whose answer differs from
 * {@code @ResponseBody}: one that writes JSON for a {@code @Controller} method, say. A handler that
 * does not implement it is taken to write a body exactly when the method or its class carries
 * {@code @ResponseBody}, as Spring's own body-writing handler decides.
 */
@NullMarked
public interface BodyWritingHandler extends HandlerMethodReturnValueHandler {

  /**
   * Returns whether this handler writes the response body for a return type it supports, rather
   * than rendering a view.
   *
   * @param returnType a return type {@link #supportsReturnType} accepts
   * @return whether the response is a body this handler writes
   */
  boolean writesBody(MethodParameter returnType);

  /**
   * Returns whether a handler method writes a body rather than rendering a view, judged by the
   * first of the given return-value handlers that supports its return type, as Spring MVC chooses
   * one.
   *
   * @param handlerMethod the handler method
   * @param returnValueHandlers the return-value handlers Spring MVC consults for it, in its order
   * @return whether it writes a body; {@code false} when no handler supports its return type
   * @throws NullPointerException if an argument is null
   */
  static boolean writesBody(
      HandlerMethod handlerMethod,
      List<? extends HandlerMethodReturnValueHandler> returnValueHandlers) {
    Objects.requireNonNull(handlerMethod, "handlerMethod must not be null");
    Objects.requireNonNull(returnValueHandlers, "returnValueHandlers must not be null");
    MethodParameter returnType = handlerMethod.getReturnType();
    for (HandlerMethodReturnValueHandler candidate : returnValueHandlers) {
      if (candidate.supportsReturnType(returnType)) {
        return writesBody(candidate, returnType);
      }
    }
    return false;
  }

  /**
   * Returns whether the return-value handler Spring MVC chose for a return type writes a body. A
   * starter handler answers for itself. Spring's handlers for a {@code ResponseEntity}, {@code
   * HttpHeaders}, an emitter or a streaming body write one, its handlers for a view, a model or a
   * model attribute do not, and any other, such as one for a {@code DeferredResult} or a {@code
   * Mono}, writes one for a {@code @ResponseBody} method (every {@code @RestController} method).
   *
   * @param chosen the first handler that supports the return type
   * @param returnType the handler method's return type
   * @return whether the response is a body
   * @throws NullPointerException if an argument is null
   */
  static boolean writesBody(HandlerMethodReturnValueHandler chosen, MethodParameter returnType) {
    Objects.requireNonNull(chosen, "chosen must not be null");
    Objects.requireNonNull(returnType, "returnType must not be null");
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
}
