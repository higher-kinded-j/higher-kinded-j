// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.maybe.Maybe;

/**
 * Client-side inverse of the server's error-response encoding (a status code plus the {@code
 * {"success":false,"error":…}} body): maps a failed HTTP response back into a typed error {@code
 * E}. A status named by {@link OnStatus} or {@code hkj.client.status-error-mappings} decodes into
 * the error type it names, and any other status into the method's declared error type. Where that
 * type is sealed and Jackson cannot read it itself, a status that exactly one variant declares with
 * {@code @ErrorStatus} decodes into that variant, as {@link JsonResponseErrorDecoderFactory} says.
 *
 * <p>Where the server turns a typed error into a status code plus that body, a decoder turns the
 * response back into the error so the typed error channel is preserved across services. Decoders
 * are pluggable as a Spring bean (or built per-call via {@link ResponseErrorDecoderFactory});
 * {@link JsonResponseErrorDecoder} is the default, decoding the {@code error} node of the envelope
 * into the declared error type.
 *
 * @param <E> the typed error this decoder produces
 */
@FunctionalInterface
public interface ResponseErrorDecoder<E> {

  /**
   * Decodes a failed HTTP response into a typed error.
   *
   * @param response the status, body and headers of the failed response
   * @return the decoded typed error (never {@code null})
   */
  E decode(ClientErrorResponse response);

  /**
   * This decoder, with a fallback for a response it cannot decode. Where {@link #decode} throws a
   * {@link ResponseErrorDecodeException}, the fallback is given the response: a {@code Just} is the
   * typed error, and a {@code Nothing} throws that same exception. Any other exception is thrown as
   * it is. Where the fallback itself throws, or returns null, what it throws carries the decoder's
   * exception as a suppressed one, so the response is not lost.
   *
   * <pre>{@code
   * ResponseErrorDecoder<AppError> decoder =
   *     factory.create(AppError.class)
   *         .onUndecodable(
   *             response ->
   *                 response.status().is4xxClientError()
   *                     ? Maybe.just(new AppError.Unread(response.statusValue()))
   *                     : Maybe.nothing());
   * }</pre>
   *
   * <p>A {@code CircuitBreaker} counts a {@code Left} as a success, so return {@code Nothing} for a
   * response that stands for an outage. A generated client applies the method its error type marks
   * {@link OnUndecodable} this way.
   *
   * @param fallback the typed error for a response this decoder cannot decode, or {@code Nothing}
   *     to throw; must not be null or return null
   * @return a decoder that asks {@code fallback} where this one cannot decode
   * @throws NullPointerException if fallback is null
   */
  default ResponseErrorDecoder<E> onUndecodable(
      Function<? super ClientErrorResponse, ? extends Maybe<? extends E>> fallback) {
    Objects.requireNonNull(fallback, "fallback must not be null");
    return onUndecodable((response, undecodable) -> fallback.apply(response));
  }

  /**
   * This decoder, with a fallback that is also given the exception the decoder threw, as {@link
   * #onUndecodable(Function)} is not. Its cause says why the body did not decode, so a fallback can
   * log it, or keep its message in the error it returns:
   *
   * <pre>{@code
   * ResponseErrorDecoder<AppError> decoder =
   *     factory.create(AppError.class)
   *         .onUndecodable(
   *             (response, undecodable) -> {
   *               log.debug("undecodable {} response", response.statusValue(), undecodable);
   *               return Maybe.just(new AppError.Unread(response.statusValue()));
   *             });
   * }</pre>
   *
   * @param fallback the typed error for a response this decoder cannot decode, or {@code Nothing}
   *     to throw, given the response and the decoder's exception; must not be null or return null
   * @return a decoder that asks {@code fallback} where this one cannot decode
   * @throws NullPointerException if fallback is null
   */
  default ResponseErrorDecoder<E> onUndecodable(
      BiFunction<
              ? super ClientErrorResponse,
              ? super ResponseErrorDecodeException,
              ? extends Maybe<? extends E>>
          fallback) {
    Objects.requireNonNull(fallback, "fallback must not be null");
    return response -> {
      try {
        return decode(response);
      } catch (ResponseErrorDecodeException undecodable) {
        Maybe<? extends E> error;
        try {
          error =
              Objects.requireNonNull(
                  fallback.apply(response, undecodable),
                  "the onUndecodable fallback must not return null");
        } catch (Throwable failure) {
          if (failure != undecodable) {
            failure.addSuppressed(undecodable);
          }
          throw failure;
        }
        if (error.isNothing()) {
          throw undecodable;
        }
        return error.get();
      }
    };
  }
}
