// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.AsyncHandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Return value handler that converts {@link VStreamPath} return values from controller methods into
 * Server-Sent Events (SSE) streaming HTTP responses.
 *
 * <p>This handler brings HKJ's pull-based, virtual-thread-powered streaming to Spring MVC.
 * Controllers can return {@code VStreamPath<T>} directly and the stream is lazily evaluated, with
 * each element sent as an SSE event over the HTTP connection.
 *
 * <p>Key characteristics:
 *
 * <ul>
 *   <li>Pull-based streaming: The handler drives element production, natural backpressure via
 *       virtual thread blocking
 *   <li>Virtual threads: Each element pull executes on a virtual thread for scalable concurrency
 *   <li>Lazy: The stream pipeline is not evaluated until the handler starts pulling
 *   <li>SSE format: Each element is emitted as a {@code data:} line followed by a blank line
 *   <li>No Reactor/WebFlux required: Streaming in Spring MVC without reactive complexity
 * </ul>
 *
 * <p>Conversion rules:
 *
 * <ul>
 *   <li>Each emitted element → SSE {@code data:} event with JSON payload
 *   <li>Stream completion → Final SSE {@code event: complete} and connection close
 *   <li>Error on the first pull → configured failure status (default 500) with a JSON error body;
 *       the response commits (and SSE headers flush) once the first step resolves, so streams that
 *       may idle before their first step should emit an early heartbeat element
 *   <li>Error mid-stream → SSE {@code event: error} with error details
 *   <li>Timeout → HTTP 504 Gateway Timeout (before streaming) or stream abort (mid-stream)
 *   <li>Client disconnect → pull loop stops and the stream is closed, so its finalisers run
 *   <li>A registered thread-local that cannot be set on the stream's thread → as an error on the
 *       first pull, and the controller's stream does not run; a status without a body is still
 *       written, and the failure logged at WARN
 *   <li>A registered thread-local that cannot be put back once the stream has answered → logged at
 *       WARN
 * </ul>
 *
 * <p>Example usage:
 *
 * <pre>{@code
 * @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
 * public VStreamPath<Event> streamEvents() {
 *     return Path.vstreamIterate(0, n -> n + 1)
 *         .map(n -> new Event("tick-" + n, Instant.now()))
 *         .take(100);
 * }
 *
 * @GetMapping(value = "/users/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
 * public VStreamPath<User> streamUsers() {
 *     return Path.vstream(VStream.fromList(userRepository.findAll()))
 *         .filter(User::isActive)
 *         .map(user -> enrichWithProfile(user));
 * }
 * }</pre>
 *
 * <p>The stream reads each {@link ScopedValue} key registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#register} as the request's thread has it
 * bound, such as the {@code RequestContext} and {@code SecurityContext} keys a servlet filter
 * binds, and holds each {@link ThreadLocal} registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#registerThreadLocal}. So does code that runs
 * while its events, or a timeout's response, are written. Every other key and {@code ThreadLocal}
 * stays on that thread. Work the stream puts on a thread of its own, as {@code parEvalMapUnordered}
 * does, sees no key and holds no registered thread-local.
 *
 * @see VStreamPath
 * @see org.higherkindedj.hkt.vstream.VStream
 */
public class VStreamPathReturnValueHandler
    implements AsyncHandlerMethodReturnValueHandler, BodyWritingHandler {

  private static final Logger log = LoggerFactory.getLogger(VStreamPathReturnValueHandler.class);

  private final ObjectWriter objectWriter;
  private final ObjectWriter eventWriter;
  private final int failureStatus;
  private final boolean includeExceptionDetails;
  private final long timeoutMillis;
  private final @Nullable HkjMetricsService metricsService;

  /**
   * Creates a new VStreamPathReturnValueHandler with the specified settings.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param failureStatus the HTTP status code for stream failures (default 500)
   * @param includeExceptionDetails whether to include exception details in error events
   * @param timeoutMillis timeout for the entire stream in milliseconds (0 = no timeout)
   * @param metricsService the metrics service for recording VStream invocations (may be null)
   */
  public VStreamPathReturnValueHandler(
      JsonMapper jsonMapper,
      int failureStatus,
      boolean includeExceptionDetails,
      long timeoutMillis,
      @Nullable HkjMetricsService metricsService) {
    this.objectWriter = jsonMapper.writer();
    // An SSE data: field ends at a line break, so an event's JSON stays on one line
    this.eventWriter = objectWriter.without(SerializationFeature.INDENT_OUTPUT);
    this.failureStatus = failureStatus;
    this.includeExceptionDetails = includeExceptionDetails;
    this.timeoutMillis = timeoutMillis;
    this.metricsService = metricsService;
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    return VStreamPath.class.isAssignableFrom(returnType.getParameterType());
  }

  /**
   * Returns {@code true}: this handler writes the response body for every return type it supports.
   *
   * @param returnType the handler method's return type
   * @return {@code true}
   */
  @Override
  public boolean writesBody(MethodParameter returnType) {
    return true;
  }

  @Override
  public boolean isAsyncReturnValue(@Nullable Object returnValue, MethodParameter returnType) {
    return returnValue instanceof VStreamPath;
  }

  @Override
  public void handleReturnValue(
      @Nullable Object returnValue,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest)
      throws Exception {

    if (!(returnValue instanceof VStreamPath<?> streamPath)) {
      mavContainer.setRequestHandled(true);
      return;
    }

    HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);
    if (response == null) {
      mavContainer.setRequestHandled(true);
      return;
    }

    // Always pass the timeout: the container reads 0 or less as none, while a DeferredResult
    // without one takes the MVC default or the container's own
    DeferredResult<Void> deferredResult = new DeferredResult<>(timeoutMillis);

    // Signals the pull loop to stop (timeout or request completion, incl. client disconnect).
    AtomicBoolean aborted = new AtomicBoolean(false);
    // First claimant may write the initial response bytes; the loser must not touch it.
    AtomicBoolean responseOwned = new AtomicBoolean(false);

    // The container calls this on a thread of its own, where a serialiser may read a key or a
    // thread-local too, so it runs with the context taken here, on the request's thread
    Runnable timingOut =
        RequestKeys.answering(
            () -> {
              aborted.set(true);
              if (responseOwned.compareAndSet(false, true)) {
                try {
                  response.setStatus(HttpStatus.GATEWAY_TIMEOUT.value());
                  JsonResponses.setJsonContentType(response);
                  Map<String, Object> body =
                      Map.of("success", false, "error", "VStream request timed out");
                  objectWriter.writeValue(response.getWriter(), body);
                } catch (Exception e) {
                  log.error("Failed to write timeout response", e);
                }
              }
              // Settle the DeferredResult so Spring does not dispatch an
              // AsyncRequestTimeoutException onto the committed response.
              deferredResult.setResult(null);
            });
    deferredResult.onTimeout(timingOut);
    deferredResult.onCompletion(() -> aborted.set(true));

    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(returnType, HttpStatus.OK.value());

    // Pulls the elements of the stream that source gives, and writes the SSE events: the
    // controller's stream, or one that fails at once when the request's context cannot be set on
    // the stream's thread
    Function<Supplier<VStream<?>>, VTask<Unit>> streamingFrom =
        source ->
            VTask.exec(
                () -> {
                  AtomicLong elementCount = new AtomicLong(0);
                  // The rest of the stream not yet read, closed on the way out so a timeout, an
                  // abort, a disconnect or a failure still runs its finalisers. Empty once the
                  // stream ends.
                  AtomicReference<VStream<?>> unread = new AtomicReference<>(VStream.empty());
                  boolean owned = false;
                  boolean committed = false;
                  try {
                    // A bodiless status (204/205/304) has no body and needs no stream execution —
                    // short-circuit before running or pulling the stream, so such an endpoint never
                    // blocks, fails, or times out on a (possibly long) first pull.
                    if (JsonResponses.isBodilessStatus(successStatus)) {
                      if (!responseOwned.compareAndSet(false, true)) {
                        return; // a timeout already owns and has settled the response
                      }
                      owned = true;
                      if (aborted.get()) {
                        // Request completed/disconnected before we claimed the response.
                        if (metricsService != null) {
                          metricsService.recordVStreamError("StreamAborted");
                          metricsService.recordVStreamElements(0);
                        }
                        deferredResult.setResult(null);
                        return;
                      }
                      response.setStatus(successStatus);
                      if (metricsService != null) {
                        metricsService.recordVStreamSuccess();
                        metricsService.recordVStreamElements(0);
                      }
                      deferredResult.setResult(null);
                      return;
                    }

                    VStream<?> stream = source.get();
                    unread.set(stream);

                    // The first step is pulled BEFORE claiming the response or setting any status:
                    // a timeout during this (possibly long) first pull is then owned by onTimeout,
                    // which writes the 504 — not left as a broken 200-empty stream. A stream that
                    // fails on this first pull still gets the configured failure status (below).
                    // Once the first step resolves the headers flush promptly so EventSource.onopen
                    // fires and proxies see the response; streams that may idle before their first
                    // step should emit an early heartbeat element.
                    VStream.Step<?> firstStep = stream.pull().run();
                    unread.set(rest(firstStep));
                    if (firstStep instanceof VStream.Step.Fail<?> failed) {
                      throw asPullFailure(failed);
                    }

                    // Claim the response; if a timeout already owns it, it has settled the request.
                    if (!responseOwned.compareAndSet(false, true)) {
                      return;
                    }
                    owned = true;
                    if (aborted.get()) {
                      // Request completed/disconnected between the first pull and our claim.
                      if (metricsService != null) {
                        metricsService.recordVStreamError("StreamAborted");
                        metricsService.recordVStreamElements(0);
                      }
                      deferredResult.setResult(null);
                      return;
                    }

                    response.setStatus(successStatus);
                    response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    response.setHeader("Cache-Control", "no-cache");
                    PrintWriter writer = response.getWriter();
                    response.flushBuffer();
                    committed = true;

                    boolean completed =
                        pullAndWrite(firstStep, unread, writer, elementCount, aborted);

                    if (completed) {
                      writer.write("event: complete\ndata: {\"done\":true}\n\n");
                      writer.flush();
                      if (metricsService != null) {
                        metricsService.recordVStreamSuccess();
                        metricsService.recordVStreamElements(elementCount.get());
                      }
                    } else if (metricsService != null) {
                      metricsService.recordVStreamError("StreamAborted");
                      metricsService.recordVStreamElements(elementCount.get());
                    }

                    deferredResult.setResult(null);
                  } catch (ClientDisconnectedException e) {
                    log.debug("SSE client disconnected after {} elements", elementCount.get());
                    if (metricsService != null) {
                      metricsService.recordVStreamError("ClientDisconnected");
                      metricsService.recordVStreamElements(elementCount.get());
                    }
                    deferredResult.setResult(null);
                  } catch (Throwable e) {
                    // An Error too: nothing else settles the request
                    if (metricsService != null) {
                      metricsService.recordVStreamError(e.getClass().getSimpleName());
                      metricsService.recordVStreamElements(elementCount.get());
                    }
                    try {
                      if (committed) {
                        // Mid-stream failure on an already-open SSE stream → error event. The
                        // status has already been sent, so the failure stays at ERROR with its
                        // stack trace.
                        log.error("VStreamPath streaming failed", e);
                        writeErrorEvent(response, e);
                        deferredResult.setResult(null);
                      } else if (owned || responseOwned.compareAndSet(false, true)) {
                        // First-pull failure on an uncommitted response we own → failure status.
                        // Settle normally so Spring's async error dispatch does not reset the body.
                        int status =
                            FailureLog.failed(
                                log, "VStreamPath streaming failed", declaringOf(e), failureStatus);
                        writeFailureResponse(response, e, status);
                        deferredResult.setResult(null);
                      } else {
                        // A timeout owns the uncommitted response; leave its 504 in place.
                        log.error("VStreamPath streaming failed", e);
                        deferredResult.setResult(null);
                      }
                    } catch (Throwable writeError) {
                      log.error("Failed to write error response", writeError);
                      deferredResult.setErrorResult(e);
                    }
                  } finally {
                    if (unread.get().close().runSafe()
                        instanceof Try.Failure<Unit>(Throwable cause)) {
                      // The response is already settled, so there is no one else to tell
                      log.warn("Failed to close the streamed VStream", cause);
                    }
                  }
                });
    // Taken here, before the request goes async. Should a registered thread-local not be set on the
    // stream's thread, the controller's stream must not run without it, so a stream that fails at
    // once runs in its place, with the request's keys alone, which answers the request as a stream
    // failing at its first pull does and logs the failure. A status without a body is answered
    // without pulling a stream, so the failure is logged here, as nothing else reports it.
    Runnable starting =
        RequestKeys.answering(
            streamingFrom.apply(streamPath::run)::run,
            failure -> {
              if (JsonResponses.isBodilessStatus(successStatus)) {
                log.warn(
                    "Could not give the request's context to the stream's thread; the status"
                        + " without a body is written all the same",
                    failure);
              }
              streamingFrom.apply(() -> VStream.fail(failure)).run();
            });

    // Enter async mode BEFORE spawning the producer, so the container is async by the time the
    // producer can touch or commit the response (avoids a commit-before-startAsync race).
    WebAsyncUtils.getAsyncManager(webRequest)
        .startDeferredResultProcessing(deferredResult, mavContainer);

    Thread.ofVirtual().name("hkj-vstream-handler").start(starting);
  }

  /**
   * Processes the given step and keeps pulling, writing each element as an SSE event. After each
   * pull, {@code unread} holds the rest of the stream, which the caller closes.
   *
   * @return {@code true} when the stream ran to completion, {@code false} when it was aborted by
   *     timeout or request completion
   * @throws ClientDisconnectedException when the client has gone away (detected via {@link
   *     PrintWriter#checkError()})
   */
  private boolean pullAndWrite(
      VStream.Step<?> firstStep,
      AtomicReference<VStream<?>> unread,
      PrintWriter writer,
      AtomicLong elementCount,
      AtomicBoolean aborted) {
    VStream.Step<?> step = firstStep;
    while (true) {
      // Re-checked after every (potentially long-blocking) pull as well as before it: once a
      // timeout has settled the DeferredResult, the container may recycle the response, and a
      // late write could land on an unrelated request.
      if (aborted.get()) {
        return false;
      }
      switch (step) {
        case VStream.Step.Emit<?> emit -> {
          String json;
          try {
            json = eventWriter.writeValueAsString(emit.value());
          } catch (Exception e) {
            throw new RuntimeException("Failed to serialise stream element", e);
          }
          writer.write("data: " + json + "\n\n");
          // PrintWriter swallows IOExceptions; checkError() (which also flushes) is the only
          // disconnect signal. Without it an infinite stream would keep a virtual thread
          // pulling forever.
          if (writer.checkError()) {
            throw new ClientDisconnectedException();
          }
          elementCount.incrementAndGet();
        }
        case VStream.Step.Skip<?> _ -> {}
        case VStream.Step.Fail<?> failed -> throw asPullFailure(failed);
        case VStream.Step.Done<?> _ -> {
          return true;
        }
      }
      if (aborted.get()) {
        return false;
      }
      step = unread.get().pull().run();
      unread.set(rest(step));
    }
  }

  /** The rest of the stream after a step: its tail, or nothing once the stream is done. */
  private static VStream<?> rest(VStream.Step<?> step) {
    return switch (step) {
      case VStream.Step.Emit<?> emit -> emit.tail();
      case VStream.Step.Skip<?> skip -> skip.tail();
      case VStream.Step.Fail<?> failed -> failed.tail();
      case VStream.Step.Done<?> _ -> VStream.empty();
    };
  }

  /**
   * Returns the failure whose declaration is honoured: a checked failure arrives wrapped, as a
   * failed VTask's does, so its declaration is read off the cause. A subclass of the wrapper whose
   * {@code getCause()} gives none declares for itself.
   *
   * @param e the failure the stream ended with
   * @return the failure to read a declared header or status from
   */
  private static Throwable declaringOf(Throwable e) {
    return e instanceof VTaskExecutionException wrapped
        ? Objects.requireNonNullElse(wrapped.getCause(), wrapped)
        : e;
  }

  /**
   * What a failed pull would throw for a failed element's error, as {@link VTask#run()} throws it:
   * an unchecked one as it is, a checked one wrapped. So the element ends the response as a failed
   * pull does, and the stream after it is closed on the way out with the rest not yet read. The
   * error is the element's, not an interrupt of this thread, so the interrupt status is left alone.
   */
  private static RuntimeException asPullFailure(VStream.Step.Fail<?> failed) {
    return switch (failed.error()) {
      case RuntimeException unchecked -> unchecked;
      case Error error -> throw error;
      default -> new VTaskExecutionException(failed.error());
    };
  }

  /**
   * Writes a failure with its status and a JSON error body. Only valid while the response is
   * uncommitted (i.e. the stream failed before its first element).
   *
   * @param response the HTTP response
   * @param e the failure
   * @param status the HTTP status code the failure was logged and is written with
   * @throws Exception if the body cannot be written
   */
  private void writeFailureResponse(HttpServletResponse response, Throwable e, int status)
      throws Exception {
    response.reset();
    // Honour the headers the failure declares (e.g. Retry-After, WWW-Authenticate), matching the
    // other pre-commit failure writers.
    response.setStatus(status);
    ErrorResponseHeaders.applyTo(declaringOf(e), response);
    if (JsonResponses.isBodilessStatus(status)) {
      return;
    }
    JsonResponses.setJsonContentType(response);
    Map<String, Object> errorBody;
    if (includeExceptionDetails) {
      errorBody =
          Map.of(
              "success",
              false,
              "error",
              Map.of(
                  "type",
                  e.getClass().getSimpleName(),
                  "message",
                  e.getMessage() != null ? e.getMessage() : "No message"));
    } else {
      errorBody = Map.of("success", false, "error", "Stream processing failed");
    }
    objectWriter.writeValue(response.getWriter(), errorBody);
  }

  /** Raised internally when {@link PrintWriter#checkError()} reports a broken connection. */
  private static final class ClientDisconnectedException extends RuntimeException {
    ClientDisconnectedException() {
      super("SSE client disconnected", null, false, false);
    }
  }

  private void writeErrorEvent(HttpServletResponse response, Throwable e) {
    try {
      PrintWriter writer = response.getWriter();
      Map<String, Object> errorBody;
      if (includeExceptionDetails) {
        errorBody =
            Map.of(
                "type",
                e.getClass().getSimpleName(),
                "message",
                e.getMessage() != null ? e.getMessage() : "No message");
      } else {
        errorBody = Map.of("error", "Stream processing failed");
      }
      String json = eventWriter.writeValueAsString(errorBody);
      writer.write("event: error\ndata: " + json + "\n\n");
      writer.flush();
    } catch (Exception writeError) {
      throw new RuntimeException("Failed to write error event", writeError);
    }
  }
}
