// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.spring.web.returnvalue.BodyWritingHandler;
import org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler;
import org.higherkindedj.spring.web.returnvalue.EitherPathReturnValueHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MapMethodProcessor;
import org.springframework.web.method.annotation.ModelMethodProcessor;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.AsyncTaskMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.CallableMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.DeferredResultMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.HttpEntityMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.HttpHeadersReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ModelAndViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ServletModelAttributeMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBodyReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewMethodReturnValueHandler;
import org.springframework.web.servlet.mvc.method.annotation.ViewNameMethodReturnValueHandler;
import tools.jackson.databind.json.JsonMapper;

/** Unit tests for the parts of {@link BeanValidationExceptionResolver} a request does not reach. */
@DisplayName("BeanValidationExceptionResolver")
class BeanValidationExceptionResolverTest {

  /** Spring MVC's handlers that matter here, in its order, with the starter's in front. */
  private static final List<HandlerMethodReturnValueHandler> HANDLERS =
      List.of(
          new EitherPathReturnValueHandler(JsonMapper.builder().build(), 400),
          new EitherOrBothPathReturnValueHandler(JsonMapper.builder().build(), 400),
          new ModelAndViewMethodReturnValueHandler(),
          new ResponseEntityReturnValueHandler(
              new HttpEntityMethodProcessor(List.of(new StringHttpMessageConverter())),
              new ResponseBodyEmitterReturnValueHandler(List.of(new StringHttpMessageConverter()))),
          new RequestResponseBodyMethodProcessor(List.of(new StringHttpMessageConverter())),
          new ViewNameMethodReturnValueHandler());

  private final BeanValidationExceptionResolver resolver =
      new BeanValidationExceptionResolver(JsonMapper.builder().build(), 422, handler -> HANDLERS);

  @Nested
  @DisplayName("Which handlers write a body")
  class WritesBody {

    @Test
    @DisplayName("writes a body for @ResponseBody, ResponseEntity and a starter JSON type only")
    void writesBody() throws Exception {
      assertThat(resolver.writesBody(handlerMethod("body"))).isTrue();
      assertThat(resolver.writesBody(handlerMethod("entity"))).isTrue();
      assertThat(resolver.writesBody(handlerMethod("data"))).isTrue();
      assertThat(resolver.writesBody(handlerMethod("warnings"))).isTrue();
      assertThat(resolver.writesBody(handlerMethod("view"))).isFalse();
      assertThat(resolver.writesBody(handlerMethod("viewName"))).isFalse();
      assertThat(resolver.writesBody(handlerMethod("bodyModelAndView"))).isFalse();
    }

    @Test
    @DisplayName("writes no body when no handler is known for the return type")
    void noHandlers() throws Exception {
      BeanValidationExceptionResolver unwired =
          new BeanValidationExceptionResolver(
              JsonMapper.builder().build(), 422, handler -> List.of());

      assertThat(unwired.writesBody(handlerMethod("data"))).isFalse();
    }

    @Test
    @DisplayName("counts Spring's emitter handler a body writer only for an emitter")
    void emitterHandler() throws Exception {
      ResponseBodyEmitterReturnValueHandler emitters =
          new ResponseBodyEmitterReturnValueHandler(List.of(new StringHttpMessageConverter()));

      assertThat(writesBodyFor(emitters, "events")).isTrue();
      assertThat(writesBodyFor(emitters, "eventsEntity")).isTrue();
      // with Reactor present this handler also takes a future, whose value a page renders
      assertThat(writesBodyFor(emitters, "pageLater")).isFalse();
      assertThat(writesBodyFor(emitters, "bodyLater")).isTrue();
    }

    @Test
    @DisplayName("knows every return-value handler Spring MVC registers by default")
    void springDefaults() {
      RequestMappingHandlerAdapter adapter = new RequestMappingHandlerAdapter();
      adapter.setApplicationContext(new StaticWebApplicationContext());
      adapter.afterPropertiesSet();

      // A Spring upgrade that adds or wraps a handler fails here, so the bridge is taught it
      assertThat(adapter.getReturnValueHandlers())
          .extracting(handler -> (Object) handler.getClass())
          .containsExactly(
              ModelAndViewMethodReturnValueHandler.class,
              ModelMethodProcessor.class,
              ViewMethodReturnValueHandler.class,
              ResponseBodyEmitterReturnValueHandler.class,
              StreamingResponseBodyReturnValueHandler.class,
              ResponseEntityReturnValueHandler.class,
              HttpHeadersReturnValueHandler.class,
              CallableMethodReturnValueHandler.class,
              DeferredResultMethodReturnValueHandler.class,
              AsyncTaskMethodReturnValueHandler.class,
              ServletModelAttributeMethodProcessor.class,
              RequestResponseBodyMethodProcessor.class,
              ViewNameMethodReturnValueHandler.class,
              MapMethodProcessor.class,
              ServletModelAttributeMethodProcessor.class);
    }
  }

  @Nested
  @DisplayName("Naming a request value")
  class Naming {

    @Test
    @DisplayName("names a request value by its annotation, else by its parameter")
    void requestName() throws Exception {
      MethodParameter named =
          new MethodParameter(Handlers.class.getDeclaredMethod("named", int.class, int.class), 0);
      MethodParameter unnamed =
          new MethodParameter(Handlers.class.getDeclaredMethod("named", int.class, int.class), 1);

      assertThat(BeanValidationExceptionResolver.requestName(named)).isEqualTo("page-size");
      assertThat(BeanValidationExceptionResolver.requestName(unnamed)).isEqualTo("arg1");
    }

    @Test
    @DisplayName("gives a body, a form or a map of request values no segment of its own")
    void nameSegment() throws Exception {
      Method method =
          Handlers.class.getDeclaredMethod(
              "values", Map.class, Map.class, Optional.class, Dto.class, int.class);

      assertThat(BeanValidationExceptionResolver.nameSegment(new MethodParameter(method, 0)))
          .isEmpty();
      assertThat(BeanValidationExceptionResolver.nameSegment(new MethodParameter(method, 1)))
          .containsExactly("filters");
      assertThat(BeanValidationExceptionResolver.nameSegment(new MethodParameter(method, 2)))
          .containsExactly("arg2");
      assertThat(BeanValidationExceptionResolver.nameSegment(new MethodParameter(method, 3)))
          .isEmpty();
      assertThat(BeanValidationExceptionResolver.nameSegment(new MethodParameter(method, 4)))
          .containsExactly("arg4");
    }
  }

  @Nested
  @DisplayName("Resolving an exception")
  class Resolving {

    @Test
    @DisplayName(
        "leaves an exception alone for a handler that is not a method, or a committed response")
    void leftAlone() throws Exception {
      MethodParameter parameter =
          new MethodParameter(Handlers.class.getDeclaredMethod("named", int.class, int.class), 0);
      DirectFieldBindingResult result = new DirectFieldBindingResult(new Object(), "form");
      result.reject("Invalid", "is invalid");
      MethodArgumentNotValidException ex = new MethodArgumentNotValidException(parameter, result);
      MockHttpServletResponse committed = new MockHttpServletResponse();
      committed.setCommitted(true);
      HandlerMethod handler = new HandlerMethod(new Handlers(), "body");

      assertThat(
              resolver.resolveException(
                  new MockHttpServletRequest(), new MockHttpServletResponse(), new Object(), ex))
          .isNull();
      assertThat(resolver.resolveException(new MockHttpServletRequest(), committed, handler, ex))
          .isNull();
      assertThat(
              resolver.resolveException(
                  new MockHttpServletRequest(),
                  new MockHttpServletResponse(),
                  handler,
                  new IllegalStateException()))
          .isNull();
    }

    @Test
    @DisplayName("writes an object-level error with an empty path")
    void objectLevel() throws Exception {
      MethodParameter parameter =
          new MethodParameter(Handlers.class.getDeclaredMethod("named", int.class, int.class), 0);
      DirectFieldBindingResult result = new DirectFieldBindingResult(new Object(), "form");
      result.reject("Invalid", "is invalid");
      MockHttpServletResponse response = new MockHttpServletResponse();

      assertThat(
              resolver.resolveException(
                  new MockHttpServletRequest(),
                  response,
                  new HandlerMethod(new Handlers(), "body"),
                  new MethodArgumentNotValidException(parameter, result)))
          .isNotNull();
      assertThat(response.getStatus()).isEqualTo(422);
      assertThat(response.getContentAsString())
          .contains("\"path\":\"\"", "\"segments\":[]", "\"message\":\"is invalid\"");
      assertThat(BindingResults.fieldErrors(result)).containsExactly(FieldError.of("is invalid"));
    }
  }

  private static HandlerMethod handlerMethod(String method) throws Exception {
    return new HandlerMethod(new Handlers(), method);
  }

  private static boolean writesBodyFor(HandlerMethodReturnValueHandler chosen, String method)
      throws Exception {
    return BodyWritingHandler.writesBody(chosen, handlerMethod(method).getReturnType());
  }

  record Dto(String name) {}

  @SuppressWarnings("unused")
  static class Handlers {
    @ResponseBody
    public String body() {
      return "";
    }

    public ResponseEntity<Dto> entity() {
      return ResponseEntity.ok(new Dto("a"));
    }

    public Either<String, Dto> data() {
      return Either.right(new Dto("a"));
    }

    public Either<String, String> viewName() {
      return Either.right("users/list");
    }

    public String view() {
      return "users/list";
    }

    public List<String> named(@RequestParam("page-size") int size, int page) {
      return List.of();
    }

    public EitherOrBoth<String, Dto> warnings() {
      return EitherOrBoth.right(new Dto("a"));
    }

    public SseEmitter events() {
      return new SseEmitter();
    }

    public ResponseEntity<SseEmitter> eventsEntity() {
      return ResponseEntity.ok(new SseEmitter());
    }

    public CompletableFuture<String> pageLater() {
      return CompletableFuture.completedFuture("users/list");
    }

    @ResponseBody
    public CompletableFuture<Dto> bodyLater() {
      return CompletableFuture.completedFuture(new Dto("a"));
    }

    @ResponseBody
    public ModelAndView bodyModelAndView() {
      return new ModelAndView("users/list");
    }

    public String values(
        @RequestParam Map<String, String> all,
        @RequestParam("filters") Map<String, String> filters,
        Optional<Integer> page,
        @RequestBody Dto body,
        int size) {
      return "";
    }
  }
}
