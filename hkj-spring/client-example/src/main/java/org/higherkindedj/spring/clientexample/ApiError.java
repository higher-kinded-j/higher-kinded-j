// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.spring.client.ClientErrorResponse;
import org.higherkindedj.spring.client.OnUndecodable;
import org.jspecify.annotations.Nullable;

/**
 * The typed error carried back across the HTTP boundary by {@link UserClientApi}.
 *
 * <p>The remote service returns a failure as {@code {"success":false,"error":<error>}}; the default
 * decoder binds the {@code error} node to this type. The server's {@code UserNotFoundError} carries
 * the missing id, so {@code userId} is populated on a 404; {@code message} is filled when the
 * service includes one. A concrete error type binds with Jackson directly. A sealed {@code
 * DomainError} hierarchy would instead need {@code @JsonTypeInfo}/{@code @JsonSubTypes}, or an
 * {@code @ErrorStatus} on each variant, so the decoder could reconstruct the exact subtype.
 *
 * <p>{@link #unread} says what a refusal becomes that carries no such body, as the empty 401 a
 * security filter sends does.
 *
 * @param userId the id that could not be found (present on a not-found error)
 * @param message a human-readable message, when the service supplies one
 */
public record ApiError(@Nullable String userId, @Nullable String message) {

  /**
   * The error for a response whose body the decoder cannot read. A 4xx refuses the request, so it
   * becomes a {@code Left}. Anything else, such as a load balancer's 502 page, is an outage: it
   * throws, so that a circuit breaker counts it.
   *
   * @param response the response that could not be decoded
   * @return the error for a 4xx, or {@code Nothing} to throw
   */
  @OnUndecodable
  static Maybe<ApiError> unread(ClientErrorResponse response) {
    return response.status().is4xxClientError()
        ? Maybe.just(new ApiError(null, "refused with status " + response.statusValue()))
        : Maybe.nothing();
  }
}
