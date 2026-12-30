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
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.nio.channels.spi.AbstractInterruptibleChannel;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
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

  /** Fails each attempt to settle the request, and gives the thread that made it. */
  private AtomicReference<Thread> failToSettle() {
    return failToSettle(webRequest, mockResponse);
  }

  /** Fails each attempt to settle the given request, and gives the thread that made it. */
  private AtomicReference<Thread> failToSettle(
      ServletWebRequest request, MockHttpServletResponse response) {
    AtomicReference<Thread> settling = new AtomicReference<>();
    WebAsyncUtils.getAsyncManager(request)
        .setAsyncWebRequest(
            new StandardServletAsyncWebRequest(mockRequest, response) {
              @Override
              public void dispatch() {
                settling.set(Thread.currentThread());
                throw new IllegalStateException("The request is already over");
              }
            });
    return settling;
  }

  private void awaitEnded(AtomicReference<Thread> thread) {
    await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> thread.get() != null && !thread.get().isAlive());
  }

  private String awaitStream(VStreamPath<?> path) throws Exception {
    handler.handleReturnValue(path, returnType, mavContainer, webRequest);
    await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    return mockResponse.getContentAsString();
  }

  @Nested
  @DisplayName("Streaming Tests")
  class StreamingTests {

    @Test
    @DisplayName("A burst larger than the queue is delivered in order before completion")
    void largeBurstEndsWithCompletion() throws Exception {
      VStreamPath<Integer> path = Path.vstream(VStream.iterate(0, i -> i + 1).take(1000));
      String expected =
          java.util.stream.IntStream.range(0, 1000)
                  .mapToObj(i -> "data: " + i + "\n\n")
                  .collect(java.util.stream.Collectors.joining())
              + "event: complete\ndata: {\"done\":true}\n\n";
      assertThat(awaitStream(path)).isEqualTo(expected);
      verify(metricsService).recordVStreamElements(1000);
    }

    @Test
    @DisplayName("A failure after a burst follows all preceding events")
    void largeBurstEndsWithError() throws Exception {
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .mapTask(
                      i ->
                          i == 70
                              ? VTask.<Integer>fail(new IllegalStateException("burst failed"))
                              : VTask.succeed(i)));
      String expected =
          java.util.stream.IntStream.range(0, 70)
              .mapToObj(i -> "data: " + i + "\n\n")
              .collect(java.util.stream.Collectors.joining());
      assertThat(awaitStream(path))
          .startsWith(expected + "event: error\n")
          .contains("burst failed")
          .doesNotContain("event: complete");
      verify(metricsService).recordVStreamElements(70);
    }

    @Test
    @DisplayName("Pulls and serialisation retain the request context")
    void contextStaysOnTheStreamThread() throws Exception {
      AtomicReference<String> pulled = new AtomicReference<>();
      VStreamPath<TraceValue> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .take(2)
                  .map(
                      _ -> {
                        pulled.set(RequestContext.TRACE_ID.get());
                        return new TraceValue();
                      }));
      ScopedValue.where(RequestContext.TRACE_ID, "trace-2060")
          .call(
              () -> {
                handler.handleReturnValue(path, returnType, mavContainer, webRequest);
                return mavContainer;
              });
      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      assertThat(pulled.get()).isEqualTo("trace-2060");
      assertThat(mockResponse.getContentAsString())
          .containsOnlyOnce("event: complete")
          .contains("data: {\"trace\":\"trace-2060\"}\n\n");
    }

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

  @Test
  @DisplayName("Failure before the first element keeps the headers and cookies already set")
  void preCommitFailureKeepsHeadersAlreadySet() throws Exception {
    mockResponse.setHeader("Access-Control-Allow-Origin", "https://app.example");
    mockResponse.addCookie(new Cookie("theme", "dark"));
    mockResponse.getWriter().write("written too soon");
    VStreamPath<Integer> path =
        Path.vstream(VStream.<Integer>fail(new IllegalStateException("boom at start")));

    handler.handleReturnValue(path, returnType, mavContainer, webRequest);

    await()
        .atMost(Duration.ofSeconds(2))
        .pollInterval(Duration.ofMillis(10))
        .untilAsserted(
            () -> assertThat(mockResponse.getContentAsString()).contains("boom at start"));
    assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
    assertThat(mockResponse.getHeader("Access-Control-Allow-Origin"))
        .isEqualTo("https://app.example");
    assertThat(mockResponse.getCookie("theme")).isNotNull();
    assertThat(mockResponse.getContentAsString()).doesNotContain("written too soon");
  }

  @Nested
  @DisplayName("Elements that are a ServerSentEvent")
  class ServerSentEventTests {

    @Test
    @DisplayName("A ServerSentEvent is written with its own fields, and its data as JSON")
    void writesTheEventsOwnFields() throws Exception {
      VStreamPath<ServerSentEvent<Map<String, Integer>>> path =
          Path.vstreamOf(
              ServerSentEvent.builder(Map.of("count", 1))
                  .id("7")
                  .event("changed")
                  .retry(Duration.ofSeconds(2))
                  .comment("first")
                  .build(),
              ServerSentEvent.builder(Map.of("count", 2)).build());

      assertThat(streamed(path))
          .startsWith(
              """
              id:7
              event:changed
              retry:2000
              :first
              data: {"count":1}

              data: {"count":2}

              """);
      verify(metricsService, timeout(2000)).recordVStreamElements(2);
    }

    @Test
    @DisplayName("A ServerSentEvent with no data is written without a data: line")
    void writesAnEventWithNoData() throws Exception {
      VStreamPath<ServerSentEvent<Integer>> path =
          Path.vstreamOf(ServerSentEvent.<Integer>builder().comment("still here").build());

      assertThat(streamed(path)).startsWith(":still here\n\nevent: complete\n");
    }

    @Test
    @DisplayName(
        "A ServerSentEvent's text is JSON too, so a line break in it does not split the data")
    void writesTextAsJson() throws Exception {
      VStreamPath<ServerSentEvent<String>> path =
          Path.vstreamOf(ServerSentEvent.builder("one\ntwo").build());

      assertThat(streamed(path)).startsWith("data: \"one\\ntwo\"\n\nevent: complete\n");
    }

    @Test
    @DisplayName("A ServerSentEvent whose data cannot be written leaves nothing of itself")
    void unwritableDataLeavesNoHalfWrittenEvent() throws Exception {
      Object unwritable =
          new Object() {
            @SuppressWarnings("unused")
            public String getName() {
              throw new IllegalStateException("no name");
            }
          };
      VStreamPath<ServerSentEvent<Object>> path =
          Path.vstreamOf(
              ServerSentEvent.<Object>builder(1).build(),
              ServerSentEvent.builder(unwritable).id("7").event("changed").build());

      assertThat(streamed(path))
          .startsWith("data: 1\n\nevent: error\n")
          .contains("Failed to serialise stream element");
    }

    /** What the handler wrote, once the stream has ended. */
    private String streamed(VStreamPath<?> path) throws Exception {
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      return mockResponse.getContentAsString();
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
    @DisplayName(
        "A failure of an anonymous class is recorded under its full name, never an empty one")
    void anonymousFailureIsRecordedByItsFullName() throws Exception {
      RuntimeException anonymous = new RuntimeException("no name") {};

      handler.handleReturnValue(
          Path.vstream(VStream.fail(anonymous)), returnType, mavContainer, webRequest);

      awaitSettled();
      verify(metricsService).recordVStreamError(anonymous.getClass().getName());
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

  public static class Unnameable extends RuntimeException {
    public Unnameable() {
      super("no enclosing class");
    }
  }

  @Nested
  @DisplayName("Metrics")
  class MetricsTests {

    @Test
    @DisplayName("A failure to record the success leaves the stream complete, and settles it")
    void successStillCompletes() throws Exception {
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metricsService)
          .recordVStreamSuccess();

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(Path.vstreamOf(1, 2), returnType, mavContainer, webRequest);

        awaitSettled(webRequest);
        assertThat(mockResponse.getContentAsString())
            .contains("data: 1\n\n", "data: 2\n\n", "event: complete")
            .doesNotContain("event: error");
        assertLoggedOnce(log);
      }
    }

    @Test
    @DisplayName("A failure to record an error still answers with the error's status")
    void errorStillAnswers() throws Exception {
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metricsService)
          .recordVStreamError("ConflictFailure");

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.vstream(VStream.fail(new ConflictFailure())),
            returnType,
            mavContainer,
            webRequest);

        awaitSettled(webRequest);
        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertLoggedOnce(log);
      }
    }

    @Test
    @DisplayName("A failure to record a lost client still settles the request")
    void lostClientStillSettles() throws Exception {
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metricsService)
          .recordVStreamAborted("ClientDisconnected");
      BrokenPipeResponse brokenResponse = new BrokenPipeResponse(3);
      ServletWebRequest brokenWebRequest = new ServletWebRequest(mockRequest, brokenResponse);
      WebAsyncUtils.getAsyncManager(brokenWebRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, brokenResponse));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(
            Path.vstreamIterate(0, n -> n + 1), returnType, mavContainer, brokenWebRequest);

        awaitSettled(brokenWebRequest);
        assertLoggedOnce(log);
      }
    }

    @Test
    @DisplayName("A failure to record the timeout still settles the request, with its 504")
    void timeoutStillSettles() throws Exception {
      doThrow(new IllegalStateException("the registry refused the meter"))
          .when(metricsService)
          .recordVStreamError("timeout");
      StandardServletAsyncWebRequest asyncWebRequest =
          new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      CountDownLatch started = new CountDownLatch(1);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.<Integer>generate(
                  () -> {
                    started.countDown();
                    try {
                      Thread.sleep(5000);
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    }
                    return 1;
                  }));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));

        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        awaitSettled(webRequest);
        assertLoggedOnce(log);
      }
    }

    @Test
    @DisplayName("The success is recorded before the last event is written")
    void successIsRecordedBeforeTheLastEvent() throws Exception {
      AtomicReference<String> written = new AtomicReference<>();
      doAnswer(
              _ -> {
                written.set(mockResponse.getContentAsString());
                return null;
              })
          .when(metricsService)
          .recordVStreamSuccess();

      handler.handleReturnValue(Path.vstreamOf(1), returnType, mavContainer, webRequest);

      awaitSettled(webRequest);
      assertThat(written.get()).contains("data: 1\n\n").doesNotContain("event: complete");
      assertThat(mockResponse.getContentAsString()).contains("event: complete");
    }

    @Test
    @DisplayName("An error is recorded before its answer is written")
    void errorIsRecordedBeforeItsAnswer() throws Exception {
      AtomicReference<String> written = new AtomicReference<>();
      doAnswer(
              _ -> {
                written.set(mockResponse.getContentAsString());
                return null;
              })
          .when(metricsService)
          .recordVStreamError("ConflictFailure");

      handler.handleReturnValue(
          Path.vstream(VStream.fail(new ConflictFailure())), returnType, mavContainer, webRequest);

      awaitSettled(webRequest);
      assertThat(written.get()).isEmpty();
      assertThat(mockResponse.getContentAsString()).isNotEmpty();
    }

    @Test
    @DisplayName("A failure whose answer cannot be written is counted once")
    void failureWithoutAnAnswerIsCountedOnce() throws Exception {
      MockHttpServletResponse unwritable =
          new MockHttpServletResponse() {
            @Override
            public PrintWriter getWriter() {
              throw new IllegalStateException("cannot be written");
            }
          };
      ServletWebRequest request = new ServletWebRequest(mockRequest, unwritable);
      WebAsyncUtils.getAsyncManager(request)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, unwritable));

      handler.handleReturnValue(
          Path.vstream(VStream.fail(new ConflictFailure())), returnType, mavContainer, request);

      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
      verify(metricsService).recordVStreamError("ConflictFailure");
    }

    @Test
    @DisplayName("A failure after the first element is counted once when its request cannot settle")
    void failureThatCannotSettleIsCountedOnce() throws Exception {
      AtomicReference<Thread> settling = failToSettle();
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.of(1, 2)
                  .mapTask(n -> n == 2 ? VTask.fail(new ConflictFailure()) : VTask.succeed(n)));

      handler.handleReturnValue(path, returnType, mavContainer, webRequest);

      awaitEnded(settling);
      verify(metricsService).recordVStreamError("ConflictFailure");
      verify(metricsService).recordVStreamElements(1);
      verifyNoMoreInteractions(metricsService);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("A stream that completes is counted once when its request cannot settle")
    void successThatCannotSettleIsCountedOnce(boolean bodiless) throws Exception {
      AtomicReference<Thread> settling = failToSettle();
      MethodParameter method =
          bodiless
              ? new MethodParameter(BodilessController.class.getDeclaredMethod("gone"), -1)
              : returnType;

      handler.handleReturnValue(Path.vstreamOf(1, 2), method, mavContainer, webRequest);

      awaitEnded(settling);
      verify(metricsService).recordVStreamSuccess();
      verify(metricsService).recordVStreamElements(bodiless ? 0 : 2);
      verifyNoMoreInteractions(metricsService);
    }

    @Test
    @DisplayName("An error whose class cannot be named still answers with the failure status")
    void unnameableErrorStillAnswers() throws Exception {
      RuntimeException unnameable = unnameable();
      assertThatThrownBy(() -> unnameable.getClass().getSimpleName())
          .isInstanceOf(NoClassDefFoundError.class);
      VStreamPathReturnValueHandler withoutDetails =
          new VStreamPathReturnValueHandler(
              JsonMapper.builder().build(),
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              false,
              30000,
              metricsService);

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        withoutDetails.handleReturnValue(
            Path.vstream(VStream.fail(unnameable)), returnType, mavContainer, webRequest);

        awaitSettled(webRequest);
        assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(mockResponse.getContentAsString()).contains("\"success\":false");
        assertLoggedOnce(log);
      }
    }

    /** An exception whose enclosing class is missing, as a minimised jar can leave it. */
    private static RuntimeException unnameable() throws Exception {
      byte[] bytes;
      try (InputStream in =
          Unnameable.class.getResourceAsStream(
              VStreamPathReturnValueHandlerTest.class.getSimpleName() + "$Unnameable.class")) {
        bytes = Objects.requireNonNull(in).readAllBytes();
      }
      // It has no parent, so it finds the JDK's classes and not the one that encloses this
      class JdkOnly extends ClassLoader {
        JdkOnly() {
          super(null);
        }

        Class<?> define() {
          return defineClass(null, bytes, 0, bytes.length);
        }
      }
      return (RuntimeException) new JdkOnly().define().getConstructor().newInstance();
    }

    private void awaitSettled(ServletWebRequest request) {
      WebAsyncManager asyncManager = WebAsyncUtils.getAsyncManager(request);
      await()
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .until(asyncManager::hasConcurrentResult);
      assertThat(asyncManager.getConcurrentResult()).isNull();
    }

    private void assertLoggedOnce(CapturedLog log) {
      assertThat(log.events())
          .extracting(ILoggingEvent::getFormattedMessage)
          .containsOnlyOnce("Failed to record a VStreamPath's outcome");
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
      verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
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

      verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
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

      verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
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

  /**
   * The request is timed out, or completed, by the test's own thread in place of the container's.
   */
  @Nested
  @DisplayName("A request that ends before its stream")
  class RequestEndTests {

    /** Opens as a stream from {@link #waitingAt} starts to wait. */
    private final CountDownLatch waiting = new CountDownLatch(1);

    private final CountDownLatch never = new CountDownLatch(1);
    private final CountDownLatch finalised = new CountDownLatch(1);

    private StandardServletAsyncWebRequest asyncWebRequest;

    @BeforeEach
    void setUpContainerRequest() {
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
    }

    /** Counts up from 0, and waits for good in the pull of element {@code n}. */
    private VStreamPath<Integer> waitingAt(int n) {
      return Path.vstream(
          VStream.iterate(0, i -> i + 1)
              .onFinalize(VTask.exec(finalised::countDown))
              .mapTask(i -> VTask.of(() -> i == n ? waitForGood() : i)));
    }

    /** Waits for good in its first pull, and takes an interrupt as the end of the stream. */
    private VStreamPath<Integer> endingOnInterrupt() {
      return Path.vstream(
          VStream.unfold(
              0,
              _ ->
                  VTask.of(
                      () -> {
                        try {
                          waitForGood();
                        } catch (InterruptedException e) {
                          // The end of the stream
                        }
                        return Optional.empty();
                      })));
    }

    private int waitForGood() throws InterruptedException {
      waiting.countDown();
      never.await();
      return 0;
    }

    private void timeOut() {
      try {
        asyncWebRequest.onTimeout(new AsyncEvent(mockRequest.getAsyncContext()));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    /** Completes the request, as a container does once it notices that the client has gone. */
    private void complete() {
      try {
        asyncWebRequest.onComplete(new AsyncEvent(mockRequest.getAsyncContext()));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    /** Ends the request on the stream's thread, as its context is set there. */
    private ContextPropagation.Registration beforeTheStreamRuns(Runnable ending) {
      AtomicBoolean ended = new AtomicBoolean(false);
      return heldHereOnly(
          _ -> {
            // The timeout's own answer sets the context too
            if (ended.compareAndSet(false, true)) {
              ending.run();
            }
          });
    }

    private MethodParameter bodiless() throws NoSuchMethodException {
      return new MethodParameter(BodilessController.class.getDeclaredMethod("gone"), -1);
    }

    private void assertOpens(CountDownLatch latch) throws InterruptedException {
      assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
    }

    private FlushedResponse observeFlush() {
      FlushedResponse response = new FlushedResponse();
      mockResponse = response;
      webRequest = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(asyncWebRequest);
      return response;
    }

    private void verifyAborted(long elements) {
      verify(metricsService, timeout(2000)).recordVStreamElements(elements);
      verify(metricsService).recordVStreamAborted("StreamAborted");
      verifyNoMoreInteractions(metricsService);
    }

    private void verifyAnswered504() throws IOException {
      verify(metricsService, timeout(2000)).recordVStreamElements(0);
      verify(metricsService).recordVStreamError("timeout");
      verifyNoMoreInteractions(metricsService);
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(mockResponse.getContentAsString()).contains("VStream request timed out");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("A full queue wakes its producer on request completion or a failed flush")
    void fullQueueStops(boolean failFlush) throws Exception {
      QueueHeldResponse response = new QueueHeldResponse(failFlush);
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      CountDownLatch filled = new CountDownLatch(1);
      AtomicReference<Thread> producer = new AtomicReference<>();
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .onFinalize(VTask.exec(finalised::countDown))
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 1) response.writing.await();
                                if (i == 33) {
                                  producer.set(Thread.currentThread());
                                  filled.countDown();
                                }
                                return i;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      try {
        assertOpens(filled);
        await()
            .atMost(Duration.ofSeconds(2))
            .until(() -> producer.get().getState() == Thread.State.WAITING);
        int written = response.bytes.get();
        if (failFlush) {
          response.release.countDown();
        } else {
          complete();
        }
        assertOpens(finalised);
        if (!failFlush) {
          assertThat(response.interrupted).isFalse();
          response.release.countDown();
        }
        verify(metricsService, timeout(2000))
            .recordVStreamAborted(failFlush ? "ClientDisconnected" : "StreamAborted");
        assertThat(response.bytes.get()).isEqualTo(written);
        assertThat(response.interrupted).isFalse();
      } finally {
        response.release.countDown();
      }
    }

    private ServletWebRequest requestWithWriter(PrintWriter writer) {
      MockHttpServletResponse response =
          new MockHttpServletResponse() {
            @Override
            public PrintWriter getWriter() {
              return writer;
            }
          };
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      return request;
    }

    @Test
    @DisplayName("Queued frames are discarded when the request ends during a pull")
    void queuedFramesAreDiscardedAfterCompletion() throws Exception {
      QueueHeldResponse response = new QueueHeldResponse(false);
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      CountDownLatch pulling = new CountDownLatch(1);
      CountDownLatch releasePull = new CountDownLatch(1);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .onFinalize(VTask.exec(finalised::countDown))
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 1) response.writing.await();
                                if (i == 3) {
                                  pulling.countDown();
                                  boolean released = false;
                                  while (!released) {
                                    try {
                                      releasePull.await();
                                      released = true;
                                    } catch (InterruptedException ignored) {
                                      // Simulate a pull that cannot be interrupted.
                                    }
                                  }
                                }
                                return i;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      try {
        assertOpens(pulling);
        int written = response.writes.get();
        complete();
        response.release.countDown();
        await().atMost(Duration.ofSeconds(2)).until(() -> !response.flushingThread.isAlive());
        assertThat(response.writes.get()).isEqualTo(written);
        releasePull.countDown();
        assertOpens(finalised);
        verify(metricsService, timeout(2000)).recordVStreamAborted("StreamAborted");
      } finally {
        response.release.countDown();
        releasePull.countDown();
      }
    }

    @Test
    @DisplayName("An interrupted producer waiting on a full queue can finish")
    void interruptedProducerFinishes() throws Exception {
      QueueHeldResponse response = new QueueHeldResponse(false);
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      CountDownLatch filled = new CountDownLatch(1);
      AtomicReference<Thread> producer = new AtomicReference<>();
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .take(100)
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 1) response.writing.await();
                                if (i == 33) {
                                  producer.set(Thread.currentThread());
                                  filled.countDown();
                                }
                                return i;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      try {
        assertOpens(filled);
        await()
            .atMost(Duration.ofSeconds(2))
            .until(() -> producer.get().getState() == Thread.State.WAITING);
        producer.get().interrupt();
        response.release.countDown();
        await()
            .atMost(Duration.ofSeconds(5))
            .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
        verify(metricsService).recordVStreamSuccess();
        verify(metricsService).recordVStreamElements(100);
        verifyNoMoreInteractions(metricsService);
      } finally {
        response.release.countDown();
      }
    }

    @Test
    @DisplayName("A failed error frame settles with the original stream error")
    void failedErrorFrameRetainsOriginalFailure() throws Exception {
      IllegalStateException sourceFailure = new IllegalStateException("source failed");
      CountDownLatch flushed = new CountDownLatch(1);
      PrintWriter writer =
          new PrintWriter(java.io.Writer.nullWriter()) {
            @Override
            public void write(String frame) {
              if (frame.startsWith("event: error")) {
                throw new IllegalArgumentException("write failed");
              }
            }

            @Override
            public void flush() {
              flushed.countDown();
            }
          };
      ServletWebRequest request = requestWithWriter(writer);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 1) {
                                  // An element is counted only after its flush
                                  flushed.await();
                                  throw sourceFailure;
                                }
                                return i;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
      assertThat(WebAsyncUtils.getAsyncManager(request).getConcurrentResult())
          .isSameAs(sourceFailure);
      verify(metricsService).recordVStreamError("IllegalStateException");
      verify(metricsService).recordVStreamElements(1);
      verifyNoMoreInteractions(metricsService);
    }

    @Test
    @DisplayName("A writer failure after request completion is counted as an abort")
    void writerFailureAfterCompletionIsAborted() throws Exception {
      CountDownLatch writing = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      AtomicReference<Thread> writerThread = new AtomicReference<>();
      PrintWriter writer =
          new PrintWriter(java.io.Writer.nullWriter()) {
            @Override
            public void write(String frame) {
              writerThread.set(Thread.currentThread());
              writing.countDown();
              try {
                release.await();
              } catch (InterruptedException e) {
                throw new AssertionError(e);
              }
              throw new IllegalStateException("response recycled");
            }
          };
      // The interrupted pull ends after the write has thrown, so the stream's thread sees both
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .onFinalize(VTask.exec(finalised::countDown))
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 0) return i;
                                try {
                                  return waitForGood();
                                } finally {
                                  release.countDown();
                                  writerThread.get().join();
                                }
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, requestWithWriter(writer));
      try {
        assertOpens(waiting);
        assertOpens(writing);
        complete();
        assertOpens(finalised);
        verify(metricsService, timeout(2000)).recordVStreamAborted("StreamAborted");
        verify(metricsService, never()).recordVStreamError(anyString());
      } finally {
        release.countDown();
      }
    }

    @Test
    @DisplayName("An error event that cannot be written settles the request after the writer ends")
    void settlesAfterTheWriterEnds() throws Exception {
      handler =
          new VStreamPathReturnValueHandler(
              UnwritableStrings.mapper(), 500, true, 30000, metricsService);
      QueueHeldResponse response = new QueueHeldResponse(false);
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      IllegalStateException failure = new IllegalStateException("source failed");
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .onFinalize(VTask.exec(finalised::countDown))
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                if (i == 0) return i;
                                response.writing.await();
                                throw failure;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      try {
        assertOpens(finalised);
        assertThat(WebAsyncUtils.getAsyncManager(request).hasConcurrentResult()).isFalse();
        response.release.countDown();
        await()
            .atMost(Duration.ofSeconds(2))
            .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
        assertThat(WebAsyncUtils.getAsyncManager(request).getConcurrentResult()).isSameAs(failure);
      } finally {
        response.release.countDown();
      }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("A request that ends as its success is recorded is counted once")
    void successIsCountedOnceWhenTheRequestEnds(boolean timesOut) throws Exception {
      AtomicReference<Thread> streamThread = new AtomicReference<>();
      CompletableFuture<Thread> writerThread = new CompletableFuture<>();
      doAnswer(
              _ -> {
                writerThread.complete(Thread.currentThread());
                if (timesOut) {
                  timeOut();
                } else {
                  complete();
                }
                // The stream's thread acts on the end of the request before this returns
                streamThread.get().join(2000);
                return null;
              })
          .when(metricsService)
          .recordVStreamSuccess();
      handler.handleReturnValue(
          Path.vstream(VStream.of(1).peek(_ -> streamThread.set(Thread.currentThread()))),
          returnType,
          mavContainer,
          webRequest);
      writerThread.get(2, TimeUnit.SECONDS).join();
      verify(metricsService).recordVStreamElements(1);
      verify(metricsService, never()).recordVStreamAborted(anyString());
    }

    @Test
    @DisplayName("A writer failure on an open request records its exception type")
    void writerFailureRecordsItsType() throws Exception {
      PrintWriter writer =
          new PrintWriter(java.io.Writer.nullWriter()) {
            @Override
            public void write(String frame) {
              throw new IllegalStateException("write failed");
            }
          };
      ServletWebRequest request = requestWithWriter(writer);
      handler.handleReturnValue(Path.vstreamOf(1), returnType, mavContainer, request);
      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
      verify(metricsService).recordVStreamError("IllegalStateException");
    }

    @Test
    @DisplayName("A failed completion flush does not change the recorded success")
    void failedCompletionFlushKeepsSuccess() throws Exception {
      AtomicBoolean terminal = new AtomicBoolean();
      PrintWriter writer =
          new PrintWriter(java.io.Writer.nullWriter()) {
            @Override
            public void write(String frame) {
              if (frame.startsWith("event: complete")) terminal.set(true);
            }

            @Override
            public boolean checkError() {
              return terminal.get();
            }
          };
      ServletWebRequest request = requestWithWriter(writer);
      handler.handleReturnValue(Path.vstreamOf(1), returnType, mavContainer, request);
      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(request).hasConcurrentResult());
      assertThat(terminal).isTrue();
      verify(metricsService).recordVStreamSuccess();
      verify(metricsService).recordVStreamElements(1);
      verifyNoMoreInteractions(metricsService);
    }

    @Test
    @DisplayName("A continuously full queue still flushes and detects a disconnect")
    void fullQueueFlushesWithinOneBatch() throws Exception {
      AtomicInteger pulled = new AtomicInteger();
      AtomicInteger written = new AtomicInteger();
      AtomicReference<Thread> producer = new AtomicReference<>();
      PrintWriter writer =
          new PrintWriter(java.io.Writer.nullWriter()) {
            @Override
            public void write(String frame) {
              int count = written.incrementAndGet();
              if (count <= 32) {
                // Wait for the producer to refill the slot before returning to the writer.
                await()
                    .pollDelay(Duration.ZERO)
                    .pollInterval(Duration.ofMillis(1))
                    .atMost(Duration.ofSeconds(2))
                    .until(
                        () ->
                            pulled.get() >= count + 33
                                && producer.get().getState() == Thread.State.WAITING);
              }
            }

            @Override
            public boolean checkError() {
              return true;
            }
          };
      MockHttpServletResponse response =
          new MockHttpServletResponse() {
            @Override
            public PrintWriter getWriter() {
              return writer;
            }
          };
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.iterate(0, i -> i + 1)
                  .onFinalize(VTask.exec(finalised::countDown))
                  .mapTask(
                      i ->
                          VTask.of(
                              () -> {
                                producer.set(Thread.currentThread());
                                pulled.set(i + 1);
                                return i;
                              })));
      handler.handleReturnValue(path, returnType, mavContainer, request);
      assertOpens(finalised);
      assertThat(written.get()).isEqualTo(32);
      verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
    }

    @Test
    @DisplayName("A failed flush interrupts a pull waiting for the next element")
    void failedFlushInterruptsWaitingPull() throws Exception {
      QueueHeldResponse response = new QueueHeldResponse(true);
      ServletWebRequest request = new ServletWebRequest(mockRequest, response);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(request).setAsyncWebRequest(asyncWebRequest);
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, request);
      try {
        assertOpens(waiting);
        assertOpens(response.writing);
        response.release.countDown();
        assertOpens(finalised);
        verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
        verify(metricsService, timeout(2000)).recordVStreamElements(0);
      } finally {
        response.release.countDown();
      }
    }

    @Test
    @DisplayName("A timeout during the first pull ends the pull, answers 504 and closes the stream")
    void timeoutDuringFirstPullClosesTheStream() throws Exception {
      handler.handleReturnValue(waitingAt(0), returnType, mavContainer, webRequest);
      assertOpens(waiting);

      timeOut();

      assertOpens(finalised);
      verifyAnswered504();
    }

    @Test
    @DisplayName(
        "A timeout during a later pull ends the pull, writes nothing more and closes the stream")
    void timeoutDuringALaterPullClosesTheStream() throws Exception {
      FlushedResponse response = observeFlush();
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, webRequest);
      assertOpens(waiting);
      assertOpens(response.flushed);

      timeOut();

      assertOpens(finalised);
      verifyAborted(1);
      assertThat(mockResponse.getContentAsString()).isEqualTo("data: 0\n\n");
    }

    @Test
    @DisplayName("The request completing during a pull ends the pull and closes the stream")
    void completionDuringAPullClosesTheStream() throws Exception {
      FlushedResponse response = observeFlush();
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, webRequest);
      assertOpens(waiting);
      assertOpens(response.flushed);

      complete();

      assertOpens(finalised);
      verifyAborted(1);
      assertThat(mockResponse.getContentAsString()).isEqualTo("data: 0\n\n");
    }

    @Test
    @DisplayName("A timeout before the first pull pulls nothing and closes the stream")
    void timeoutBeforeTheFirstPullClosesTheStream() throws Exception {
      try (ContextPropagation.Registration _ = beforeTheStreamRuns(this::timeOut)) {
        handler.handleReturnValue(waitingAt(0), returnType, mavContainer, webRequest);

        assertOpens(finalised);
      }
      verifyAnswered504();
      assertThat(waiting.getCount()).as("the stream was not pulled").isEqualTo(1);
    }

    @Test
    @DisplayName("A status without a body gives way to the 504 of a timeout that came first")
    void timeoutBeforeABodilessStatusKeepsThe504() throws Exception {
      try (ContextPropagation.Registration _ = beforeTheStreamRuns(this::timeOut)) {
        handler.handleReturnValue(waitingAt(0), bodiless(), mavContainer, webRequest);

        verifyAnswered504();
      }
    }

    @Test
    @DisplayName("A status without a body is not written once the request has completed")
    void completionBeforeABodilessStatusWritesNothing() throws Exception {
      try (ContextPropagation.Registration _ = beforeTheStreamRuns(this::complete)) {
        handler.handleReturnValue(waitingAt(0), bodiless(), mavContainer, webRequest);

        verifyAborted(0);
      }
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @DisplayName("A timeout answers 504 when the interrupted pull ends the stream")
    void timeoutEndingTheStreamAnswers504() throws Exception {
      handler.handleReturnValue(endingOnInterrupt(), returnType, mavContainer, webRequest);
      assertOpens(waiting);

      timeOut();

      verifyAnswered504();
    }

    @Test
    @DisplayName("Nothing is written once the request completes, when its first pull then ends")
    void completionEndingTheStreamWritesNothing() throws Exception {
      handler.handleReturnValue(endingOnInterrupt(), returnType, mavContainer, webRequest);
      assertOpens(waiting);

      complete();

      verifyAborted(0);
      assertThat(mockResponse.isCommitted()).isFalse();
    }

    @Test
    @DisplayName("The 504 does not wait for a pull whose I/O is slow to be interrupted")
    void theTimeoutResponseDoesNotWaitForTheInterrupt() throws Exception {
      SlowToCloseChannel channel = new SlowToCloseChannel();
      VStreamPath<Integer> path = Path.vstream(VStream.of(0).mapTask(_ -> VTask.of(channel::read)));
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      assertOpens(channel.reading);

      Thread container = Thread.ofVirtual().start(this::timeOut);

      try {
        assertOpens(channel.closing);
        assertThat(container.join(Duration.ofSeconds(2))).as("the timeout was answered").isTrue();
        verifyAnswered504();
      } finally {
        channel.closed.complete(null);
      }
    }

    @Test
    @DisplayName("A timeout during a write leaves the write uninterrupted, and closes the stream")
    void timeoutDuringAWriteDoesNotInterruptIt() throws Exception {
      // An interrupt in a socket's write closes the connection, cutting the response short
      HeldWriteResponse heldResponse = new HeldWriteResponse();
      ServletWebRequest heldWebRequest = new ServletWebRequest(mockRequest, heldResponse);
      asyncWebRequest = new StandardServletAsyncWebRequest(mockRequest, heldResponse);
      WebAsyncUtils.getAsyncManager(heldWebRequest).setAsyncWebRequest(asyncWebRequest);
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, heldWebRequest);
      assertOpens(heldResponse.writing);

      timeOut();
      assertThat(heldResponse.interrupted.await(50, TimeUnit.MILLISECONDS)).isFalse();
      heldResponse.proceed.countDown();

      assertOpens(finalised);
      verifyAborted(1);
    }

    @Test
    @DisplayName("The interrupt that ends a pull is cleared before the stream is closed")
    void theStreamIsClosedUninterrupted() throws Exception {
      CompletableFuture<Boolean> interruptedInClose = new CompletableFuture<>();
      // Written by hand, as onFinalize clears an interrupt for its own finaliser
      VStream<Integer> source =
          new VStream<>() {
            @Override
            public VTask<VStream.Step<Integer>> pull() {
              return VTask.of(() -> new VStream.Step.Emit<>(waitForGood(), VStream.empty()));
            }

            @Override
            public VTask<Unit> close() {
              return VTask.exec(
                  () -> interruptedInClose.complete(Thread.currentThread().isInterrupted()));
            }
          };
      handler.handleReturnValue(Path.vstream(source), returnType, mavContainer, webRequest);
      assertOpens(waiting);

      timeOut();

      assertThat(interruptedInClose.get(2, TimeUnit.SECONDS)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("The request completing after its timeout or a shutdown interrupts no cleanup")
    void completionInterruptsNoCleanup(boolean shutdown) throws Exception {
      CountDownLatch cleaning = new CountDownLatch(1);
      CompletableFuture<Boolean> cleaned = new CompletableFuture<>();
      VTask<Integer> cleaningUp =
          VTask.of(
              () -> {
                try {
                  return waitForGood();
                } finally {
                  cleaning.countDown();
                  cleaned.complete(!never.await(50, TimeUnit.MILLISECONDS));
                }
              });
      handler.handleReturnValue(
          Path.vstream(VStream.of(0).mapTask(_ -> cleaningUp)),
          returnType,
          mavContainer,
          webRequest);
      assertOpens(waiting);

      if (shutdown) {
        handler.endOpenStreams();
      } else {
        timeOut();
      }
      assertOpens(cleaning);
      complete();

      assertThat(cleaned.get(2, TimeUnit.SECONDS)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("A finaliser failing in the interrupted pull is logged at WARN")
    void aFinaliserFailingInTheInterruptedPullIsLogged(boolean waitsInANestedRun) throws Exception {
      VTask<Integer> wait = VTask.of(this::waitForGood);
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.of(0)
                  .onFinalize(VTask.fail(new IllegalStateException("still subscribed")))
                  .mapTask(_ -> waitsInANestedRun ? VTask.of(wait::run) : wait));

      try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
        handler.handleReturnValue(path, returnType, mavContainer, webRequest);
        assertOpens(waiting);

        timeOut();

        await()
            .atMost(Duration.ofSeconds(2))
            .pollInterval(Duration.ofMillis(5))
            .untilAsserted(
                () ->
                    assertThat(log.events())
                        .singleElement()
                        .satisfies(
                            event -> {
                              assertThat(event.getLevel()).isEqualTo(Level.WARN);
                              assertThat(event.getThrowableProxy().getMessage())
                                  .isEqualTo("still subscribed");
                            }));
      }
    }

    @Test
    @DisplayName("A pull failing with a wrapper that is its own cause still closes the stream")
    void aLoopingCauseStillClosesTheStream() throws Exception {
      VTask<Integer> looping =
          VTask.of(
              () -> {
                try {
                  return waitForGood();
                } catch (InterruptedException e) {
                  throw new SelfCaused();
                }
              });
      VStreamPath<Integer> path =
          Path.vstream(
              VStream.of(0).mapTask(_ -> looping).onFinalize(VTask.exec(finalised::countDown)));
      handler.handleReturnValue(path, returnType, mavContainer, webRequest);
      assertOpens(waiting);

      complete();

      verifyAborted(0);
      assertOpens(finalised);
    }

    @Test
    @DisplayName("The timeout response is written with the request's registered keys")
    void theTimeoutResponseIsWrittenWithTheKeys() throws Exception {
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
                tracing.handleReturnValue(waitingAt(0), returnType, mavContainer, webRequest);
                return mavContainer;
              });
      assertOpens(waiting);
      // The test's own thread stands in for the container's, outside the request's binding
      timeOut();

      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
      assertThat(mockResponse.getContentAsString()).contains("\"success\":\"req-7\"");
      assertOpens(finalised);
    }

    @Nested
    @DisplayName("and refuses to be settled")
    class RefusedSettleTests {

      private final BlockingQueue<Throwable> escaped = new LinkedBlockingQueue<>();
      private Thread.UncaughtExceptionHandler previousHandler;

      @BeforeEach
      void captureUncaught() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> escaped.add(e));
      }

      @AfterEach
      void restoreUncaught() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
      }

      private void awaitSettledThread(AtomicReference<Thread> settling) {
        await()
            .dontCatchUncaughtExceptions()
            .atMost(Duration.ofSeconds(2))
            .until(() -> settling.get() != null && !settling.get().isAlive());
        assertThat(escaped).isEmpty();
      }

      @Test
      @DisplayName("a client gone between elements leaves no uncaught exception")
      void clientGoneBetweenElements() throws Exception {
        PrintWriter writer =
            new PrintWriter(java.io.Writer.nullWriter()) {
              @Override
              public boolean checkError() {
                return true;
              }
            };
        MockHttpServletResponse response =
            new MockHttpServletResponse() {
              @Override
              public PrintWriter getWriter() {
                return writer;
              }
            };
        ServletWebRequest request = new ServletWebRequest(mockRequest, response);
        AtomicReference<Thread> settling = failToSettle(request, response);

        handler.handleReturnValue(Path.vstreamOf(1, 2), returnType, mavContainer, request);

        awaitSettledThread(settling);
        verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
        verify(metricsService, timeout(2000)).recordVStreamElements(0);
        verifyNoMoreInteractions(metricsService);
      }

      @Test
      @DisplayName("a client gone while a pull waits leaves no uncaught exception")
      void clientGoneWhilePullWaits() throws Exception {
        QueueHeldResponse response = new QueueHeldResponse(true);
        ServletWebRequest request = new ServletWebRequest(mockRequest, response);
        AtomicReference<Thread> settling = failToSettle(request, response);

        handler.handleReturnValue(waitingAt(1), returnType, mavContainer, request);
        try {
          assertOpens(waiting);
          assertOpens(response.writing);
          response.release.countDown();
          assertOpens(finalised);
          awaitSettledThread(settling);
          verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
          verify(metricsService, timeout(2000)).recordVStreamElements(0);
          verifyNoMoreInteractions(metricsService);
        } finally {
          response.release.countDown();
        }
      }

      @Test
      @DisplayName("a client gone as the error event is written leaves no uncaught exception")
      void clientGoneAsErrorEventIsWritten() throws Exception {
        IllegalStateException sourceFailure = new IllegalStateException("source failed");
        CountDownLatch flushed = new CountDownLatch(1);
        AtomicInteger flushes = new AtomicInteger();
        PrintWriter writer =
            new PrintWriter(java.io.Writer.nullWriter()) {
              @Override
              public void flush() {
                if (flushes.incrementAndGet() >= 2) {
                  setError();
                } else {
                  flushed.countDown();
                }
              }
            };
        MockHttpServletResponse response =
            new MockHttpServletResponse() {
              @Override
              public PrintWriter getWriter() {
                return writer;
              }
            };
        ServletWebRequest request = new ServletWebRequest(mockRequest, response);
        AtomicReference<Thread> settling = failToSettle(request, response);
        VStreamPath<Integer> path =
            Path.vstream(
                VStream.iterate(0, i -> i + 1)
                    .mapTask(
                        i ->
                            VTask.of(
                                () -> {
                                  if (i == 1) {
                                    flushed.await();
                                    throw sourceFailure;
                                  }
                                  return i;
                                })));

        handler.handleReturnValue(path, returnType, mavContainer, request);

        awaitSettledThread(settling);
        verify(metricsService, timeout(2000)).recordVStreamAborted("ClientDisconnected");
        verify(metricsService, timeout(2000)).recordVStreamElements(1);
        verifyNoMoreInteractions(metricsService);
      }

      @Test
      @DisplayName("a writer that fails leaves no uncaught exception")
      void writerThatFails() throws Exception {
        PrintWriter writer =
            new PrintWriter(java.io.Writer.nullWriter()) {
              @Override
              public void write(String frame) {
                throw new IllegalArgumentException("write failed");
              }
            };
        MockHttpServletResponse response =
            new MockHttpServletResponse() {
              @Override
              public PrintWriter getWriter() {
                return writer;
              }
            };
        ServletWebRequest request = new ServletWebRequest(mockRequest, response);
        AtomicReference<Thread> settling = failToSettle(request, response);

        handler.handleReturnValue(Path.vstreamOf(1), returnType, mavContainer, request);

        awaitSettledThread(settling);
        verify(metricsService, timeout(2000)).recordVStreamError("IllegalArgumentException");
        verify(metricsService, timeout(2000)).recordVStreamElements(0);
        verifyNoMoreInteractions(metricsService);
      }

      @ParameterizedTest
      @ValueSource(ints = {0, 1})
      @DisplayName("a stream ended by shutdown is counted once and leaves no uncaught exception")
      void streamEndedByShutdown(int written) throws Exception {
        AtomicReference<Thread> settling = failToSettle();

        handler.handleReturnValue(waitingAt(written), returnType, mavContainer, webRequest);
        assertOpens(waiting);

        handler.endOpenStreams();

        awaitSettledThread(settling);
        verify(metricsService, timeout(2000)).recordVStreamAborted("ApplicationShutdown");
        verify(metricsService, timeout(2000)).recordVStreamElements(written);
        verifyNoMoreInteractions(metricsService);
      }

      @Test
      @DisplayName("a failure whose answer cannot be written leaves no uncaught exception")
      void failureWithoutAnAnswer() throws Exception {
        MockHttpServletResponse unwritable =
            new MockHttpServletResponse() {
              @Override
              public PrintWriter getWriter() {
                throw new IllegalStateException("cannot be written");
              }
            };
        ServletWebRequest request = new ServletWebRequest(mockRequest, unwritable);
        AtomicReference<Thread> settling = failToSettle(request, unwritable);

        handler.handleReturnValue(
            Path.vstream(VStream.fail(new ConflictFailure())), returnType, mavContainer, request);

        awaitSettledThread(settling);
        verify(metricsService, timeout(2000)).recordVStreamError("ConflictFailure");
        verify(metricsService, timeout(2000)).recordVStreamElements(0);
        verifyNoMoreInteractions(metricsService);
      }
    }
  }

  @Nested
  @DisplayName("Ending the open streams, as the application shuts down")
  class EndOpenStreamsTests {

    private final CountDownLatch waiting = new CountDownLatch(1);
    private final AtomicBoolean finalised = new AtomicBoolean(false);

    @Test
    @DisplayName("A stream that waits after its first event ends with an error event, and closes")
    void aStreamThatHasStartedEndsWithAnErrorEvent() throws Exception {
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      assertThat(mockResponse.getContentAsString())
          .isEqualTo(
              """
              data: 0

              event: error
              data: {"error":"The application is shutting down"}

              """);
      verify(metricsService).recordVStreamAborted("ApplicationShutdown");
      verify(metricsService).recordVStreamElements(1);
    }

    @Test
    @DisplayName("A stream that waits for its first element gets a 503, written uninterrupted")
    void aStreamThatHasNotStartedIsUnavailable() throws Exception {
      AtomicBoolean writtenInterrupted = new AtomicBoolean(false);
      mockResponse =
          new MockHttpServletResponse() {
            @Override
            public PrintWriter getWriter() throws UnsupportedEncodingException {
              writtenInterrupted.set(Thread.currentThread().isInterrupted());
              return super.getWriter();
            }
          };
      webRequest = new ServletWebRequest(mockRequest, mockResponse);
      WebAsyncUtils.getAsyncManager(webRequest)
          .setAsyncWebRequest(new StandardServletAsyncWebRequest(mockRequest, mockResponse));
      handler.handleReturnValue(waitingAt(0), returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
      assertThat(mockResponse.getContentAsString()).contains("The application is shutting down");
      assertThat(writtenInterrupted).isFalse();
      verify(metricsService).recordVStreamAborted("ApplicationShutdown");
      verify(metricsService).recordVStreamElements(0);
    }

    @Test
    @DisplayName("A stream that never waits ends between two elements")
    void aBusyStreamEnds() throws Exception {
      VStreamPath<Integer> busy =
          Path.vstream(
              VStream.iterate(0, n -> n + 1)
                  .onFinalize(VTask.exec(() -> finalised.set(true)))
                  .peek(_ -> waiting.countDown()));
      handler.handleReturnValue(busy, returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      await().atMost(Duration.ofSeconds(2)).untilTrue(finalised);
      assertThat(mockResponse.getContentAsString())
          .endsWith("event: error\ndata: {\"error\":\"The application is shutting down\"}\n\n");
    }

    @Test
    @DisplayName("A stream that starts afterwards is answered with 503, and is never pulled")
    void aStreamThatStartsAfterwardsIsUnavailable() throws Exception {
      handler.endOpenStreams();

      handler.handleReturnValue(waitingAt(0), returnType, mavContainer, webRequest);

      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
      assertThat(waiting.getCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("A stream that takes the interrupt as its end is not told that it completed")
    void aStreamThatEndsOnTheInterruptIsNotComplete() throws Exception {
      VStreamPath<Integer> endsWhenInterrupted =
          Path.vstream(
              VStream.unfold(
                  0,
                  n ->
                      VTask.of(
                          () -> {
                            if (n == 0) {
                              return Optional.of(new VStream.Seed<>(0, 1));
                            }
                            waiting.countDown();
                            try {
                              new CountDownLatch(1).await();
                            } catch (InterruptedException e) {
                              // The end of the stream
                            }
                            return Optional.empty();
                          })));
      handler.handleReturnValue(endsWhenInterrupted, returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      assertThat(mockResponse.getContentAsString())
          .contains("event: error")
          .doesNotContain("event: complete");
    }

    @Test
    @DisplayName("A first pull that takes the interrupt as its end is answered with 503")
    void aFirstPullThatEndsOnTheInterruptIsUnavailable() throws Exception {
      VStreamPath<Integer> endsWhenInterrupted =
          Path.vstream(
              VStream.<Integer, Integer>unfold(
                  0,
                  _ ->
                      VTask.of(
                          () -> {
                            waiting.countDown();
                            try {
                              new CountDownLatch(1).await();
                            } catch (InterruptedException e) {
                              // The end of the stream
                            }
                            return Optional.empty();
                          })));
      handler.handleReturnValue(endsWhenInterrupted, returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
      assertThat(mockResponse.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
      assertThat(mockResponse.getContentAsString()).contains("The application is shutting down");
    }

    @Test
    @DisplayName("A stream that ends between two elements closes before its request is settled")
    void aBusyStreamClosesBeforeItsRequestIsSettled() throws Exception {
      CompletableFuture<Boolean> settledFirst = new CompletableFuture<>();
      VStreamPath<Integer> busy =
          Path.vstream(
              VStream.iterate(0, n -> n + 1)
                  .onFinalize(
                      VTask.exec(
                          () -> {
                            // Time for the request to be settled, were it not waiting for this
                            LockSupport.parkNanos(Duration.ofMillis(50).toNanos());
                            settledFirst.complete(
                                WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
                          }))
                  .peek(_ -> waiting.countDown()));
      handler.handleReturnValue(busy, returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();

      handler.endOpenStreams();

      assertThat(settledFirst.get(2, TimeUnit.SECONDS)).isFalse();
    }

    @Test
    @DisplayName("A stream is held only while it is open")
    void aStreamThatHasEndedIsLetGo() throws Exception {
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, webRequest);
      assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(openStreams()).hasSize(1);

      handler.endOpenStreams();

      await().atMost(Duration.ofSeconds(2)).until(openStreams()::isEmpty);
    }

    @Test
    @DisplayName("The error event waits for the writer, until the request ends")
    void theErrorEventWaitsForTheWriter() throws Exception {
      QueueHeldResponse response = new QueueHeldResponse(false);
      webRequest = new ServletWebRequest(mockRequest, response);
      StandardServletAsyncWebRequest container =
          new StandardServletAsyncWebRequest(mockRequest, response);
      WebAsyncUtils.getAsyncManager(webRequest).setAsyncWebRequest(container);
      handler.handleReturnValue(waitingAt(1), returnType, mavContainer, webRequest);
      try {
        assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(response.writing.await(2, TimeUnit.SECONDS)).isTrue();

        handler.endOpenStreams();

        await().during(Duration.ofMillis(50)).until(() -> response.writes.get() == 1);
        container.onComplete(new AsyncEvent(mockRequest.getAsyncContext()));
        await().atMost(Duration.ofSeconds(2)).until(openStreams()::isEmpty);
      } finally {
        response.release.countDown();
      }
    }

    private Set<?> openStreams() {
      return (Set<?>) ReflectionTestUtils.getField(handler, "openStreams");
    }

    /** Emits from 0, and waits for ever in the pull that gives {@code element}. */
    private VStreamPath<Integer> waitingAt(int element) {
      CountDownLatch never = new CountDownLatch(1);
      return Path.vstream(
          VStream.iterate(0, n -> n + 1)
              .onFinalize(VTask.exec(() -> finalised.set(true)))
              .mapTask(
                  n ->
                      VTask.of(
                          () -> {
                            if (n == element) {
                              waiting.countDown();
                              never.await();
                            }
                            return n;
                          })));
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

      try (ContextPropagation.Registration _ =
              heldHereOnly(VStreamPathReturnValueHandlerTest::cannotSet);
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

      try (ContextPropagation.Registration _ =
              heldHereOnly(VStreamPathReturnValueHandlerTest::cannotSet);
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
  }

  /**
   * Registers a value that only the calling thread holds, as the request's thread would, and that
   * {@code setter} is to give the others.
   */
  private static ContextPropagation.Registration heldHereOnly(Consumer<String> setter) {
    Thread holder = Thread.currentThread();
    return ContextPropagation.registerThreadLocal(
        () -> Thread.currentThread() == holder ? "held" : null, setter, () -> {});
  }

  private static void cannotSet(String value) {
    throw new IllegalStateException("cannot set " + value);
  }

  @SuppressWarnings("unused")
  static class BodilessController {
    @ResponseStatus(HttpStatus.NO_CONTENT)
    VStreamPath<Integer> gone() {
      return Path.vstream(VStream.empty());
    }
  }

  /** Reads the request's key when Jackson serialises the event. */
  public static final class TraceValue {
    public String getTrace() {
      return RequestContext.TRACE_ID.get();
    }
  }

  /** Observes the first flush, so request-end tests do not depend on writer scheduling. */
  static final class FlushedResponse extends MockHttpServletResponse {
    final CountDownLatch flushed = new CountDownLatch(1);
    private PrintWriter observed;

    @Override
    public synchronized PrintWriter getWriter() {
      if (observed == null) {
        try {
          observed =
              new PrintWriter(super.getWriter()) {
                @Override
                public void flush() {
                  super.flush();
                  flushed.countDown();
                }
              };
        } catch (IOException e) {
          throw new IllegalStateException(e);
        }
      }
      return observed;
    }
  }

  /** Holds the first flush while the producer fills the queue. */
  static final class QueueHeldResponse extends MockHttpServletResponse {
    final CountDownLatch writing = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    final AtomicInteger bytes = new AtomicInteger();
    final AtomicInteger writes = new AtomicInteger();
    volatile boolean interrupted;
    volatile Thread flushingThread;
    private final PrintWriter held;

    QueueHeldResponse(boolean failFlush) {
      held =
          new PrintWriter(
              new OutputStream() {
                @Override
                public void write(int b) {
                  bytes.incrementAndGet();
                }

                @Override
                public void flush() throws IOException {
                  flushingThread = Thread.currentThread();
                  writing.countDown();
                  try {
                    release.await();
                  } catch (InterruptedException e) {
                    interrupted = true;
                    throw new IOException(e);
                  }
                  if (failFlush) throw new IOException("Broken pipe");
                }
              }) {
            @Override
            public void write(String frame) {
              writes.incrementAndGet();
              super.write(frame);
            }
          };
    }

    @Override
    public PrintWriter getWriter() {
      return held;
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

  /** Holds the first event in its write until told to proceed, noting an interrupt meanwhile. */
  static final class HeldWriteResponse extends MockHttpServletResponse {
    final CountDownLatch writing = new CountDownLatch(1);
    final CountDownLatch proceed = new CountDownLatch(1);
    final CountDownLatch interrupted = new CountDownLatch(1);
    private final PrintWriter heldWriter =
        new PrintWriter(
            new OutputStream() {
              @Override
              public void write(int b) {}

              @Override
              public void flush() throws IOException {
                writing.countDown();
                try {
                  proceed.await();
                } catch (InterruptedException e) {
                  interrupted.countDown();
                  throw new IOException("Closed by interrupt", e);
                }
              }
            },
            false);

    @Override
    public PrintWriter getWriter() {
      return heldWriter;
    }
  }

  /**
   * Reads for good. An interrupt closes it on the interrupting thread, which waits to be let go.
   */
  static final class SlowToCloseChannel extends AbstractInterruptibleChannel {
    final CountDownLatch reading = new CountDownLatch(1);
    final CountDownLatch closing = new CountDownLatch(1);
    final CompletableFuture<Void> closed = new CompletableFuture<>();

    int read() throws IOException {
      begin();
      try {
        reading.countDown();
        closed.join();
        return 0;
      } finally {
        end(true);
      }
    }

    @Override
    protected void implCloseChannel() {
      closing.countDown();
      closed.join();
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

  /** A task wrapper that gives itself as its cause. */
  static class SelfCaused extends VTaskExecutionException {
    SelfCaused() {
      super(new IOException("unavailable"));
    }

    @Override
    public Throwable getCause() {
      return this;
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
