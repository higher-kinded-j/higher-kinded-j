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
 * <p>An error response is repeated only when {@code retryOn} selects it, whatever the policy's
 * predicate says. The policy sees a selected one as a failure whose cause is the response's
 * exception and whose hint is the response's {@code Retry-After}, so a policy given {@code
 * delayFrom(RetryAfterHint::read)} waits as long as the server asks. When the attempts run out on
 * an error response, or an interrupt stops the retry after one, the call ends on the last response.
 * So it does on one a retry listener stops the retry with, by rethrowing the event's failure.
 *
 * <p>A {@code retryOn} over the raw response is asked before the response is decoded. The response
 * the call ends on is then thrown as the exchange threw it, and the client decodes it as it decodes
 * any. A {@link RetryOn} reads the error, so {@link #repeating(Supplier, ResponseErrorDecoder)}
 * decodes each error response as it arrives, and hands the client what the last one decoded into.
 * What a {@code RetryOn} throws ends the call, and is thrown as the rule threw it.
 *
 * <p>Every other failure the exchange throws is repeated as the policy's predicate says, which
 * {@link HkjHttpClients#isTransportFailure} narrows to a failure to reach the server or to read its
 * answer. Nothing that reports an interrupt is repeated, whatever {@code retryOn} or the predicate
 * says, since a client may clear the interrupt status as it reports one: an {@code
 * InterruptedException} in its chain, or a bare {@code InterruptedIOException}, which is how Jetty
 * reports one. The call ends on an error response that reports one.
 */
public final class ExchangeRetry {

  private static final ExchangeRetry NONE =
      new ExchangeRetry(_ -> false, null, RetryPolicy.noRetry());

  private final Predicate<? super ClientErrorResponse> retryOn;
  private final @Nullable RetryOn byError;
  private final RetryPolicy policy;
  private final @Nullable RetryPolicy unsentPolicy;

  private ExchangeRetry(
      Predicate<? super ClientErrorResponse> retryOn,
      @Nullable RetryOn byError,
      RetryPolicy given) {
    this.retryOn = retryOn;
    this.byError = byError;
    // A reported interrupt stops the retry, and retryOn alone decides any other error response, so
    // the policy's predicate sees neither
    this.policy =
        given.retryIf(
            failure ->
                !Causes.reportsInterrupt(failure)
                    && (failure instanceof SelectedResponse
                        || (!(failure instanceof RestClientResponseException)
                            && !(failure instanceof Settled)
                            && given.shouldRetry(failure))));
    this.unsentPolicy = null;
  }

  private ExchangeRetry(ExchangeRetry retry, RetryPolicy givenUnsent) {
    this.retryOn = retry.retryOn;
    this.byError = retry.byError;
    this.policy = retry.policy;
    // The predicate given can narrow what was never sent, and never widen it
    this.unsentPolicy =
        givenUnsent.retryIf(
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
        null,
        Objects.requireNonNull(policy, "policy must not be null"));
  }

  /**
   * A retry that repeats an exchange as {@code policy} says, and an error response that {@code
   * retryOn} selects by the error it decodes into.
   */
  static ExchangeRetry of(RetryOn retryOn, RetryPolicy policy) {
    Objects.requireNonNull(retryOn, "retryOn must not be null");
    return new ExchangeRetry(
        response -> selects(retryOn, response, null),
        retryOn,
        Objects.requireNonNull(policy, "policy must not be null"));
  }

  /**
   * This retry, which also repeats an exchange that is not safe to repeat, as {@code unsentPolicy}
   * says, when its request never left.
   */
  ExchangeRetry whenUnsent(RetryPolicy unsentPolicy) {
    return new ExchangeRetry(
        this, Objects.requireNonNull(unsentPolicy, "unsentPolicy must not be null"));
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
    return this == NONE ? exchange : () -> repeat(() -> attempt(exchange));
  }

  /**
   * The exchange, repeated as this retry says, for a method whose error responses {@code decoder}
   * decodes. Give the exchange this returns to the {@link HkjClientExchange} method that takes the
   * same decoder, as a generated client does: a retry that has decoded an error response hands it
   * the error. A retry whose {@code retryOn} reads the raw response never calls the decoder. Given
   * {@link #repeating(Supplier)} instead, a {@link RetryOn} has no error to read.
   *
   * @param exchange makes the HTTP call; must not be null, and must not return null, as for {@link
   *     #repeating(Supplier)}
   * @param decoder decodes the method's error responses; must not be null
   * @param <T> what the exchange returns
   * @return an exchange that repeats {@code exchange} as this retry says
   * @throws NullPointerException if any argument is null
   */
  public <T> Supplier<T> repeating(Supplier<T> exchange, ResponseErrorDecoder<?> decoder) {
    Objects.requireNonNull(exchange, "exchange must not be null");
    Objects.requireNonNull(decoder, "decoder must not be null");
    RetryOn rule = byError;
    return rule == null
        ? repeating(exchange)
        : () -> repeat(() -> attempt(exchange, rule, decoder));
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

  /**
   * The exchange, repeated as {@link #repeating(Supplier, ResponseErrorDecoder)} repeats it, for a
   * method that reads a 404 as finding nothing. A 404 is then not decoded, so a {@link RetryOn} has
   * no error to read and leaves it to its {@code otherwise} rule. Give the exchange this returns to
   * {@link HkjClientExchange#nothingOn404}.
   *
   * @param exchange makes the HTTP call; must not be null, and must not return null, as for {@link
   *     #repeating(Supplier)}
   * @param decoder decodes the method's other error responses; must not be null
   * @param <T> what the exchange returns
   * @return an exchange that repeats {@code exchange} as this retry says
   * @throws NullPointerException if any argument is null
   */
  public <T> Supplier<T> repeatingLookup(Supplier<T> exchange, ResponseErrorDecoder<?> decoder) {
    Objects.requireNonNull(exchange, "exchange must not be null");
    Objects.requireNonNull(decoder, "decoder must not be null");
    RetryOn rule = byError;
    return rule == null
        ? repeating(exchange)
        : () -> repeat(() -> attemptLookup(exchange, rule, decoder));
  }

  private <T> T repeat(Supplier<T> attempt) {
    try {
      return Retry.execute(policy, attempt);
    } catch (RetryExhaustedException e) {
      // The attempts ran out on a selected response, or an interrupt stopped the retry after one
      if (e.getCause() instanceof SelectedResponse selected) {
        throw selected.last();
      }
      throw e;
    } catch (SelectedResponse escaped) {
      // The response reports an interrupt, or a listener rethrew the event's failure to stop the
      // retry
      throw escaped.last();
    } catch (RuleFailure failure) {
      throw asThrown(failure.thrown);
    }
  }

  private <T> T attempt(Supplier<T> exchange) {
    try {
      return exchange.get();
    } catch (RestClientResponseException e) {
      throw undecoded(e);
    }
  }

  private static <T> T attempt(
      Supplier<T> exchange, RetryOn rule, ResponseErrorDecoder<?> decoder) {
    try {
      return exchange.get();
    } catch (RestClientResponseException e) {
      throw decoded(e, rule, decoder);
    }
  }

  private <T> T attemptLookup(Supplier<T> exchange, RetryOn rule, ResponseErrorDecoder<?> decoder) {
    try {
      return exchange.get();
    } catch (RestClientResponseException e) {
      throw HkjClientExchange.isNotFound(e) ? undecoded(e) : decoded(e, rule, decoder);
    }
  }

  /** How an attempt ends on an error response that is judged as it came. */
  private RuntimeException undecoded(RestClientResponseException response) {
    return retryOn.test(HkjClientExchange.toErrorResponse(response))
        ? new SelectedResponse(response, null)
        : response;
  }

  /** How an attempt ends on an error response that is judged by the error it decodes into. */
  private static RuntimeException decoded(
      RestClientResponseException response, RetryOn rule, ResponseErrorDecoder<?> decoder) {
    Decoded decoded = Decoded.of(decoder, response);
    return selects(rule, HkjClientExchange.toErrorResponse(response), decoded.error)
        ? new SelectedResponse(response, decoded)
        : decoded;
  }

  private static boolean selects(
      RetryOn rule, ClientErrorResponse response, @Nullable Object error) {
    try {
      return rule.selects(response, error);
    } catch (Throwable thrown) {
      // An Error too, which the policy would repeat as it does any other failure
      throw new RuleFailure(thrown);
    }
  }

  /** Throws a failure held back from the policy as it was thrown, a checked one included. */
  @SuppressWarnings("unchecked") // erased, so nothing is cast
  private static <X extends Throwable> RuntimeException asThrown(Throwable thrown) throws X {
    throw (X) thrown;
  }

  /**
   * An outcome that ends the retry at once, whatever the policy's predicate says. It never leaves
   * the client.
   */
  abstract static class Settled extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    Settled(Throwable cause) {
      // Stackless, as the cause carries the trace
      super(null, cause, false, false);
    }
  }

  /** What a {@link RetryOn} threw. */
  private static final class RuleFailure extends Settled {

    @Serial private static final long serialVersionUID = 1L;

    private final Throwable thrown;

    RuleFailure(Throwable thrown) {
      super(thrown);
      this.thrown = thrown;
    }
  }

  /**
   * The error response a call ends on, with what it decoded into: the error, or what the decoder
   * threw. {@link HkjClientExchange} takes the error from it. It belongs to one call, so the copy
   * keeps no state.
   */
  static final class Decoded extends Settled {

    @Serial private static final long serialVersionUID = 1L;

    private final transient @Nullable Object error;
    private final @Nullable Throwable undecodable;

    private Decoded(
        RestClientResponseException response,
        @Nullable Object error,
        @Nullable Throwable undecodable) {
      super(response);
      this.error = error;
      this.undecodable = undecodable;
    }

    static Decoded of(ResponseErrorDecoder<?> decoder, RestClientResponseException response) {
      try {
        return new Decoded(response, HkjClientExchange.decoded(decoder, response), null);
      } catch (Throwable undecodable) {
        // Kept, not thrown, so that the policy does not take it for a failure of the exchange
        return new Decoded(response, null, undecodable);
      }
    }

    /** The error, or the decoder's exception, thrown as the client throws it with no retry. */
    @SuppressWarnings("unchecked") // the method's own decoder gave it
    <E> E error() {
      if (undecodable != null) {
        throw asThrown(undecodable);
      }
      return (E) Objects.requireNonNull(error);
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
    private final @Nullable Decoded decoded;

    SelectedResponse(RestClientResponseException response, @Nullable Decoded decoded) {
      // Stackless, as a retry throws one each attempt: the cause carries the trace
      super(null, response, false, false);
      this.response = response;
      this.decoded = decoded;
    }

    /** What the client is given when the call ends on this response. */
    RuntimeException last() {
      return decoded == null ? response : decoded;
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
