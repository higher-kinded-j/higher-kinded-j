// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.NullMarked;

/**
 * Strategy for resolving the HTTP status code of an {@code EitherPath} or {@code EitherOrBothPath}
 * {@code Left} that nothing more specific has placed.
 *
 * <p>The status of a {@code Left} is resolved in this order, and the first answer wins:
 *
 * <ol>
 *   <li>The value's own {@link HttpStatusCarrier#httpStatus()}.
 *   <li>{@link ErrorStatus @ErrorStatus} on the value's class or a supertype.
 *   <li>For a collection {@code Left}, the status every element declares by the two rules above,
 *       when they all declare the same one.
 *   <li>The {@link ErrorStatusResolver} beans, in {@code @Order}.
 *   <li>This strategy. The auto-configured {@link DefaultErrorStatusCodeStrategy} consults the
 *       {@code hkj.web.error-status-mappings} table, then the class-name heuristic in {@link
 *       ErrorStatusCodeMapper}, then the configured default status.
 * </ol>
 *
 * <p>To change one answer, declare an {@link ErrorStatusResolver} bean rather than a strategy: a
 * resolver says only what it knows and leaves the rest of the resolution as it is. Declare a bean
 * of this type only to replace the table-and-heuristic resolution as a whole; the default backs off
 * when one exists. A status the value declares for itself, through {@link HttpStatusCarrier} or
 * {@link ErrorStatus @ErrorStatus}, is final and never reaches a strategy.
 *
 * <p>A handler invokes the strategy at most once per error response, on the request thread, and
 * only when no earlier rule answers. Implementations should therefore be thread-safe and
 * side-effect-free.
 *
 * <p>An answer must be a three-digit code from 100 to 999. Any other value fails the response, and
 * the {@link IllegalStateException} names the error type, as for a resolver's answer. A status a
 * deployment configures is refused earlier, when the application starts, so a typo in the {@code
 * hkj.web.error-status-mappings} table or in a handler's configured status stops it then.
 *
 * @see ErrorStatusResolver
 * @see HttpStatusCarrier
 * @see ErrorStatus
 */
@NullMarked
@FunctionalInterface
public interface ErrorStatusCodeStrategy {

  /**
   * Resolves the HTTP status code for an error value.
   *
   * @param error the error object emitted by the handler (never {@code null})
   * @param defaultStatus the configured default status to fall back to
   * @return the HTTP status code to write on the response, from 100 to 999
   */
  int statusCodeFor(Object error, int defaultStatus);

  /**
   * Answers, from an error type alone, the status this strategy gives every value of it, for a tool
   * that describes the API before any request, such as the {@code hkj-spring-boot-openapi} module.
   *
   * <p>A strategy is a function of the value, so by default it cannot say: the answer is {@link
   * ErrorTypeStatus.ByValue}, and such a tool reports the status as chosen at runtime. {@link
   * DefaultErrorStatusCodeStrategy} answers exactly for a final type. Override this method in a
   * custom strategy that can answer for a type, and give the answer {@link #statusCodeFor} would
   * give for every value of it. Never answer {@code null}.
   *
   * @param type the error type
   * @param defaultStatus the configured default status to fall back to
   * @return the status every value of {@code type} is written with, or {@link
   *     ErrorTypeStatus.ByValue} when it depends on the value
   */
  default ErrorTypeStatus statusCodeForType(Class<?> type, int defaultStatus) {
    return ErrorTypeStatus.byValue("the ErrorStatusCodeStrategy");
  }
}
