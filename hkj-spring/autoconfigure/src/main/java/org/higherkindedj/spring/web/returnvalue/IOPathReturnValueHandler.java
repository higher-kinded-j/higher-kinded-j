// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Return value handler that converts {@link IOPath} return values from controller methods into
 * appropriate HTTP responses.
 *
 * <p>This handler is part of the Effect Path API integration for Spring Boot. It handles deferred
 * side-effecting computations, executing them at the framework edge (when the response is being
 * written).
 *
 * <p>Key characteristics:
 *
 * <ul>
 *   <li>Lazy evaluation: IO is not executed until this handler processes it
 *   <li>Resource management: Use {@code ensuring()} for cleanup guarantees
 *   <li>Exception handling: Failures are caught and converted to HTTP 500
 * </ul>
 *
 * <p>Conversion rules:
 *
 * <ul>
 *   <li>Successful execution → HTTP 200 OK with result as JSON body
 *   <li>Failed execution → HTTP 500 Internal Server Error (configurable)
 * </ul>
 *
 * <p>A failure that declares its own status, by implementing {@link HttpStatusCarrier} or through
 * {@link ErrorStatus @ErrorStatus} on its type, is written with that status instead of the
 * configured one.
 *
 * <p>Example usage:
 *
 * <pre>{@code
 * @GetMapping("/report")
 * public IOPath<Report> generateReport() {
 *     return Path.io(() -> reportService.generate())
 *         .peek(r -> log.info("Generated report: {}", r.id()))
 *         .ensuring(() -> cleanupTempFiles());
 * }
 * }</pre>
 *
 * @see IOPath
 */
public class IOPathReturnValueHandler implements BodyWritingHandler {

  private static final Logger log = LoggerFactory.getLogger(IOPathReturnValueHandler.class);

  private final ObjectWriter objectWriter;
  private final int failureStatus;
  private final boolean includeExceptionDetails;

  /**
   * Creates a new IOPathReturnValueHandler with the specified settings.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param failureStatus the HTTP status code for execution failures (default 500)
   * @param includeExceptionDetails whether to include exception details in error responses
   */
  public IOPathReturnValueHandler(
      JsonMapper jsonMapper, int failureStatus, boolean includeExceptionDetails) {
    this.objectWriter = jsonMapper.writer();
    this.failureStatus = failureStatus;
    this.includeExceptionDetails = includeExceptionDetails;
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    return IOPath.class.isAssignableFrom(returnType.getParameterType());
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
  public void handleReturnValue(
      @Nullable Object returnValue,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest) {

    mavContainer.setRequestHandled(true);
    HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);

    if (response == null || !(returnValue instanceof IOPath<?> ioPath)) {
      return;
    }

    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(returnType, HttpStatus.OK.value());

    // Execute the deferred IO at the edge. An IO written by hand that returns null fails here too,
    // since an IOPath always gives a value.
    Object value;
    try {
      value = ioPath.unsafeRun();
    } catch (Exception e) {
      int status =
          FailureLog.failed(log, "IOPath execution failed in controller method", e, failureStatus);
      writeFailureResponse(e, response, status);
      return;
    }
    writeSuccessResponse(value, response, successStatus);
  }

  /**
   * Writes a failure response to the HTTP response.
   *
   * @param throwable the exception that occurred during IO execution
   * @param response the HTTP response
   * @param status the HTTP status code the failure was logged and is written with
   */
  private void writeFailureResponse(Throwable throwable, HttpServletResponse response, int status) {
    try {
      response.setStatus(status);
      ErrorResponseHeaders.applyTo(throwable, response);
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
                    throwable.getClass().getSimpleName(),
                    "message",
                    throwable.getMessage() != null ? throwable.getMessage() : "No message"));
      } else {
        errorBody = Map.of("success", false, "error", "An error occurred during execution");
      }

      objectWriter.writeValue(response.getWriter(), errorBody);
    } catch (Exception e) {
      throw new RuntimeException(FailureLog.WRITE_FAILED, e);
    }
  }

  /**
   * Writes a success response to the HTTP response.
   *
   * @param value the result of successful IO execution
   * @param response the HTTP response
   * @param status the HTTP status code to set
   */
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
