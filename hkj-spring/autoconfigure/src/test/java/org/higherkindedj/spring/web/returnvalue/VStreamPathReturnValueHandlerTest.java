// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.servlet.AsyncEvent;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Behavioural tests for {@link VStreamPathReturnValueHandler}: SSE streaming, pre-commit failure
 * status, and client-disconnect detection.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("VStreamPathReturnValueHandler Tests")
class VStreamPathReturnValueHandlerTest {

  @Mock private MethodParameter returnType;
  @Mock private HkjMetricsService metricsService;

  private VStreamPathReturnValueHandler handler;
  private MockHttpServletRequest mockRequest;
  private MockHttpServletResponse mockResponse;
  private ServletWebRequest webRequest;
  private ModelAndViewContainer mavContainer;

  @BeforeEach
  void setUp() {
    handler =
        new VStreamPathReturnValueHandler(
            JsonMapper.builder().build(),
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            true,
            30000,
            metricsService);

    mockRequest = new MockHttpServletRequest();
    mockRequest.setAsyncSupported(true);
    mockResponse = new MockHttpServletResponse();
    webRequest = new ServletWebRequest(mockRequest, mockResponse);
    mavContainer = new ModelAndViewContainer();

    WebAsyncManager asyncManager = WebAsyncUtils.getAsyncManager(webRequest);
    asyncManager.setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, mockResponse));
  }

  @Nested
  @DisplayName("Streaming Tests")
  class StreamingTests {

    @Test
    @DisplayName("Finite stream writes SSE events and a completion frame")
    void finiteStreamWritesSseEvents() throws Exception {
      VStreamPath<Integer> path = Path.vstreamOf(1, 2, 3);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
                assertThat(mockResponse.getContentType()).startsWith("text/event-stream");
                assertThat(mockResponse.getContentAsString())
                    .contains("data: 1\n\n", "data: 2\n\n", "data: 3\n\n")
                    .contains("event: complete");
              });
      verify(metricsService, timeout(2000)).recordVStreamSuccess();
      verify(metricsService).recordVStreamElements(3);
    }

    @Test
    @DisplayName("Failure before the first element yields the configured failure status")
    void preCommitFailureYieldsFailureStatus() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.<Integer>generate(
                  () -> {
                    throw new IllegalStateException("boom at start");
                  }));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus())
                    .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
                assertThat(mockResponse.getContentType()).startsWith("application/json");
                assertThat(mockResponse.getContentAsString()).contains("boom at start");
                assertThat(mockResponse.getContentAsString()).doesNotContain("event:");
              });
    }

    @Test
    @DisplayName("Failure before the first element takes the status its type declares")
    void preCommitFailureTakesDeclaredStatus() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.<Integer>generate(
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
    @DisplayName("A checked failure before the first element takes the status its type declares")
    void preCommitCheckedFailureTakesDeclaredStatus() throws Exception {
      VStreamPath<Integer> path = Path.vstream(VStream.<Integer>fail(new CheckedUnavailable()));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(503));
    }

    @Test
    @DisplayName(
        "Before the first element, a task wrapper that gives no cause takes the status its own type"
            + " declares")
    void preCommitCauselessWrapperTakesItsOwnStatus() throws Exception {
      VStreamPath<Integer> path = Path.vstream(VStream.<Integer>fail(new CauselessUnavailable()));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(503));
    }

    @Test
    @DisplayName("A declared status that forbids a body is written with its headers and no body")
    void bodilessStatusWritesNoBody() throws Exception {
      VStreamPath<Integer> path = Path.vstream(VStream.<Integer>fail(new NotModifiedFailure()));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(304));
      assertThat(mockResponse.getHeader("ETag")).isEqualTo(NotModifiedFailure.ETAG);
      assertThat(mockResponse.getContentAsString()).isEmpty();
    }

    @Test
    @DisplayName("A failed first element gets the failure status, and the stream after it closes")
    void failedFirstElementYieldsFailureStatus() throws Exception {
      AtomicBoolean finalised = new AtomicBoolean(false);
      // A deferred stream keeps nothing it builds, so only the failed element's tail reaches it
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.defer(
                      () -> VStream.of(1, 2).onFinalize(VTask.exec(() -> finalised.set(true))))
                  .mapTask(n -> VTask.<Integer>fail(new IllegalStateException("task failed"))));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> {
                assertThat(mockResponse.getStatus())
                    .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
                assertThat(mockResponse.getContentAsString()).contains("task failed");
                assertThat(mockResponse.getContentAsString()).doesNotContain("event:");
              });
    }

    @Test
    @DisplayName("A failed later element ends the stream with an error event, closing the rest")
    void failedLaterElementWritesAnErrorEvent() throws Exception {
      AtomicBoolean finalised = new AtomicBoolean(false);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.defer(
                      () -> VStream.of(1, 2, 3).onFinalize(VTask.exec(() -> finalised.set(true))))
                  .mapTask(
                      n ->
                          n == 2
                              ? VTask.<Integer>fail(new IllegalStateException("element 2 failed"))
                              : VTask.succeed(n)));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () ->
                  assertThat(mockResponse.getContentAsString())
                      .contains("data: 1\n\n", "event: error", "element 2 failed")
                      .doesNotContain("data: 3", "event: complete"));
    }

    @Test
    @DisplayName("An indenting JsonMapper still writes each event's JSON on its data: line")
    void indentingMapperKeepsEachEventOnItsDataLine() throws Exception {
      VStreamPathReturnValueHandler indenting =
          new VStreamPathReturnValueHandler(
              JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              true,
              30000,
              metricsService);
      VStreamPath<Map<String, Integer>> path =
          Path.vstream(
              VStream.of(Map.of("count", 1))
                  .concat(VStream.fail(new IllegalStateException("upstream went away"))));

      indenting.handleReturnValue(path, returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .untilAsserted(
              () -> assertThat(mockResponse.getContentAsString()).contains("upstream went away"));
      assertThat(mockResponse.getContentAsString()).startsWith("data: {\"count\":1}\n\n");
      assertThat(mockResponse.getContentAsString().lines().filter(line -> !line.isEmpty()))
          .allMatch(line -> line.startsWith("data: ") || line.startsWith("event: "));
    }
  }

  @Nested
  @DisplayName("An Error ends the request, as an exception does")
  class ErrorTests {

    @Test
    @DisplayName("An Error before the first element yields the failure status")
    void errorBeforeTheFirstElementYieldsFailureStatus() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(VStream.fail(new NoClassDefFoundError("com/example/Missing")));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      awaitSettled();
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
      assertThat(mockResponse.getContentAsString()).contains("com/example/Missing");
      verify(metricsService).recordVStreamError("NoClassDefFoundError");
    }

    @Test
    @DisplayName("An Error after the first element ends the stream with an error event")
    void errorAfterTheFirstElementWritesAnErrorEvent() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.of(1).concat(VStream.fail(new NoClassDefFoundError("com/example/Missing"))));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      awaitSettled();
      assertThat(mockResponse.getContentAsString())
          .contains("data: 1\n\n", "event: error", "com/example/Missing")
          .doesNotContain("event: complete");
    }

    @Test
    @DisplayName("An Error while the error event is written still ends the request")
    void errorWhileWritingTheErrorEventStillSettles() throws Exception {
      VStreamPathReturnValueHandler cannotWrite =
          new VStreamPathReturnValueHandler(
              UnwritableStrings.mapper(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              true,
              30000,
              metricsService);

      cannotWrite.handleReturnValue(Path.vstreamOf("first"), returnType, mavContainer, webRequest);

      awaitSettled();
    }

    private void awaitSettled() {
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    }
  }

  @Nested
  @DisplayName("Client Disconnect and Timeout Tests")
  class ClientDisconnectTests {

    @Test
    @DisplayName("Infinite stream stops pulling when the client disconnects")
    void infiniteStreamStopsOnDisconnect() throws Exception {
      // Response whose output breaks after a few writes, like a closed socket
      BrokenPipeResponse brokenResponse = new BrokenPipeResponse(3);
      ServletWebRequest brokenWebRequest = new ServletWebRequest(mockRequest, brokenResponse);
      WebAsyncUtils.getAsyncManager(brokenWebRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, brokenResponse));

      VStreamPath<Integer> path = Path.vstreamIterate(0, n -> n + 1);

      handler.handleReturnValue(path, returnType, mavContainer, brokenWebRequest);

      // Without checkError() detection this would pull (and leak a virtual thread) forever
      verify(metricsService, timeout(2000)).recordVStreamError("ClientDisconnected");
      verify(metricsService, never()).recordVStreamSuccess();
    }

    @Test
    @DisplayName("A client disconnect closes the stream, so its finaliser runs")
    void disconnectClosesTheStream() throws Exception {
      BrokenPipeResponse brokenResponse = new BrokenPipeResponse(3);
      ServletWebRequest brokenWebRequest = new ServletWebRequest(mockRequest, brokenResponse);
      WebAsyncUtils.getAsyncManager(brokenWebRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, brokenResponse));
      AtomicBoolean finalised = new AtomicBoolean(false);

      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, n -> n + 1).onFinalize(VTask.exec(() -> finalised.set(true))));

      handler.handleReturnValue(path, returnType, mavContainer, brokenWebRequest);

      verify(metricsService, timeout(2000)).recordVStreamError("ClientDisconnected");
      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
    }

    @Test
    @DisplayName(
        "A finaliser failing when a disconnect closes the stream still leaves the response settled")
    void failingCloseAfterDisconnectIsSettled() throws Exception {
      BrokenPipeResponse brokenResponse = new BrokenPipeResponse(3);
      ServletWebRequest brokenWebRequest = new ServletWebRequest(mockRequest, brokenResponse);
      WebAsyncUtils.getAsyncManager(brokenWebRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, brokenResponse));
      AtomicBoolean finalised = new AtomicBoolean(false);

      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, n -> n + 1)
                  .onFinalize(
                      VTask.exec(
                          () -> {
                            finalised.set(true);
                            throw new IllegalStateException("finaliser failed");
                          })));

      handler.handleReturnValue(path, returnType, mavContainer, brokenWebRequest);

      verify(metricsService, timeout(2000)).recordVStreamError("ClientDisconnected");
      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
    }

    @Test
    @DisplayName("A timeout during the first pull closes the stream once that pull returns")
    void timeoutDuringFirstPullClosesTheStream() throws Exception {
      CountDownLatch pulling = new CountDownLatch(1);
      CountDownLatch proceed = new CountDownLatch(1);
      AtomicBoolean finalised = new AtomicBoolean(false);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, n -> n + 1)
                  .onFinalize(VTask.exec(() -> finalised.set(true)))
                  .mapTask(
                      n ->
                          VTask.of(
                              () -> {
                                pulling.countDown();
                                proceed.await();
                                return n;
                              })));
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      assertThat(pulling.await(2, TimeUnit.SECONDS)).isTrue();
      // Simulate the container's async timeout event while the first pull is still running
      asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));
      proceed.countDown();

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
    }

    @Test
    @DisplayName("The timeout response is written with the request's registered keys")
    void theTimeoutResponseIsWrittenWithTheKeys() throws Exception {
      CountDownLatch pulling = new CountDownLatch(1);
      CountDownLatch proceed = new CountDownLatch(1);
      AtomicBoolean finalised = new AtomicBoolean(false);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, n -> n + 1)
                  .onFinalize(VTask.exec(() -> finalised.set(true)))
                  .mapTask(
                      n ->
                          VTask.of(
                              () -> {
                                pulling.countDown();
                                proceed.await();
                                return n;
                              })));
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      VStreamPathReturnValueHandler tracing =
          new VStreamPathReturnValueHandler(
              TraceIdMapper.create(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              true,
              30000,
              metricsService);

      ScopedValue.where(RequestContext.TRACE_ID, "req-7")
          .call(
              () -> {
                tracing.handleReturnValue(path, returnType, mavContainer, webRequest);
                return mavContainer;
              });
      assertThat(pulling.await(2, TimeUnit.SECONDS)).isTrue();
      // The test's own thread stands in for the container's, outside the request's binding
      asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));
      proceed.countDown();

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(mockResponse.getContentAsString()).contains("\"success\":\"req-7\"");
    }

    @Test
    @DisplayName("A timeout of 0 runs the stream with none, in place of the MVC default")
    void zeroTimeoutRunsWithNone() throws Exception {
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      // As spring.mvc.async.request-timeout sets it for every async request
      asyncWebRequest.setTimeout(750L);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      VStreamPathReturnValueHandler noTimeout =
          new VStreamPathReturnValueHandler(
              JsonMapper.builder().build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              true,
              0,
              metricsService);

      noTimeout.handleReturnValue(Path.vstreamOf(1), returnType, mavContainer, webRequest);

      assertThat(mockRequest.getAsyncContext().getTimeout()).isZero();
    }
  }

  @Nested
  @DisplayName("Logging a failure by the status it is written with")
  class FailureLoggingTests {

    @Test
    @DisplayName("A declared status outside 100 to 999 logs the original failure at ERROR")
    void outOfRangeDeclaredStatusLogsTheOriginalFailure() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.<Integer>generate(
                  () -> {
                    throw new OutOfRangeFailure();
                  }));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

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
    @DisplayName("A failure before the first element logs one WARN line, with no stack trace")
    void preCommit4xxLogsOneWarnLine() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.<Integer>generate(
                  () -> {
                    throw new ConflictFailure();
                  }));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .pollInterval(Duration.ofMillis(10))
            .untilAsserted(() -> assertThat(mockResponse.getStatus()).isEqualTo(409));
        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("409").contains("conflict");
        assertThat(event.getThrowableProxy()).isNull();
      }
    }

    @Test
    @DisplayName("A failure after the first element keeps the ERROR log and its stack trace")
    void midStreamFailureStaysAtError() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.of(1, 2, 3)
                  .mapTask(
                      n ->
                          n == 2
                              ? VTask.<Integer>fail(new UnavailableFailure())
                              : VTask.succeed(n)));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .pollInterval(Duration.ofMillis(10))
            .untilAsserted(
                () -> assertThat(mockResponse.getContentAsString()).contains("event: error"));
        assertThat(log.events()).hasSize(1);
        ILoggingEvent event = log.events().get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getThrowableProxy()).isNotNull();
      }
    }
  }

  @Nested
  @DisplayName("When the request's context cannot be set on the stream's thread")
  class ContextNotSetTests {

    @Test
    @DisplayName("The stream is answered as failing at its first pull, logged once, at ERROR")
    void answeredAsAFailedFirstPull() throws Exception {
      VStreamPath<Integer> path = Path.vstream(VStream.of(1));

      try (ContextPropagation.Registration _ = heldHereOnly();
          CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .pollInterval(Duration.ofMillis(10))
            .untilAsserted(
                () -> {
                  assertThat(mockResponse.getStatus()).isEqualTo(500);
                  assertThat(log.events())
                      .singleElement()
                      .satisfies(
                          event -> {
                            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                            assertThat(event.getThrowableProxy().getMessage())
                                .isEqualTo("cannot set held");
                          });
                });
        assertThat(mockResponse.getContentAsString()).doesNotContain("data:");
      }
    }

    @Test
    @DisplayName("A status without a body is still written, and the failure logged once, at WARN")
    void bodilessStatusIsStillWritten() throws Exception {
      when(returnType.getMethod()).thenReturn(BodilessController.class.getDeclaredMethod("gone"));
      VStreamPath<Integer> path = Path.vstream(VStream.of(1));

      try (ContextPropagation.Registration _ = heldHereOnly();
          CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);

        await()
            .atMost(Duration.ofSeconds(2))
            .pollInterval(Duration.ofMillis(10))
            .untilAsserted(
                () -> {
                  assertThat(mockResponse.getStatus()).isEqualTo(204);
                  assertThat(log.events())
                      .singleElement()
                      .satisfies(
                          event -> {
                            assertThat(event.getLevel()).isEqualTo(Level.WARN);
                            assertThat(event.getFormattedMessage())
                                .contains("request's context", "without a body is written");
                            assertThat(event.getThrowableProxy().getMessage())
                                .isEqualTo("cannot set held");
                          });
                });
        assertThat(mockResponse.getContentAsString()).isEmpty();
      }
    }

    // A value only this thread holds, as the request's thread would, which no other thread can be
    // given
    private ContextPropagation.Registration heldHereOnly() {
      Thread holder = Thread.currentThread();
      return ContextPropagation.registerThreadLocal(
          () -> Thread.currentThread() == holder ? "held" : null,
          value -> {
            throw new IllegalStateException("cannot set " + value);
          },
          () -> {});
    }
  }

  @SuppressWarnings("unused")
  static class BodilessController {
    @ResponseStatus(HttpStatus.NO_CONTENT)
    VStreamPath<Integer> gone() {
      return Path.vstream(VStream.empty());
    }
  }

  /** A response whose output stream starts failing after {@code allowedWrites} write calls. */
  static final class BrokenPipeResponse extends MockHttpServletResponse {
    private final AtomicInteger remaining;
    private PrintWriter brokenWriter;

    BrokenPipeResponse(int allowedWrites) {
      this.remaining = new AtomicInteger(allowedWrites);
    }

    @Override
    public synchronized PrintWriter getWriter() {
      if (brokenWriter == null) {
        OutputStream failing =
            new OutputStream() {
              @Override
              public void write(int b) throws IOException {
                if (remaining.get() <= 0) {
                  throw new IOException("Broken pipe");
                }
              }

              @Override
              public void flush() throws IOException {
                if (remaining.decrementAndGet() < 0) {
                  throw new IOException("Broken pipe");
                }
              }
            };
        brokenWriter = new PrintWriter(failing, false);
      }
      return brokenWriter;
    }
  }

  /** A task wrapper that declares its own status and, overriding {@code getCause()}, gives none. */
  @ErrorStatus(503)
  static class CauselessUnavailable extends VTaskExecutionException {
    CauselessUnavailable() {
      super(new IOException("unavailable"));
    }

    @Override
    public Throwable getCause() {
      return null;
    }
  }

  /** A checked failure that declares its own status, which a pull wraps on the way out. */
  @ErrorStatus(503)
  static class CheckedUnavailable extends Exception {
    CheckedUnavailable() {
      super("unavailable");
    }
  }
}
