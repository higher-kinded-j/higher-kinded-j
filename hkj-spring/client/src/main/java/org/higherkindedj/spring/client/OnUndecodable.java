// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the static method of an error type that says what an error response becomes when its body
 * cannot be decoded: an empty 401, a load balancer's HTML page, or JSON that does not bind to it.
 *
 * <p>Without one, such a response throws a {@link ResponseErrorDecodeException}. With one, the
 * client generated for each {@link HkjHttpClient} method whose declared error type is this one
 * gives a {@code Left} of what the method returns:
 *
 * <pre>{@code
 * @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
 * @JsonSubTypes(@JsonSubTypes.Type(value = AppError.NotFound.class, name = "NotFound"))
 * public sealed interface AppError {
 *   record NotFound(String message) implements AppError {}
 *   record Unread(int status) implements AppError {}
 *
 *   @OnUndecodable
 *   static Maybe<AppError> unread(ClientErrorResponse response) {
 *     return response.status().is4xxClientError()
 *         ? Maybe.just(new Unread(response.statusValue()))
 *         : Maybe.nothing();   // throws, as without the method
 *   }
 * }
 * }</pre>
 *
 * <p>The method is not private, takes one {@link ClientErrorResponse} and throws no checked
 * exception. It returns the error type, or a {@code Maybe} of it to choose: {@code Nothing} throws
 * the {@code ResponseErrorDecodeException} the decoder threw, {@code Retry-After} included. It must
 * not return null, and what it throws takes the place of the decoder's exception. The processor
 * refuses a method of any other shape where it is declared, naming each rule it breaks. It also
 * refuses one the generated client cannot see, and a second one on the same type.
 *
 * <p>It may take the decoder's exception after the response, whose cause says why the body did not
 * decode, to log it or to keep its message:
 *
 * <pre>{@code
 * @OnUndecodable
 * static Maybe<AppError> unread(ClientErrorResponse response, ResponseErrorDecodeException why) {
 *   log.debug("undecodable {} response", response.statusValue(), why);
 *   return Maybe.just(new Unread(response.statusValue()));
 * }
 * }</pre>
 *
 * <p><b>A {@code Left} is never a circuit breaker's failure.</b> A {@code CircuitBreaker} counts a
 * call that returned a value as a success, a {@code Left} included. A run of 502 pages each made a
 * {@code Left} never opens the circuit, and one that answers a half-open probe helps to close it.
 * Return {@code Nothing} for a response that stands for an outage, as the example does for a 5xx.
 * An unreadable 429 made a {@code Left} no longer tells a path's own retry how long to wait, unless
 * the method copies {@link ClientErrorResponse#retryAfter()} into the error.
 *
 * <p>A body that binds never reaches the method. A gateway's {@code {"message":"…"}} usually binds
 * to a record, or to a type with a {@code defaultImpl}, with nulls for what it lacks, so it is a
 * {@code Left} even on a 502.
 *
 * <p>It applies whichever decoder read the body: the default one, an {@link OnStatus} type's, one
 * from {@code hkj.client.status-error-mappings}, or a custom one that throws {@code
 * ResponseErrorDecodeException}. Only the error type the client's method declares is asked, so a
 * method on a supertype, on a subtype, or on the class an {@code @OnStatus} names, has no effect
 * there. A decoder built by hand is given the method with {@link
 * ResponseErrorDecoder#onUndecodable}. A mistake in the type's own Jackson annotations reads as a
 * body that cannot be decoded too, so test that each error the server sends still decodes, and take
 * the exception to see why one did not.
 *
 * <p>Retained in the class file, so an error type from a jar keeps its method.
 *
 * @see ResponseErrorDecoder#onUndecodable(java.util.function.Function)
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface OnUndecodable {}
