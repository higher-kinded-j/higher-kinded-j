// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.json.HkjJacksonModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * An error body keeps the type id its declared type asks for: a sealed error with
 * {@code @JsonTypeInfo} is written with the property that tells one error from another, in a body
 * and in the warnings header, and an error without the annotation is written as before.
 */
@DisplayName("An error body keeps the type id of its declared type")
class TypedErrorBodyTest {

  @JsonTypeInfo(use = JsonTypeInfo.Id.SIMPLE_NAME, property = "kind")
  sealed interface ApiError permits NotFound {}

  record NotFound(String id) implements ApiError {}

  sealed interface PlainError permits PlainNotFound {}

  record PlainNotFound(String id) implements PlainError {}

  private static final NotFound NOT_FOUND = new NotFound("a");
  private static final String TYPED = "{\"kind\":\"NotFound\",\"id\":\"a\"}";

  static class Methods {

    EitherPath<ApiError, Integer> eitherPath() {
      return Path.left(NOT_FOUND);
    }

    Either<ApiError, Integer> either() {
      return Either.left(NOT_FOUND);
    }

    Either<List<ApiError>, Integer> eitherList() {
      return Either.left(List.of(NOT_FOUND));
    }

    Either<Iterable<ApiError>, Integer> eitherIterable() {
      List<ApiError> errors = List.of(NOT_FOUND);
      return Either.left(
          new Iterable<>() {
            private boolean read;

            @Override
            public Iterator<ApiError> iterator() {
              if (read) {
                throw new IllegalStateException("read twice");
              }
              read = true;
              return errors.iterator();
            }
          });
    }

    Either<NonEmptyList<ApiError>, Integer> eitherNonEmptyList() {
      return Either.left(NonEmptyList.of(NOT_FOUND));
    }

    <E extends ApiError> Either<E, Integer> eitherTypeVariable() {
      @SuppressWarnings("unchecked")
      E error = (E) NOT_FOUND;
      return Either.left(error);
    }

    Either<?, Integer> eitherWildcard() {
      return Either.left(NOT_FOUND);
    }

    @SuppressWarnings("rawtypes")
    Either eitherRaw() {
      return Either.left(NOT_FOUND);
    }

    Either<PlainError, Integer> eitherPlain() {
      return Either.left(new PlainNotFound("a"));
    }

    EitherOrBoth<List<ApiError>, Integer> eitherOrBothLeft() {
      return EitherOrBoth.left(List.of(NOT_FOUND));
    }

    EitherOrBoth<List<ApiError>, Integer> eitherOrBothBoth() {
      return EitherOrBoth.both(List.of(NOT_FOUND), 7);
    }

    ValidationPath<List<ApiError>, Integer> invalid() {
      return Path.invalid(List.of(NOT_FOUND), Semigroups.list());
    }
  }

  abstract static class Base<E> {

    Either<List<E>, Integer> inherited() {
      @SuppressWarnings("unchecked")
      E error = (E) NOT_FOUND;
      return Either.left(List.of(error));
    }
  }

  static class Inherited extends Base<ApiError> {}

  @Controller
  static class FutureController {

    @GetMapping("/future")
    CompletableFuture<Either<ApiError, Integer>> future() {
      return CompletableFuture.completedFuture(Either.left(NOT_FOUND));
    }
  }

  private final JsonMapper mapper = JsonMapper.builder().addModule(new HkjJacksonModule()).build();

  private String eitherBody(String method) throws Exception {
    return eitherBody(mapper, Methods.class, method);
  }

  private String eitherBody(JsonMapper jsonMapper, Class<?> type, String method) throws Exception {
    Method declared = type.getDeclaredMethod(method);
    Object value = declared.invoke(type.getDeclaredConstructor().newInstance());
    MockHttpServletResponse response = new MockHttpServletResponse();
    new EitherPathReturnValueHandler(jsonMapper, 400)
        .handleReturnValue(
            value,
            new MethodParameter(declared, -1),
            new ModelAndViewContainer(),
            new ServletWebRequest(new MockHttpServletRequest(), response));
    return response.getContentAsString();
  }

  @Test
  @DisplayName("a Left keeps kind, however its error type is declared")
  void leftKeepsKind() throws Exception {
    assertThat(mapper.readTree(eitherBody("eitherPath")))
        .isEqualTo(mapper.readTree("{\"success\":false,\"error\":" + TYPED + "}"));
    assertThat(eitherBody("either")).contains(TYPED);
    assertThat(eitherBody("eitherList")).contains("[" + TYPED + "]");
    assertThat(eitherBody("eitherIterable")).contains("[" + TYPED + "]");
    assertThat(eitherBody("eitherNonEmptyList")).contains(TYPED);
    assertThat(eitherBody("eitherTypeVariable")).contains(TYPED);
  }

  @Test
  @DisplayName("a wildcard or raw declaration falls back to the error's own class")
  void wildcardAndRawKeepKind() throws Exception {
    assertThat(eitherBody("eitherWildcard")).contains(TYPED);
    assertThat(eitherBody("eitherRaw")).contains(TYPED);
  }

  @Test
  @DisplayName("a method inherited from a generic base keeps kind")
  void inheritedKeepsKind() throws Exception {
    Method declared = Base.class.getDeclaredMethod("inherited");
    MockHttpServletResponse response = new MockHttpServletResponse();
    new EitherPathReturnValueHandler(mapper, 400)
        .handleReturnValue(
            declared.invoke(new Inherited()),
            new MethodParameter(declared, -1).withContainingClass(Inherited.class),
            new ModelAndViewContainer(),
            new ServletWebRequest(new MockHttpServletRequest(), response));
    assertThat(response.getContentAsString()).contains("[" + TYPED + "]");
  }

  @Test
  @DisplayName("a CompletableFuture of an Either keeps kind")
  void futureKeepsKind() throws Exception {
    MockMvc mockMvc =
        MockMvcBuilders.standaloneSetup(new FutureController())
            .setCustomReturnValueHandlers(new EitherPathReturnValueHandler(mapper, 400))
            .build();
    MvcResult started = mockMvc.perform(get("/future")).andReturn();
    MockHttpServletResponse response =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse();
    assertThat(response.getContentAsString()).contains(TYPED);
  }

  @Test
  @DisplayName("a sealed error with no JsonTypeInfo is written as before")
  void plainErrorUnchanged() throws Exception {
    assertThat(mapper.readTree(eitherBody("eitherPlain")))
        .isEqualTo(mapper.readTree("{\"success\":false,\"error\":{\"id\":\"a\"}}"));
  }

  @Test
  @DisplayName("an EitherOrBoth keeps kind in the body and in the warnings header")
  void eitherOrBothKeepsKind() throws Exception {
    var handler = new EitherOrBothPathReturnValueHandler(mapper, 400);
    for (String method : List.of("eitherOrBothLeft", "eitherOrBothBoth")) {
      Method declared = Methods.class.getDeclaredMethod(method);
      MockHttpServletResponse response = new MockHttpServletResponse();
      handler.handleReturnValue(
          declared.invoke(new Methods()),
          new MethodParameter(declared, -1),
          new ModelAndViewContainer(),
          new ServletWebRequest(new MockHttpServletRequest(), response));
      String written =
          response.getContentAsString()
              + response.getHeader(EitherOrBothPathReturnValueHandler.WARNINGS_HEADER);
      assertThat(written).contains("[" + TYPED + "]");
    }
  }

  @Test
  @DisplayName("an Invalid keeps kind and the right errorCount")
  void invalidKeepsKind() throws Exception {
    Method declared = Methods.class.getDeclaredMethod("invalid");
    MockHttpServletResponse response = new MockHttpServletResponse();
    new ValidationPathReturnValueHandler(mapper, 400)
        .handleReturnValue(
            declared.invoke(new Methods()),
            new MethodParameter(declared, -1),
            new ModelAndViewContainer(),
            new ServletWebRequest(new MockHttpServletRequest(), response));
    assertThat(response.getContentAsString())
        .contains("[" + TYPED + "]")
        .contains("\"errorCount\":1");
  }

  @Test
  @DisplayName("another naming strategy and inclusion rule leave the envelope alone")
  void envelopeUnchanged() throws Exception {
    JsonMapper other =
        JsonMapper.builder()
            .addModule(new HkjJacksonModule())
            .propertyNamingStrategy(PropertyNamingStrategies.UPPER_CAMEL_CASE)
            .changeDefaultPropertyInclusion(
                inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_DEFAULT))
            .build();
    assertThat(eitherBody(other, Methods.class, "either"))
        .contains("\"success\":false")
        .contains("\"error\":{\"kind\":\"NotFound\",\"Id\":\"a\"}");
  }
}
