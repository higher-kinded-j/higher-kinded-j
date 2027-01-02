// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.spring.client.ExchangeRetryTest.THREE_TIMES;
import static org.higherkindedj.spring.client.ExchangeRetryTest.UNAVAILABLE;
import static org.higherkindedj.spring.client.ExchangeRetryTest.response;

import java.io.InterruptedIOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.client.ExchangeRetryTest.Exchange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientResponseException;

@DisplayName("RetryOn")
class RetryOnTest {

  private record Busy(String queue) {}

  private static final RetryOn ANY_BUSY = RetryOn.error(Busy.class, _ -> true);

  private final List<ClientErrorResponse> decoded = new CopyOnWriteArrayList<>();
  private int calls;

  /** Decodes each response into an error of its own. */
  private Busy decode(ClientErrorResponse response) {
    decoded.add(response);
    return new Busy("q" + decoded.size());
  }

  private <T> Supplier<T> failing(RuntimeException failure) {
    return () -> {
      calls++;
      throw failure;
    };
  }

  private static ExchangeRetry retry(RetryOn retryOn) {
    return ExchangeRetry.of(retryOn, THREE_TIMES);
  }

  @Nested
  @DisplayName("gives every kind of path the error the last response decoded into")
  class EveryPathKind {

    private final ExchangeRetry retry = retry(ANY_BUSY);
    private final RestClientResponseException busy = response(HttpStatus.SERVICE_UNAVAILABLE, "");

    @Test
    @DisplayName("either")
    void either() {
      Supplier<ResponseEntity<String>> exchange =
          retry.repeating(failing(busy), RetryOnTest.this::decode);

      assertThatEither(HkjClientExchange.either(exchange, RetryOnTest.this::decode).run())
          .hasLeft(new Busy("q3"));
      assertThat(calls).isEqualTo(3);
    }

    @Test
    @DisplayName("eitherUnit")
    void eitherUnit() {
      Supplier<ResponseEntity<Unit>> exchange =
          retry.repeating(failing(busy), RetryOnTest.this::decode);

      assertThatEither(HkjClientExchange.eitherUnit(exchange, RetryOnTest.this::decode).run())
          .hasLeft(new Busy("q3"));
      assertThat(calls).isEqualTo(3);
    }

    @Test
    @DisplayName("eitherVTask")
    void eitherVTask() {
      Supplier<ResponseEntity<String>> exchange =
          retry.repeating(failing(busy), RetryOnTest.this::decode);

      assertThatEither(
              HkjClientExchange.eitherVTask(exchange, RetryOnTest.this::decode).unsafeRun())
          .hasLeft(new Busy("q3"));
      assertThat(calls).isEqualTo(3);
    }

    @Test
    @DisplayName("eitherVTaskUnit")
    void eitherVTaskUnit() {
      Supplier<ResponseEntity<Unit>> exchange =
          retry.repeating(failing(busy), RetryOnTest.this::decode);

      assertThatEither(
              HkjClientExchange.eitherVTaskUnit(exchange, RetryOnTest.this::decode).unsafeRun())
          .hasLeft(new Busy("q3"));
      assertThat(calls).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("where the answers differ from one attempt to the next")
  class ChangingAnswers {

    /** Selects a 503, and throws on a 409, by the queue each is decoded into. */
    private final RetryOn rule =
        RetryOn.error(
            Busy.class,
            error -> {
              if (error.queue().equals("409")) {
                throw new IllegalStateException("rule");
              }
              return error.queue().equals("503");
            });

    private final RestClientResponseException selected =
        response(HttpStatus.SERVICE_UNAVAILABLE, "");
    private final RestClientResponseException unselected = response(HttpStatus.NOT_FOUND, "");
    private final RestClientResponseException conflict = response(HttpStatus.CONFLICT, "");

    private Either<Busy, String> run(Exchange exchange) {
      ResponseErrorDecoder<Busy> decoder =
          response -> new Busy(String.valueOf(response.statusValue()));
      Supplier<ResponseEntity<String>> repeated =
          retry(rule).repeating(() -> ResponseEntity.ok(exchange.get()), decoder);
      return HkjClientExchange.either(repeated, decoder).run();
    }

    @Test
    @DisplayName("gives the success a selected response is followed by")
    void thenASuccess() {
      Exchange exchange = new Exchange(selected);

      assertThatEither(run(exchange)).hasRight("answer");
      assertThat(exchange.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("gives an error the rule passes over, on the last attempt too")
    void thenAnUnselectedError() {
      Exchange second = new Exchange(selected, unselected);
      Exchange last = new Exchange(selected, selected, unselected);

      assertThatEither(run(second)).hasLeft(new Busy("404"));
      assertThat(second.calls()).isEqualTo(2);
      assertThatEither(run(last)).hasLeft(new Busy("404"));
      assertThat(last.calls()).isEqualTo(3);
    }

    @Test
    @DisplayName("gives what the rule throws, on the last attempt too")
    void thenTheRuleThrows() {
      Exchange second = new Exchange(selected, conflict);
      Exchange last = new Exchange(selected, selected, conflict);

      assertThatThrownBy(() -> run(second))
          .isExactlyInstanceOf(IllegalStateException.class)
          .hasMessage("rule");
      assertThat(second.calls()).isEqualTo(2);
      assertThatThrownBy(() -> run(last))
          .isExactlyInstanceOf(IllegalStateException.class)
          .hasMessage("rule");
      assertThat(last.calls()).isEqualTo(3);
    }
  }

  @Test
  @DisplayName("throws an Error of the rule or of the decoder once, as it was thrown")
  void anErrorIsNotRepeated() {
    AssertionError error = new AssertionError("broken");
    RetryOn rule =
        RetryOn.error(
            Busy.class,
            _ -> {
              throw error;
            });
    ResponseErrorDecoder<Busy> decoder =
        _ -> {
          throw error;
        };
    RestClientResponseException busy = response(HttpStatus.SERVICE_UNAVAILABLE, "");
    Supplier<ResponseEntity<String>> ruled = retry(rule).repeating(failing(busy), this::decode);
    Supplier<ResponseEntity<String>> decoding = retry(ANY_BUSY).repeating(failing(busy), decoder);

    assertThatThrownBy(() -> HkjClientExchange.either(ruled, this::decode)).isSameAs(error);
    assertThat(calls).isEqualTo(1);
    assertThatThrownBy(() -> HkjClientExchange.either(decoding, decoder)).isSameAs(error);
    assertThat(calls).isEqualTo(2);
  }

  @Test
  @DisplayName("leaves what a rule over the raw response throws to the policy, as before")
  void throwingStatusRuleIsRepeated() {
    IllegalStateException thrown = new IllegalStateException("status rule");
    ExchangeRetry retry =
        ExchangeRetry.of(
            _ -> {
              throw thrown;
            },
            THREE_TIMES);

    assertThatThrownBy(
            () -> retry.repeating(failing(response(HttpStatus.CONFLICT, "")), this::decode).get())
        .isInstanceOf(RetryExhaustedException.class)
        .hasCause(thrown);
    assertThat(calls).isEqualTo(3);
  }

  @Test
  @DisplayName("throws what the decoder threw once, though the policy repeats any failure")
  void decoderFailureIsNotRepeated() {
    IllegalStateException undecodable = new IllegalStateException("not JSON");
    ResponseErrorDecoder<Busy> decoder =
        _ -> {
          throw undecodable;
        };
    Supplier<ResponseEntity<String>> exchange =
        retry(ANY_BUSY).repeating(failing(response(HttpStatus.BAD_GATEWAY, "")), decoder);

    assertThatThrownBy(() -> HkjClientExchange.either(exchange, decoder)).isSameAs(undecodable);
    assertThat(calls).isEqualTo(1);
  }

  @Test
  @DisplayName("refuses a decoder that gives null, as the client does with no retry")
  void nullDecodeIsRefused() {
    ResponseErrorDecoder<Busy> decoder = _ -> null;
    Supplier<ResponseEntity<String>> exchange =
        retry(ANY_BUSY).repeating(failing(response(HttpStatus.BAD_GATEWAY, "")), decoder);

    assertThatThrownBy(() -> HkjClientExchange.either(exchange, decoder))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("ResponseErrorDecoder returned null");
    assertThat(calls).isEqualTo(1);
  }

  @Test
  @DisplayName("repeats a thrown failure as the policy says, and decodes nothing")
  void thrownFailuresFollowThePolicy() {
    IllegalStateException refused = new IllegalStateException("refused");
    ExchangeRetry never =
        ExchangeRetry.of(ANY_BUSY, THREE_TIMES.retryIf(IllegalArgumentException.class::isInstance));

    assertThatThrownBy(() -> retry(ANY_BUSY).repeating(failing(refused), this::decode).get())
        .hasCause(refused);
    assertThat(calls).isEqualTo(3);
    assertThatThrownBy(() -> never.repeating(failing(refused), this::decode).get())
        .isSameAs(refused);
    assertThat(calls).isEqualTo(4);
    assertThat(decoded).isEmpty();
  }

  @Test
  @DisplayName("gives the error of a selected response that reports an interrupt, sent once")
  void reportedInterruptIsNotRepeated() {
    RestClientResponseException interrupted = response(HttpStatus.SERVICE_UNAVAILABLE, "");
    interrupted.initCause(new InterruptedIOException("interrupted"));
    Supplier<ResponseEntity<String>> exchange =
        retry(ANY_BUSY).repeating(failing(interrupted), this::decode);

    assertThatEither(HkjClientExchange.either(exchange, this::decode).run())
        .hasLeft(new Busy("q1"));
    assertThat(calls).isEqualTo(1);
  }

  @Test
  @DisplayName("gives the error where a listener stops the retry by rethrowing its failure")
  void listenerRethrowingGivesTheError() {
    RetryPolicy aborting =
        THREE_TIMES.onRetry(
            event -> {
              if (event.lastException() instanceof RuntimeException rethrown) {
                throw rethrown;
              }
            });
    Supplier<ResponseEntity<String>> exchange =
        ExchangeRetry.of(ANY_BUSY, aborting)
            .repeating(failing(response(HttpStatus.SERVICE_UNAVAILABLE, "")), this::decode);

    assertThatEither(HkjClientExchange.either(exchange, this::decode).run())
        .hasLeft(new Busy("q1"));
    assertThat(calls).isEqualTo(1);
  }

  @Test
  @DisplayName("replaces a first otherwise with a second")
  void secondOtherwiseReplacesTheFirst() {
    RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");
    RetryOn replaced = ANY_BUSY.otherwise(UNAVAILABLE).otherwise(_ -> false);

    assertThatThrownBy(() -> retry(replaced).repeating(failing(unavailable)).get())
        .isSameAs(unavailable);
    assertThat(calls).isEqualTo(1);
  }

  @Test
  @DisplayName("leaves a retry over the raw response alone, which never calls the decoder")
  void statusRuleNeverDecodes() {
    RestClientResponseException unavailable = response(HttpStatus.SERVICE_UNAVAILABLE, "");

    assertThatThrownBy(
            () ->
                ExchangeRetry.of(UNAVAILABLE, THREE_TIMES)
                    .repeating(failing(unavailable), this::decode)
                    .get())
        .isSameAs(unavailable);
    assertThat(calls).isEqualTo(3);
    assertThat(decoded).isEmpty();
  }

  @Test
  @DisplayName("refuses null arguments")
  void refusesNull() {
    assertThatThrownBy(() -> RetryOn.error(null, _ -> true))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("errorType must not be null");
    assertThatThrownBy(() -> RetryOn.error(Busy.class, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("rule must not be null");
    assertThatThrownBy(() -> ANY_BUSY.otherwise(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("rule must not be null");
    assertThatThrownBy(() -> ExchangeRetry.none().repeating(null, this::decode))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("exchange must not be null");
    assertThatThrownBy(() -> ExchangeRetry.none().repeating(() -> "answer", null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("decoder must not be null");
  }
}
