// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.jspecify.annotations.NullMarked;

/**
 * Mix-in implemented by error values that know their own HTTP status, read off the value each time
 * it is written.
 *
 * <p>Use it when the status depends on the value rather than its type: one variant that answers 403
 * or 409 according to a field, or a rejection that records the status its cause called for. A
 * record whose {@code int httpStatus} component holds the code implements it with no body:
 *
 * <pre>{@code
 * public record Rejected(int httpStatus, String reason) implements AppError, HttpStatusCarrier {}
 * }</pre>
 *
 * <p>The method is named {@code httpStatus()} so that it never clashes with a domain {@code
 * status()}, such as an order's or a payment's.
 *
 * <p>When a status is fixed per type, {@link ErrorStatus @ErrorStatus} on the type says the same
 * thing with no code. A carrier's {@link #httpStatus()} is read first, so it wins over an
 * annotation on the same type.
 *
 * <p>The status is honoured wherever an Effect Path handler writes an error value, the same places
 * that honour {@link HttpHeaderCarrier}: an {@code EitherPath} or {@code EitherOrBothPath} {@code
 * Left}, a {@code ValidationPath} {@code Invalid}, a {@code TryPath}, {@code IOPath}, {@code
 * CompletableFuturePath}, {@code VTaskPath} or {@code FreePath} failure, and a {@code VStreamPath}
 * that fails before its first element. A declared status is final: it is read before any {@link
 * ErrorStatusResolver}, the {@code hkj.web.error-status-mappings} table, the class-name heuristic
 * and the handler's configured status. For a collection payload (an {@code Iterable}, including
 * {@code NonEmptyList}, or an array), the elements' status is used when every element declares the
 * same one.
 *
 * <p>The status must be a three-digit code from 100 to 999. Any other value fails the response it
 * would decide, and the {@link IllegalStateException} names the error type.
 *
 * @see ErrorStatus
 * @see ErrorStatusResolver
 * @see ErrorStatusCodeStrategy
 * @see HttpHeaderCarrier
 */
@NullMarked
public interface HttpStatusCarrier {

  /**
   * Returns the HTTP status code to write for this error.
   *
   * @return the status code, from 100 to 999
   */
  int httpStatus();
}
