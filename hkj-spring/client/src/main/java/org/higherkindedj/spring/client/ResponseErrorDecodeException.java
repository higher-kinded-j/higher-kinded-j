// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatusCode;

/**
 * Thrown by {@link JsonResponseErrorDecoder} when a non-2xx response cannot be decoded into the
 * declared error type — for example an empty body, a body that is not the {@code {"success":false,
 * "error":…}} envelope, or a payload that does not bind to the target type (typically when calling
 * a non-Higher-Kinded-J server).
 *
 * <p>In a generated client, an error type says what such a response becomes instead with a method
 * marked {@link OnUndecodable}. A server whose errors never bind to the caller's type needs a
 * custom {@link ResponseErrorDecoder}, which maps the status code and the body to that type.
 *
 * <p>As a {@link RetryAfterHint}, it carries the response's {@code Retry-After}, so a {@code
 * RetryPolicy} given {@code delayFrom(RetryAfterHint::read)} waits as long as a 429 or 503 from
 * such a server asks, up to the policy's {@code maxDelay}; raise it with {@code withMaxDelay} to
 * allow a longer wait.
 */
public class ResponseErrorDecodeException extends RuntimeException implements RetryAfterHint {

  private static final long serialVersionUID = 1L;

  /** The status of the response that could not be decoded. */
  private final HttpStatusCode status;

  /** The raw response body, or {@code null} when absent. */
  private final @Nullable String responseBody;

  /** The response's {@code Retry-After}, or {@code null} when it gave none. */
  private final @Nullable Duration retryAfter;

  /**
   * Creates a new decode exception that carries no {@code Retry-After}. A custom decoder that has
   * the response keeps its {@code Retry-After} with {@link
   * #ResponseErrorDecodeException(ClientErrorResponse, Throwable)} instead.
   *
   * @param status the status code of the response that could not be decoded
   * @param responseBody the raw response body, or {@code null} when absent
   * @param cause the underlying parsing failure, or {@code null}
   */
  public ResponseErrorDecodeException(
      HttpStatusCode status, @Nullable String responseBody, @Nullable Throwable cause) {
    this(status, responseBody, null, cause);
  }

  /**
   * Creates a new decode exception for the given response, keeping its status, its body and its
   * {@code Retry-After}, if it has one.
   *
   * @param response the response that could not be decoded; must not be null
   * @param cause the underlying parsing failure, or {@code null}
   * @throws NullPointerException if response is null
   */
  public ResponseErrorDecodeException(ClientErrorResponse response, @Nullable Throwable cause) {
    Objects.requireNonNull(response, "response");
    this(response.status(), response.body(), response.retryAfter().orElse(null), cause);
  }

  private ResponseErrorDecodeException(
      HttpStatusCode status,
      @Nullable String responseBody,
      @Nullable Duration retryAfter,
      @Nullable Throwable cause) {
    super("Failed to decode error response (status " + status.value() + ")", cause);
    this.status = status;
    this.responseBody = responseBody;
    this.retryAfter = retryAfter;
  }

  /**
   * The status code of the response that could not be decoded.
   *
   * @return the HTTP status code
   */
  public HttpStatusCode status() {
    return status;
  }

  /**
   * The raw response body that could not be decoded.
   *
   * @return the response body, or {@code null} when absent
   */
  public @Nullable String responseBody() {
    return responseBody;
  }

  /**
   * The response's {@code Retry-After}, read as {@link ClientErrorResponse#retryAfter()} reads it
   * when the response was decoded: an HTTP-date is resolved against the time of decoding.
   *
   * @return the retry-after duration, or empty when the response gave none, or this exception was
   *     created without the response
   */
  @Override
  public Optional<Duration> retryAfterHint() {
    return Optional.ofNullable(retryAfter);
  }
}
