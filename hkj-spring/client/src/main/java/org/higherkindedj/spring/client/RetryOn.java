// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.util.Objects;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Which error responses a copy from {@link HkjHttpClients#withRetry(Object, RetryOn,
 * org.higherkindedj.hkt.resilience.RetryPolicy) HkjHttpClients.withRetry} repeats, by the error
 * each one decodes into. Use it where the service's own error type already says which of its errors
 * are transient, which a status can only approximate:
 *
 * <pre>{@code
 * PayApi payments =
 *     HkjHttpClients.withRetry(
 *         payApi,
 *         RetryOn.error(PaymentError.class, PaymentError::isTransient)
 *             .otherwise(response -> response.statusValue() == 503),
 *         policy);
 * }</pre>
 *
 * <p>The error rule reads each error of its type, one of a subtype included, whichever method of
 * the client gives it. It has nothing to read where a method declares another error type or none,
 * as a {@code MaybePath} method does, and where the body does not decode, as a proxy's HTML page
 * does not. Nor has it for a 404 that means {@code Nothing} to a method that returns a {@code
 * Maybe} inside an {@code Either}. Such a response is repeated only when a rule given to {@link
 * #otherwise} selects it.
 *
 * <p>The error an {@link OnUndecodable} method gives is read like any other. So is one whose
 * components are null, since a record can bind JSON of another shape, so the rule has to allow for
 * null components.
 *
 * <p>What a rule throws reaches the caller as it was thrown, and the call is not repeated. The
 * rules run on the thread that runs the exchange, so make them safe to run on many threads at once.
 */
public final class RetryOn {

  private final Class<?> errorType;
  private final Predicate<Object> byError;
  private final @Nullable Predicate<? super ClientErrorResponse> byResponse;

  private RetryOn(
      Class<?> errorType,
      Predicate<Object> byError,
      @Nullable Predicate<? super ClientErrorResponse> byResponse) {
    this.errorType = errorType;
    this.byError = byError;
    this.byResponse = byResponse;
  }

  /**
   * Repeats a response that decodes into an {@code errorType} the rule selects, and no other.
   *
   * @param errorType the errors the rule reads, those of its subtypes included; must not be null
   * @param rule selects the errors worth repeating; must not be null
   * @param <E> the error type
   * @return the rule
   * @throws NullPointerException if any argument is null
   */
  public static <E> RetryOn error(Class<E> errorType, Predicate<? super E> rule) {
    Objects.requireNonNull(errorType, "errorType must not be null");
    Objects.requireNonNull(rule, "rule must not be null");
    return new RetryOn(errorType, error -> rule.test(errorType.cast(error)), null);
  }

  /**
   * This rule, with one over the raw response for each response this one has no error to read from.
   * It is never asked about a response whose error this rule has read, so a 503 that decodes into
   * an error the service calls permanent is still sent once. A second {@code otherwise} replaces
   * the first.
   *
   * @param rule selects the responses worth repeating, such as a 503; must not be null
   * @return the two rules
   * @throws NullPointerException if rule is null
   */
  public RetryOn otherwise(Predicate<? super ClientErrorResponse> rule) {
    return new RetryOn(errorType, byError, Objects.requireNonNull(rule, "rule must not be null"));
  }

  /**
   * Whether to repeat a response.
   *
   * @param error what the response decoded into, or null where it did not decode or the method has
   *     no decoder
   */
  boolean selects(ClientErrorResponse response, @Nullable Object error) {
    return errorType.isInstance(error)
        ? byError.test(error)
        : byResponse != null && byResponse.test(response);
  }
}
