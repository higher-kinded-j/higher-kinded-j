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
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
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
 * Tests for {@link IOPathReturnValueHandler}.
 *
 * <p>Verifies HTTP response mapping for IOPath return types with deferred execution.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("IOPathReturnValueHandler Tests")
class IOPathReturnValueHandlerTest {

  @Mock private HttpServletResponse response;

  @Mock private NativeWebRequest webRequest;

  @Mock private MethodParameter returnType;

  @Mock private ModelAndViewContainer mavContainer;

  private IOPathReturnValueHandler handler;
  private StringWriter stringWriter;
  private PrintWriter printWriter;
  private JsonMapper jsonMapper;

  @BeforeEach
  void setUp() throws Exception {
    jsonMapper = JsonMapper.builder().build();
    handler =
        new IOPathReturnValueHandler(jsonMapper, HttpStatus.INTERNAL_SERVER_ERROR.value(), false);

    stringWriter = new StringWriter();
    printWriter = new PrintWriter(stringWriter);

    lenient().when(webRequest.getNativeResponse(HttpServletResponse.class)).thenReturn(response);
    lenient().when(response.getWriter()).thenReturn(printWriter);
  }

  @Nested
  @DisplayName("supportsReturnType Tests")
  class SupportsReturnTypeTests {

    @Test
    @DisplayName("Should support IOPath return type")
    void shouldSupportIOPathReturnType() {
      doReturn(IOPath.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should not support non-IOPath return type")
    void shouldNotSupportNonIOPathReturnType() {
      doReturn(String.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isFalse();
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Successful Execution Tests")
  class SuccessfulExecutionTests {

    @Test
    @DisplayName("An IO whose supplier returns null writes the failure status")
    void ioNullWritesTheFailure() throws Exception {
      IOPath<String> path = Path.io(() -> null);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
      printWriter.flush();
      assertThat(stringWriter.toString()).contains("\"success\":false");
    }

    @Test
    @DisplayName("An IO that succeeds with Unit writes no body at the resolved status")
    void ioUnitWritesNoBody() throws Exception {
      IOPath<Unit> path = Path.ioRunnable(() -> {});

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      verify(response, never()).setContentType(anyString());
      printWriter.flush();
      assertThat(stringWriter.toString()).isEmpty();
    }

    @Test
    @DisplayName("Should handle successful IO execution with HTTP 200")
    void shouldHandleSuccessfulIOExecutionWith200() throws Exception {
      TestUser user = new TestUser("1", "alice@example.com");
      IOPath<TestUser> path = Path.io(() -> user);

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
    @DisplayName("Should handle ioPure with HTTP 200")
    void shouldHandleIOPureWith200() throws Exception {
      IOPath<Integer> path = Path.ioPure(42);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.OK.value());
      printWriter.flush();
      assertThat(stringWriter.toString()).isEqualTo("42");
    }

    @Test
    @DisplayName("Should execute IO lazily at handler time")
    void shouldExecuteIOLazilyAtHandlerTime() throws Exception {
      int[] counter = {0};
      IOPath<Integer> path =
          Path.io(
              () -> {
                counter[0]++;
                return counter[0];
              });

      // IO should not be executed yet
      assertThat(counter[0]).isEqualTo(0);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      // IO should be executed once during handling
      assertThat(counter[0]).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Failed Execution Tests")
  class FailedExecutionTests {

    @Test
    @DisplayName("Should handle IO failure with HTTP 500 and hidden details")
    void shouldHandleIOFailureWith500AndHiddenDetails() throws Exception {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new RuntimeException("Database connection failed");
              });

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
      verify(response).setContentType(MediaType.APPLICATION_JSON_VALUE);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
      assertThat(json).contains("\"error\":\"An error occurred during execution\"");
      assertThat(json).doesNotContain("Database connection failed");
    }

    @Test
    @DisplayName("Should include exception details when configured")
    void shouldIncludeExceptionDetailsWhenConfigured() throws Exception {
      IOPathReturnValueHandler detailedHandler =
          new IOPathReturnValueHandler(jsonMapper, HttpStatus.INTERNAL_SERVER_ERROR.value(), true);
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new IllegalStateException("Invalid state detected");
              });

      detailedHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"success\":false");
      assertThat(json).contains("\"type\":\"IllegalStateException\"");
      assertThat(json).contains("\"message\":\"Invalid state detected\"");
    }

    @Test
    @DisplayName("Should use custom failure status")
    void shouldUseCustomFailureStatus() throws Exception {
      IOPathReturnValueHandler customHandler =
          new IOPathReturnValueHandler(jsonMapper, HttpStatus.SERVICE_UNAVAILABLE.value(), false);
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new RuntimeException("Service unavailable");
              });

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
    @DisplayName("Should handle non-IOPath returnValue gracefully")
    void shouldHandleNonIOPathReturnValue() throws Exception {
      handler.handleReturnValue("not an IOPath", returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
      verify(response, never()).setStatus(anyInt());
    }

    @Test
    @DisplayName("Should handle exception with null message")
    void shouldHandleExceptionWithNullMessage() throws Exception {
      IOPathReturnValueHandler detailedHandler =
          new IOPathReturnValueHandler(jsonMapper, 500, true);
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new RuntimeException((String) null);
              });

      detailedHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      printWriter.flush();
      String json = stringWriter.toString();
      assertThat(json).contains("\"message\":\"No message\"");
    }

    @Test
    @DisplayName("Should handle null response gracefully")
    void shouldHandleNullResponseGracefully() throws Exception {
      when(webRequest.getNativeResponse(HttpServletResponse.class)).thenReturn(null);
      IOPath<String> path = Path.ioPure("test");

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(mavContainer).setRequestHandled(true);
    }
  }

  @Nested
  @DisplayName("HttpHeaderCarrier integration")
  class HeaderInjectionTests {

    @Test
    @DisplayName("Failure throwable that implements HttpHeaderCarrier surfaces its headers")
    void writesRetryAfter() throws Exception {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new ThrottledFailure(45);
              });

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      verify(response).addHeader("Retry-After", "45");
    }

    @Test
    @DisplayName("Plain failure sets no extra headers")
    void noHeadersForPlainFailure() throws Exception {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new RuntimeException("boom");
              });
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
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new UnavailableFailure();
              });
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).setStatus(503);
    }

    @Test
    @DisplayName("A declared status that forbids a body is written with its headers and no body")
    void bodilessStatusWritesNoBody() throws Exception {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new NotModifiedFailure();
              });
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      verify(response).setStatus(304);
      verify(response).addHeader("ETag", NotModifiedFailure.ETAG);
      verify(response, never()).getWriter();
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

  @Nested
  @DisplayName("Logging a failure by the status it is written with")
  class FailureLoggingTests {

    @Test
    @DisplayName("A declared status outside 100 to 999 logs the original failure at ERROR")
    void outOfRangeDeclaredStatusLogsTheOriginalFailure() {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new OutOfRangeFailure();
              });

      try (CapturedLog log = CapturedLog.of(IOPathReturnValueHandler.class)) {
        assertThatThrownBy(
                () -> handler.handleReturnValue(path, returnType, mavContainer, webRequest))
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

    @Test
    @DisplayName("A declared 4xx is one WARN line naming the type, the message and the status")
    void declared4xxLogsOneWarnLine() throws Exception {
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new ConflictFailure();
              });

      try (CapturedLog log = CapturedLog.of(IOPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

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
      IOPath<TestUser> path =
          Path.io(
              () -> {
                throw new UnavailableFailure();
              });

      try (CapturedLog log = CapturedLog.of(IOPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(UnavailableFailure.class.getName());
      }
    }
  }

  // Test DTOs
  record TestUser(String id, String email) {}
}
