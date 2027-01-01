// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.AsyncHandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Return value handler that converts {@link VTaskPath} return values from controller methods into
 * asynchronous HTTP responses executed on virtual threads.
 *
 * <p>This handler brings HKJ's virtual thread concurrency model to Spring MVC controllers.
 * Controllers can return {@code VTaskPath<T>} directly, and the computation is executed
 * asynchronously on a virtual thread using Spring's {@link DeferredResult} mechanism.
 *
 * <p>Key advantages over {@link CompletableFuturePathReturnValueHandler}:
 *
 * <ul>
 *   <li>Virtual threads: No thread pool sizing or tuning needed — scales to millions of concurrent
 *       tasks
 *   <li>Lazy execution: The VTask is not evaluated until the handler processes it
 *   <li>Composable: Supports map, flatMap, retry, circuit breaker, bulkhead, timeout
 *   <li>Structured concurrency: Works with {@link org.higherkindedj.hkt.vtask.Scope} for fan-out
 *       patterns
 * </ul>
 *
 * <p>Conversion rules:
 *
 * <ul>
 *   <li>Successful execution → HTTP 200 OK with result as JSON body
 *   <li>Failed execution → HTTP 500 Internal Server Error (configurable)
 *   <li>Timeout → HTTP 504 Gateway Timeout, unless the response is already being written, which is
 *       then written in full
 *   <li>A registered thread-local that cannot be set, or put back, on the path's thread → the
 *       failure, written as any failure is
 * </ul>
 *
 * <p>The path reads each {@link ScopedValue} key registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#register} as the request's thread has it
 * bound, such as the {@code RequestContext} and {@code SecurityContext} keys a servlet filter
 * binds, and holds each {@link ThreadLocal} registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#registerThreadLocal}. So does code that runs
 * while its response is written. Every other key and {@code ThreadLocal} stays on that thread. Work
 * the path puts on a thread of its own, as {@code detachOnCancel} does, sees no key and holds no
 * registered thread-local.
 *
 * <p>A failure that declares its own status, by implementing {@link HttpStatusCarrier} or through
 * {@link ErrorStatus @ErrorStatus} on its type, is written with that status instead of the
 * configured one.
 *
 * <p>Example usage:
 *
 * <pre>{@code
 * @GetMapping("/users/{id}")
 * public VTaskPath<User> getUser(@PathVariable String id) {
 *     return Path.vtask(() -> userRepository.findById(id))
 *         .map(user -> enrichWithProfile(user))
 *         .withRetry(RetryPolicy.exponentialBackoff(3, Duration.ofMillis(100)));
 * }
 *
 * @GetMapping("/dashboard/{userId}")
 * public VTaskPath<Dashboard> getDashboard(@PathVariable String userId) {
 *     return Scope.<Object>allSucceed()
 *         .fork(VTask.of(() -> userService.getProfile(userId)))
 *         .fork(VTask.of(() -> orderService.getRecentOrders(userId)))
 *         .joinAsVTaskPath()
 *         .map(results -> Dashboard.from(results));
 * }
 * }</pre>
 *
 * <p>The task starts at once, and is answered once the request's thread has left {@link
 * RequestThreadFilter}. Without that filter, it may be answered while filters still set headers.
 *
 * @see VTaskPath
 * @see org.higherkindedj.hkt.vtask.VTask
 * @see org.higherkindedj.hkt.vtask.Scope
 */
public class VTaskPathReturnValueHandler
    implements AsyncHandlerMethodReturnValueHandler, BodyWritingHandler {

  private static final Logger log = LoggerFactory.getLogger(VTaskPathReturnValueHandler.class);

  private final ObjectWriter objectWriter;
  private final int failureStatus;
  private final boolean includeExceptionDetails;
  private final long timeoutMillis;
  private final OutcomeRecorder outcomes;

  /**
   * Creates a new VTaskPathReturnValueHandler with the specified settings.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param failureStatus the HTTP status code for failures (default 500)
   * @param includeExceptionDetails whether to include exception details in error responses
   * @param timeoutMillis timeout for VTask operations in milliseconds (0 = no timeout)
   * @param metricsService the metrics service for recording VTask invocations (may be null)
   */
  public VTaskPathReturnValueHandler(
      JsonMapper jsonMapper,
      int failureStatus,
      boolean includeExceptionDetails,
      long timeoutMillis,
      @Nullable HkjMetricsService metricsService) {
    this.objectWriter = jsonMapper.writer();
    this.failureStatus = failureStatus;
    this.includeExceptionDetails = includeExceptionDetails;
    this.timeoutMillis = timeoutMillis;
    this.outcomes = new OutcomeRecorder(log, "a VTaskPath", metricsService);
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    return VTaskPath.class.isAssignableFrom(returnType.getParameterType());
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
    return returnValue instanceof VTaskPath;
  }

  @Override
  public void handleReturnValue(
      @Nullable Object returnValue,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest)
      throws Exception {

    if (!(returnValue instanceof VTaskPath<?> vtaskPath)) {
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

    // Exactly one of the timeout callback and the completion callback writes the response
    ResponseClaim claim = new ResponseClaim();

    long startNanos = System.nanoTime();
    // Each step that runs on a thread of its own takes the request's context here, on the request's
    // thread, before any of them starts: a context that cannot be taken then fails the request
    // before it goes async, rather than leaving it unanswered
    VTask<?> work = RequestKeys.carriedInto(vtaskPath.run());
    // Set as the work starts, before the request goes async, so before either callback that reads
    // it can run
    AtomicReference<@Nullable CompletableFuture<?>> started = new AtomicReference<>();

    // The container calls this on a thread of its own, where a serialiser or the metrics may read a
    // key or a thread-local too, so it runs with the context taken here, on the request's thread
    Runnable timingOut =
        RequestKeys.answering(
            () -> {
              // Waits out a completion that is already answering: the completion settles the
              // request. Whoever holds the claim is the one request handler that records metrics,
              // so a timeout is filed exactly once and as a timeout — not as the
              // CancellationException that cancel() completes the future with.
              if (!claim.byTimeout()) {
                return;
              }
              try {
                try {
                  writeTimeoutResponse(response);
                } catch (Exception e) {
                  log.error("Failed to write timeout response", e);
                }
                outcomes.recording(
                    metrics -> {
                      metrics.recordVTaskError("timeout");
                      metrics.recordVTaskDuration((System.nanoTime() - startNanos) / 1_000_000);
                    });
              } finally {
                // cancel() settles the future so the (now no-op) completion callback fires, and
                // interrupts the task. A task that catches the interrupt and carries on keeps
                // running; the response does not wait for it (see VTask.runAsync).
                Objects.requireNonNull(started.get()).cancel(true);
                // Settle the DeferredResult so Spring does not dispatch an
                // AsyncRequestTimeoutException onto the committed response.
                deferredResult.setResult(null);
              }
            });
    deferredResult.onTimeout(timingOut);

    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(returnType, HttpStatus.OK.value());

    BiConsumer<@Nullable Object, @Nullable Throwable> write =
        (result, throwable) ->
            // Only the writer that holds the claim records the outcome, so each request
            // contributes exactly one correctly-attributed metric. A timeout that already won is
            // recorded by onTimeout above; this callback then no-ops.
            claim.byCompletion(
                () -> {
                  long durationMillis = (System.nanoTime() - startNanos) / 1_000_000;
                  // Before the response, so that a client that has its answer finds it counted
                  outcomes.recording(
                      metrics -> {
                        if (throwable != null) {
                          Throwable cause = JsonResponses.unwrapAsyncException(throwable);
                          metrics.recordVTaskError(OutcomeRecorder.errorType(cause));
                        } else {
                          metrics.recordVTaskSuccess();
                        }
                        metrics.recordVTaskDuration(durationMillis);
                      });
                  try {
                    if (throwable != null) {
                      Throwable cause = JsonResponses.unwrapAsyncException(throwable);
                      int status = FailureLog.failed(log, "VTaskPath failed", cause, failureStatus);
                      writeFailureResponse(cause, response, status);
                    } else {
                      writeSuccessResponse(result, response, successStatus);
                    }
                    deferredResult.setResult(null);
                  } catch (Throwable e) {
                    // An Error too: the future would swallow it, and nothing else settles the
                    // request
                    if (!SecurityRefusal.is(e)) {
                      log.error("Failed to write async response", e);
                    }
                    deferredResult.setErrorResult(e);
                  }
                });
    // The response is written by the thread that settles the future, or by the request's thread as
    // it leaves the filters, whichever is later, and a serialiser or a declared status may read a
    // key or a thread-local. The future has settled by then, so write runs at once, with the
    // request's context, or with its keys alone should a registered thread-local fail to be set.
    Runnable writing =
        RequestKeys.answering(() -> Objects.requireNonNull(started.get()).whenComplete(write));

    CompletableFuture<?> future = work.runAsync();
    started.set(future);

    // Spring dispatches a settled request again, with this container. Marked handled, it takes the
    // null result as a response already written, and looks for no view to render. The mark comes
    // before async processing starts, which is what hands the container to that dispatch
    mavContainer.setRequestHandled(true);

    // Enter async mode BEFORE installing the completion callback: whenComplete runs synchronously
    // when the future is already complete, so an already-settled fast task must not write and
    // settle the response before startDeferredResultProcessing (the commit-before-startAsync race
    // the VStream handler also avoids).
    WebAsyncUtils.getAsyncManager(webRequest)
        .startDeferredResultProcessing(deferredResult, mavContainer);

    // The response is the request's thread's until it has left the filters
    CompletableFuture<?> left = RequestThreadFilter.leftBy(webRequest);
    future.whenComplete((_, _) -> left.whenComplete((_, _) -> writing.run()));
  }

  /**
   * Writes a failure response to the HTTP response.
   *
   * @param cause the failure's cause, as {@link JsonResponses#unwrapAsyncException} gives it
   * @param response the HTTP response
   * @param status the HTTP status code the failure was logged and is written with
   */
  private void writeFailureResponse(Throwable cause, HttpServletResponse response, int status) {
    try {
      response.setStatus(status);
      ErrorResponseHeaders.applyTo(cause, response);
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
                    cause.getClass().getSimpleName(),
                    "message",
                    cause.getMessage() != null ? cause.getMessage() : "No message"));
      } else {
        errorBody =
            Map.of("success", false, "error", "An error occurred during virtual thread execution");
      }

      objectWriter.writeValue(response.getWriter(), errorBody);
    } catch (Exception e) {
      throw new RuntimeException("Failed to write failure response", e);
    }
  }

  private void writeTimeoutResponse(HttpServletResponse response) {
    try {
      response.setStatus(HttpStatus.GATEWAY_TIMEOUT.value());
      JsonResponses.setJsonContentType(response);

      Map<String, Object> body = Map.of("success", false, "error", "VTask request timed out");
      objectWriter.writeValue(response.getWriter(), body);
    } catch (Exception e) {
      throw new RuntimeException("Failed to write timeout response", e);
    }
  }

  private void writeSuccessResponse(
      @Nullable Object value, HttpServletResponse response, int status) {
    try {
      response.setStatus(status);
      if (JsonResponses.hasSuccessBody(status, value)) {
        JsonResponses.setJsonContentType(response);
        objectWriter.writeValue(response.getWriter(), value);
      }
    } catch (Exception e) {
      throw new RuntimeException("Failed to write success response", e);
    }
  }
}
