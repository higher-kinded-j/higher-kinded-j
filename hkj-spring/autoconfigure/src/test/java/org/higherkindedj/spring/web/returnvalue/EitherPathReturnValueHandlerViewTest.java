// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.higherkindedj.spring.http.ViewCarrier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.view.FragmentsRendering;
import org.springframework.web.servlet.view.RedirectView;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for the view branch of {@link EitherPathReturnValueHandler}: a handler with no
 * {@code @ResponseBody} whose {@code Right} names a view.
 */
@DisplayName("EitherPathReturnValueHandler: view-returning handlers")
class EitherPathReturnValueHandlerViewTest {

  private final EitherPathReturnValueHandler handler =
      new EitherPathReturnValueHandler(
          JsonMapper.builder().build(), 400, new DefaultErrorStatusCodeStrategy(Map.of()));

  private MockHttpServletResponse response;
  private ServletWebRequest webRequest;
  private ModelAndViewContainer mavContainer;

  @BeforeEach
  void setUp() {
    response = new MockHttpServletResponse();
    webRequest = new ServletWebRequest(new MockHttpServletRequest(), response);
    mavContainer = new ModelAndViewContainer();
    mavContainer.addAttribute("form", "kept");
  }

  private static MethodParameter returnTypeOf(Class<?> controller, String method) throws Exception {
    return new MethodParameter(controller.getDeclaredMethod(method), -1);
  }

  private void handle(Class<?> controller, String method, Object returnValue) throws Exception {
    handler.handleReturnValue(
        returnValue, returnTypeOf(controller, method), mavContainer, webRequest);
  }

  @Nested
  @DisplayName("Which handlers render a view")
  class RendersView {

    @Test
    @DisplayName("Either and EitherPath with a view name, ModelAndView or View on the right")
    void viewTypesRender() throws Exception {
      for (String method :
          List.of(
              "viewName", "modelAndView", "view", "pathViewName", "narrow", "fragments", "views")) {
        assertThat(EitherPathReturnValueHandler.rendersView(returnTypeOf(Views.class, method)))
            .as(method)
            .isTrue();
      }
    }

    @Test
    @DisplayName("is what the handler answers when asked whether it writes a body")
    void writesBody() throws Exception {
      assertThat(handler.writesBody(returnTypeOf(Views.class, "viewName"))).isFalse();
      assertThat(handler.writesBody(returnTypeOf(Views.class, "data"))).isTrue();
    }

    @Test
    @DisplayName("A data Right, an open Right, @ResponseBody or @RestController write JSON")
    void othersWriteJson() throws Exception {
      assertThat(EitherPathReturnValueHandler.rendersView(returnTypeOf(Views.class, "data")))
          .isFalse();
      assertThat(EitherPathReturnValueHandler.rendersView(returnTypeOf(Views.class, "open")))
          .isFalse();
      assertThat(EitherPathReturnValueHandler.rendersView(returnTypeOf(Views.class, "body")))
          .isFalse();
      assertThat(EitherPathReturnValueHandler.rendersView(returnTypeOf(Rest.class, "viewName")))
          .isFalse();
    }

    @Test
    @DisplayName("A @RestController's Either<E, String> is still written as a JSON string")
    void restStringStaysJson() throws Exception {
      handle(Rest.class, "viewName", Either.right("users/list"));

      assertThat(mavContainer.isRequestHandled()).isTrue();
      assertThat(response.getContentAsString()).isEqualTo("\"users/list\"");
    }
  }

  @Nested
  @DisplayName("A Right")
  class RightRenders {

    @Test
    @DisplayName("renders the view it names, leaving the model and status to Spring")
    void viewName() throws Exception {
      handle(Views.class, "viewName", Either.right("users/list"));

      assertThat(mavContainer.isRequestHandled()).isFalse();
      assertThat(mavContainer.getViewName()).isEqualTo("users/list");
      assertThat(mavContainer.getStatus()).isNull();
      assertThat(mavContainer.getModel()).containsOnlyKeys("form");
    }

    @Test
    @DisplayName("follows a redirect as Spring does, into the redirect model")
    void redirect() throws Exception {
      handle(Views.class, "pathViewName", Path.right("redirect:/users/7"));

      assertThat(mavContainer.getViewName()).isEqualTo("redirect:/users/7");
      assertThat(mavContainer.getModel()).isNotSameAs(mavContainer.getDefaultModel());
    }

    @Test
    @DisplayName("renders a ModelAndView with its own model and status")
    void modelAndView() throws Exception {
      ModelAndView mav = new ModelAndView("users/created", Map.of("id", 7), HttpStatus.CREATED);

      handle(Views.class, "modelAndView", Either.right(mav));

      assertThat(mavContainer.getViewName()).isEqualTo("users/created");
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.CREATED);
      assertThat(mavContainer.getModel()).containsEntry("id", 7).containsKey("form");
    }

    @Test
    @DisplayName("renders fragments, as Spring renders them returned directly")
    void fragments() throws Exception {
      FragmentsRendering fragments =
          FragmentsRendering.fragment("users/row").fragment("users/count").build();

      handle(Views.class, "fragments", Either.right(fragments));

      assertThat(mavContainer.getView()).isSameAs(fragments);
    }

    @Test
    @DisplayName("renders a View")
    void view() throws Exception {
      View view = new RedirectView("/users");

      handle(Views.class, "view", Either.right(view));

      assertThat(mavContainer.getView()).isSameAs(view);
    }

    @Test
    @DisplayName("of a narrower declared type renders the view name it holds")
    void narrow() throws Exception {
      handle(Views.class, "narrow", Either.right(new StringBuilder("users/list")));

      assertThat(mavContainer.getViewName()).isEqualTo("users/list");
    }

    @Test
    @DisplayName("that is not a view, against its declared type, fails naming the method")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void notAView() {
      Either wrong = Either.right(42);

      assertThatThrownBy(() -> handle(Views.class, "viewName", wrong))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("viewName()")
          .hasMessageContaining("java.lang.Integer");
    }
  }

  @Nested
  @DisplayName("A Left")
  class LeftRenders {

    @Test
    @DisplayName("renders the error view with the error and its status in the model")
    void errorView() throws Exception {
      UserNotFoundError error = new UserNotFoundError("7");

      handle(Views.class, "viewName", Either.left(error));

      assertThat(mavContainer.isRequestHandled()).isFalse();
      assertThat(mavContainer.getViewName()).isEqualTo("error");
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(mavContainer.getModel())
          .containsEntry(EitherPathReturnValueHandler.LEFT_ATTRIBUTE, error)
          .containsEntry(EitherPathReturnValueHandler.STATUS_ATTRIBUTE, 404)
          .containsEntry(EitherPathReturnValueHandler.ERROR_ATTRIBUTE, "Not Found")
          .containsEntry("form", "kept");
    }

    @Test
    @DisplayName("renders a configured error view")
    void configuredErrorView() throws Exception {
      EitherPathReturnValueHandler configured =
          new EitherPathReturnValueHandler(
              JsonMapper.builder().build(),
              400,
              new DefaultErrorStatusCodeStrategy(Map.of()),
              "fragments/error");

      configured.handleReturnValue(
          Either.left("bad"), returnTypeOf(Views.class, "viewName"), mavContainer, webRequest);

      assertThat(mavContainer.getViewName()).isEqualTo("fragments/error");
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("renders the view a ViewCarrier names, with the status it declares")
    void carrier() throws Exception {
      handle(Views.class, "modelAndView", Either.left(new FormRejected("users/edit :: form")));

      assertThat(mavContainer.getViewName()).isEqualTo("users/edit :: form");
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    @DisplayName("copies the headers a carrier gives onto the response")
    void headers() throws Exception {
      handle(Views.class, "viewName", Either.left(new Throttled()));

      assertThat(response.getHeader("Retry-After")).isEqualTo("30");
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    @DisplayName(
        "puts the Left itself in the model, an Iterable one included, and leaves it unbound")
    void leftItself() throws Exception {
      Rejections rejections = new Rejections(List.of(new FormRejected("a")));

      handle(Views.class, "viewName", Either.left(rejections));

      assertThat(mavContainer.getModel().get(EitherPathReturnValueHandler.LEFT_ATTRIBUTE))
          .isSameAs(rejections);
      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(mavContainer.getModel())
          .containsKey(
              BindingResult.MODEL_KEY_PREFIX + EitherPathReturnValueHandler.LEFT_ATTRIBUTE);
    }

    @Test
    @DisplayName("whose view is a redirect is sent as the redirect, with headers but no status")
    void redirect() throws Exception {
      handle(Views.class, "viewName", Either.left(new ThrottledRedirect("redirect:/users")));

      assertThat(mavContainer.getViewName()).isEqualTo("redirect:/users");
      assertThat(mavContainer.getStatus()).isNull();
      assertThat(response.getHeader("Retry-After")).isEqualTo("30");
      assertThat(mavContainer.getModel())
          .doesNotContainKeys(
              EitherPathReturnValueHandler.LEFT_ATTRIBUTE,
              EitherPathReturnValueHandler.STATUS_ATTRIBUTE,
              EitherPathReturnValueHandler.ERROR_ATTRIBUTE);
    }

    @Test
    @DisplayName("of a status with no reason phrase gets Spring Boot's fallback for one")
    void unknownReasonPhrase() throws Exception {
      handle(Views.class, "viewName", Either.left(new Unusual()));

      assertThat(mavContainer.getModel())
          .containsEntry(EitherPathReturnValueHandler.ERROR_ATTRIBUTE, "Http Status 499");
    }

    @Test
    @DisplayName("declaring a status that forbids a body is written with no view")
    void bodiless() throws Exception {
      handle(Views.class, "viewName", Either.left(new NotModifiedFailure()));

      assertThat(mavContainer.isRequestHandled()).isTrue();
      assertThat(response.getStatus()).isEqualTo(304);
      assertThat(response.getHeader("ETag")).isEqualTo(NotModifiedFailure.ETAG);
      assertThat(mavContainer.getViewName()).isNull();
    }

    @Test
    @DisplayName("a ViewCarrier that names a blank view fails, naming its type")
    void blankCarrier() {
      assertThatThrownBy(() -> handle(Views.class, "viewName", Either.left(new FormRejected(" "))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(FormRejected.class.getName() + " is a ViewCarrier but names no view");
    }

    @Test
    @DisplayName("a collection Left takes the status its elements agree on")
    void agreedStatus() throws Exception {
      handle(
          Views.class,
          "viewName",
          Either.left(NonEmptyList.of(new FormRejected("a"), new FormRejected("b"))));

      assertThat(mavContainer.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(mavContainer.getViewName()).isEqualTo("error");
    }
  }

  @Nested
  @DisplayName("Construction")
  class Construction {

    @Test
    @DisplayName("refuses a blank error view")
    void blankErrorView() {
      assertThatThrownBy(
              () ->
                  new EitherPathReturnValueHandler(
                      JsonMapper.builder().build(),
                      400,
                      new DefaultErrorStatusCodeStrategy(Map.of()),
                      " "))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("errorView must name a view");
    }
  }

  @Test
  @DisplayName("A null return value or response renders nothing")
  void nothingToRender() throws Exception {
    handle(Views.class, "viewName", null);
    assertThat(mavContainer.isRequestHandled()).isTrue();

    ModelAndViewContainer other = new ModelAndViewContainer();
    handler.handleReturnValue(
        Either.right("users/list"),
        returnTypeOf(Views.class, "viewName"),
        other,
        new ServletWebRequest(new MockHttpServletRequest()));
    assertThat(other.isRequestHandled()).isTrue();
    assertThat(other.getViewName()).isNull();
  }

  record UserNotFoundError(String id) {}

  @ErrorStatus(422)
  record FormRejected(String viewName) implements ViewCarrier {}

  record Throttled() implements HttpStatusCarrier, HttpHeaderCarrier {
    @Override
    public int httpStatus() {
      return 429;
    }

    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", "30");
    }
  }

  @ErrorStatus(429)
  record ThrottledRedirect(String viewName) implements ViewCarrier, HttpHeaderCarrier {
    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", "30");
    }
  }

  @ErrorStatus(499)
  record Unusual() {}

  /** A Left that carries its errors and iterates over them, read whole by its view. */
  record Rejections(List<FormRejected> errors) implements Iterable<FormRejected> {
    @Override
    public Iterator<FormRejected> iterator() {
      return errors.iterator();
    }
  }

  record UserDto(String name) {}

  @SuppressWarnings("unused")
  @Controller
  static class Views {
    Either<Object, String> viewName() {
      return Either.right("users/list");
    }

    Either<Object, ModelAndView> modelAndView() {
      return Either.right(new ModelAndView("users/list"));
    }

    Either<Object, View> view() {
      return Either.right(new RedirectView("/users"));
    }

    EitherPath<Object, String> pathViewName() {
      return Path.right("users/list");
    }

    Either<Object, ? extends CharSequence> narrow() {
      return Either.right("users/list");
    }

    Either<Object, FragmentsRendering> fragments() {
      return Either.right(FragmentsRendering.fragment("users/row").build());
    }

    Either<Object, List<ModelAndView>> views() {
      return Either.right(List.of(new ModelAndView("users/row")));
    }

    Either<Object, UserDto> data() {
      return Either.right(new UserDto("a"));
    }

    Either<Object, ?> open() {
      return Either.right("users/list");
    }

    @ResponseBody
    Either<Object, String> body() {
      return Either.right("users/list");
    }
  }

  @SuppressWarnings("unused")
  @RestController
  static class Rest {
    Either<Object, String> viewName() {
      return Either.right("users/list");
    }
  }
}
