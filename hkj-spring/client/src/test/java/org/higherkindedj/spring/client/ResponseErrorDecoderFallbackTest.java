// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import com.fasterxml.jackson.annotation.JacksonInject;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link ResponseErrorDecoder#onUndecodable} over the responses a deployed service gets from what
 * stands in front of the one it calls: an empty refusal, a proxy's page, another server's JSON and
 * an envelope cut short.
 */
@DisplayName("ResponseErrorDecoder.onUndecodable")
class ResponseErrorDecoderFallbackTest {

  @JsonTypeInfo(
      use = JsonTypeInfo.Id.NAME,
      property = "type",
      visible = true,
      defaultImpl = AppError.Other.class)
  @JsonSubTypes(@JsonSubTypes.Type(value = AppError.NotFound.class, name = "NotFound"))
  sealed interface AppError {

    record NotFound(@JacksonInject(ClientErrorResponse.STATUS) int status, String message)
        implements AppError {}

    record Other(
        @JacksonInject(ClientErrorResponse.STATUS) int status,
        @Nullable String type,
        String message)
        implements AppError {}

    record Unread(int status) implements AppError {}

    static Maybe<AppError> always(ClientErrorResponse response) {
      return Maybe.just(new Unread(response.statusValue()));
    }

    static Maybe<AppError> refusalsOnly(ClientErrorResponse response) {
      return response.status().is4xxClientError() ? always(response) : Maybe.nothing();
    }
  }

  private static final String HTML = "<html><body><h1>502 Bad Gateway</h1></body></html>";
  private static final String FOREIGN =
      "{\"timestamp\":\"2026-11-20T09:00:00Z\",\"status\":404,\"error\":\"Not Found\"}";
  private static final String CUT_SHORT = "{\"success\":false,\"error\":{\"type\":\"NotF";

  private final JsonResponseErrorDecoderFactory factory =
      new JsonResponseErrorDecoderFactory(JsonMapper.builder().build());

  private static ClientErrorResponse response(int status, @Nullable String body) {
    return new ClientErrorResponse(HttpStatus.valueOf(status), body, null);
  }

  private static String envelope(String type) {
    return "{\"success\":false,\"error\":{\"type\":\"" + type + "\",\"message\":\"m\"}}";
  }

  @ParameterizedTest(name = "{0}: {1}")
  @CsvSource(
      quoteCharacter = '`',
      value = {
        "401,",
        "403,`  `",
        "404,`" + FOREIGN + "`",
        "502,`" + HTML + "`",
        "503,`" + CUT_SHORT + "`",
        "500,`{\"success\":false,\"error\":null}`"
      })
  @DisplayName("a body that cannot be decoded becomes what the fallback says, status included")
  void undecodableBecomesTheFallback(int status, @Nullable String body) {
    ResponseErrorDecoder<AppError> decoder =
        factory.create(AppError.class).onUndecodable(AppError::always);

    assertThat(decoder.decode(response(status, body))).isEqualTo(new AppError.Unread(status));
  }

  @Test
  @DisplayName("a body that decodes never reaches the fallback")
  void decodableNeverReachesTheFallback() {
    ResponseErrorDecoder<AppError> decoder =
        factory
            .create(AppError.class)
            .onUndecodable(
                response -> {
                  throw new AssertionError("asked about " + response);
                });

    assertThat(decoder.decode(response(404, envelope("NotFound"))))
        .isEqualTo(new AppError.NotFound(404, "m"));
    assertThat(decoder.decode(response(410, envelope("Gone"))))
        .isEqualTo(new AppError.Other(410, "Gone", "m"));
  }

  @Test
  @DisplayName("another server's JSON object that binds, nulls and all, is a decoded error too")
  void foreignObjectThatBindsIsDecoded() {
    ResponseErrorDecoder<AppError> decoder =
        factory.create(AppError.class).onUndecodable(AppError::always);

    assertThat(decoder.decode(response(502, "{\"message\":\"Internal server error\"}")))
        .isEqualTo(new AppError.Other(502, null, "Internal server error"));
  }

  @Test
  @DisplayName("a required component that such an object lacks sends it to the fallback")
  void aRequiredComponentRefusesAForeignObject() {
    record Strict(@JsonProperty(required = true) String code, @Nullable String message) {}
    ResponseErrorDecoder<Strict> decoder =
        factory.create(Strict.class).onUndecodable(response -> Maybe.just(new Strict("-", null)));

    assertThat(decoder.decode(response(502, "{\"message\":\"Internal server error\"}")))
        .isEqualTo(new Strict("-", null));
    assertThat(decoder.decode(response(409, "{\"code\":\"taken\",\"message\":\"m\"}")))
        .isEqualTo(new Strict("taken", "m"));
  }

  @Test
  @DisplayName("it covers a status mapping's decoder, global or an @OnStatus's")
  void coversStatusMappings() {
    ResponseErrorDecoder<AppError> global =
        new JsonResponseErrorDecoderFactory(
                JsonMapper.builder().build(), Map.of(404, AppError.NotFound.class))
            .create(AppError.class)
            .onUndecodable(AppError::always);
    ResponseErrorDecoder<AppError> onStatus =
        ResponseErrorDecoders.<AppError>forDefault(factory, AppError.class)
            .on(404, AppError.NotFound.class)
            .build()
            .onUndecodable(AppError::always);

    assertThat(global.decode(response(404, null))).isEqualTo(new AppError.Unread(404));
    assertThat(onStatus.decode(response(404, null))).isEqualTo(new AppError.Unread(404));
    // A mapped type that does decode is given the status, as the declared type is.
    AppError.NotFound notFound = new AppError.NotFound(404, "m");
    assertThat(global.decode(response(404, envelope("NotFound")))).isEqualTo(notFound);
    assertThat(onStatus.decode(response(404, envelope("NotFound")))).isEqualTo(notFound);
  }

  @Test
  @DisplayName("a fallback that declines throws the decoder's own exception, Retry-After included")
  void decliningThrowsTheDecodersException() {
    HttpHeaders headers = new HttpHeaders();
    headers.add(HttpHeaders.RETRY_AFTER, "30");
    ClientErrorResponse unavailable =
        new ClientErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, HTML, headers);
    ResponseErrorDecodeException thrown = new ResponseErrorDecodeException(unavailable, null);
    ResponseErrorDecoder<AppError> decoder =
        response -> {
          throw thrown;
        };

    assertThatThrownBy(() -> decoder.onUndecodable(AppError::refusalsOnly).decode(unavailable))
        .isSameAs(thrown);
    assertThat(thrown.retryAfterHint()).contains(Duration.ofSeconds(30));
  }

  @Test
  @DisplayName("only a decode failure asks the fallback: any other exception is thrown as it is")
  void otherExceptionsPropagate() {
    IllegalStateException bug = new IllegalStateException("bug");
    ResponseErrorDecoder<AppError> decoder =
        response -> {
          throw bug;
        };

    assertThatThrownBy(
            () -> decoder.onUndecodable(AppError::always).decode(response(500, "anything")))
        .isSameAs(bug);
  }

  @Test
  @DisplayName("gives a fallback of two arguments the decoder's exception, with its cause")
  void givesTheFailure() {
    AtomicReference<ResponseErrorDecodeException> seen = new AtomicReference<>();
    ResponseErrorDecoder<AppError> decoder =
        factory
            .create(AppError.class)
            .onUndecodable(
                (response, undecodable) -> {
                  seen.set(undecodable);
                  return response.status().is4xxClientError()
                      ? Maybe.just(new AppError.Unread(response.statusValue()))
                      : Maybe.nothing();
                });

    assertThat(decoder.decode(response(404, "<html>"))).isEqualTo(new AppError.Unread(404));
    assertThat(seen.get().status()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(seen.get()).hasCauseInstanceOf(JacksonException.class);
    assertThatThrownBy(() -> decoder.decode(response(502, "<html>"))).isSameAs(seen.get());
  }

  @Test
  @DisplayName("refuses a null fallback at once, and one that returns null when it is asked")
  void refusesNull() {
    ResponseErrorDecoder<AppError> decoder = factory.create(AppError.class);

    assertThatThrownBy(
            () -> decoder.onUndecodable((Function<ClientErrorResponse, Maybe<AppError>>) null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("fallback must not be null");
    assertThatThrownBy(
            () ->
                decoder.onUndecodable(
                    (BiFunction<ClientErrorResponse, ResponseErrorDecodeException, Maybe<AppError>>)
                        null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("fallback must not be null");
    assertThatThrownBy(() -> decoder.onUndecodable(response -> null).decode(response(401, null)))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("the onUndecodable fallback must not return null")
        .satisfies(thrown -> assertThatCarries(thrown, HttpStatus.UNAUTHORIZED));
  }

  @Test
  @DisplayName("what the fallback throws is thrown, and carries the response it was asked about")
  void aFailingFallbackKeepsTheResponse() {
    IllegalStateException bug = new IllegalStateException("bug");
    ResponseErrorDecoder<AppError> decoder =
        factory
            .create(AppError.class)
            .onUndecodable(
                response -> {
                  throw bug;
                });

    assertThatThrownBy(() -> decoder.decode(response(502, HTML)))
        .isSameAs(bug)
        .satisfies(thrown -> assertThatCarries(thrown, HttpStatus.BAD_GATEWAY));
  }

  @Test
  @DisplayName("a fallback that throws the decoder's own exception throws it as it is")
  void aFallbackThatThrowsTheDecodersException() {
    ResponseErrorDecodeException thrown =
        new ResponseErrorDecodeException(response(502, HTML), null);
    ResponseErrorDecoder<AppError> decoder =
        response -> {
          throw thrown;
        };

    assertThatThrownBy(
            () ->
                decoder
                    .onUndecodable(response -> Maybe.just(decoder.decode(response)))
                    .decode(response(502, HTML)))
        .isSameAs(thrown);
  }

  private static void assertThatCarries(Throwable thrown, HttpStatus status) {
    assertThat(thrown.getSuppressed())
        .singleElement()
        .isInstanceOfSatisfying(
            ResponseErrorDecodeException.class,
            undecodable -> assertThat(undecodable.status()).isEqualTo(status));
  }

  @Test
  @DisplayName("fallbacks chain: the next is asked about what the one before declined")
  void fallbacksChain() {
    ResponseErrorDecoder<AppError> decoder =
        factory
            .create(AppError.class)
            .onUndecodable(AppError::refusalsOnly)
            .onUndecodable(response -> Maybe.just(new AppError.Other(0, "outage", "")));

    assertThat(decoder.decode(response(401, null))).isEqualTo(new AppError.Unread(401));
    assertThat(decoder.decode(response(502, HTML))).isEqualTo(new AppError.Other(0, "outage", ""));
  }

  @Test
  @DisplayName("through the exchange translators, a refusal is a Left and an outage still throws")
  void throughTheTranslators() {
    ResponseErrorDecoder<AppError> decoder =
        factory.create(AppError.class).onUndecodable(AppError::refusalsOnly);

    assertThatEither(HkjClientExchange.either(refusing(401, ""), decoder).run())
        .hasLeft(new AppError.Unread(401));
    assertThatThrownBy(() -> HkjClientExchange.either(refusing(502, HTML), decoder))
        .isInstanceOf(ResponseErrorDecodeException.class);
    assertThatTry(HkjClientExchange.eitherVTask(refusing(401, ""), decoder).runSafe())
        .hasValue(Either.left(new AppError.Unread(401)));
    assertThatTry(HkjClientExchange.eitherVTask(refusing(502, HTML), decoder).runSafe())
        .isFailure();
  }

  @ParameterizedTest(
      name = "{0}, with a fallback that declines a 5xx: {1}; one that never does: {2}")
  @CsvSource({"401, CLOSED, CLOSED", "502, OPEN, CLOSED"})
  @DisplayName("a circuit breaker opens for a run of outages only where the fallback declines them")
  void breakerCountsWhatTheFallbackDeclines(
      int status, CircuitBreaker.Status declining, CircuitBreaker.Status never) {
    ResponseErrorDecoder<AppError> decoder = factory.create(AppError.class);

    assertThat(breakerAfterThree(status, decoder.onUndecodable(AppError::refusalsOnly)))
        .isEqualTo(declining);
    assertThat(breakerAfterThree(status, decoder.onUndecodable(AppError::always))).isEqualTo(never);
  }

  @ParameterizedTest(name = "{0}: {1} request(s)")
  @CsvSource({"401, 1", "502, 3"})
  @DisplayName("a path's own retry sends a refusal once, and repeats the outage it declines")
  void retryRepeatsWhatTheFallbackDeclines(int status, int requests) {
    AtomicInteger sent = new AtomicInteger();
    Supplier<ResponseEntity<String>> refusing = refusing(status, "");
    VTaskPath<Either<AppError, String>> call =
        HkjClientExchange.eitherVTask(
            () -> {
              sent.incrementAndGet();
              return refusing.get();
            },
            factory.create(AppError.class).onUndecodable(AppError::refusalsOnly));

    Path.vresult(call.run())
        .withRetry(error -> false, RetryPolicy.fixed(3, Duration.ZERO))
        .run()
        .runSafe();

    assertThat(sent).hasValue(requests);
  }

  private static CircuitBreaker.Status breakerAfterThree(
      int status, ResponseErrorDecoder<AppError> decoder) {
    CircuitBreaker breaker =
        CircuitBreaker.create(CircuitBreakerConfig.builder().failureThreshold(3).build());
    VTaskPath<Either<AppError, String>> call =
        HkjClientExchange.eitherVTask(refusing(status, ""), decoder).withCircuitBreaker(breaker);
    for (int i = 0; i < 3; i++) {
      call.runSafe();
    }
    return breaker.currentStatus();
  }

  private static Supplier<ResponseEntity<String>> refusing(int status, String body) {
    return () -> {
      throw new RestClientResponseException(
          "refused",
          HttpStatus.valueOf(status),
          "refused",
          new HttpHeaders(),
          body.getBytes(StandardCharsets.UTF_8),
          StandardCharsets.UTF_8);
    };
  }
}
