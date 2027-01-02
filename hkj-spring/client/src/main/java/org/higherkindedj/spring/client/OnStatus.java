// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Maps a specific HTTP status code on a {@link HkjHttpClient} method to a specific error type.
 *
 * <p>By default the generated client decodes every non-2xx response into the method's declared
 * error type {@code E}, or into a variant of it that declares the status with {@code @ErrorStatus}.
 * When another status warrants a distinct subtype, annotate the method:
 *
 * <pre>{@code
 * @GetExchange("/{id}")
 * @OnStatus(value = 404, error = UserNotFoundError.class)
 * @OnStatus(value = 409, error = ConflictError.class)
 * EitherPath<DomainError, UserDto> getUser(@PathVariable String id);
 * }</pre>
 *
 * <p>Each {@code error()} type must be assignable to the method's declared error type, and cannot
 * be {@code Void}, which no {@code Left} can hold: {@code Unit} is the error type that carries
 * nothing. A status with no override decodes as {@link JsonResponseErrorDecoderFactory} describes:
 * into a globally configured type, else a variant that declares it, else the declared type.
 *
 * <p>A method that returns a {@code Maybe} inside an {@code Either} reads a 404 as {@code Nothing}.
 * An override for 404 makes it an error of that method, as neither a global mapping nor a variant's
 * {@code @ErrorStatus} does.
 *
 * <p>Retained in the class file so that a client interface extending a base interface from a jar
 * keeps the base's overrides. A method read from a class file would otherwise carry none, and the
 * generated client would ignore them with no diagnostic.
 */
@Documented
@Repeatable(OnStatuses.class)
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface OnStatus {

  /**
   * The HTTP status code this override applies to.
   *
   * <p>One outside 100 to 999 is a compile error. One outside 400 to 599 is a warning, since
   * Spring's {@code RestClient} treats such a response as a success, unless the application adds a
   * status handler of its own.
   *
   * @return the status code (e.g. {@code 404})
   */
  int value();

  /**
   * The error type to decode for this status.
   *
   * @return the error type, which must be assignable to the method's declared error type, and
   *     cannot be {@code Void}
   */
  Class<?> error();
}
