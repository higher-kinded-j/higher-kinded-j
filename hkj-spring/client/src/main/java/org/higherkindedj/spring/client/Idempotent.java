// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Says whether a {@link HkjHttpClient} method is safe to repeat, where its HTTP method gives the
 * wrong answer.
 *
 * <p>A client from {@link HkjHttpClients#withRetry} repeats a method whose HTTP method RFC 9110
 * defines as idempotent: GET, HEAD, OPTIONS, TRACE, PUT and DELETE. It runs any other method once:
 * POST, PATCH, a method whose HTTP method the processor cannot read, and one that takes Spring's
 * {@code HttpMethod}, or an {@code Optional} of one, as a parameter, which chooses the method at
 * run time. This annotation overrides that reading, both ways:
 *
 * <pre>{@code
 * @PostExchange("/search")      // a query too large for a GET: safe to repeat
 * @Idempotent
 * EitherPath<ApiError, Items> search(@RequestBody Query query);
 *
 * @PutExchange("/ledger")       // appends a line on every call: not safe to repeat
 * @Idempotent(false)
 * EitherPath<ApiError, Unit> append(@RequestBody Line line);
 * }</pre>
 *
 * <p>A copy given an {@code unsentPolicy} also repeats a method that is not safe to repeat when its
 * request never left. {@code @Idempotent(false)} keeps a method out of that too, so it is always
 * sent once.
 *
 * <p>The processor reads the HTTP method from the method's annotations, so it cannot see one that
 * your own {@code HttpServiceArgumentResolver} or {@code HttpRequestValues.Processor} changes on
 * each call. A method whose HTTP method is changed so needs {@code @Idempotent(false)}.
 *
 * <p>Retained in the class file, as {@link OnStatus} is, so that a client extending a base
 * interface from a jar keeps what the base says.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface Idempotent {

  /**
   * Whether the method is safe to repeat.
   *
   * @return {@code true} to let a retrying client repeat the method, {@code false} to have it run
   *     once
   */
  boolean value() default true;
}
