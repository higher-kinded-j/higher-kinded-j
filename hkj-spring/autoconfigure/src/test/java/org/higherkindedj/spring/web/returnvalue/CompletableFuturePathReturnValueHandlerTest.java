// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.AsyncEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests for {@link CompletableFuturePathReturnValueHandler}.
 *
 * <p>Verifies HTTP response mapping for CompletableFuturePath return types with async support.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("CompletableFuturePathReturnValueHandler Tests")
class CompletableFuturePathReturnValueHandlerTest {

  @Mock private MethodParameter returnType;

  private CompletableFuturePathReturnValueHandler handler;
  private JsonMapper jsonMapper;
  private MockHttpServletRequest mockRequest;
  private MockHttpServletResponse mockResponse;
  private ServletWebRequest webRequest;
  private ModelAndViewContainer mavContainer;

  @BeforeEach
  void setUp() throws Exception {
    jsonMapper = JsonMapper.builder().build();
    handler =
        new CompletableFuturePathReturnValueHandler(
            jsonMapper, HttpStatus.INTERNAL_SERVER_ERROR.value(), false, 30000);

    mockRequest = new MockHttpServletRequest();
    mockRequest.setAsyncSupported(true);
    mockResponse = new MockHttpServletResponse();
    webRequest = new ServletWebRequest(mockRequest, mockResponse);
    mavContainer = new ModelAndViewContainer();

    // Set up async request on the WebAsyncManager
    WebAsyncManager asyncManager = WebAsyncUtils.getAsyncManager(webRequest);
    asyncManager.setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, mockResponse));
  }

  @Nested
  @DisplayName("supportsReturnType Tests")
  class SupportsReturnTypeTests {

    @Test
    @DisplayName("Should support CompletableFuturePath return type")
    void shouldSupportCompletableFuturePathReturnType() {
      doReturn(CompletableFuturePath.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should not support non-CompletableFuturePath return type")
    void shouldNotSupportNonCompletableFuturePathReturnType() {
      doReturn(String.class).when(returnType).getParameterType();

      boolean result = handler.supportsReturnType(returnType);

      assertThat(result).isFalse();
    }
  }

  @Nested
  @DisplayName("isAsyncReturnValue Tests")
  class IsAsyncReturnValueTests {

    @Test
    @DisplayName("Should identify CompletableFuturePath as async")
    void shouldIdentifyCompletableFuturePathAsAsync() {
      CompletableFuturePath<String> path = Path.futureCompleted("test");

      boolean result = handler.isAsyncReturnValue(path, returnType);

      assertThat(result).isTrue();
    }

    @Test
    @DisplayName("Should not identify non-CompletableFuturePath as async")
    void shouldNotIdentifyNonCompletableFuturePathAsAsync() {
      String notAsync = "not async";

      boolean result = handler.isAsyncReturnValue(notAsync, returnType);

      assertThat(result).isFalse();
    }

    @Test
    @DisplayName("Should not identify null as async")
    void shouldNotIdentifyNullAsAsync() {
      boolean result = handler.isAsyncReturnValue(null, returnType);

      assertThat(result).isFalse();
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Successful Completion Tests")
  class SuccessfulCompletionTests {

    @Test
    @DisplayName("Should handle already-completed future with HTTP 200")
    void shouldHandleCompletedFutureWith200() throws Exception {
      TestUser user = new TestUser("1", "alice@example.com");
      CompletableFuturePath<TestUser> path = Path.futureCompleted(user);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
                assertThat(mockResponse.getContentType())
                    .startsWith(MediaType.APPLICATION_JSON_VALUE);
                String json = mockResponse.getContentAsString();
                assertThat(json).contains("\"id\":\"1\"");
                assertThat(json).contains("\"email\":\"alice@example.com\"");
              });
    }

    @Test
    @DisplayName("Should handle async supplier completion")
    void shouldHandleAsyncSupplierCompletion() throws Exception {
      CompletableFuturePath<Integer> path = Path.future(CompletableFuture.supplyAsync(() -> 42));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
                assertThat(mockResponse.getContentAsString()).isEqualTo("42");
              });
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Failed Completion Tests")
  class FailedCompletionTests {

    @Test
    @DisplayName("Should handle failed future with HTTP 500 and hidden details")
    void shouldHandleFailedFutureWith500AndHiddenDetails() throws Exception {
      CompletableFuturePath<TestUser> path =
          Path.futureFailed(new RuntimeException("Async operation failed"));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus())
                    .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
                assertThat(mockResponse.getContentType())
                    .startsWith(MediaType.APPLICATION_JSON_VALUE);
                String json = mockResponse.getContentAsString();
                assertThat(json).contains("\"success\":false");
                assertThat(json).contains("\"error\":\"An error occurred during async execution\"");
                assertThat(json).doesNotContain("Async operation failed");
              });
    }

    @Test
    @DisplayName("Should include exception details when configured")
    void shouldIncludeExceptionDetailsWhenConfigured() throws Exception {
      CompletableFuturePathReturnValueHandler detailedHandler =
          new CompletableFuturePathReturnValueHandler(jsonMapper, 500, true, 30000);
      CompletableFuturePath<TestUser> path =
          Path.futureFailed(new IllegalArgumentException("Invalid async input"));

      detailedHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                String json = mockResponse.getContentAsString();
                assertThat(json).contains("\"success\":false");
                assertThat(json).contains("\"type\":\"IllegalArgumentException\"");
                assertThat(json).contains("\"message\":\"Invalid async input\"");
              });
    }

    @Test
    @DisplayName("Should use custom failure status")
    void shouldUseCustomFailureStatus() throws Exception {
      CompletableFuturePathReturnValueHandler customHandler =
          new CompletableFuturePathReturnValueHandler(
              jsonMapper, HttpStatus.BAD_GATEWAY.value(), false, 30000);
      CompletableFuturePath<TestUser> path =
          Path.futureFailed(new RuntimeException("Upstream service failed"));

      customHandler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY.value()));
    }
  }

  @Nested
  @DisplayName("Edge Cases")
  class EdgeCaseTests {

    @Test
    @DisplayName("Should handle null returnValue gracefully")
    void shouldHandleNullReturnValue() throws Exception {
      handler.handleReturnValue(null, returnType, mavContainer, webRequest);

      assertThat(mavContainer.isRequestHandled()).isTrue();
      // Response status should still be default (200 for MockHttpServletResponse)
      assertThat(mockResponse.getContentAsString()).isEmpty();
    }

    @Test
    @DisplayName("Should handle non-CompletableFuturePath returnValue gracefully")
    void shouldHandleNonCompletableFuturePathReturnValue() throws Exception {
      handler.handleReturnValue(
          "not a CompletableFuturePath", returnType, mavContainer, webRequest);

      assertThat(mavContainer.isRequestHandled()).isTrue();
      assertThat(mockResponse.getContentAsString()).isEmpty();
    }

    @Test
    @DisplayName("Should handle null response gracefully")
    void shouldHandleNullResponseGracefully() throws Exception {
      // Create a webRequest without a response
      ServletWebRequest requestOnly = new ServletWebRequest(mockRequest);
      CompletableFuturePath<String> path = Path.futureCompleted("test");

      handler.handleReturnValue(path, returnType, mavContainer, requestOnly);

      assertThat(mavContainer.isRequestHandled()).isTrue();
    }
  }

  @Test
  @DisplayName("An Error while the response is written still ends the request, and is logged")
  void errorWhileWritingTheResponseStillSettles() throws Exception {
    CompletableFuturePathReturnValueHandler cannotWrite =
        new CompletableFuturePathReturnValueHandler(
            UnwritableStrings.mapper(), HttpStatus.INTERNAL_SERVER_ERROR.value(), false, 30000);

    try (CapturedLog log = CapturedLog.of(CompletableFuturePathReturnValueHandler.class)) {
      cannotWrite.handleReturnValue(
          Path.futureCompleted("done"), returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      assertThat(WebAsyncUtils.getAsyncManager(webRequest).getConcurrentResult())
          .isInstanceOf(NoClassDefFoundError.class);
      assertThat(log.events()).hasSize(1);
      assertThat(log.events().get(0).getLevel()).isEqualTo(Level.ERROR);
    }
  }

  @Nested
  @DisplayName("Timeout Configuration Tests")
  class TimeoutConfigurationTests {

    @Test
    @DisplayName("A timeout during the write waits for it, so Spring's own 503 never replaces it")
    void timeoutDuringTheWriteWaitsForIt() throws Exception {
      SlowBody body = new SlowBody();
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      CompletableFuture<SlowBody> future = new CompletableFuture<>();
      try {
        handler.handleReturnValue(Path.future(future), returnType, mavContainer, webRequest);
        // Completed from another thread, so the write runs there and not in the handler's caller
        CompletableFuture.runAsync(() -> future.complete(body));
        assertThat(body.awaitWriting()).isTrue();

        // The container's async timeout event, while the completion callback holds the response
        CompletableFuture<Void> timingOut =
            CompletableFuture.runAsync(
                () -> {
                  try {
                    asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));
                  } catch (IOException e) {
                    throw new UncheckedIOException(e);
                  }
                });
        assertThatThrownBy(() -> timingOut.get(200, TimeUnit.MILLISECONDS))
            .as("the timeout returned while the response was still being written")
            .isInstanceOf(TimeoutException.class);

        body.release();
        timingOut.get(5, TimeUnit.SECONDS);

        assertThat(WebAsyncUtils.getAsyncManager(webRequest).getConcurrentResult()).isNull();
        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(mockResponse.getContentAsString()).contains("written whole");
      } finally {
        body.release();
      }
    }

    @ParameterizedTest(name = "a timeout of {0} ms gives the request {1}")
    @CsvSource({"0, 0", "60000, 60000"})
    @DisplayName("The configured timeout replaces the MVC default, 0 meaning none")
    void configuredTimeoutReplacesTheMvcDefault(long configured, long expected) throws Exception {
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      // As spring.mvc.async.request-timeout sets it for every async request
      asyncWebRequest.setTimeout(750L);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      CompletableFuturePathReturnValueHandler timed =
          new CompletableFuturePathReturnValueHandler(jsonMapper, 500, false, configured);

      timed.handleReturnValue(
          Path.future(new CompletableFuture<String>()), returnType, mavContainer, webRequest);

      assertThat(mockRequest.getAsyncContext().getTimeout()).isEqualTo(expected);
    }
  }

  @Nested
  @DisplayName("HttpHeaderCarrier integration")
  class HeaderInjectionTests {

    @Test
    @DisplayName("Failure cause that implements HttpHeaderCarrier surfaces its headers")
    void writesRetryAfter() throws Exception {
      CompletableFuturePath<TestUser> path = Path.futureFailed(new ThrottledFailure(45));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getHeader("Retry-After")).isEqualTo("45"));
    }

    @Test
    @DisplayName("Plain failure leaves no extra headers")
    void noHeadersForPlainFailure() throws Exception {
      CompletableFuturePath<TestUser> path = Path.futureFailed(new RuntimeException("boom"));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getHeader("Retry-After")).isNull());
    }
  }

  @Nested
  @DisplayName("A status the failure declares for itself")
  class DeclaredStatusTests {

    @Test
    @DisplayName("The cause's @ErrorStatus replaces the failure status, read through a wrapper")
    void wrappedCauseDeclaresStatus() throws Exception {
      CompletableFuturePath<TestUser> path =
          Path.future(
              CompletableFuture.supplyAsync(
                  () -> {
                    throw new UnavailableFailure();
                  }));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(503));
    }

    @Test
    @DisplayName("A declared status that forbids a body is written with its headers and no body")
    void bodilessStatusWritesNoBody() throws Exception {
      CompletableFuturePath<TestUser> path =
          Path.future(CompletableFuture.failedFuture(new NotModifiedFailure()));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(304));
      assertThat(mockResponse.getHeader("ETag")).isEqualTo(NotModifiedFailure.ETAG);
      assertThat(mockResponse.getContentAsString()).isEmpty();
    }
  }

  @Nested
  @DisplayName("Logging a failure by the status it is written with")
  class FailureLoggingTests {

    @Test
    @DisplayName("A declared status outside 100 to 999 logs the original failure at ERROR")
    void outOfRangeDeclaredStatusLogsTheOriginalFailure() throws Exception {

      try (CapturedLog log = CapturedLog.of(CompletableFuturePathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.futureFailed(new OutOfRangeFailure()), returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(log.events()).isNotEmpty());
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(OutOfRangeFailure.class.getName());
      }
    }

    @Test
    @DisplayName("A declared 4xx is one WARN line, read through the failed future's wrapper")
    void declared4xxLogsOneWarnLine() throws Exception {
      try (CapturedLog log = CapturedLog.of(CompletableFuturePathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.futureFailed(new ConflictFailure()), returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .untilAsserted(() -> assertThat(log.events()).hasSize(1));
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
      try (CapturedLog log = CapturedLog.of(CompletableFuturePathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.futureFailed(new UnavailableFailure()), returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .untilAsserted(() -> assertThat(log.events()).hasSize(1));
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(UnavailableFailure.class.getName());
      }
    }
  }

  @Nested
  @DisplayName("handleReturnValue - Timeout Tests")
  class TimeoutTests {

    @Test
    @DisplayName("Timeout writes 504, cancels the future, and late completion is ignored")
    void timeoutWrites504AndLateCompletionIsIgnored() throws Exception {
      CompletableFuture<TestUser> source = new CompletableFuture<>();
      CompletableFuturePath<TestUser> path = Path.future(source);

      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      // Simulate the container's async timeout event
      asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(mockResponse.getContentAsString()).contains("timed out");

      // The timeout must cancel the wrapped future so the underlying work stops being awaited;
      // without cancel(true) the source would still be completable below.
      assertThat(source.isCancelled()).isTrue();

      // Late completion of the source must not overwrite the timeout response: a cancelled future
      // rejects the completion (returns false), and without the single-writer guard the completion
      // callback would otherwise stamp a 500 failure body here.
      assertThat(source.complete(new TestUser("1", "late@example.com"))).isFalse();
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
                assertThat(mockResponse.getContentAsString()).contains("timed out");
                assertThat(mockResponse.getContentAsString()).doesNotContain("late@example.com");
              });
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

  // Test DTOs
  record TestUser(String id, String email) {}
}
