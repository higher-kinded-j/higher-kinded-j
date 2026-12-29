// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link EitherPathReturnValueHandler}.
 *
 * <p>Verifies HTTP response mapping for EitherPath return types using Jackson 3.x.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EitherPathReturnValueHandler Tests")
class EitherPathReturnValueHandlerTest {

  @Mock private HttpServletResponse response;

  @Mock private NativeWebRequest webRequest;

  @Mock private MethodParameter returnType;

  @Mock private ModelAndViewContainer mavContainer;

  private EitherPathReturnValueHandler handler;
  private StringWriter stringWriter;
  private PrintWriter printWriter;
  private JsonMapper jsonMapper;

  @BeforeEach
  void setUp() throws Exception {
    jsonMapper = JsonMapper.builder().build();
    handler = new EitherPathReturnValueHandler(jsonMapper, HttpStatus.BAD_REQUEST.value());

    stringWriter = new StringWriter();
    printWriter = new PrintWriter(stringWriter);

    // Lenient stubs - not all tests use handleReturnValue
    lenient().when(webRequest.getNativeResponse(HttpServletResponse.class)).thenReturn(response);
    lenient().when(response.getWriter()).thenReturn(printWriter);
  }

  @Nested
  @DisplayName("supportsReturnType Tests")
  class SupportsReturnTypeTests {

    @Test
    @DisplayName("Should support EitherPath return type")
    void shouldSupportEitherPathReturnType() {
      doReturn(EitherPath.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should not support non-EitherPath return type")
    void shouldNotSupportNonEitherPathReturnType() {
      doReturn(String.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isFalse();
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Right (Success) Tests")
  class RightValueTests {

    @Test
    @DisplayName("Should handle Right value with HTTP 200")
    void shouldHandleRightValueWith200() throws Exception {
      TestUser user = new TestUser("1", "alice@example.com");
      EitherPath<String, TestUser> path = Path.right(user);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      verify(response).setContentType(MediaType.APPLICATION_JSON_VALUE);
      verify(mavContainer).setRequestHandled(true);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"id\":\"1\"");
      assertThat(json).contains("\"email\":\"alice@example.com\"");
    }

    @Test
    @DisplayName("A Right(Unit) writes no body at the resolved status")
    void rightUnitWritesNoBody() throws Exception {
      EitherPath<String, Unit> path = Path.right(Unit.INSTANCE);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      verify(response, never()).setContentType(anyString());
      printWriter.flush();
      assertThat(stringWriter.toString()).isEmpty();
    }

    @Test
    @DisplayName("Should handle Right value with null response gracefully")
    void shouldHandleRightValueWithNullResponse() throws Exception {
      when(webRequest.getNativeResponse(HttpServletResponse.class)).thenReturn(null);
      EitherPath<String, TestUser> path = Path.right(new TestUser("1", "test@example.com"));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
      verify(response, never()).setStatus(anyInt());
    }

    @Test
    @DisplayName("Should serialise Right value with complex object")
    void shouldSerializeRightValueWithComplexObject() throws Exception {
      TestComplexObject obj = new TestComplexObject("test", 42, true);
      EitherPath<String, TestComplexObject> path = Path.right(obj);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"name\":\"test\"");
      assertThat(json).contains("\"value\":42");
      assertThat(json).contains("\"active\":true");
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Left (Error) Tests")
  class LeftValueTests {

    @Test
    @DisplayName("Should handle Left value with default error status")
    void shouldHandleLeftValueWithDefaultStatus() throws Exception {
      EitherPath<String, TestUser> path = Path.left("Error occurred");

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.BAD_REQUEST.value());
      verify(response).setContentType(MediaType.APPLICATION_JSON_VALUE);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
      assertThat(json).contains("\"error\":\"Error occurred\"");
    }

    @Test
    @DisplayName("Should handle UserNotFoundError with HTTP 404")
    void shouldHandleUserNotFoundErrorWith404() throws Exception {
      TestUserNotFoundError error = new TestUserNotFoundError("123");
      EitherPath<TestUserNotFoundError, TestUser> path = Path.left(error);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.NOT_FOUND.value());

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
    }

    @Test
    @DisplayName("Should handle ValidationError with HTTP 400")
    void shouldHandleValidationErrorWith400() throws Exception {
      TestValidationError error = new TestValidationError("Invalid input");
      EitherPath<TestValidationError, TestUser> path = Path.left(error);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.BAD_REQUEST.value());

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
    }

    @Test
    @DisplayName("Should handle AuthorizationError with HTTP 403")
    void shouldHandleAuthorizationErrorWith403() throws Exception {
      TestAuthorizationError error = new TestAuthorizationError("Access denied");
      EitherPath<TestAuthorizationError, TestUser> path = Path.left(error);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @DisplayName("Should handle AuthenticationError with HTTP 401")
    void shouldHandleAuthenticationErrorWith401() throws Exception {
      TestAuthenticationError error = new TestAuthenticationError("Not authenticated");
      EitherPath<TestAuthenticationError, TestUser> path = Path.left(error);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.UNAUTHORIZED.value());
    }
  }

  @Nested
  @DisplayName("Custom Default Status Tests")
  class CustomDefaultStatusTests {

    @Test
    @DisplayName("Should use custom default error status")
    void shouldUseCustomDefaultErrorStatus() throws Exception {
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(jsonMapper, 500);
      EitherPath<String, TestUser> path = Path.left("Generic error");

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(500);
    }

    @Test
    @DisplayName(
        "Should route non-heuristic-matching domain errors to the custom default (issue #490)")
    void shouldRouteUnmatchedDomainErrorsToConfiguredDefault() throws Exception {
      // Reproduces the scenario from issue #490: a record whose simple name contains none
      // of the heuristic substrings (NotFound / Validation / Invalid / Forbidden /
      // "Authorization" / Authentication / Unauthorized) must fall through to the configured
      // default status — 500 here — not the hardcoded 400 default.
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(jsonMapper, 500);
      DuplicateError error = new DuplicateError("x");
      EitherPath<DuplicateError, TestUser> path = Path.left(error);

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(500);
    }
  }

  @Nested
  @DisplayName("Edge Cases")
  class EdgeCaseTests {

    @Test
    @DisplayName("Should handle null returnValue gracefully")
    void shouldHandleNullReturnValue() throws Exception {
      handler.handleReturnValue(null, returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
      verify(response, never()).setStatus(anyInt());
    }

    @Test
    @DisplayName("Should handle non-EitherPath returnValue gracefully")
    void shouldHandleNonEitherPathReturnValue() throws Exception {
      String notAnEitherPath = "just a string";

      handler.handleReturnValue(notAnEitherPath, returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
      verify(response, never()).setStatus(anyInt());
    }
  }

  @Nested
  @DisplayName("@ResponseStatus Tests")
  class ResponseStatusTests {

    private MethodParameter methodParamFor(String methodName) throws Exception {
      Method method = SampleController.class.getDeclaredMethod(methodName);
      return new MethodParameter(method, -1);
    }

    @Test
    @DisplayName("Should honour @ResponseStatus(CREATED) on POST handler")
    void shouldHonorCreatedStatus() throws Exception {
      MethodParameter rt = methodParamFor("createUser");
      TestUser user = new TestUser("1", "alice@example.com");
      EitherPath<String, TestUser> path = Path.right(user);

      handler.handleReturnValue(path, rt, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.CREATED.value());
      verify(response).setContentType(MediaType.APPLICATION_JSON_VALUE);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"id\":\"1\"");
    }

    @Test
    @DisplayName("Should honour @ResponseStatus(NO_CONTENT) on DELETE handler and skip body")
    void shouldHonorNoContentStatus() throws Exception {
      MethodParameter rt = methodParamFor("deleteUser");
      EitherPath<String, String> path = Path.right("deleted");

      handler.handleReturnValue(path, rt, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.NO_CONTENT.value());
      verify(response, never()).setContentType(anyString());

      printWriter.flush();
      assertThat(stringWriter.toString()).isEmpty();
    }

    @Test
    @DisplayName("Should still use error status for Left values even with @ResponseStatus")
    void shouldUseErrorStatusForLeftValues() throws Exception {
      MethodParameter rt = methodParamFor("createUser");
      TestUserNotFoundError error = new TestUserNotFoundError("123");
      EitherPath<TestUserNotFoundError, TestUser> path = Path.left(error);

      handler.handleReturnValue(path, rt, mavContainer, webRequest);

      // Left maps to 404 via ErrorStatusCodeMapper regardless of method's @ResponseStatus
      verify(response).setStatus(HttpStatus.NOT_FOUND.value());
    }
  }

  @Nested
  @DisplayName("Status mapping table (issue: hkj.web.error-status-mappings was unwired)")
  class ErrorStatusMappingTests {

    @Test
    @DisplayName("Simple-name mapping wins over heuristic and produces 409")
    void simpleNameMappingWins() throws Exception {
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(
              jsonMapper,
              500,
              new DefaultErrorStatusCodeStrategy(Map.of("MfaAlreadyEnrolledError", 409)));
      EitherPath<MfaAlreadyEnrolledError, TestUser> path =
          Path.left(new MfaAlreadyEnrolledError("user-1"));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(409);
    }

    @Test
    @DisplayName("Mapping overrides a heuristic match (e.g. Invalid → 401 instead of 400)")
    void mappingOverridesHeuristic() throws Exception {
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(
              jsonMapper,
              500,
              new DefaultErrorStatusCodeStrategy(Map.of("MfaCodeInvalidError", 401)));
      EitherPath<MfaCodeInvalidError, TestUser> path = Path.left(new MfaCodeInvalidError("E_BAD"));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(401);
    }

    @Test
    @DisplayName("Custom strategy bean replaces default resolution entirely")
    void customStrategyBean() throws Exception {
      ErrorStatusCodeStrategy strategy =
          (error, defaultStatus) ->
              error instanceof MfaThrottledError t && t.retryAfterSeconds() > 60 ? 503 : 429;
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(jsonMapper, 500, strategy);

      EitherPath<MfaThrottledError, TestUser> retryShort = Path.left(new MfaThrottledError(30));
      customHandler.handleReturnValue(retryShort, returnType, mavContainer, webRequest);
      verify(response).setStatus(429);
    }

    @Test
    @DisplayName("Unmatched error with mappings + strategy still falls back to default")
    void unmatchedFallsBack() throws Exception {
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(
              jsonMapper, 599, new DefaultErrorStatusCodeStrategy(Map.of("Other", 999)));
      EitherPath<DuplicateError, TestUser> path = Path.left(new DuplicateError("x"));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(599);
    }
  }

  @Nested
  @DisplayName("HttpHeaderCarrier integration (Retry-After et al.)")
  class HeaderInjectionTests {

    @Test
    @DisplayName("Left value implementing HttpHeaderCarrier surfaces its headers")
    void writesRetryAfterHeader() throws Exception {
      EitherPathReturnValueHandler customHandler =
          new EitherPathReturnValueHandler(
              jsonMapper,
              500,
              new DefaultErrorStatusCodeStrategy(Map.of("MfaThrottledError", 429)));
      EitherPath<MfaThrottledError, TestUser> path = Path.left(new MfaThrottledError(45));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(429);
      verify(response).addHeader("Retry-After", "45");
    }

    @Test
    @DisplayName("Plain Left value (no carrier) sets no extra headers")
    void noHeadersForPlainError() throws Exception {
      EitherPath<String, TestUser> path = Path.left("plain");
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response, never()).addHeader(anyString(), anyString());
    }
  }

  @Nested
  @DisplayName("A status the Left declares for itself")
  class DeclaredStatusTests {

    /** Builds a handler whose strategy always answers 418, to show when the strategy is reached. */
    private EitherPathReturnValueHandler teapotHandler() {
      return new EitherPathReturnValueHandler(jsonMapper, 500, (error, defaultStatus) -> 418);
    }

    @Test
    @DisplayName("An HttpStatusCarrier Left is written with its status, not the strategy's")
    void carrierWinsOverStrategy() throws Exception {
      teapotHandler()
          .handleReturnValue(
              Path.left(new RejectedError(409)), returnType, mavContainer, webRequest);

      verify(response).setStatus(409);
    }

    @Test
    @DisplayName("A declared status that forbids a body is written with its headers and no body")
    void bodilessStatusWritesNoBody() throws Exception {
      teapotHandler()
          .handleReturnValue(
              Path.left(new NotModifiedFailure()), returnType, mavContainer, webRequest);

      verify(response).setStatus(304);
      verify(response).addHeader("ETag", NotModifiedFailure.ETAG);
      verify(response, never()).getWriter();
    }

    @Test
    @DisplayName("@ErrorStatus wins over a mapping-table entry for the same class")
    void annotationWinsOverMappingTable() throws Exception {
      EitherPathReturnValueHandler mappedHandler =
          new EitherPathReturnValueHandler(
              jsonMapper, 500, new DefaultErrorStatusCodeStrategy(Map.of("GoneError", 404)));

      mappedHandler.handleReturnValue(
          Path.left(new GoneError("x")), returnType, mavContainer, webRequest);

      verify(response).setStatus(410);
    }

    @Test
    @DisplayName("A collection Left takes the status its elements agree on")
    void collectionTakesAgreedStatus() throws Exception {
      teapotHandler()
          .handleReturnValue(
              Path.left(NonEmptyList.of(new GoneError("a"), new GoneError("b"))),
              returnType,
              mavContainer,
              webRequest);

      verify(response).setStatus(410);
    }

    @Test
    @DisplayName(
        "An Iterable Left that declares its own status keeps it, though the handler copies it")
    void iterableLeftKeepsItsOwnDeclaration() throws Exception {
      teapotHandler()
          .handleReturnValue(
              Path.left(new ProblemBag(List.of("a", "b"))), returnType, mavContainer, webRequest);

      verify(response).setStatus(422);
      printWriter.flush();
      assertThat(stringWriter.toString()).contains("[\"a\",\"b\"]");
    }

    @Test
    @DisplayName("A one-shot Iterable Left takes its elements' status and keeps them in the body")
    void oneShotLeftKeepsEveryElement() throws Exception {
      Iterable<GoneError> oneShot = Stream.of(new GoneError("a"), new GoneError("b"))::iterator;

      teapotHandler().handleReturnValue(Path.left(oneShot), returnType, mavContainer, webRequest);

      verify(response).setStatus(410);
      printWriter.flush();
      assertThat(stringWriter.toString()).contains("\"a\"").contains("\"b\"");
    }

    @Test
    @DisplayName("A collection Left whose elements disagree goes to the strategy")
    void disagreeingCollectionGoesToStrategy() throws Exception {
      teapotHandler()
          .handleReturnValue(
              Path.left(List.of(new GoneError("a"), new RejectedError(409))),
              returnType,
              mavContainer,
              webRequest);

      verify(response).setStatus(418);
    }

    @Test
    @DisplayName("A declared status outside 100 to 999 fails the response")
    void outOfRangeFails() {
      assertThatThrownBy(
              () ->
                  teapotHandler()
                      .handleReturnValue(
                          Path.left(new RejectedError(42)), returnType, mavContainer, webRequest))
          .isInstanceOf(RuntimeException.class)
          .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("A strategy's answer outside 100 to 999 fails the response, naming the error type")
    void outOfRangeStrategyAnswerFails() {
      EitherPathReturnValueHandler badStrategyHandler =
          new EitherPathReturnValueHandler(jsonMapper, 500, (error, defaultStatus) -> 4220);

      assertThatThrownBy(
              () ->
                  badStrategyHandler.handleReturnValue(
                      Path.left(new DuplicateError("x")), returnType, mavContainer, webRequest))
          .isInstanceOf(RuntimeException.class)
          .hasRootCauseInstanceOf(IllegalStateException.class)
          .hasRootCauseMessage(
              "An ErrorStatusCodeStrategy gives "
                  + DuplicateError.class.getName()
                  + " the HTTP status 4220, but a status code is a three-digit number from 100 to"
                  + " 999");
    }
  }

  @Nested
  @DisplayName("Metrics")
  class MetricsTests {

    @Mock private HkjMetricsService metrics;

    private EitherPathReturnValueHandler measured() {
      return new EitherPathReturnValueHandler(
          jsonMapper, 400, new DefaultErrorStatusCodeStrategy(Map.of()), "error", metrics);
    }

    private String written() {
      printWriter.flush();
      return stringWriter.toString();
    }

    @Test
    @DisplayName("A Right is recorded before it is written")
    void rightBeforeTheWrite() {
      measured()
          .handleReturnValue(
              Path.right(new TestUser("1", "a@b.com")), returnType, mavContainer, webRequest);

      InOrder order = inOrder(metrics, response);
      order.verify(metrics).recordEitherSuccess();
      order.verify(response).setStatus(200);
      assertThat(written()).contains("a@b.com");
      verifyNoMoreInteractions(metrics);
    }

    @Test
    @DisplayName("A Left is recorded by its class before it is written")
    void leftBeforeTheWrite() {
      measured()
          .handleReturnValue(Path.left(new GoneError("7")), returnType, mavContainer, webRequest);

      InOrder order = inOrder(metrics, response);
      order.verify(metrics).recordEitherError("GoneError");
      order.verify(response).setStatus(410);
      assertThat(written()).contains("\"success\":false");
      verifyNoMoreInteractions(metrics);
    }

    @Test
    @DisplayName("A metrics call that throws is logged, and the Right is still written")
    void failureToRecordARight() {
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metrics)
          .recordEitherSuccess();

      try (CapturedLog log = CapturedLog.of(EitherPathReturnValueHandler.class)) {
        measured()
            .handleReturnValue(
                Path.right(new TestUser("1", "a@b.com")), returnType, mavContainer, webRequest);

        verify(response).setStatus(200);
        assertThat(written()).contains("a@b.com");
        assertThat(log.events())
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("Failed to record an Either's outcome");
      }
    }

    @Test
    @DisplayName("A null metrics service is refused: the constructor without one counts nothing")
    void nullMetricsServiceIsRefused() {
      assertThatThrownBy(
              () ->
                  new EitherPathReturnValueHandler(
                      jsonMapper, 400, new DefaultErrorStatusCodeStrategy(Map.of()), "error", null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("metricsService must not be null");
    }

    @Test
    @DisplayName("Nothing is recorded where there is no Either to answer with")
    void nothingToCount() {
      measured().handleReturnValue(null, returnType, mavContainer, webRequest);

      verifyNoInteractions(metrics);
    }
  }

  // Test DTOs
  record TestUser(String id, String email) {}

  record TestComplexObject(String name, int value, boolean active) {}

  /** Carries a status decided per value. */
  record RejectedError(int httpStatus) implements HttpStatusCarrier {}

  /** An error bag that is Iterable but not a Collection, so the handler copies it to a list. */
  @ErrorStatus(422)
  record ProblemBag(List<String> problems) implements Iterable<String> {
    @Override
    public Iterator<String> iterator() {
      return problems.iterator();
    }
  }

  /** Declares its status on the type; the mapping table would otherwise answer 404. */
  @ErrorStatus(410)
  record GoneError(String id) {}

  record TestUserNotFoundError(String userId) {}

  record TestValidationError(String message) {}

  record TestAuthorizationError(String message) {}

  record TestAuthenticationError(String message) {}

  /** A domain error whose simple name matches no heuristic substring (issue #490). */
  record DuplicateError(String id) {}

  /** Conflict error with no heuristic match — relies on explicit mapping. */
  record MfaAlreadyEnrolledError(String userId) {}

  /** Heuristic match (Invalid token) but adopters may want 401 via override. */
  record MfaCodeInvalidError(String code) {}

  /** Throttling error that surfaces a Retry-After header. */
  record MfaThrottledError(int retryAfterSeconds) implements HttpHeaderCarrier {
    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", Integer.toString(retryAfterSeconds));
    }
  }

  @SuppressWarnings("unused")
  @RestController
  static class SampleController {
    @ResponseStatus(HttpStatus.CREATED)
    public EitherPath<String, TestUser> createUser() {
      return Path.right(new TestUser("1", "a@b.com"));
    }

    @ResponseStatus(HttpStatus.NO_CONTENT)
    public EitherPath<String, String> deleteUser() {
      return Path.right("deleted");
    }
  }
}
