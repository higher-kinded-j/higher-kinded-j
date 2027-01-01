// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.fasterxml.jackson.annotation.JacksonInject;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryEvent.DelaySource;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The wait a retry written around one call is given, for each way an error response with a {@code
 * Retry-After} reaches it. Where an error could work the wait out again, it gives one far from the
 * header's, so the wait shows which of the two was read.
 */
@DisplayName("A retry around one call waits as the response's Retry-After asks")
class RetryAroundOneCallTest {

  record Stock(int left) {}

  /** What a gateway sends, bound whole. */
  record Refused(
      String message, @JacksonInject(ClientErrorResponse.RETRY_AFTER) @Nullable Duration retryAfter)
      implements RetryAfterHint {
    @Override
    public Optional<Duration> retryAfterHint() {
      return Optional.ofNullable(retryAfter);
    }
  }

  /** An error that a server sends with a delay in seconds. */
  record Throttled(
      int retryAfterSeconds,
      @JacksonInject(ClientErrorResponse.RETRY_AFTER) Optional<Duration> retryAfterHint)
      implements HttpHeaderCarrier, RetryAfterHint {
    @Override
    public Map<String, String> headers() {
      return Map.of(HttpHeaders.RETRY_AFTER, Integer.toString(retryAfterSeconds));
    }
  }

  /** An error that a server sends with a date, which it works out from the clock. */
  record Busy(
      String message,
      @JacksonInject(ClientErrorResponse.RETRY_AFTER) Optional<Duration> retryAfterHint)
      implements HttpHeaderCarrier, RetryAfterHint {
    @Override
    public Map<String, String> headers() {
      return Map.of(HttpHeaders.RETRY_AFTER, inSeconds(5));
    }
  }

  private static final Duration BACKOFF = Duration.ofMillis(50);

  private final JsonMapper mapper = JsonMapper.builder().build();
  private final List<RetryEvent> events = new CopyOnWriteArrayList<>();

  /** Two attempts. The listener stops the retry as it starts to wait, so that no test does. */
  private final RetryPolicy policy =
      RetryPolicy.fixed(2, BACKOFF)
          .withMaxDelay(Duration.ofDays(1))
          .onRetry(
              event -> {
                events.add(event);
                throw (RuntimeException) event.lastException();
              });

  private MockRestServiceServer server;
  private RestClient rest;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://shop.test");
    server = MockRestServiceServer.bindTo(builder).build();
    rest = builder.build();
  }

  private static String inSeconds(long seconds) {
    return DateTimeFormatter.RFC_1123_DATE_TIME.format(
        Instant.now().plusSeconds(seconds).atZone(ZoneOffset.UTC));
  }

  private void answer(HttpStatus status, String retryAfter, String body) {
    server
        .expect(requestTo("http://shop.test/stock"))
        .andRespond(
            withStatus(status)
                .header(HttpHeaders.RETRY_AFTER, retryAfter)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body));
  }

  private ResponseEntity<Stock> stock() {
    return rest.get().uri("/stock").retrieve().toEntity(Stock.class);
  }

  private <E> EitherPath<E, Stock> stock(Class<E> errorType) {
    return HkjClientExchange.either(this::stock, new JsonResponseErrorDecoder<>(mapper, errorType));
  }

  private RetryEvent event() {
    server.verify();
    assertThat(events).hasSize(1);
    return events.getFirst();
  }

  private void assertHinted(Duration wait) {
    assertThat(event().delaySource()).isEqualTo(DelaySource.HINT);
    assertThat(event().nextDelay()).isEqualTo(wait);
  }

  @Nested
  @DisplayName("where Spring's own exception carries it")
  class SpringsException {

    @Test
    @DisplayName("a MaybePath method's 429, read by retryAfter")
    void maybePath() {
      answer(HttpStatus.TOO_MANY_REQUESTS, "30", "{\"message\":\"Too Many Requests\"}");

      assertThatThrownBy(
              () ->
                  Retry.execute(
                      policy.delayFrom(HkjHttpClients::retryAfter),
                      () -> HkjClientExchange.maybe(RetryAroundOneCallTest.this::stock)))
          .isInstanceOf(HttpClientErrorException.TooManyRequests.class);

      assertHinted(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("a stream's 503 as it opens, read by retryAfter")
    void stream() {
      answer(HttpStatus.SERVICE_UNAVAILABLE, "30", "{}");

      assertThatThrownBy(
              () ->
                  HkjClientExchange.vstream(
                          () -> rest.get().uri("/stock").retrieve().body(InputStream.class),
                          Stock.class,
                          mapper)
                      .toList()
                      .withRetry(policy.delayFrom(HkjHttpClients::retryAfter))
                      .unsafeRun())
          .hasMessageContaining("503");

      assertHinted(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("RetryAfterHint.read finds none there, so the backoff decides")
    void notByTheHintAlone() {
      answer(HttpStatus.TOO_MANY_REQUESTS, "30", "{}");

      assertThatThrownBy(
              () ->
                  Retry.execute(
                      policy.delayFrom(RetryAfterHint::read),
                      () -> HkjClientExchange.maybe(RetryAroundOneCallTest.this::stock)))
          .isInstanceOf(HttpClientErrorException.TooManyRequests.class);

      assertThat(event().delaySource()).isEqualTo(DelaySource.BACKOFF);
      assertThat(event().nextDelay()).isEqualTo(BACKOFF);
    }
  }

  @Nested
  @DisplayName("where the decoded error asked for it")
  class DecodedError {

    private <E> void retry(Class<E> errorType, Function<Object, Optional<Duration>> hint) {
      Predicate<E> any = _ -> true;
      assertThat(
              EitherPath.withRetry(() -> stock(errorType), any, policy.delayFrom(hint::apply))
                  .run()
                  .getLeft())
          .isInstanceOf(errorType);
    }

    @Test
    @DisplayName("a JSON body with no error node")
    void boundWhole() {
      answer(HttpStatus.SERVICE_UNAVAILABLE, "30", "{\"message\":\"Too Many Requests\"}");

      retry(Refused.class, RetryAfterHint::read);

      assertHinted(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("an envelope whose error carries a delay in seconds: the header's is the wait")
    void envelopeWithSeconds() {
      answer(
          HttpStatus.TOO_MANY_REQUESTS,
          "30",
          "{\"success\":false,\"error\":{\"retryAfterSeconds\":5}}");

      retry(Throttled.class, RetryAfterHint::read);

      assertHinted(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("an envelope whose error works a date out: the time left until the header's date")
    void envelopeWithADate() {
      answer(
          HttpStatus.SERVICE_UNAVAILABLE,
          inSeconds(3600),
          "{\"success\":false,\"error\":{\"message\":\"busy\"}}");

      retry(Busy.class, RetryAfterHint::read);

      assertThat(event().delaySource()).isEqualTo(DelaySource.HINT);
      assertThat(event().nextDelay()).isBetween(Duration.ofSeconds(3540), Duration.ofSeconds(3600));
    }

    @Test
    @DisplayName("for a policy given retryAfter too")
    void byRetryAfter() {
      answer(HttpStatus.SERVICE_UNAVAILABLE, "30", "{\"message\":\"Too Many Requests\"}");

      retry(Refused.class, HkjHttpClients::retryAfter);

      assertHinted(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("for a VTaskPath method's result, made a VResultPath")
    void deferred() {
      answer(HttpStatus.SERVICE_UNAVAILABLE, "30", "{\"message\":\"Too Many Requests\"}");

      assertThat(
              Path.vresult(
                      HkjClientExchange.eitherVTask(
                              RetryAroundOneCallTest.this::stock,
                              new JsonResponseErrorDecoder<>(mapper, Refused.class))
                          .run())
                  .withRetry(_ -> true, policy.delayFrom(RetryAfterHint::read))
                  .unsafeRun()
                  .getLeft())
          .isEqualTo(new Refused("Too Many Requests", Duration.ofSeconds(30)));

      assertHinted(Duration.ofSeconds(30));
    }
  }
}
