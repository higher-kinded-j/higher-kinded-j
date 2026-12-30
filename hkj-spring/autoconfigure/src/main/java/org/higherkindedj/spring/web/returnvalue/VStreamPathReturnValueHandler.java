// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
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
import org.springframework.http.codec.ServerSentEvent;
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
 *   <li>SSE format: Each element is written as one event, which a blank line ends
 *   <li>No Reactor/WebFlux required: Streaming in Spring MVC without reactive complexity
 * </ul>
 *
 * <p>Conversion rules:
 *
 * <ul>
 *   <li>Each emitted element → SSE {@code data:} event with JSON payload, except for a stream of
 *       views on a controller method without {@code @ResponseBody}. A declared {@code
 *       ModelAndView}, {@code View}, {@code FragmentsRendering} or {@code Collection<ModelAndView>}
 *       is rendered as HTML, with one {@code data:} field for each line. A failure before the first
 *       event goes to Spring's error handling. A timeout or shutdown before that event gives an
 *       empty event stream with HTTP 200, so the browser can connect again.
 *   <li>An element that is a Spring {@link ServerSentEvent} → an event with its id, name, retry
 *       time and comment, and its data as JSON or rendered HTML under the same rule
 *   <li>Stream completion → Final SSE {@code event: complete} and connection close
 *   <li>Error on the first pull of a JSON stream → configured failure status (default 500) with a JSON error body;
 *       the response commits (and SSE headers flush) once the first step resolves, so streams that
 *       may idle before their first step should emit an early heartbeat element
 *   <li>Error mid-stream → SSE {@code event: error} with error details
 *   <li>Timeout → HTTP 504 Gateway Timeout for JSON before streaming, or stream abort mid-stream; a pull
 *       still waiting is interrupted, and the stream is closed, so its finalisers run
 *   <li>Application shutdown through {@link #endOpenStreams()} → HTTP 503 for JSON before streaming, or an
 *       SSE {@code event: error} mid-stream, with the stream closed so its finalisers run
 *   <li>Client disconnect → noticed when the stream next writes, or when the container ends the
 *       request; the pull loop stops and the stream is closed, so its finalisers run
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
 * <p>The stream and event serialisation read each {@link ScopedValue} key registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#register} as the request's thread has it
 * bound, such as the {@code RequestContext} and {@code SecurityContext} keys a servlet filter
 * binds, and holds each {@link ThreadLocal} registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#registerThreadLocal}. Other keys and
 * thread-locals remain on the request's thread. Work the stream starts on a thread of its own sees
 * none of the captured context unless it propagates it itself. A separate virtual thread writes the
 * serialised events and terminal frame. A queue holds up to 32 frames. The writer flushes when the
 * queue drains or after 32 frames, so it can also detect a disconnect while the queue stays full.
 * Up to 32 frames can be queued, with one being prepared and one being written. Network buffering
 * can allow arbitrarily many further pulls after the client leaves and before the disconnect is
 * detected. Once stopped, queued frames are discarded and a pull in progress is interrupted. A
 * write already in progress is never interrupted.
 *
 * @see VStreamPath
 * @see org.higherkindedj.hkt.vstream.VStream
 */
public class VStreamPathReturnValueHandler
    implements AsyncHandlerMethodReturnValueHandler, BodyWritingHandler {

  private static final Logger log = LoggerFactory.getLogger(VStreamPathReturnValueHandler.class);

  private static final Pattern LINE_END = Pattern.compile("\r\n|\r|\n");

  private static final String SHUTTING_DOWN = "The application is shutting down";

  private static final String SHUTDOWN_EVENT =
      "event: error\ndata: {\"error\":\"" + SHUTTING_DOWN + "\"}\n\n";

  private final ObjectWriter objectWriter;
  private final ObjectWriter eventWriter;
  private final int failureStatus;
  private final boolean includeExceptionDetails;
  private final long timeoutMillis;
  private final OutcomeRecorder outcomes;

  /** The pulls of each open stream, for as long as it is open. */
  private final Set<Pulls> openStreams = ConcurrentHashMap.newKeySet();

  private volatile boolean shuttingDown;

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
    this.outcomes = new OutcomeRecorder(log, "a VStreamPath", metricsService);
  }

  /**
   * Ends every open stream, and each stream that starts from now on, because the application is
   * shutting down. A stream that has sent an event ends with an {@code event: error}, so a client
   * never takes it for one that completed. Before the first event, a JSON stream gets 503 and a
   * stream of views gets an empty event stream with 200. Each is closed, so its finalisers run.
   */
  public void endOpenStreams() {
    // Set first: a stream that starts meanwhile either is in the set by now or sees this
    shuttingDown = true;
    openStreams.forEach(Pulls::shutDown);
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    return VStreamPath.class.isAssignableFrom(returnType.getParameterType());
  }

  /**
   * Returns whether the stream writes JSON instead of rendering views.
   *
   * @param returnType the handler method's return type
   * @return whether the stream writes JSON
   */
  @Override
  public boolean writesBody(MethodParameter returnType) {
    return !StreamedFragments.declaredBy(returnType);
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

    boolean views = !writesBody(returnType);
    Function<Object, String> data =
        views
            ? new StreamedFragments(
                    webRequest.getNativeRequest(HttpServletRequest.class),
                    response,
                    mavContainer.getModel())
                ::render
            : this::json;

    // Always pass the timeout: the container reads 0 or less as none, while a DeferredResult
    // without one takes the MVC default or the container's own
    DeferredResult<Void> deferredResult = new DeferredResult<>(timeoutMillis);

    // Stops the pull loop once the request is over (timeout or completion, incl. client disconnect)
    Pulls pulls = new Pulls();
    // First claimant may write the initial response bytes; the loser must not touch it.
    AtomicBoolean responseOwned = new AtomicBoolean(false);

    // The container calls this on a thread of its own, where a serialiser may read a key or a
    // thread-local too, so it runs with the context taken here, on the request's thread
    Runnable timingOut =
        RequestKeys.answering(
            () -> {
              // Claimed before the pull is interrupted, so a pull that the interrupt ends cannot
              // claim the response in between and leave it without the timeout answer
              boolean claimed = responseOwned.compareAndSet(false, true);
              pulls.stop();
              if (claimed) {
                try {
                  if (views) {
                    emptyEventStream(response);
                  } else {
                    response.setStatus(HttpStatus.GATEWAY_TIMEOUT.value());
                    JsonResponses.setJsonContentType(response);
                    Map<String, Object> body =
                        Map.of("success", false, "error", "VStream request timed out");
                    objectWriter.writeValue(response.getWriter(), body);
                  }
                } catch (Exception e) {
                  log.error("Failed to write timeout response", e);
                }
                recordError("timeout", 0);
              }
              // Settle the DeferredResult so Spring does not dispatch an
              // AsyncRequestTimeoutException onto the committed response.
              deferredResult.setResult(null);
            });
    deferredResult.onTimeout(timingOut);
    deferredResult.onCompletion(pulls::stop);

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
                  boolean outcomeRecorded = false;
                  @Nullable SseWriter output = null;
                  try {
                    // A bodiless status (204/205/304) has no body and needs no stream execution —
                    // short-circuit before running or pulling the stream, so such an endpoint never
                    // blocks, fails, or times out on a (possibly long) first pull.
                    if (JsonResponses.isBodilessStatus(successStatus)) {
                      owned = responseOwned.compareAndSet(false, true);
                      if (!owned || pulls.stopped()) {
                        reportStopped(owned, 0, null);
                        return;
                      }
                      response.setStatus(successStatus);
                      recordSuccess(0);
                      outcomeRecorded = true;
                      deferredResult.setResult(null);
                      return;
                    }

                    VStream<?> stream = source.get();
                    unread.set(stream);

                    // A view can still fail before it is sent. Look past filtered elements and
                    // render the first event before claiming the response, so Spring can answer
                    // a failed template. JSON keeps its existing first-step commitment.
                    VStream.Step<?> firstStep;
                    do {
                      firstStep = pulls.next(unread.get());
                      unread.set(rest(firstStep));
                      pulls.requireRunning();
                    } while (views && firstStep instanceof VStream.Step.Skip<?>);
                    if (firstStep instanceof VStream.Step.Fail<?> failed) {
                      throw asPullFailure(failed);
                    }

                    String firstEvent =
                        views && firstStep instanceof VStream.Step.Emit<?> emit
                            ? eventFor(emit.value(), data)
                            : null;
                    pulls.requireRunning();

                    // Claim the response, unless the request ended during the first pull.
                    owned = responseOwned.compareAndSet(false, true);
                    if (!owned || pulls.stopped()) {
                      reportStopped(owned, 0, null);
                      return;
                    }

                    response.setStatus(successStatus);
                    response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    response.setHeader("Cache-Control", "no-cache");
                    PrintWriter writer = response.getWriter();
                    response.flushBuffer();
                    committed = true;
                    output = new SseWriter(writer, pulls, elementCount);

                    boolean completed =
                        pullAndWrite(firstStep, firstEvent, data, unread, output, pulls);

                    if (!completed) {
                      afterWriter(output, () -> reportStopped(true, elementCount.get(), null));
                      return;
                    }
                    if (!output.finish(
                        "event: complete\ndata: {\"done\":true}\n\n",
                        () -> recordSuccess(elementCount.get()))) {
                      afterWriter(output, () -> reportStopped(true, elementCount.get(), null));
                      return;
                    }

                    outcomeRecorded = true;
                    deferredResult.setResult(null);
                  } catch (ClientDisconnectedException e) {
                    log.debug("SSE client disconnected after {} elements", elementCount.get());
                    afterWriter(
                        output, () -> recordAborted("ClientDisconnected", elementCount.get()));
                    settle(() -> deferredResult.setResult(null));
                  } catch (Throwable e) {
                    if (outcomeRecorded) {
                      // The stream succeeded and was answered: only ending its request failed
                      log.warn("A VStreamPath completed, but its request could not be ended", e);
                      return;
                    }
                    if (output != null && output.disconnected()) {
                      log.debug("SSE client disconnected after {} elements", elementCount.get());
                      afterWriter(
                          output, () -> recordAborted("ClientDisconnected", elementCount.get()));
                      settle(() -> deferredResult.setResult(null));
                      return;
                    }
                    if (output != null && output.failure() != null) {
                      Throwable writerFailure = output.failure();
                      log.error("SSE writer failed", writerFailure);
                      output.abort();
                      afterWriter(
                          output,
                          () -> {
                            recordError(
                                OutcomeRecorder.errorType(writerFailure), elementCount.get());
                            settle(() -> deferredResult.setResult(null));
                          });
                      return;
                    }
                    // Read before the claim: a timeout that comes after it leaves the answer to the
                    // failure
                    boolean over = pulls.stopped();
                    boolean ours = owned || responseOwned.compareAndSet(false, true);
                    if (over || !ours) {
                      afterWriter(output, () -> reportStopped(ours, elementCount.get(), e));
                      return;
                    }
                    // An Error too: nothing else settles the request
                    try {
                      if (pulls.shuttingDown()) {
                        // Told why, so the client does not take its stream for one that completed
                        if (!committed) {
                          if (views) {
                            emptyEventStream(response);
                          } else {
                            writeUnavailable(response);
                          }
                        } else if (output == null || !output.finish(SHUTDOWN_EVENT)) {
                          afterWriter(output, () -> reportStopped(true, elementCount.get(), e));
                          return;
                        }
                        log.debug(
                            "VStreamPath stream ended after {} elements, as the application is"
                                + " shutting down",
                            elementCount.get(),
                            e);
                        warnOfFailedCleanup(e);
                        recordAborted("ApplicationShutdown", elementCount.get());
                        // Closed first: the shutdown waits only until the request is settled, then
                        // closes the beans that a finaliser may use
                        closeRest(unread);
                        settle(() -> deferredResult.setResult(null));
                      } else if (committed) {
                        // Mid-stream failure on an already-open SSE stream → error event. The
                        // status has already been sent, so the failure stays at ERROR with its
                        // stack trace.
                        log.error("VStreamPath streaming failed", e);
                        if (output == null || !output.finish(errorEvent(e))) {
                          afterWriter(output, () -> reportStopped(true, elementCount.get(), e));
                          return;
                        }
                        recordError(OutcomeRecorder.errorType(e), elementCount.get());
                        outcomeRecorded = true;
                        deferredResult.setResult(null);
                      } else if (views) {
                        recordError(OutcomeRecorder.errorType(e), elementCount.get());
                        outcomeRecorded = true;
                        deferredResult.setErrorResult(e);
                      } else {
                        // First-pull failure on an uncommitted response we own → failure status.
                        // Settle normally so Spring's async error dispatch does not reset the body.
                        recordError(OutcomeRecorder.errorType(e), elementCount.get());
                        outcomeRecorded = true;
                        int status =
                            FailureLog.failed(
                                log, "VStreamPath streaming failed", declaringOf(e), failureStatus);
                        writeFailureResponse(response, e, status);
                        deferredResult.setResult(null);
                      }
                    } catch (ClientDisconnectedException disconnected) {
                      afterWriter(
                          output, () -> recordAborted("ClientDisconnected", elementCount.get()));
                      settle(() -> deferredResult.setResult(null));
                    } catch (Throwable writeError) {
                      log.error("Failed to write error response", writeError);
                      if (output != null) {
                        output.abort();
                      }
                      boolean unrecorded = !outcomeRecorded;
                      afterWriter(
                          output,
                          () -> {
                            if (unrecorded) {
                              recordError(OutcomeRecorder.errorType(e), elementCount.get());
                            }
                            settle(() -> deferredResult.setErrorResult(e));
                          });
                    }
                  } finally {
                    openStreams.remove(pulls);
                    if (output != null) {
                      output.abort();
                    }
                    closeRest(unread);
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

    // Spring dispatches a settled request again, with this container. Marked handled, it takes the
    // null result as a response already written, and looks for no view to render. The mark comes
    // before async processing starts, which is what hands the container to that dispatch
    mavContainer.setRequestHandled(true);

    // Enter async mode BEFORE spawning the producer, so the container is async by the time the
    // producer can touch or commit the response (avoids a commit-before-startAsync race).
    WebAsyncUtils.getAsyncManager(webRequest)
        .startDeferredResultProcessing(deferredResult, mavContainer);

    openStreams.add(pulls);
    if (shuttingDown) {
      pulls.shutDown();
    }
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
      @Nullable String firstEvent,
      Function<Object, String> data,
      AtomicReference<VStream<?>> unread,
      SseWriter output,
      Pulls pulls) {
    VStream.Step<?> step = firstStep;
    while (true) {
      if (pulls.stopped()) {
        output.checkFailure();
        return false;
      }
      // A source may take the interrupt as its end, so check after the pull too.
      pulls.requireRunning();
      switch (step) {
        case VStream.Step.Emit<?> emit -> {
          // Serialisation stays on the stream's thread, with the request's context bound.
          String frame = firstEvent != null ? firstEvent : eventFor(emit.value(), data);
          firstEvent = null;
          if (!output.send(frame, false)) {
            return false;
          }
        }
        case VStream.Step.Skip<?> _ -> {}
        case VStream.Step.Fail<?> failed -> throw asPullFailure(failed);
        case VStream.Step.Done<?> _ -> {
          return true;
        }
      }
      if (pulls.stopped()) {
        output.checkFailure();
        return false;
      }
      step = pulls.next(unread.get());
      unread.set(rest(step));
    }
  }

  /**
   * Writes complete, serialised frames in order. Only this thread touches the response after the
   * headers have been sent. Queue operations hold the signal lock briefly; no socket I/O runs under
   * it. A stopped request wakes both sides, including a producer waiting for space.
   */
  private static final class SseWriter {
    private static final int CAPACITY = 32;

    private record Frame(String text, boolean terminal, @Nullable Runnable beforeWrite) {}

    private final PrintWriter writer;
    private final Pulls pulls;
    private final AtomicLong elements;
    private final ArrayDeque<Frame> queue = new ArrayDeque<>();
    private volatile boolean aborted;
    private boolean finished;
    private @Nullable Runnable whenFinished;
    private volatile boolean disconnected;
    private volatile boolean successRecorded;
    private volatile @Nullable Throwable failure;

    SseWriter(PrintWriter writer, Pulls pulls, AtomicLong elements) {
      this.writer = writer;
      this.pulls = pulls;
      this.elements = elements;
      Thread.ofVirtual()
          .name("hkj-vstream-writer")
          .inheritInheritableThreadLocals(false)
          .start(this::write);
    }

    boolean disconnected() {
      return disconnected;
    }

    @Nullable Throwable failure() {
      return failure;
    }

    void checkFailure() {
      if (disconnected) {
        throw new ClientDisconnectedException();
      }
      Throwable cause = failure;
      if (cause != null) {
        throw new IllegalStateException("SSE writer failed", cause);
      }
    }

    boolean send(String text, boolean terminal) {
      synchronized (pulls.signal) {
        awaitUntil(() -> queue.size() < CAPACITY || pulls.stopped() || aborted);
        if (pulls.stopped() || aborted) {
          checkFailure();
          return false;
        }
        queue.addLast(new Frame(text, terminal, null));
        pulls.signal.notifyAll();
        return true;
      }
    }

    boolean finish(String terminal) {
      return finish(terminal, null);
    }

    boolean finish(String terminal, @Nullable Runnable beforeWrite) {
      synchronized (pulls.signal) {
        awaitUntil(() -> queue.size() < CAPACITY || pulls.stopped() || aborted);
        if (pulls.stopped() || aborted) {
          checkFailure();
          return false;
        }
        queue.addLast(new Frame(terminal, true, beforeWrite));
        pulls.signal.notifyAll();
      }
      synchronized (pulls.signal) {
        awaitUntil(() -> finished || pulls.stopped() || aborted);
        checkFailure();
        return successRecorded || (finished && !pulls.stopped() && !aborted);
      }
    }

    // Reporting waits for an in-flight flush, without delaying closure of the stream.
    void after(Runnable action) {
      synchronized (pulls.signal) {
        if (!finished) {
          whenFinished = action;
          return;
        }
      }
      action.run();
    }

    void abort() {
      synchronized (pulls.signal) {
        aborted = true;
        queue.clear();
        pulls.signal.notifyAll();
      }
    }

    private void awaitUntil(BooleanSupplier ready) {
      // A pull may leave the stream's thread interrupted. Stop wakes the queue, so wait
      // uninterruptibly and restore the status afterwards. An interrupt can land with the signal,
      // so look at the condition again before each wait.
      boolean interrupted = false;
      try {
        while (!ready.getAsBoolean()) {
          try {
            pulls.signal.wait();
          } catch (InterruptedException e) {
            interrupted = true;
          }
        }
      } finally {
        if (interrupted) {
          Thread.currentThread().interrupt();
        }
      }
    }

    private void write() {
      long pending = 0;
      try {
        while (true) {
          Frame frame;
          synchronized (pulls.signal) {
            awaitUntil(() -> !queue.isEmpty() || pulls.stopped() || aborted);
            if (pulls.stopped() || aborted) {
              return;
            }
            frame = queue.removeFirst();
            pulls.signal.notifyAll();
          }
          if (pulls.stopped() || aborted) {
            return;
          }
          if (frame.beforeWrite() != null) {
            // Count all preceding events before recording success, and record success
            // before a client can see the completion event.
            if (pending > 0) {
              if (writer.checkError()) {
                disconnected = true;
                pulls.stop();
                return;
              }
              elements.addAndGet(pending);
              pending = 0;
            }
            // Checked and set together, as finish() reads them: a request that ends meanwhile
            // counts as a success or as an abort, never as both
            synchronized (pulls.signal) {
              if (pulls.stopped() || aborted) {
                return;
              }
              successRecorded = true;
            }
            frame.beforeWrite().run();
          }
          if (pulls.stopped() || aborted) {
            return;
          }
          writer.write(frame.text());
          if (!frame.terminal()) {
            pending++;
          }
          boolean drained;
          synchronized (pulls.signal) {
            drained = queue.isEmpty();
          }
          // A continuously full queue must still detect a broken connection promptly.
          if (frame.terminal() || drained || pending >= CAPACITY) {
            if (pulls.stopped() || aborted) {
              return;
            }
            // PrintWriter swallows I/O exceptions. checkError flushes and detects a disconnect.
            if (writer.checkError()) {
              // Once success has been recorded, the last frame cannot change the outcome.
              if (!successRecorded) {
                disconnected = true;
                pulls.stop();
              }
              return;
            }
            elements.addAndGet(pending);
            pending = 0;
          }
          if (frame.terminal()) {
            return;
          }
        }
      } catch (Throwable e) {
        if (!pulls.stopped() && !successRecorded) {
          failure = e;
          pulls.stop();
        }
      } finally {
        Runnable action;
        synchronized (pulls.signal) {
          finished = true;
          action = whenFinished;
          pulls.signal.notifyAll();
        }
        if (action != null) {
          action.run();
        }
      }
    }
  }

  /**
   * Settles the request of a stream that did not complete. A container that has taken the request
   * over refuses: Tomcat does once a write to a client that has gone has failed, and then ends the
   * request itself. So a refusal is logged at DEBUG, and goes no further.
   */
  private static void settle(Runnable settling) {
    try {
      settling.run();
    } catch (RuntimeException refused) {
      log.debug(
          "A VStreamPath's request was not settled, as its container has taken it over", refused);
    }
  }

  private static void afterWriter(@Nullable SseWriter output, Runnable action) {
    if (output == null) {
      action.run();
    } else {
      output.after(action);
    }
  }

  /**
   * Reports a stream whose request ended first. It writes nothing, as the container may have
   * recycled the response, and settles nothing: a timeout settles the request itself, once its 504
   * is written, and settling it here could dispatch it before then.
   *
   * @param owned whether the stream had claimed the response; if not, a timeout has, and has
   *     recorded its 504
   * @param elements the number of elements written
   * @param failure what stopped the stream, or {@code null} if nothing was thrown
   */
  private void reportStopped(boolean owned, long elements, @Nullable Throwable failure) {
    log.debug(
        "VStreamPath stream stopped after {} elements, as its request is over", elements, failure);
    warnOfFailedCleanup(failure);
    if (owned) {
      recordAborted("StreamAborted", elements);
    }
  }

  /**
   * Logs what failed as an interrupted pull closed its own source, which nothing else reports: it
   * is suppressed on the pull's failure, or on one that a wrapper carries.
   */
  private static void warnOfFailedCleanup(@Nullable Throwable failure) {
    Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>(2));
    Throwable thrown = failure;
    while (thrown != null && seen.add(thrown)) {
      for (Throwable suppressed : thrown.getSuppressed()) {
        log.warn("Cleanup failed as the VStreamPath stream was stopped", suppressed);
      }
      thrown = thrown instanceof VTaskExecutionException ? thrown.getCause() : null;
    }
  }

  private void recordSuccess(long elements) {
    outcomes.recording(
        metrics -> {
          metrics.recordVStreamSuccess();
          metrics.recordVStreamElements(elements);
        });
  }

  private void recordAborted(String errorType, long elements) {
    outcomes.recording(
        metrics -> {
          metrics.recordVStreamAborted(errorType);
          metrics.recordVStreamElements(elements);
        });
  }

  private void recordError(String errorType, long elements) {
    outcomes.recording(
        metrics -> {
          metrics.recordVStreamError(errorType);
          metrics.recordVStreamElements(elements);
        });
  }

  /** Each line of the payload is a separate SSE data field. */
  private static String eventFor(Object element, Function<Object, String> render) {
    String fields = "data:";
    Object data = element;
    if (element instanceof ServerSentEvent<?> event) {
      fields = event.format();
      data = event.data();
      if (data == null) {
        return fields + "\n";
      }
    }
    return fields + " " + LINE_END.matcher(render.apply(data)).replaceAll("\ndata: ") + "\n\n";
  }

  private String json(Object value) {
    try {
      return eventWriter.writeValueAsString(value);
    } catch (Exception e) {
      throw new RuntimeException("Failed to serialise stream element", e);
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
    // Not reset(), which would also drop the headers and cookies already set, such as CORS's
    response.resetBuffer();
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

  private String errorEvent(Throwable e) {
    try {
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
      return "event: error\ndata: " + json + "\n\n";
    } catch (Exception writeError) {
      throw new RuntimeException("Failed to serialise error event", writeError);
    }
  }

  /** Closes what is left of the stream, once, so that its finalisers run. */
  private static void closeRest(AtomicReference<VStream<?>> unread) {
    if (unread.getAndSet(VStream.empty()).close().runSafe()
        instanceof Try.Failure<Unit>(Throwable cause)) {
      // The response is already written, so there is no one else to tell
      log.warn("Failed to close the streamed VStream", cause);
    }
  }

  /** An empty event stream lets the browser reconnect rather than swapping in an error page. */
  private static void emptyEventStream(HttpServletResponse response) throws IOException {
    response.setStatus(HttpStatus.OK.value());
    response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
    response.setCharacterEncoding("UTF-8");
    response.setHeader("Cache-Control", "no-cache");
    response.flushBuffer();
  }

  /** Answers a stream that the shutdown ended before its response started. */
  private void writeUnavailable(HttpServletResponse response) throws IOException {
    response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    JsonResponses.setJsonContentType(response);
    objectWriter.writeValue(response.getWriter(), Map.of("success", false, "error", SHUTTING_DOWN));
  }

  /**
   * The stream's pulls, which stop once the request is over or the application shuts down.
   *
   * <p>A pull waits as long as its source does, so one waiting for an element that never comes
   * would keep the stream open for good. Stopping interrupts it, and that interrupt stays in the
   * pull: it is sent once, only while a pull runs, and a pull that ends after the stop clears it.
   * So it reaches neither a write, where it would close the connection, nor the handler's closing
   * of the stream. A finaliser that a pull is already running does see it.
   */
  private static final class Pulls {
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final Object signal = new Object();
    private final AtomicBoolean interrupted = new AtomicBoolean(false);
    private volatile boolean shuttingDown;
    private @Nullable Thread pulling;

    /**
     * Interrupts the pull in progress, if there is one, and lets no other start.
     *
     * <p>A thread of its own sends the interrupt, as that can block: it closes a channel the pull
     * is blocked in, which may wait for that I/O. The request's answer does not wait for it.
     */
    void stop() {
      if (stopped.compareAndSet(false, true)) {
        synchronized (signal) {
          signal.notifyAll();
        }
        interruptOnce();
      }
    }

    /** Stops the pulls as {@link #stop()} does, while the request goes on: the client is told. */
    void shutDown() {
      shuttingDown = true;
      interruptOnce();
    }

    private void interruptOnce() {
      // A second interrupt could cut short the cleanup that the first one led to
      if (interrupted.compareAndSet(false, true)) {
        Thread.ofVirtual()
            .name("hkj-vstream-interrupt")
            .inheritInheritableThreadLocals(false)
            .start(this::interrupt);
      }
    }

    /** Whether the request is over, so nothing more may be written. */
    boolean stopped() {
      return stopped.get();
    }

    boolean shuttingDown() {
      return shuttingDown;
    }

    /**
     * Lets the stream go on only while the application does.
     *
     * @throws CancellationException if the application is shutting down
     */
    void requireRunning() {
      if (shuttingDown) {
        throw new CancellationException(SHUTTING_DOWN);
      }
    }

    /**
     * Pulls the stream's next step.
     *
     * @throws CancellationException if the pulls have stopped
     */
    VStream.Step<?> next(VStream<?> stream) {
      started();
      try {
        return stream.pull().run();
      } finally {
        ended();
      }
    }

    private synchronized void started() {
      if (stopped()) {
        throw new CancellationException("The request ended before the stream's next pull");
      }
      requireRunning();
      pulling = Thread.currentThread();
    }

    private synchronized void interrupt() {
      if (pulling != null) {
        pulling.interrupt();
      }
    }

    private synchronized void ended() {
      pulling = null;
      if (interrupted.get()) {
        Thread.interrupted();
      }
    }
  }

  /** Raised internally when {@link PrintWriter#checkError()} reports a broken connection. */
  private static final class ClientDisconnectedException extends RuntimeException {
    ClientDisconnectedException() {
      super("SSE client disconnected", null, false, false);
    }
  }
}
