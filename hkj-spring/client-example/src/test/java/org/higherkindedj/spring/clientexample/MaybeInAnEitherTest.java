// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.client.HkjHttpClients;
import org.higherkindedj.spring.client.JsonResponseErrorDecoderFactory;
import org.higherkindedj.spring.client.ResponseErrorDecoder;
import org.higherkindedj.spring.client.ResponseErrorDecoderFactory;
import org.higherkindedj.spring.client.RetryOn;
import org.higherkindedj.spring.clientexample.LookupApi.LookupError;
import org.higherkindedj.spring.clientexample.LookupApi.LookupError.Busy;
import org.higherkindedj.spring.clientexample.LookupApi.LookupError.Missing;
import org.higherkindedj.spring.http.ErrorStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The generated {@link LookupApi} client against a server on the loopback address that gives every
 * request the same answer. Each test counts the requests sent and the error responses decoded.
 */
@DisplayName("A generated client method that returns a Maybe inside an Either")
class MaybeInAnEitherTest {

  private static final UserDto ADA = new UserDto("1", "ada@example.com", "Ada", "Lovelace");
  private static final Either<LookupError, Maybe<UserDto>> FOUND = Either.right(Maybe.just(ADA));
  private static final Either<LookupError, Maybe<UserDto>> NOTHING = Either.right(Maybe.nothing());
  private static final Either<LookupError, Maybe<Unit>> THERE =
      Either.right(Maybe.just(Unit.INSTANCE));

  private static final String ADA_JSON =
      "{\"id\":\"1\",\"email\":\"ada@example.com\",\"firstName\":\"Ada\",\"lastName\":\"Lovelace\"}";
  private static final String MISSING_JSON = "{\"success\":false,\"error\":{\"id\":\"1\"}}";
  private static final String BUSY_JSON = "{\"success\":false,\"error\":{\"queue\":\"q1\"}}";

  private final AtomicInteger requests = new AtomicInteger();
  private final AtomicInteger decodes = new AtomicInteger();
  private volatile int status = 200;
  private volatile String body = ADA_JSON;
  private HttpServer server;
  private LookupApi client;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    client = clientWith(Map.of());
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private LookupApi clientWith(Map<Integer, Class<?>> statusErrorMappings) {
    RestClient rest =
        RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
    return new LookupApiClient(
        HttpServiceProxyFactory.builderFor(RestClientAdapter.create(rest))
            .build()
            .createClient(LookupApiHttpExchange.class),
        counting(
            new JsonResponseErrorDecoderFactory(
                JsonMapper.builder().build(), statusErrorMappings)));
  }

  private ResponseErrorDecoderFactory counting(ResponseErrorDecoderFactory factory) {
    return new ResponseErrorDecoderFactory() {
      @Override
      public <E> ResponseErrorDecoder<E> create(Class<E> errorType) {
        return counted(factory.create(errorType));
      }

      @Override
      public <E> ResponseErrorDecoder<E> plain(Class<E> errorType) {
        return counted(factory.plain(errorType));
      }

      private <E> ResponseErrorDecoder<E> counted(ResponseErrorDecoder<E> decoder) {
        return response -> {
          decodes.incrementAndGet();
          return decoder.decode(response);
        };
      }
    };
  }

  private void answer(int status, String body) {
    this.status = status;
    this.body = body;
  }

  private void assertSent(int expectedRequests, int expectedDecodes) {
    assertThat(requests).as("requests sent").hasValue(expectedRequests);
    assertThat(decodes).as("times decoded").hasValue(expectedDecodes);
  }

  @Test
  @DisplayName("gives Just the body of a 2xx")
  void body() {
    assertThat(client.find().run()).isEqualTo(FOUND);
    assertThat(client.findLater().unsafeRun()).isEqualTo(FOUND);
  }

  @ParameterizedTest
  @DisplayName("gives Nothing for a 2xx with no body")
  @ValueSource(ints = {200, 204})
  void noBody(int status) {
    answer(status, "");

    assertThat(client.find().run()).isEqualTo(NOTHING);
    assertThat(client.findLater().unsafeRun()).isEqualTo(NOTHING);
  }

  @ParameterizedTest
  @DisplayName("gives Nothing for a 404, whatever its body, which is not decoded")
  @ValueSource(strings = {"", MISSING_JSON, "<html>gone</html>"})
  void notFound(String body) {
    answer(404, body);

    assertThat(client.find().run()).isEqualTo(NOTHING);
    assertThat(client.findLater().unsafeRun()).isEqualTo(NOTHING);
    assertThat(client.exists().run()).isEqualTo(Either.right(Maybe.nothing()));
    assertThat(client.existsLater().unsafeRun()).isEqualTo(Either.right(Maybe.nothing()));
    assertSent(4, 0);
  }

  @Test
  @DisplayName("gives Nothing for a 404 that a variant's @ErrorStatus declares")
  void variantDoesNotWin() {
    answer(404, MISSING_JSON);

    assertThat(LookupError.Missing.class.getAnnotation(ErrorStatus.class).value()).isEqualTo(404);
    assertThat(client.find().run()).isEqualTo(NOTHING);
    assertSent(1, 0);
  }

  @Test
  @DisplayName("gives Nothing for a 404 that a global mapping names")
  void globalMappingDoesNotWin() {
    answer(404, MISSING_JSON);

    assertThat(clientWith(Map.of(404, Missing.class)).find().run()).isEqualTo(NOTHING);
    assertSent(1, 0);
  }

  @Test
  @DisplayName("gives the decoded error for any other error response")
  void otherErrors() {
    answer(503, BUSY_JSON);

    assertThat(client.find().run()).isEqualTo(Either.left(new Busy("q1")));
    assertThat(client.findLater().unsafeRun()).isEqualTo(Either.left(new Busy("q1")));
    assertThat(client.exists().run()).isEqualTo(Either.left(new Busy("q1")));
    assertThat(client.existsLater().unsafeRun()).isEqualTo(Either.left(new Busy("q1")));
  }

  @ParameterizedTest
  @DisplayName("gives Just a Unit for any 2xx, whatever the body, where the Maybe holds one")
  @CsvSource({"200, '{\"id\":\"1\"}'", "200, ''", "204, ''"})
  void unit(int status, String body) {
    answer(status, body);

    assertThat(client.exists().run()).isEqualTo(THERE);
    assertThat(client.existsLater().unsafeRun()).isEqualTo(THERE);
  }

  @Test
  @DisplayName("with @OnStatus(404), gives the error for a 404 and Nothing for an empty 2xx")
  void onStatus404Wins() {
    answer(404, MISSING_JSON);
    assertThat(client.require().run()).isEqualTo(Either.left(new Missing("1")));

    answer(204, "");
    assertThat(client.require().run()).isEqualTo(NOTHING);
  }

  @Nested
  @DisplayName("on a copy that retries")
  class Retrying {

    /** Three attempts, with no wait. */
    private final RetryPolicy policy = RetryPolicy.fixed(3, Duration.ZERO);

    private final RetryOn anyError = RetryOn.error(LookupError.class, _ -> true);

    @Test
    @DisplayName("sends a 404 that means Nothing once, though the error rule selects every error")
    void errorRuleDoesNotSeeIt() {
      answer(404, MISSING_JSON);
      LookupApi lookups = HkjHttpClients.withRetry(client, anyError, policy);

      assertThat(lookups.find().run()).isEqualTo(NOTHING);
      assertThat(lookups.findLater().unsafeRun()).isEqualTo(NOTHING);
      assertSent(2, 0);
    }

    @Test
    @DisplayName("leaves such a 404 to the otherwise rule")
    void otherwiseSeesIt() {
      answer(404, MISSING_JSON);
      RetryOn rule =
          RetryOn.error(LookupError.class, _ -> false)
              .otherwise(response -> response.statusValue() == 404);

      assertThat(HkjHttpClients.withRetry(client, rule, policy).find().run()).isEqualTo(NOTHING);
      assertSent(3, 0);
    }

    @Test
    @DisplayName("repeats such a 404 by a status rule, and gives Nothing at the end")
    void statusRule() {
      answer(404, MISSING_JSON);
      LookupApi lookups =
          HkjHttpClients.withRetry(client, response -> response.statusValue() == 404, policy);

      assertThat(lookups.find().run()).isEqualTo(NOTHING);
      assertSent(3, 0);
    }

    @Test
    @DisplayName("shows the error rule a 404 that @OnStatus makes an error")
    void errorRuleSeesOnStatus() {
      answer(404, MISSING_JSON);
      LookupApi lookups = HkjHttpClients.withRetry(client, anyError, policy);

      assertThat(lookups.require().run()).isEqualTo(Either.left(new Missing("1")));
      assertSent(3, 3);
    }

    @Test
    @DisplayName("repeats any other error by the error rule, decoding each response once")
    void otherErrors() {
      answer(503, BUSY_JSON);
      LookupApi lookups = HkjHttpClients.withRetry(client, anyError, policy);

      assertThat(lookups.find().run()).isEqualTo(Either.left(new Busy("q1")));
      assertSent(3, 3);
      assertThat(lookups.findLater().unsafeRun()).isEqualTo(Either.left(new Busy("q1")));
      assertSent(6, 6);
    }

    @Test
    @DisplayName("sends an empty 2xx once, as it is an answer")
    void emptyBodyIsAnAnswer() {
      answer(204, "");

      assertThat(HkjHttpClients.withRetry(client, anyError, policy).find().run())
          .isEqualTo(NOTHING);
      assertSent(1, 0);
    }
  }
}
