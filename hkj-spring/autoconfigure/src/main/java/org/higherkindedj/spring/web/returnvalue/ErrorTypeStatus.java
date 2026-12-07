// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.Objects;
import java.util.Optional;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.NullMarked;

/**
 * What an error's type, without a value, says about the HTTP status a {@code Left} of that type is
 * written with.
 *
 * <p>The return-value handlers place an error by its value. A tool that describes the API before
 * any request is made, such as the {@code hkj-spring-boot-openapi} module, has only the type. Each
 * built-in rule therefore answers for a type as well as for a value, from the same declarations, so
 * the two answers agree wherever a rule can answer for a type:
 *
 * <ul>
 *   <li>{@link #declaredBy(Class)} reads {@link ErrorStatus @ErrorStatus} and {@link
 *       HttpStatusCarrier}, as the handlers do before anything else.
 *   <li>{@link ErrorStatusResolver#resolveType(Class)} answers for the rules {@link
 *       ErrorStatusResolver#forType(Class, int) forType} builds.
 *   <li>{@link ErrorStatusCodeStrategy#statusCodeForType(Class, int)} answers for the {@code
 *       hkj.web.error-status-mappings} table and the class-name heuristic.
 * </ul>
 *
 * <p>An answer is {@link Fixed} when the values of the type are written with one status, and {@link
 * ByValue} when the status depends on the value, as it does for an {@link HttpStatusCarrier}. A
 * resolver written as a lambda cannot answer for a type and passes it on; a strategy written as a
 * lambda answers {@link ByValue}.
 *
 * @see ErrorStatusResolver
 * @see ErrorStatusCodeStrategy
 */
@NullMarked
public sealed interface ErrorTypeStatus permits ErrorTypeStatus.Fixed, ErrorTypeStatus.ByValue {

  /**
   * The values of the type are written with {@code status}.
   *
   * @param status the status code, from 100 to 999
   */
  record Fixed(int status) implements ErrorTypeStatus {

    /**
     * Checks the status.
     *
     * @throws IllegalArgumentException if {@code status} is not from 100 to 999
     */
    public Fixed {
      if (!ErrorResponseStatus.isStatusCode(status)) {
        throw new IllegalArgumentException(
            "A fixed status cannot be " + status + ": " + ErrorResponseStatus.STATUS_RANGE);
      }
    }
  }

  /**
   * The status depends on the value, so the type alone does not fix it.
   *
   * @param source what chooses the status, for a reader, such as {@code
   *     "HttpStatusCarrier.httpStatus()"}; the OpenAPI module publishes it in the document, so it
   *     names a rule, never a secret
   */
  record ByValue(String source) implements ErrorTypeStatus {

    /**
     * Checks the source.
     *
     * @throws NullPointerException if {@code source} is null
     */
    public ByValue {
      Objects.requireNonNull(source, "source must not be null");
    }
  }

  /**
   * Returns the answer that every value of a type is written with {@code status}.
   *
   * @param status the status code, from 100 to 999
   * @return the answer
   * @throws IllegalArgumentException if {@code status} is not from 100 to 999
   */
  static ErrorTypeStatus fixed(int status) {
    return new Fixed(status);
  }

  /**
   * Returns the answer that the value chooses the status.
   *
   * @param source what chooses the status, for a reader
   * @return the answer
   */
  static ErrorTypeStatus byValue(String source) {
    return new ByValue(source);
  }

  /**
   * Returns the status a type declares for itself, read as the handlers read a value of exactly
   * that class: a type that implements {@link HttpStatusCarrier} lets each value choose, and
   * otherwise {@link ErrorStatus @ErrorStatus} on the type or a supertype fixes it.
   *
   * <p>A value of a subclass is read by its own class, which may declare another status or
   * implement {@link HttpStatusCarrier}. The answer is therefore exact for a final type, such as a
   * record. Read a sealed type through its permitted subclasses, and treat a type that can be
   * extended as choosing by value, as the OpenAPI module does.
   *
   * @param type the error type
   * @return the declared status, or empty when the type declares none
   * @throws IllegalStateException if {@code @ErrorStatus} declares a status that is not from 100 to
   *     999, as writing a value of the type would
   */
  static Optional<ErrorTypeStatus> declaredBy(Class<?> type) {
    Objects.requireNonNull(type, "type must not be null");
    return ErrorResponseStatus.declaredByType(type);
  }
}
