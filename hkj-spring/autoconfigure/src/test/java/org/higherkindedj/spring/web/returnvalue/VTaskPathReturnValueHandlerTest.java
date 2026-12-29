// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.AsyncEvent;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.actuator.HkjMetricsService;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("VTaskPathReturnValueHandler Tests")
class VTaskPathReturnValueHandlerTest {

  @Mock private MethodParameter returnType;

  private VTaskPathReturnValueHandler handler;
  private MockHttpServletRequest mockRequest;
  private MockHttpServletResponse mockResponse;
  private ServletWebRequest webRequest;
  private ModelAndViewContainer mavContainer;
  private StandardServletAsyncWebRequest asyncWebRequest;

  @BeforeEach
  void setUp() {
    handler =
        new VTaskPathReturnValueHandler(
            JsonMapper.builder().build(),
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            false,
            30000,
            null);
    mockRequest = new MockHttpServletRequest();
    mockRequest.setAsyncSupported(true);
    mockResponse = new MockHttpServletResponse();
    webRequest = new ServletWebRequest(mockRequest, mockResponse);
    mavContainer = new ModelAndViewContainer();
    asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, mockResponse);
    WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
  }

  @Nested
  @DisplayName("Logging a failure by the status it is written with")
  class FailureLoggingTests {

    @Test
    @DisplayName("A declared status outside 100 to 999 logs the original failure at ERROR")
    void outOfRangeDeclaredStatusLogsTheOriginalFailure() throws Exception {
      VTaskPath<String> path =
          Path.vtask(
              () -> {
                throw new OutOfRangeFailure();
              });

      try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        // Settled, not only logged: a second line follows, which the next test could pick up
        await()
            .atMost(Duration.ofSeconds(5))
            .pollInterval(Duration.ofMillis(10))
            .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(OutOfRangeFailure.class.getName());
      }
    }

    @Test
    @DisplayName("A declared 4xx is one WARN line naming the type, the message and the status")
    void declared4xxLogsOneWarnLine() throws Exception {
      VTaskPath<String> path =
          Path.vtask(
              () -> {
                throw new ConflictFailure();
              });

      try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(5))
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
      VTaskPath<String> path =
          Path.vtask(
              () -> {
                throw new UnavailableFailure();
              });

      try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(log.events()).hasSize(1));
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy().getClassName())
            .isEqualTo(UnavailableFailure.class.getName());
      }
    }
  }

  @Test
  @DisplayName("An Error while the response is written still ends the request, and is logged")
  void errorWhileWritingTheResponseStillSettles() throws Exception {
    VTaskPathReturnValueHandler cannotWrite =
        new VTaskPathReturnValueHandler(
            UnwritableStrings.mapper(),
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            false,
            30000,
            null);

    try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
      cannotWrite.handleReturnValue(Path.vtaskPure("done"), returnType, mavContainer, webRequest);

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

  @Test
  @DisplayName(
      "A failure of an anonymous class is recorded under its full name, never an empty one")
  void anonymousFailureIsRecordedByItsFullName() throws Exception {
    HkjMetricsService metrics = mock(HkjMetricsService.class);
    VTaskPathReturnValueHandler measured =
        new VTaskPathReturnValueHandler(
            JsonMapper.builder().build(),
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            false,
            30000,
            metrics);
    RuntimeException anonymous = new RuntimeException("no name") {};

    measured.handleReturnValue(
        Path.vtask(
            () -> {
              throw anonymous;
            }),
        returnType,
        mavContainer,
        webRequest);

    await()
        .atMost(Duration.ofSeconds(2))
        .pollInterval(Duration.ofMillis(10))
        .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    verify(metrics).recordVTaskError(anonymous.getClass().getName());
  }

  @Test
  @DisplayName("An outcome is recorded before its response is written")
  void outcomeIsRecordedBeforeItsResponse() throws Exception {
    HkjMetricsService metrics = mock(HkjMetricsService.class);
    AtomicReference<String> written = new AtomicReference<>();
    doAnswer(
            _ -> {
              written.set(mockResponse.getContentAsString());
              return null;
            })
        .when(metrics)
        .recordVTaskSuccess();
    VTaskPathReturnValueHandler measured =
        new VTaskPathReturnValueHandler(
            JsonMapper.builder().build(),
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            false,
            30000,
            metrics);

    measured.handleReturnValue(Path.vtaskPure("done"), returnType, mavContainer, webRequest);

    await()
        .atMost(Duration.ofSeconds(2))
        .pollInterval(Duration.ofMillis(10))
        .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    assertThat(written.get()).isEmpty();
    assertThat(mockResponse.getContentAsString()).contains("done");
  }

  @Nested
  @DisplayName("handleReturnValue - Timeout Tests")
  class TimeoutTests {

    @Test
    @DisplayName("The timeout writes 504 and interrupts the task, without waiting for it to stop")
    void timeoutWrites504AndInterruptsTheTask() throws Exception {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch interrupted = new CountDownLatch(1);
      CountDownLatch released = new CountDownLatch(1);
      CountDownLatch exited = new CountDownLatch(1);
      // Ignores the interrupt and holds until released, so a handler that waited for it to stop
      // would return only once it had exited
      VTaskPath<String> path =
          Path.vtask(
              () -> {
                try {
                  started.countDown();
                  try {
                    Thread.sleep(5000);
                  } catch (InterruptedException e) {
                    interrupted.countDown();
                  }
                  if (!released.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test did not release this task");
                  }
                  return "too late";
                } finally {
                  exited.countDown();
                }
              });

      try {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        // Simulate the container's async timeout event
        asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

        assertThat(exited.getCount()).isEqualTo(1);
        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        assertThat(mockResponse.getContentAsString()).contains("timed out");
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
      } finally {
        released.countDown();
      }
    }

    @Test
    @DisplayName("A timeout during the write waits for it, so Spring's own 503 never replaces it")
    void timeoutDuringTheWriteWaitsForIt() throws Exception {
      SlowBody body = new SlowBody();
      CountDownLatch handed = new CountDownLatch(1);
      // Finishes only once the handler has returned, so the write runs on the task's own thread
      VTaskPath<SlowBody> path =
          Path.vtask(
              () -> {
                if (!handed.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("the handler did not return");
                }
                return body;
              });

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      handed.countDown();

      TimeoutDuringWrite.assertWaits(
          body,
          () -> asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext())),
          webRequest,
          mockResponse);
    }

    @Test
    @DisplayName("A failure to record the outcome still answers the request with its result")
    void metricsFailureStillAnswers() throws Exception {
      HkjMetricsService metrics = mock(HkjMetricsService.class);
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metrics)
          .recordVTaskSuccess();
      VTaskPathReturnValueHandler measured =
          new VTaskPathReturnValueHandler(
              JsonMapper.builder().build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              false,
              30000,
              metrics);

      try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
        measured.handleReturnValue(Path.vtaskPure("done"), returnType, mavContainer, webRequest);

        WebAsyncManager asyncManager = WebAsyncUtils.getAsyncManager(webRequest);
        await().atMost(Duration.ofSeconds(2)).until(asyncManager::hasConcurrentResult);
        assertThat(asyncManager.getConcurrentResult()).isNull();
        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(mockResponse.getContentAsString()).contains("done");
        verify(metrics).recordVTaskSuccess();
        assertThat(log.events())
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("Failed to record a VTaskPath's outcome");
      }
    }

    @Test
    @DisplayName("A failure to record the timeout still settles the request and cancels the task")
    void metricsFailureAtTheTimeoutSettlesTheRequest() throws Exception {
      HkjMetricsService metrics = mock(HkjMetricsService.class);
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metrics)
          .recordVTaskError("timeout");
      VTaskPathReturnValueHandler measured =
          new VTaskPathReturnValueHandler(
              JsonMapper.builder().build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              false,
              30000,
              metrics);
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch interrupted = new CountDownLatch(1);
      VTaskPath<String> path =
          Path.vtask(
              () -> {
                started.countDown();
                try {
                  Thread.sleep(5000);
                } catch (InterruptedException e) {
                  interrupted.countDown();
                }
                return "too late";
              });

      try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
        measured.handleReturnValue(path, returnType, mavContainer, webRequest);
        // A task cancelled before it starts never runs, so it would see no interrupt
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        WebAsyncManager asyncManager = WebAsyncUtils.getAsyncManager(webRequest);
        assertThat(asyncManager.hasConcurrentResult()).isTrue();
        assertThat(asyncManager.getConcurrentResult()).isNull();
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(log.events())
            .extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("Failed to record a VTaskPath's outcome");
      }
    }

    @Test
    @DisplayName("A timeout of 0 runs the task with none, in place of the MVC default")
    void zeroTimeoutRunsWithNone() throws Exception {
      // As spring.mvc.async.request-timeout sets it for every async request
      asyncWebRequest.setTimeout(750L);
      VTaskPathReturnValueHandler noTimeout =
          new VTaskPathReturnValueHandler(
              JsonMapper.builder().build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              false,
              0,
              null);

      noTimeout.handleReturnValue(Path.vtaskPure("done"), returnType, mavContainer, webRequest);

      assertThat(mockRequest.getAsyncContext().getTimeout()).isZero();
    }
  }

  @Nested
  @DisplayName("handleReturnValue - The Request's Registered Keys")
  class RequestKeysTests {

    /** A body that reads the request while the response is written. */
    public static class TracedBody {
      public String getTraceId() {
        return RequestContext.TRACE_ID.orElse("unbound");
      }
    }

    /** A failure that declares a status by reading the request. */
    static class TracedFailure extends RuntimeException implements HttpStatusCarrier {
      @Override
      public int httpStatus() {
        return RequestContext.TRACE_ID.isBound() ? HttpStatus.CONFLICT.value() : 418;
      }
    }

    @Test
    @DisplayName("The body is written with them, by the thread that ran the task")
    void theBodyIsWrittenWithThem() throws Exception {
      handleThenSettle(TracedBody::new);

      assertThat(mockResponse.getContentAsString()).isEqualTo("{\"traceId\":\"req-7\"}");
    }

    @Test
    @DisplayName("A failure declares its status with them, on the thread that ran the task")
    void aFailureDeclaresItsStatusWithThem() throws Exception {
      handleThenSettle(
          () -> {
            throw new TracedFailure();
          });

      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
    }

    @Test
    @DisplayName("The timeout still writes 504 and interrupts a task that carries them")
    void theTimeoutInterruptsATaskThatCarriesThem() throws Exception {
      CountDownLatch started = new CountDownLatch(1);
      CompletableFuture<String> onInterrupt = new CompletableFuture<>();

      handleWithTraceId(
          Path.vtask(
              () -> {
                started.countDown();
                try {
                  Thread.sleep(5000);
                  return "too late";
                } catch (InterruptedException e) {
                  onInterrupt.complete(RequestContext.TRACE_ID.orElse("unbound"));
                  throw e;
                }
              }));
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
      asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(onInterrupt.get(5, TimeUnit.SECONDS)).isEqualTo("req-7");
    }

    @Test
    @DisplayName("The timeout response is written with them, on the container's thread")
    void theTimeoutResponseIsWrittenWithThem() throws Exception {
      handler =
          new VTaskPathReturnValueHandler(
              TraceIdMapper.create(), HttpStatus.INTERNAL_SERVER_ERROR.value(), false, 30000, null);

      handleWithTraceId(
          Path.vtask(
              () -> {
                Thread.sleep(5000);
                return "too late";
              }));
      // The test's own thread stands in for the container's, outside the request's binding
      asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(mockResponse.getContentAsString()).contains("\"success\":\"req-7\"");
    }

    @Test
    @DisplayName("A task that returns null fails as it does when run on its own")
    void aNullResultKeepsItsMessage() {
      VTask<String> returnsNull = () -> null;

      assertThatThrownBy(() -> RequestKeys.carriedInto(returnsNull).run())
          .isInstanceOf(NullPointerException.class)
          .hasMessage("the task returned null, and a VTask always gives a value");
    }

    /** Holds the task until the handler has returned, so the request's thread cannot write. */
    private void handleThenSettle(Callable<Object> result) throws Exception {
      CountDownLatch handled = new CountDownLatch(1);
      handleWithTraceId(
          Path.vtask(
              () -> {
                if (!handled.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("the handler did not return");
                }
                return result.call();
              }));
      handled.countDown();
      await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    }

    private void handleWithTraceId(VTaskPath<?> path) throws Exception {
      ScopedValue.where(RequestContext.TRACE_ID, "req-7")
          .call(
              () -> {
                handler.handleReturnValue(path, returnType, mavContainer, webRequest);
                return mavContainer;
              });
    }
  }
}
