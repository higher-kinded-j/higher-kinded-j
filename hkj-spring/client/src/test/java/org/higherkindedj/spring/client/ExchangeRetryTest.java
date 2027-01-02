// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.resilience.RetrySignal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@DisplayName("ExchangeRetry")
class ExchangeRetryTest {

  static final RetryPolicy THREE_TIMES = RetryPolicy.fixed(3, Duration.ZERO);

  static final Predicate<ClientErrorResponse> UNAVAILABLE =
      response -> response.statusValue() == 503;

  static RestClientResponseException response(HttpStatus status, String retryAfter) {
    HttpHeaders headers = new HttpHeaders();
    if (!retryAfter.isEmpty()) {
      headers.add(HttpHeaders.RETRY_AFTER, retryAfter);
    }
    return new RestClientResponseException(
        status.toString(),
        status,
        status.getReasonPhrase(),
        headers,
        "{}".getBytes(StandardCharsets.UTF_8),
        StandardCharsets.UTF_8);
  }

  /** An exchange that throws each failure in turn, then answers, counting its calls. */
  static final class Exchange implements Supplier<String> {

    private final List<RuntimeException> failures;
    private final AtomicInteger calls = new AtomicInteger();

    Exchange(RuntimeException... failures) {
      this.failures = List.of(failures);
    }

    @Override
    public String get() {
      int call = calls.getAndIncrement();
      if (call < failures.size()) {
        throw failures.get(call);
      }
      return "answer";
    }

    int calls() {
      return calls.get();
    }
  }

  private static ExchangeRetry retry(RetryPolicy policy) {
    return ExchangeRetry.of(UNAVAILABLE, policy);
  }

  @Nested
  @DisplayName("ExchangeRetry.none()")
  class None {

    @Test
    @DisplayName("gives the exchange back as it is")
    void givesTheExchangeBack() {
      Supplier<String> exchange = () -> "answer";

      assertThat(ExchangeRetry.none().repeating(exchange)).isSameAs(exchange);
    }

    @Test
    @DisplayName("refuses a null exchange")
    void refusesNull() {
      assertThatThrownBy(() -> ExchangeRetry.none().repeating(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("exchange must not be null");
      assertThatThrownBy(() -> ExchangeRetry.none().repeatingUnsent(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("exchange must not be null");
    }
  }

  @Nested
  @DisplayName("An exchange that is not safe to repeat")
  class UnsentExchanges {

    private static final RetryPolicy NO_RETRY = RetryPolicy.noRetry();

    private static ResourceAccessException refused() {
      return new ResourceAccessException("I/O error", new ConnectException("refused"));
    }

    private static ExchangeRetry unsent(RetryPolicy unsentPolicy) {
      return ExchangeRetry.of(UNAVAILABLE, NO_RETRY).whenUnsent(unsentPolicy);
    }

    @Test
    @DisplayName("is given back as it is with no unsentPolicy, whatever the policy repeats")
    void withoutAnUnsentPolicyIsGivenBack() {
      Supplier<String> exchange = () -> "answer";

      assertThat(ExchangeRetry.none().repeatingUnsent(exchange)).isSameAs(exchange);
      assertThat(retry(THREE_TIMES).repeatingUnsent(exchange)).isSameAs(exchange);
    }

    @Test
    @DisplayName("is repeated while its request never leaves, as unsentPolicy alone says")
    void neverSentIsRepeated() {
      Exchange exchange = new Exchange(refused(), refused());

      assertThat(unsent(THREE_TIMES).repeatingUnsent(exchange).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(3);
    }

    @Test
    @DisplayName("is not repeated once a server may have read it, though unsentPolicy selects all")
    void possiblySentIsNotRepeated() {
      ResourceAccessException timedOut =
          new ResourceAccessException("I/O error", new SocketTimeoutException("Read timed out"));
      Exchange exchange = new Exchange(refused(), timedOut);

      assertThatThrownBy(() -> unsent(THREE_TIMES).repeatingUnsent(exchange).get())
          .isSameAs(timedOut);
      assertThat(exchange.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("is not repeated after an error response, though retryOn selects it")
    void errorResponseIsNotRepeated() {
      RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
      Exchange exchange = new Exchange(unavailable);

      assertThatThrownBy(() -> unsent(THREE_TIMES).repeatingUnsent(exchange).get())
          .isSameAs(unavailable);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("is not repeated where unsentPolicy's own predicate passes over the failure")
    void unsentPolicyCanNarrow() {
      ResourceAccessException refused = refused();
      Exchange exchange = new Exchange(refused);

      assertThatThrownBy(
              () -> unsent(THREE_TIMES.retryIf(_ -> false)).repeatingUnsent(exchange).get())
          .isSameAs(refused);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("that outlasts the attempts is thrown in a RetryExhaustedException")
    void outlastingTheAttemptsIsExhausted() {
      ResourceAccessException last = refused();
      Exchange exchange = new Exchange(refused(), refused(), last);

      assertThatThrownBy(() -> unsent(THREE_TIMES).repeatingUnsent(exchange).get())
          .isInstanceOf(RetryExhaustedException.class)
          .hasCause(last);
    }

    @Test
    @DisplayName("leaves an exchange that is safe to repeat to policy alone")
    void safeExchangeGoesByPolicy() {
      ResourceAccessException refused = refused();
      Exchange exchange = new Exchange(refused);

      assertThatThrownBy(() -> unsent(THREE_TIMES).repeating(exchange).get()).isSameAs(refused);
      assertThat(exchange.calls()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("An error response")
  class ErrorResponses {

    @Test
    @DisplayName("that retryOn selects is repeated until the exchange answers")
    void selectedIsRepeated() {
      Exchange exchange =
          new Exchange(
              response(HttpStatus.SERVICE_UNAVAILABLE, ""),
              response(HttpStatus.SERVICE_UNAVAILABLE, ""));

      assertThat(retry(THREE_TIMES).repeating(exchange).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(3);
    }

    @Test
    @DisplayName("that retryOn passes over is thrown at once, though the policy retries anything")
    void unselectedIsThrownAtOnce() {
      RestClientResponseException notFound = response(HttpStatus.NOT_FOUND, "");
      Exchange exchange = new Exchange(notFound);

      assertThatThrownBy(() -> retry(THREE_TIMES).repeating(exchange).get()).isSameAs(notFound);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("that outlasts the attempts is thrown as the last attempt threw it")
    void lastIsThrownAsItWas() {
      RestClientResponseException last = response(HttpStatus.SERVICE_UNAVAILABLE, "");
      Exchange exchange =
          new Exchange(
              response(HttpStatus.SERVICE_UNAVAILABLE, ""),
              response(HttpStatus.SERVICE_UNAVAILABLE, ""),
              last);

      assertThatThrownBy(() -> retry(THREE_TIMES).repeating(exchange).get()).isSameAs(last);
      assertThat(exchange.calls()).isEqualTo(3);
    }

    @Test
    @DisplayName("met by an interrupt before the next attempt is thrown, the interrupt kept")
    void interruptKeepsTheLastResponse() {
      RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
      Supplier<String> interrupting =
          () -> {
            Thread.currentThread().interrupt();
            throw unavailable;
          };

      try {
        assertThatThrownBy(() -> retry(THREE_TIMES).repeating(interrupting).get())
            .isSameAs(unavailable);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
      } finally {
        Thread.interrupted();
      }
    }

    @Test
    @DisplayName("that retryOn selects but that reports an interrupt is thrown at once")
    void selectedReportingAnInterruptIsNotRepeated() {
      // A client that cleared the interrupt status leaves only the cause to say so
      RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
      unavailable.initCause(new InterruptedIOException("interrupted"));
      Exchange exchange = new Exchange(unavailable);

      assertThatThrownBy(() -> retry(THREE_TIMES).repeating(exchange).get()).isSameAs(unavailable);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("is offered to the policy with its Retry-After as the hint, and as its cause")
    void selectedCarriesItsRetryAfter() {
      RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "30");
      Exchange exchange = new Exchange(unavailable);
      List<RetryEvent> events = new CopyOnWriteArrayList<>();
      RetryPolicy policy =
          THREE_TIMES
              .delayFrom(RetryAfterHint::read)
              .withMaxDelay(Duration.ofMillis(1))
              .onRetry(events::add);

      assertThat(retry(policy).repeating(exchange).get()).isEqualTo("answer");
      assertThat(events)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.delaySource()).isEqualTo(RetryEvent.DelaySource.HINT);
                assertThat(event.nextDelay()).isEqualTo(Duration.ofMillis(1));
                assertThat(event.lastException())
                    .hasMessage("error response selected for retry: 503 SERVICE_UNAVAILABLE")
                    .hasCause(unavailable)
                    .isInstanceOfSatisfying(
                        RetrySignal.class,
                        signal -> assertThat(signal.selected()).isSameAs(unavailable));
                assertThat(RetryAfterHint.read(event.lastException()))
                    .contains(Duration.ofSeconds(30));
              });
    }

    @Test
    @DisplayName(
        "that a listener stops the retry with, by rethrowing it, is thrown as the response")
    void listenerRethrowingGivesTheResponse() {
      RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
      Exchange exchange = new Exchange(unavailable);
      RetryPolicy aborting =
          THREE_TIMES.onRetry(
              event -> {
                if (event.lastException() instanceof RuntimeException rethrown) {
                  throw rethrown; // the abort-by-rethrow idiom
                }
              });

      assertThatThrownBy(() -> retry(aborting).repeating(exchange).get()).isSameAs(unavailable);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("with no Retry-After waits as the policy's schedule says")
    void withoutRetryAfterFollowsTheSchedule() {
      Exchange exchange = new Exchange(response(HttpStatus.SERVICE_UNAVAILABLE, ""));
      List<RetryEvent> events = new CopyOnWriteArrayList<>();
      RetryPolicy policy = THREE_TIMES.delayFrom(RetryAfterHint::read).onRetry(events::add);

      assertThat(retry(policy).repeating(exchange).get()).isEqualTo("answer");
      assertThat(events)
          .singleElement()
          .satisfies(
              event -> assertThat(event.delaySource()).isEqualTo(RetryEvent.DelaySource.BACKOFF));
    }
  }

  @Nested
  @DisplayName("A lookup, whose 404 means Nothing")
  class Lookup {

    private final AtomicInteger decodes = new AtomicInteger();
    private final ResponseErrorDecoder<String> decoder =
        response -> {
          decodes.incrementAndGet();
          return "error " + response.statusValue();
        };
    private final RestClientResponseException notFound = response(HttpStatus.NOT_FOUND, "");
    private final RestClientResponseException unavailable =
        response(HttpStatus.SERVICE_UNAVAILABLE, "");

    @Test
    @DisplayName("is given back as it is by ExchangeRetry.none()")
    void noneGivesItBack() {
      Supplier<String> exchange = () -> "answer";

      assertThat(ExchangeRetry.none().repeatingLookup(exchange, decoder)).isSameAs(exchange);
    }

    @Test
    @DisplayName("needs an exchange and a decoder")
    void refusesNull() {
      assertThatThrownBy(() -> ExchangeRetry.none().repeatingLookup(null, decoder))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("exchange must not be null");
      assertThatThrownBy(() -> ExchangeRetry.none().repeatingLookup(() -> "answer", null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("decoder must not be null");
    }

    @Test
    @DisplayName("is repeated by a status rule as any other exchange is, and never decoded")
    void statusRule() {
      Exchange exchange = new Exchange(unavailable, unavailable);

      assertThat(retry(THREE_TIMES).repeatingLookup(exchange, decoder).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(3);
      assertThat(decodes).hasValue(0);
    }

    @Test
    @DisplayName("throws its 404 undecoded past an error rule, which reads any other error")
    void errorRule() {
      ExchangeRetry anyError =
          ExchangeRetry.of(RetryOn.error(String.class, _ -> true), THREE_TIMES);
      Exchange missing = new Exchange(notFound);
      Exchange busy = new Exchange(unavailable, unavailable);

      assertThatThrownBy(() -> anyError.repeatingLookup(missing, decoder).get()).isSameAs(notFound);
      assertThat(missing.calls()).isEqualTo(1);
      assertThat(decodes).hasValue(0);
      assertThat(anyError.repeatingLookup(busy, decoder).get()).isEqualTo("answer");
      assertThat(busy.calls()).isEqualTo(3);
      assertThat(decodes).hasValue(2);
    }
  }

  @Nested
  @DisplayName("A thrown failure")
  class ThrownFailures {

    @Test
    @DisplayName("is repeated as the policy's predicate says")
    void isRepeatedAsThePolicySays() {
      Exchange exchange = new Exchange(new IllegalStateException("reset"));

      assertThat(retry(THREE_TIMES).repeating(exchange).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("the policy's predicate passes over is thrown at once")
    void isThrownWhereThePolicyPassesOver() {
      IllegalStateException reset = new IllegalStateException("reset");
      Exchange exchange = new Exchange(reset);
      RetryPolicy policy = THREE_TIMES.retryOn(UnsupportedOperationException.class);

      assertThatThrownBy(() -> retry(policy).repeating(exchange).get()).isSameAs(reset);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("from Spring's client is repeated when it is a transport failure")
    void transportFailureIsRepeated() {
      Exchange exchange = new Exchange(new ResourceAccessException("connection reset"));

      assertThat(retry(THREE_TIMES).repeating(exchange).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("a policy of transport failures passes over is thrown at once, such as bad JSON")
    void unreadableBodyIsNotRepeatedForTransportFailures() {
      RestClientException unreadable = new RestClientException("Error while extracting response");
      Exchange exchange = new Exchange(unreadable);
      RetryPolicy transport = THREE_TIMES.retryIf(HkjHttpClients::isTransportFailure);

      assertThatThrownBy(() -> retry(transport).repeating(exchange).get()).isSameAs(unreadable);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("met while a body is read is repeated by a policy of transport failures")
    void failedBodyReadIsRepeatedForTransportFailures() {
      Exchange exchange =
          new Exchange(
              new RestClientException(
                  "Error while extracting response", new IOException("connection reset")));
      RetryPolicy transport = THREE_TIMES.retryIf(HkjHttpClients::isTransportFailure);

      assertThat(retry(transport).repeating(exchange).get()).isEqualTo("answer");
      assertThat(exchange.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("that reports an interrupt is thrown at once, though the policy retries anything")
    void reportedInterruptIsNotRepeated() {
      RestClientException interrupted =
          new RestClientException(
              "Error while extracting response", new InterruptedIOException("interrupted"));
      Exchange exchange = new Exchange(interrupted);

      assertThatThrownBy(() -> retry(THREE_TIMES).repeating(exchange).get()).isSameAs(interrupted);
      assertThat(exchange.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("that outlasts the attempts is thrown in a RetryExhaustedException")
    void outlastingTheAttemptsIsExhausted() {
      IllegalStateException last = new IllegalStateException("reset");
      Exchange exchange =
          new Exchange(
              new IllegalStateException("reset"), new IllegalStateException("reset"), last);

      assertThatThrownBy(() -> retry(THREE_TIMES).repeating(exchange).get())
          .isInstanceOf(RetryExhaustedException.class)
          .hasCause(last);
    }
  }
}
