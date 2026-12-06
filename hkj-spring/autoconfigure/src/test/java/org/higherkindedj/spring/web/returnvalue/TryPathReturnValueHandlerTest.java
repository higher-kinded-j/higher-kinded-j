// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link TryPathReturnValueHandler}.
 *
 * <p>Verifies HTTP response mapping for TryPath return types.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("TryPathReturnValueHandler Tests")
class TryPathReturnValueHandlerTest {

  @Mock private HttpServletResponse response;

  @Mock private NativeWebRequest webRequest;

  @Mock private MethodParameter returnType;

  @Mock private ModelAndViewContainer mavContainer;

  private TryPathReturnValueHandler handler;
  private StringWriter stringWriter;
  private PrintWriter printWriter;
  private JsonMapper jsonMapper;

  @BeforeEach
  void setUp() throws Exception {
    jsonMapper = JsonMapper.builder().build();
    handler =
        new TryPathReturnValueHandler(jsonMapper, HttpStatus.INTERNAL_SERVER_ERROR.value(), false);

    stringWriter = new StringWriter();
    printWriter = new PrintWriter(stringWriter);

    lenient().when(webRequest.getNativeResponse(HttpServletResponse.class)).thenReturn(response);
    lenient().when(response.getWriter()).thenReturn(printWriter);
  }

  @Nested
  @DisplayName("supportsReturnType Tests")
  class SupportsReturnTypeTests {

    @Test
    @DisplayName("Should support TryPath return type")
    void shouldSupportTryPathReturnType() {
      doReturn(TryPath.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should not support non-TryPath return type")
    void shouldNotSupportNonTryPathReturnType() {
      doReturn(String.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isFalse();
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Success Tests")
  class SuccessValueTests {

    @Test
    @DisplayName("Should handle Success value with HTTP 200")
    void shouldHandleSuccessValueWith200() throws Exception {
      TestUser user = new TestUser("1", "alice@example.com");
      TryPath<TestUser> path = Path.success(user);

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
    @DisplayName("A Success(Unit) writes no body at the resolved status")
    void successUnitWritesNoBody() throws Exception {
      TryPath<Unit> path = Path.success(Unit.INSTANCE);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      verify(response, never()).setContentType(anyString());
      printWriter.flush();
      assertThat(stringWriter.toString()).isEmpty();
    }

    @Test
    @DisplayName("Should handle Success from tryOf supplier")
    void shouldHandleSuccessFromTryOf() throws Exception {
      TryPath<Integer> path = Path.tryOf(() -> 42);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      printWriter.flush();
      assertThat(stringWriter.toString()).isEqualTo("42");
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Failure Tests")
  class FailureValueTests {

    @Test
    @DisplayName("Should handle Failure with HTTP 500 and hidden details")
    void shouldHandleFailureWith500AndHiddenDetails() throws Exception {
      TryPath<TestUser> path = Path.failure(new RuntimeException("Database error"));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
      verify(response).setContentType(MediaType.APPLICATION_JSON_VALUE);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
      assertThat(json).contains("\"error\":\"An internal error occurred\"");
      assertThat(json).doesNotContain("Database error");
    }

    @Test
    @DisplayName("Should include exception details when configured")
    void shouldIncludeExceptionDetailsWhenConfigured() throws Exception {
      TryPathReturnValueHandler detailedHandler =
          new TryPathReturnValueHandler(jsonMapper, HttpStatus.INTERNAL_SERVER_ERROR.value(), true);
      TryPath<TestUser> path = Path.failure(new IllegalArgumentException("Invalid ID format"));

      detailedHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
      assertThat(json).contains("\"type\":\"IllegalArgumentException\"");
      assertThat(json).contains("\"message\":\"Invalid ID format\"");
    }

    @Test
    @DisplayName("Should handle failure from tryOf with throwing supplier")
    void shouldHandleFailureFromTryOf() throws Exception {
      TryPath<Integer> path =
          Path.tryOf(
              () -> {
                throw new ArithmeticException("Division by zero");
              });

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
    }

    @Test
    @DisplayName("Should use custom failure status")
    void shouldUseCustomFailureStatus() throws Exception {
      TryPathReturnValueHandler customHandler =
          new TryPathReturnValueHandler(jsonMapper, HttpStatus.SERVICE_UNAVAILABLE.value(), false);
      TryPath<TestUser> path = Path.failure(new RuntimeException("Service down"));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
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
    @DisplayName("Should handle non-TryPath returnValue gracefully")
    void shouldHandleNonTryPathReturnValue() throws Exception {
      handler.handleReturnValue("not a TryPath", returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
      verify(response, never()).setStatus(anyInt());
    }

    @Test
    @DisplayName("Should handle exception with null message")
    void shouldHandleExceptionWithNullMessage() throws Exception {
      TryPathReturnValueHandler detailedHandler =
          new TryPathReturnValueHandler(jsonMapper, 500, true);
      TryPath<TestUser> path = Path.failure(new RuntimeException((String) null));

      detailedHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"message\":\"No message\"");
    }
  }

  @Nested
  @DisplayName("HttpHeaderCarrier integration")
  class HeaderInjectionTests {

    @Test
    @DisplayName("Failure throwable that implements HttpHeaderCarrier surfaces its headers")
    void writesRetryAfter() throws Exception {
      TryPath<TestUser> path = Path.failure(new ThrottledFailure(45));
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).addHeader("Retry-After", "45");
    }

    @Test
    @DisplayName("Plain failure sets no extra headers")
    void noHeadersForPlainFailure() throws Exception {
      TryPath<TestUser> path = Path.failure(new RuntimeException("boom"));
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response, never()).addHeader(anyString(), anyString());
    }
  }

  @Nested
  @DisplayName("A status the failure declares for itself")
  class DeclaredStatusTests {

    @Test
    @DisplayName("@ErrorStatus on the failure's type replaces the failure status")
    void annotatedFailureDeclaresStatus() throws Exception {
      TryPath<TestUser> path = Path.failure(new UnavailableFailure());
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).setStatus(503);
    }

    @Test
    @DisplayName("An HttpStatusCarrier failure is written with the status it carries")
    void carrierFailureDeclaresStatus() throws Exception {
      TryPath<TestUser> path = Path.failure(new RejectedFailure(409));
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).setStatus(409);
    }

    @Test
    @DisplayName("A declared status that forbids a body is written with its headers and no body")
    void bodilessStatusWritesNoBody() throws Exception {
      TryPath<TestUser> path = Path.failure(new NotModifiedFailure());
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).setStatus(304);
      verify(response).addHeader("ETag", NotModifiedFailure.ETAG);
      verify(response, never()).getWriter();
    }
  }

  @Nested
  @DisplayName("Logging a failure by the status it is written with")
  class FailureLoggingTests {

    @Test
    @DisplayName("A declared 4xx is one WARN line naming the type, the message and the status")
    void declared4xxLogsOneWarnLine() throws Exception {
      try (CapturedLog log = CapturedLog.of(TryPathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.failure(new ConflictFailure()), returnType, mavContainer, webRequest);

        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
            .contains(ConflictFailure.class.getName())
            .contains("409")
            .contains("conflict");
        assertThat(event.getThrowableProxy()).isNull();
      }
    }

    @Test
    @DisplayName("A 5xx is still an ERROR with its stack trace")
    void serverErrorStaysAtError() throws Exception {
      try (CapturedLog log = CapturedLog.of(TryPathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.failure(new UnavailableFailure()), returnType, mavContainer, webRequest);

        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(UnavailableFailure.class.getName());
      }
    }

    @Test
    @DisplayName("A declared status outside 100 to 999 logs the original failure at ERROR")
    void outOfRangeDeclaredStatusLogsTheOriginalFailure() {
      OutOfRangeFailure failure = new OutOfRangeFailure();
      try (CapturedLog log = CapturedLog.of(TryPathReturnValueHandler.class)) {
        assertThatThrownBy(
                () ->
                    handler.handleReturnValue(
                        Path.failure(failure), returnType, mavContainer, webRequest))
            .isInstanceOf(RuntimeException.class)
            .hasMessage(FailureLog.WRITE_FAILED)
            .hasCauseInstanceOf(IllegalStateException.class);

        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(OutOfRangeFailure.class.getName());
      }
    }
  }

  /** Test exception that surfaces a Retry-After header via {@link HttpHeaderCarrier}. */
  static class ThrottledFailure extends RuntimeException implements HttpHeaderCarrier {
    private final int seconds;

    ThrottledFailure(int seconds) {
      super("throttled");
      this.seconds = seconds;
    }

    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", Integer.toString(seconds));
    }
  }

  /** A failure that carries a status decided per value. */
  static class RejectedFailure extends RuntimeException implements HttpStatusCarrier {
    private final int httpStatus;

    RejectedFailure(int httpStatus) {
      super("rejected");
      this.httpStatus = httpStatus;
    }

    @Override
    public int httpStatus() {
      return httpStatus;
    }
  }

  // Test DTOs
  record TestUser(String id, String email) {}
}
