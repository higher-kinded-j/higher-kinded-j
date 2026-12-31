// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.io.Serial;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.resilience.RetrySignal;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;

/**
 * How a generated client repeats the exchange of a method that is safe to repeat. Every generated
 * client holds one, which repeats nothing until {@link HkjHttpClients#withRetry} gives a copy of
 * the client another. The generated methods that are safe to repeat call {@link #repeating}, and
 * those marked {@code @Idempotent(false)} never consult it. The others call {@link
 * #repeatingUnsent}, which repeats an exchange only when its request never left, and only for a
 * copy given a policy for that.
 *
 * <p>An exchange is repeated before an error response is decoded. An error response is repeated
 * only when {@code retryOn} selects it, whatever the policy's predicate says. The policy sees it as
 * a failure whose cause is the response's exception and whose hint is the response's {@code
 * Retry-After}, so a policy given {@code delayFrom(RetryAfterHint::read)} waits as long as the
 * server asks. When the attempts run out on an error response, or an interrupt stops the retry
 * after one, the last response is thrown as the exchange threw it, and the client decodes it as it
 * decodes any. So is one a retry listener stops the retry with, by rethrowing the event's failure.
 * Every other failure the exchange throws is repeated as the policy's predicate says, which {@link
 * HkjHttpClients#isTransportFailure} narrows to a failure to reach the server or to read its
 * answer. Nothing that reports an interrupt is repeated, whatever {@code retryOn} or the predicate
 * says, since a client may clear the interrupt status as it reports one: an {@code
 * InterruptedException} in its chain, or a bare {@code InterruptedIOException}, which is how Jetty
 * reports one. An error response that reports one is thrown as the exchange threw it.
 */
public final class ExchangeRetry {

  private static final ExchangeRetry NONE =
      new ExchangeRetry(_ -> false, RetryPolicy.noRetry(), null);

  private final Predicate<? super ClientErrorResponse> retryOn;
  private final RetryPolicy policy;
  private final @Nullable RetryPolicy unsentPolicy;

  private ExchangeRetry(
      Predicate<? super ClientErrorResponse> retryOn,
      RetryPolicy given,
      @Nullable RetryPolicy givenUnsent) {
    this.retryOn = retryOn;
    // A reported interrupt stops the retry, and retryOn alone decides any other error response, so
    // the policy's predicate sees neither
    this.policy =
        given.retryIf(
            failure ->
                !Causes.reportsInterrupt(failure)
                    && (failure instanceof SelectedResponse
                        || (!(failure instanceof RestClientResponseException)
                            && given.shouldRetry(failure))));
    // The predicate given can narrow what was never sent, and never widen it
    this.unsentPolicy =
        givenUnsent == null
            ? null
            : givenUnsent.retryIf(
                failure -> HkjHttpClients.neverSent(failure) && givenUnsent.shouldRetry(failure));
  }

  /**
   * The retry a generated client starts with, which repeats nothing.
   *
   * @return the retry that runs each exchange once
   */
  public static ExchangeRetry none() {
    return NONE;
  }

  /**
   * A retry that repeats an exchange as {@code policy} says, and an error response that {@code
   * retryOn} selects.
   */
  static ExchangeRetry of(Predicate<? super ClientErrorResponse> retryOn, RetryPolicy policy) {
    return new ExchangeRetry(
        Objects.requireNonNull(retryOn, "retryOn must not be null"),
        Objects.requireNonNull(policy, "policy must not be null"),
        null);
  }

  /**
   * A retry that repeats as {@link #of(Predicate, RetryPolicy)}'s does, and repeats an exchange
   * that is not safe to repeat as {@code unsentPolicy} says, when its request never left.
   */
  static ExchangeRetry of(
      Predicate<? super ClientErrorResponse> retryOn,
      RetryPolicy policy,
      RetryPolicy unsentPolicy) {
    return new ExchangeRetry(
        Objects.requireNonNull(retryOn, "retryOn must not be null"),
        Objects.requireNonNull(policy, "policy must not be null"),
        Objects.requireNonNull(unsentPolicy, "unsentPolicy must not be null"));
  }

  /**
   * The exchange, repeated as this retry says. The retry a client starts with gives it back as it
   * is.
   *
   * @param exchange makes the HTTP call; must not be null, and must not return null: a null result
   *     fails that attempt, so the call is made again as for any other failure the policy retries
   * @param <T> what the exchange returns
   * @return an exchange that repeats {@code exchange} as this retry says
   * @throws NullPointerException if exchange is null
   */
  public <T> Supplier<T> repeating(Supplier<T> exchange) {
    Objects.requireNonNull(exchange, "exchange must not be null");
    return this == NONE ? exchange : () -> repeat(exchange);
  }

  /**
   * The exchange of a method that is not safe to repeat, repeated only when its request never left,
   * as {@link HkjHttpClients#withRetry(Object, Predicate, RetryPolicy, RetryPolicy)} says. A retry
   * given no policy for that gives the exchange back as it is.
   *
   * @param exchange makes the HTTP call; must not be null, and must not return null
   * @param <T> what the exchange returns
   * @return an exchange that repeats {@code exchange} when its request never left
   * @throws NullPointerException if exchange is null
   */
  public <T> Supplier<T> repeatingUnsent(Supplier<T> exchange) {
    Objects.requireNonNull(exchange, "exchange must not be null");
    RetryPolicy unsent = unsentPolicy;
    return unsent == null ? exchange : () -> Retry.execute(unsent, exchange);
  }

  private <T> T repeat(Supplier<T> exchange) {
    try {
      return Retry.execute(policy, () -> attempt(exchange));
    } catch (RetryExhaustedException e) {
      // The attempts ran out on a selected response, or an interrupt stopped the retry after one
      if (e.getCause() instanceof SelectedResponse selected) {
        throw selected.response;
      }
      throw e;
    } catch (SelectedResponse escaped) {
      // The response reports an interrupt, or a listener rethrew the event's failure to stop the
      // retry
      throw escaped.response;
    }
  }

  private <T> T attempt(Supplier<T> exchange) {
    try {
      return exchange.get();
    } catch (RestClientResponseException e) {
      if (retryOn.test(HkjClientExchange.toErrorResponse(e))) {
        throw new SelectedResponse(e);
      }
      throw e;
    }
  }

  /**
   * An error response {@code retryOn} selected, as the policy sees it: a failure whose cause is the
   * response's exception, and whose hint is the response's {@code Retry-After}. A retry listener
   * reads the response's exception from {@link RetrySignal#selected()}.
   */
  private static final class SelectedResponse extends RuntimeException
      implements RetryAfterHint, RetrySignal {

    @Serial private static final long serialVersionUID = 1L;

    private final RestClientResponseException response;

    SelectedResponse(RestClientResponseException response) {
      // Stackless, as a retry throws one each attempt: the cause carries the trace
      super(null, response, false, false);
      this.response = response;
    }

    @Override
    public Object selected() {
      return response;
    }

    // Built when a listener or a log asks, never on each attempt
    @Override
    public String getMessage() {
      return "error response selected for retry: " + response.getStatusCode();
    }

    // Read when the retry asks, so an HTTP-date is measured from then
    @Override
    public Optional<Duration> retryAfterHint() {
      HttpHeaders headers = response.getResponseHeaders();
      return ClientErrorResponse.parseRetryAfter(
          headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER));
    }
  }
}
