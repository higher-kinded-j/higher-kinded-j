// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.spring.client.ExchangeRetryTest.THREE_TIMES;
import static org.higherkindedj.spring.client.ExchangeRetryTest.UNAVAILABLE;
import static org.higherkindedj.spring.client.ExchangeRetryTest.response;

import io.netty.handler.timeout.ReadTimeoutException;
import io.netty.handler.timeout.WriteTimeoutException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.client.ExchangeRetryTest.Exchange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@DisplayName("HkjHttpClients.withRetry")
class HkjHttpClientsTest {

  /** Stands in for a generated client, recording the retry it was given. */
  private record Generated(List<ExchangeRetry> given) implements GeneratedHttpClient<Generated> {

    @Override
    public Generated withExchangeRetry(ExchangeRetry retry) {
      given.add(retry);
      return new Generated(given);
    }
  }

  @Test
  @DisplayName("gives a copy of a generated client, holding a retry that repeats what it selects")
  void copiesAGeneratedClient() {
    List<ExchangeRetry> given = new ArrayList<>();
    Generated client = new Generated(given);
    Exchange exchange = new Exchange(response(HttpStatus.SERVICE_UNAVAILABLE, ""));

    Generated copy = HkjHttpClients.withRetry(client, UNAVAILABLE, THREE_TIMES);

    assertThat(copy).isNotSameAs(client);
    assertThat(given.getFirst().repeating(exchange).get()).isEqualTo("answer");
    assertThat(exchange.calls()).isEqualTo(2);
  }

  @Test
  @DisplayName("given an unsentPolicy beside a predicate, gives a copy that repeats by both")
  void copiesWithAnUnsentPolicy() {
    List<ExchangeRetry> given = new ArrayList<>();
    Exchange refused =
        new Exchange(new ResourceAccessException("I/O error", new ConnectException("refused")));
    Exchange busy = new Exchange(response(HttpStatus.SERVICE_UNAVAILABLE, ""));

    HkjHttpClients.withRetry(new Generated(given), UNAVAILABLE, THREE_TIMES, THREE_TIMES);

    assertThat(given.getFirst().repeatingUnsent(refused).get()).isEqualTo("answer");
    assertThat(refused.calls()).isEqualTo(2);
    assertThat(given.getFirst().repeating(busy).get()).isEqualTo("answer");
    assertThat(busy.calls()).isEqualTo(2);
  }

  @Test
  @DisplayName("given an unsentPolicy beside a RetryOn, gives a copy that repeats by both")
  void copiesWithARetryOnAndAnUnsentPolicy() {
    List<ExchangeRetry> given = new ArrayList<>();
    Exchange refused =
        new Exchange(new ResourceAccessException("I/O error", new ConnectException("refused")));
    Exchange busy = new Exchange(response(HttpStatus.SERVICE_UNAVAILABLE, ""));

    HkjHttpClients.withRetry(
        new Generated(given),
        RetryOn.error(String.class, "busy"::equals),
        THREE_TIMES,
        THREE_TIMES);

    assertThat(given.getFirst().repeatingUnsent(refused).get()).isEqualTo("answer");
    assertThat(refused.calls()).isEqualTo(2);
    assertThat(given.getFirst().repeating(busy, _ -> "busy").get()).isEqualTo("answer");
    assertThat(busy.calls()).isEqualTo(2);
  }

  @Test
  @DisplayName("selecting no response, gives a copy that repeats none")
  void selectingNoResponseRepeatsNone() {
    List<ExchangeRetry> given = new ArrayList<>();
    RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
    Exchange exchange = new Exchange(unavailable);

    HkjHttpClients.withRetry(new Generated(given), _ -> false, THREE_TIMES);

    assertThatThrownBy(() -> given.getFirst().repeating(exchange).get()).isSameAs(unavailable);
    assertThat(exchange.calls()).isEqualTo(1);
  }

  @Test
  @DisplayName("gives back a client the processor did not generate, such as a test double")
  void givesBackAnyOtherClient() {
    Runnable client = () -> {};

    assertThat(HkjHttpClients.withRetry(client, UNAVAILABLE, THREE_TIMES)).isSameAs(client);
  }

  @Test
  @DisplayName("gives back a proxy as it is, so an aspect's advice is never left behind")
  void givesBackAProxy() {
    List<ExchangeRetry> given = new ArrayList<>();
    Generated target = new Generated(given);
    Object proxy =
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {GeneratedHttpClient.class},
            (self, method, arguments) -> method.invoke(target, arguments));

    assertThat(HkjHttpClients.withRetry(proxy, UNAVAILABLE, THREE_TIMES)).isSameAs(proxy);
    assertThat(given).isEmpty();
  }

  @Test
  @DisplayName("refuses a copy that is not of the client's own class, or null")
  void refusesAForeignCopy() {
    GeneratedHttpClient<Object> foreign = retry -> "another";
    GeneratedHttpClient<Object> broken = retry -> null;

    assertThatThrownBy(() -> HkjHttpClients.withRetry(foreign, UNAVAILABLE, THREE_TIMES))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageEndingWith(
            ".withExchangeRetry gave a java.lang.String, not a copy of its own class");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(broken, UNAVAILABLE, THREE_TIMES))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageEndingWith(".withExchangeRetry gave null, not a copy of its own class");
  }

  @Nested
  @DisplayName("isTransportFailure")
  class IsTransportFailure {

    @Test
    @DisplayName("selects Spring's ResourceAccessException, with or without a cause")
    void selectsResourceAccess() {
      assertThat(HkjHttpClients.isTransportFailure(new ResourceAccessException("refused")))
          .isTrue();
    }

    @Test
    @DisplayName("selects a failure an IOException caused, however deep")
    void selectsAnIoCause() {
      Throwable read =
          new RestClientException(
              "Error while extracting response",
              new IllegalStateException(new UncheckedIOException(new IOException("reset"))));

      assertThat(HkjHttpClients.isTransportFailure(read)).isTrue();
      assertThat(HkjHttpClients.isTransportFailure(new IOException("reset"))).isTrue();
    }

    @Test
    @DisplayName("passes over a body that is not valid JSON, and a bad argument")
    void passesOverOtherFailures() {
      assertThat(
              HkjHttpClients.isTransportFailure(
                  new RestClientException(
                      "Error while extracting response", new IllegalStateException("bad JSON"))))
          .isFalse();
      assertThat(HkjHttpClients.isTransportFailure(new IllegalArgumentException("null id")))
          .isFalse();
    }

    @Test
    @DisplayName("passes over a failure that reports an interrupt, though an IOException")
    void passesOverAnInterrupt() {
      Throwable interruptedRead =
          new RestClientException(
              "Error while extracting response", new InterruptedIOException("interrupted"));
      Throwable interruptedWait =
          new ResourceAccessException("I/O error", new IOException(new InterruptedException()));

      assertThat(HkjHttpClients.isTransportFailure(interruptedRead)).isFalse();
      assertThat(HkjHttpClients.isTransportFailure(interruptedWait)).isFalse();
    }

    @Test
    @DisplayName("selects a timeout, which an InterruptedIOException subclass reports")
    void selectsATimeout() {
      Throwable timedOut =
          new RestClientException(
              "Error while extracting response", new SocketTimeoutException("read timed out"));
      // HttpClient 5 reports its wait for a pooled connection running out this way
      Throwable leaseTimedOut =
          new ResourceAccessException(
              "I/O error", new InterruptedIOException("lease timed out") {});

      assertThat(HkjHttpClients.isTransportFailure(timedOut)).isTrue();
      assertThat(HkjHttpClients.isTransportFailure(leaseTimedOut)).isTrue();
    }

    @Test
    @DisplayName("selects Netty's read and write timeouts, which are unchecked")
    void selectsANettyTimeout() {
      Throwable bodyStalled =
          new RestClientException(
              "Error while extracting response",
              new IllegalStateException(ReadTimeoutException.INSTANCE));

      assertThat(HkjHttpClients.isTransportFailure(bodyStalled)).isTrue();
      assertThat(HkjHttpClients.isTransportFailure(ReadTimeoutException.INSTANCE)).isTrue();
      assertThat(HkjHttpClients.isTransportFailure(WriteTimeoutException.INSTANCE)).isTrue();
    }

    @Test
    @DisplayName("ends on a chain whose causes loop")
    void endsOnALoop() {
      IllegalStateException first = new IllegalStateException("first");
      IllegalStateException second = new IllegalStateException("second", first);
      first.initCause(second);

      assertThat(HkjHttpClients.isTransportFailure(first)).isFalse();
    }

    @Test
    @DisplayName("refuses a null failure")
    void refusesNull() {
      assertThatThrownBy(() -> HkjHttpClients.isTransportFailure(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("failure must not be null");
    }
  }

  /** {@link NeverSentTest} has what each client throws. */
  @Nested
  @DisplayName("neverSent")
  class NeverSent {

    @Test
    @DisplayName("selects a failure to connect, however deep")
    void selectsAFailureToConnect() {
      Throwable refused =
          new ResourceAccessException(
              "I/O error", new IOException(new IOException(new ConnectException("refused"))));

      assertThat(HkjHttpClients.neverSent(refused)).isTrue();
      assertThat(
              HkjHttpClients.neverSent(
                  new ResourceAccessException(
                      "I/O error", new UnknownHostException("orders.test"))))
          .isTrue();
    }

    @Test
    @DisplayName("passes over a transport failure that says nothing of the request")
    void passesOverOtherFailures() {
      assertThat(HkjHttpClients.neverSent(new ResourceAccessException("I/O error"))).isFalse();
      assertThat(
              HkjHttpClients.neverSent(
                  new ResourceAccessException(
                      "I/O error", new SocketTimeoutException("timed out"))))
          .isFalse();
      assertThat(HkjHttpClients.neverSent(new IllegalArgumentException("null id"))).isFalse();
    }

    @Test
    @DisplayName("passes over a failure to decode an answer, though it holds an unknown host")
    void passesOverAnUndecodableAnswer() {
      assertThat(
              HkjHttpClients.neverSent(
                  new RestClientException(
                      "extracting the response", new UnknownHostException("printer.test"))))
          .isFalse();
    }

    @Test
    @DisplayName("passes over a failure that reports an interrupt, though it never connected")
    void passesOverAnInterrupt() {
      ConnectException interrupted = new ConnectException("interrupted");
      interrupted.initCause(new InterruptedException());

      assertThat(HkjHttpClients.neverSent(new ResourceAccessException("I/O error", interrupted)))
          .isFalse();
    }
  }

  @Nested
  @DisplayName("retryAfter")
  class RetryAfter {

    /** An application's own exception, which names a wait the header does not. */
    private static final class Limited extends RestClientResponseException
        implements RetryAfterHint {

      private final Optional<Duration> hint;

      Limited(Optional<Duration> hint, RestClientResponseException response) {
        super("limited", 429, "Too Many Requests", response.getResponseHeaders(), null, null);
        this.hint = hint;
      }

      @Override
      public Optional<Duration> retryAfterHint() {
        return hint;
      }
    }

    @Test
    @DisplayName("reads the Retry-After of an error response Spring threw")
    void readsAResponse() {
      assertThat(HkjHttpClients.retryAfter(response(HttpStatus.TOO_MANY_REQUESTS, "30")))
          .contains(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("resolves a date when it is asked, and never to a negative wait")
    void resolvesADate() {
      String nextHour =
          DateTimeFormatter.RFC_1123_DATE_TIME.format(
              ZonedDateTime.now(ZoneOffset.UTC).plusHours(1));

      assertThat(HkjHttpClients.retryAfter(response(HttpStatus.SERVICE_UNAVAILABLE, nextHour)))
          .hasValueSatisfying(
              wait ->
                  assertThat(wait).isBetween(Duration.ofSeconds(3540), Duration.ofSeconds(3600)));
      assertThat(
              HkjHttpClients.retryAfter(
                  response(HttpStatus.SERVICE_UNAVAILABLE, "Wed, 21 Oct 2015 07:28:00 GMT")))
          .contains(Duration.ZERO);
    }

    @Test
    @DisplayName("is empty for a response with no Retry-After, or with no headers")
    void emptyWithoutTheHeader() {
      assertThat(HkjHttpClients.retryAfter(response(HttpStatus.SERVICE_UNAVAILABLE, ""))).isEmpty();
      assertThat(
              HkjHttpClients.retryAfter(
                  new RestClientResponseException("none", 503, "none", null, null, null)))
          .isEmpty();
    }

    @Test
    @DisplayName("reads what RetryAfterHint.read reads, a thrown failure or a decoded error")
    void readsAHint() {
      HttpHeaders headers = new HttpHeaders();
      headers.add(HttpHeaders.RETRY_AFTER, "12");
      ClientErrorResponse page = new ClientErrorResponse(HttpStatus.BAD_GATEWAY, "<html>", headers);
      RetryAfterHint error = () -> Optional.of(Duration.ofSeconds(7));

      assertThat(HkjHttpClients.retryAfter(new ResponseErrorDecodeException(page, null)))
          .contains(Duration.ofSeconds(12));
      assertThat(HkjHttpClients.retryAfter(error)).contains(Duration.ofSeconds(7));
      assertThat(HkjHttpClients.retryAfter(new IOException("reset"))).isEmpty();
    }

    @Test
    @DisplayName("reads an exception's own hint before its header")
    void anOwnHintComesFirst() {
      RestClientResponseException asks30 = response(HttpStatus.TOO_MANY_REQUESTS, "30");

      assertThat(HkjHttpClients.retryAfter(new Limited(Optional.of(Duration.ofSeconds(7)), asks30)))
          .contains(Duration.ofSeconds(7));
      assertThat(HkjHttpClients.retryAfter(new Limited(Optional.empty(), asks30)))
          .contains(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("gives a copy's policy the wait of a response the copy selected")
    void readsASelectedResponse() {
      Exchange exchange = new Exchange(response(HttpStatus.SERVICE_UNAVAILABLE, "30"));
      List<RetryEvent> events = new ArrayList<>();
      RetryPolicy policy =
          THREE_TIMES
              .delayFrom(HkjHttpClients::retryAfter)
              .withMaxDelay(Duration.ofMillis(1))
              .onRetry(events::add);

      assertThat(ExchangeRetry.of(UNAVAILABLE, policy).repeating(exchange).get())
          .isEqualTo("answer");
      assertThat(events)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.delaySource()).isEqualTo(RetryEvent.DelaySource.HINT);
                assertThat(HkjHttpClients.retryAfter(event.lastException()))
                    .contains(Duration.ofSeconds(30));
              });
    }

    @Test
    @DisplayName("refuses a null value")
    void refusesNull() {
      assertThatThrownBy(() -> HkjHttpClients.retryAfter(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("value must not be null");
    }
  }

  @Test
  @DisplayName("refuses a null argument, whatever the client")
  void refusesNull() {
    Runnable client = () -> {};

    assertThatThrownBy(() -> HkjHttpClients.withRetry(null, UNAVAILABLE, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("client must not be null");
    assertThatThrownBy(
            () ->
                HkjHttpClients.withRetry(
                    client, (Predicate<ClientErrorResponse>) null, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("retryOn must not be null");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(client, (RetryOn) null, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("retryOn must not be null");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(client, UNAVAILABLE, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("policy must not be null");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(null, UNAVAILABLE, THREE_TIMES, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("client must not be null");
    assertThatThrownBy(
            () ->
                HkjHttpClients.withRetry(
                    client, (Predicate<ClientErrorResponse>) null, THREE_TIMES, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("retryOn must not be null");
    assertThatThrownBy(
            () -> HkjHttpClients.withRetry(client, (RetryOn) null, THREE_TIMES, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("retryOn must not be null");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(client, UNAVAILABLE, null, THREE_TIMES))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("policy must not be null");
    assertThatThrownBy(() -> HkjHttpClients.withRetry(client, UNAVAILABLE, THREE_TIMES, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("unsentPolicy must not be null");
  }
}
