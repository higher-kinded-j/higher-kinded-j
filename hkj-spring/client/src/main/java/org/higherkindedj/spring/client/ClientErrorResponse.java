// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.Optional;
import org.higherkindedj.hkt.trymonad.Try;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;

/**
 * The raw HTTP failure handed to a {@link ResponseErrorDecoder}.
 *
 * <p>Carries everything a decoder needs to reconstruct a typed error: the status code, the
 * (possibly absent) response body, and the response headers — the headers allow, for example,
 * reading a {@code Retry-After} value emitted by an {@code HttpHeaderCarrier} error on the server.
 *
 * @param status the HTTP status code of the failed response (never {@code null})
 * @param body the response body as a string, or {@code null} when absent
 * @param headers the response headers, or {@code null} when unavailable
 */
public record ClientErrorResponse(
    HttpStatusCode status, @Nullable String body, @Nullable HttpHeaders headers) {

  /**
   * The id under which {@link JsonResponseErrorDecoder} offers the response's status code to the
   * error type it binds. The JSON body rarely says which status it came with; a record component
   * that asks for it by this id is given it:
   *
   * <pre>{@code
   * record NotFound(@JacksonInject(ClientErrorResponse.STATUS) int status, String message) {}
   * }</pre>
   *
   * <p>The component is an {@code int}, an {@code Integer}, a {@code long} or an {@link
   * HttpStatusCode}. An {@code HttpStatus} is given only a status that enum names, and any other
   * fails the decode, as a component of another type does.
   *
   * <p>The response's status is used even where the body has a number under the component's name.
   * Jackson still reads that property, so one that is not a number, as in {@code
   * {"status":"error"}}, fails the decode. Add {@code useInput = OptBoolean.FALSE} so that Jackson
   * does not read it.
   *
   * <p>Only that decoder offers it. A mapper that binds the record anywhere else, as a test or a
   * cache does, fails for want of the value. Add {@code optional = OptBoolean.TRUE}, and such a
   * mapper reads the status from the JSON, as the record wrote it there; type the component {@code
   * Integer}, which is null where the JSON has none. Or give that mapper a value for the id, with
   * {@code new InjectableValues.Std().addValue(ClientErrorResponse.STATUS, 404)}.
   */
  public static final String STATUS = "hkj.client.status";

  /**
   * The id under which {@link JsonResponseErrorDecoder} offers the response's {@code Retry-After}
   * to the error type it binds. A record component that asks for it by this id is given the wait
   * the server sent, which a retry of your own around the call can then read:
   *
   * <pre>{@code
   * record Busy(
   *     String message,
   *     @JacksonInject(ClientErrorResponse.RETRY_AFTER) @Nullable Duration retryAfter)
   *     implements RetryAfterHint {
   *   @Override
   *   public Optional<Duration> retryAfterHint() {
   *     return Optional.ofNullable(retryAfter);
   *   }
   * }
   * }</pre>
   *
   * <p>The component is a {@code Duration}, or an {@code Optional<Duration>}. Where the response
   * has no {@code Retry-After}, the first is null and the second is empty. A component of any other
   * type fails the decode of every response, with the header or without it, so that the first test
   * shows the mistake.
   *
   * <p>The wait is what {@link #retryAfter()} gives when the error is decoded, and it stands still
   * from then: a date is resolved once.
   *
   * <p>The header is used even where the body has a property under the component's name. Where
   * there is no header, a {@code Duration} takes that property's value, and an {@code
   * Optional<Duration>} stays empty. Jackson reads the property either way, so one that is not a
   * duration, as in {@code {"retryAfter":"soon"}}, fails the decode. Add {@code useInput =
   * OptBoolean.FALSE} so that Jackson does not read it.
   *
   * <p>Only that decoder offers it, as with {@link #STATUS}, so a mapper that binds the record
   * anywhere else fails for want of it. Add {@code optional = OptBoolean.TRUE} to a {@code
   * Duration}, and such a mapper reads the wait from the JSON, and gives null where the JSON has
   * none.
   */
  public static final String RETRY_AFTER = "hkj.client.retry-after";

  /**
   * Canonical constructor; headers are snapshotted then wrapped read-only so the record is deeply
   * immutable and unaffected by later mutation of the caller's {@link HttpHeaders} instance.
   */
  public ClientErrorResponse {
    Objects.requireNonNull(status, "status");
    // readOnlyHttpHeaders alone only wraps — it still aliases the caller's instance, so a later
    // mutation there would change this record's observed headers (including retryAfter()). Copy
    // first, then wrap the copy.
    headers = headers == null ? null : HttpHeaders.readOnlyHttpHeaders(HttpHeaders.copyOf(headers));
  }

  /**
   * Convenience accessor for the numeric status code.
   *
   * @return the HTTP status code value (e.g. {@code 404})
   */
  public int statusValue() {
    return status.value();
  }

  /**
   * The {@code Retry-After} hint on this response, if present, as a {@link Duration}.
   *
   * <p>Both forms are understood: a delta-seconds value (e.g. {@code "30"}) and an HTTP-date (e.g.
   * {@code "Wed, 21 Oct 2026 07:28:00 GMT"}), the latter resolved against the current time and
   * never negative. The default decoder keeps it on the {@link ResponseErrorDecodeException} it
   * raises for a body it cannot decode, which a {@code RetryPolicy} given {@code
   * delayFrom(RetryAfterHint::read)} reads. An error type asks that decoder for it with {@link
   * #RETRY_AFTER}, and a custom {@link ResponseErrorDecoder} can copy it into the typed error, for
   * a railway-aware {@code withRetry} to read.
   *
   * @return the retry-after duration, or empty when the header is absent or unparseable
   */
  public Optional<Duration> retryAfter() {
    return retryAfterIn(headers);
  }

  /** The {@code Retry-After} in a response's headers, as {@link #retryAfter()} reads it. */
  static Optional<Duration> retryAfterIn(@Nullable HttpHeaders headers) {
    return parseRetryAfter(headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER));
  }

  /** Parses a {@code Retry-After} header value (delta-seconds or HTTP-date) into a duration. */
  static Optional<Duration> parseRetryAfter(@Nullable String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    String trimmed = value.trim();
    // Either parse path can fail on malformed input; a Failure simply means "no usable hint".
    Try<Duration> parsed =
        trimmed.chars().allMatch(Character::isDigit)
            ? Try.of(() -> Duration.ofSeconds(Long.parseLong(trimmed)))
            : Try.of(() -> httpDateToDelay(trimmed));
    return parsed.fold(failure -> Optional.empty(), Optional::of);
  }

  /** Resolves an HTTP-date {@code Retry-After} against the current time, never negative. */
  private static Duration httpDateToDelay(String httpDate) {
    ZonedDateTime when = ZonedDateTime.parse(httpDate, DateTimeFormatter.RFC_1123_DATE_TIME);
    Duration delta = Duration.between(Instant.now(), when.toInstant());
    return delta.isNegative() ? Duration.ZERO : delta;
  }
}
