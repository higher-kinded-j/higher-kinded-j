// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Shared response-writing helpers for the Path return value handlers. */
final class JsonResponses {

  private JsonResponses() {}

  /**
   * Sets the JSON content type with an explicit UTF-8 charset. The servlet default response
   * encoding is ISO-8859-1, which would corrupt non-Latin body text.
   *
   * @param response the HTTP response
   */
  static void setJsonContentType(HttpServletResponse response) {
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
  }

  /**
   * Whether the given status forbids a response body per HTTP semantics: {@code 204 No Content},
   * {@code 205 Reset Content}, and {@code 304 Not Modified}. Every response writer, success or
   * error, skips serialisation for these, so an error that declares one is written with its status
   * and headers and no body.
   *
   * <p>{@code HkjOperationCustomizer} in hkj-spring-boot-openapi applies the same rule to the
   * document; change both together.
   *
   * @param status the HTTP status code
   * @return {@code true} when the status must not carry a body
   */
  static boolean isBodilessStatus(int status) {
    return status == HttpStatus.NO_CONTENT.value()
        || status == HttpStatus.RESET_CONTENT.value()
        || status == HttpStatus.NOT_MODIFIED.value();
  }

  /**
   * Whether a successful response carries a body. A bodiless status never does, and nor does a
   * {@link Unit} value, which is how a handler says it succeeded with nothing to send. The response
   * is then the resolved status with no body, as a {@code void} controller method gives.
   *
   * <p>{@code HkjOperationCustomizer} in hkj-spring-boot-openapi documents no body for a {@code
   * Unit} success by the same rule; change both together.
   *
   * @param status the HTTP status code
   * @param value the success value
   * @return {@code true} when the value should be written as the JSON body
   */
  static boolean hasSuccessBody(int status, Object value) {
    return !isBodilessStatus(status) && !(value instanceof Unit);
  }

  /**
   * Unwraps the async wrapper exceptions ({@link CompletionException}, {@link ExecutionException}),
   * however many are nested, and stops at the first other exception, so a domain exception's own
   * cause chain is preserved. A {@code VTask} that joins a failed future fails with two: the one
   * {@code join()} throws, and the one {@code runAsync()} adds.
   *
   * @param throwable the raw failure from an async computation
   * @return the innermost wrapped cause, or the throwable itself
   */
  static Throwable unwrapAsyncException(Throwable throwable) {
    Throwable current = throwable;
    while ((current instanceof CompletionException || current instanceof ExecutionException)
        && current.getCause() instanceof Throwable cause) {
      current = cause;
    }
    return current;
  }

  /**
   * Materialises a one-shot {@link Iterable} error payload into a list so it can be traversed more
   * than once (status resolution, headers, then the JSON body). Re-traversable payloads — {@link
   * Collection}, {@link NonEmptyList}, and arrays — are returned unchanged so their serialised
   * shape is preserved. A one-shot iterable would otherwise be exhausted by the first pass and
   * reach the body writer empty.
   *
   * <p>{@code FailureGroups} in hkj-spring-boot-openapi documents a copied payload by the same
   * rule, and its parity tests hold the two together; change both together.
   *
   * @param errors the error payload (any type)
   * @return a re-traversable equivalent of {@code errors}
   */
  static Object materialiseErrors(Object errors) {
    if (errors instanceof Collection<?>
        || errors instanceof NonEmptyList<?>
        || !(errors instanceof Iterable<?> iterable)) {
      return errors;
    }
    List<Object> list = new ArrayList<>();
    iterable.forEach(list::add);
    return list;
  }

  /**
   * Waits for the completion callback that owns a response to settle its request, on behalf of a
   * timeout that lost the race for it.
   *
   * <p>The wait is as long as the write: a result being serialised, or a body a slow client is
   * still reading. An interrupt ends it, and is kept for the caller.
   *
   * @param completionSettled opened by the completion callback once it has settled the request
   */
  static void awaitSettled(CountDownLatch completionSettled) {
    try {
      completionSettled.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
