// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.client.HkjHttpClients;
import org.higherkindedj.spring.client.JsonResponseErrorDecoderFactory;
import org.higherkindedj.spring.client.ResponseErrorDecoder;
import org.higherkindedj.spring.client.ResponseErrorDecoderFactory;
import org.higherkindedj.spring.client.RetryOn;
import org.higherkindedj.spring.clientexample.PayApi.LedgerError;
import org.higherkindedj.spring.clientexample.PayApi.PaymentError;
import org.higherkindedj.spring.clientexample.PayApi.TolerantError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The generated {@link PayApi} client given a {@link RetryOn}, against a server on the loopback
 * address that gives every request the same answer. Each test counts the requests sent and the
 * error responses decoded.
 */
@DisplayName("A generated client with a RetryOn")
class RetryByDecodedErrorTest {

  /** What the server answers with. */
  private enum Answer {
    BUSY_503(503, "{\"success\":false,\"error\":{\"type\":\"busy\",\"queue\":\"q1\"}}"),
    DECLINED_503(503, "{\"success\":false,\"error\":{\"type\":\"declined\",\"reason\":\"funds\"}}"),
    HTML_503(503, "<html><body>Bad gateway</body></html>"),
    DECLINED_409(409, "{\"success\":false,\"error\":{\"type\":\"declined\",\"reason\":\"funds\"}}"),
    BUSY_429(429, "{\"success\":false,\"error\":{\"type\":\"busy\",\"queue\":\"q1\"}}"),
    OTHER_JSON_503(503, "{\"message\":\"upstream down\"}"),
    OTHER_JSON_409(409, "{\"message\":\"conflict\"}"),
    LEDGER_503(503, "{\"success\":false,\"error\":{\"code\":\"L1\"}}");

    private final int status;
    private final String body;

    Answer(int status, String body) {
      this.status = status;
      this.body = body;
    }
  }

  private static final RetryOn TRANSIENT =
      RetryOn.error(PaymentError.class, PaymentError::isTransient);
  private static final RetryOn TRANSIENT_OTHERWISE_503 =
      TRANSIENT.otherwise(response -> response.statusValue() == 503);

  /**
   * Three attempts, with no wait. The policy repeats every thrown failure, as it does unless told.
   */
  private final RetryPolicy policy = RetryPolicy.fixed(3, Duration.ZERO);

  private final AtomicInteger requests = new AtomicInteger();
  private final AtomicInteger decodes = new AtomicInteger();
  private volatile Answer answer = Answer.BUSY_503;
  private volatile String retryAfter = "";
  private HttpServer server;
  private PayApi client;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          exchange.getRequestBody().readAllBytes();
          byte[] body = answer.body.getBytes(StandardCharsets.UTF_8);
          exchange
              .getResponseHeaders()
              .set("Content-Type", answer == Answer.HTML_503 ? "text/html" : "application/json");
          if (!retryAfter.isEmpty()) {
            exchange.getResponseHeaders().set("Retry-After", retryAfter);
          }
          exchange.sendResponseHeaders(answer.status, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    RestClient rest =
        RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
    client =
        new PayApiClient(
            HttpServiceProxyFactory.builderFor(RestClientAdapter.create(rest))
                .build()
                .createClient(PayApiHttpExchange.class),
            counting(new JsonResponseErrorDecoderFactory(JsonMapper.builder().build())));
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private ResponseErrorDecoderFactory counting(ResponseErrorDecoderFactory factory) {
    return new ResponseErrorDecoderFactory() {
      @Override
      public <E> ResponseErrorDecoder<E> create(Class<E> errorType) {
        ResponseErrorDecoder<E> decoder = factory.create(errorType);
        return response -> {
          decodes.incrementAndGet();
          return decoder.decode(response);
        };
      }
    };
  }

  private PayApi retrying(RetryOn retryOn) {
    return HkjHttpClients.withRetry(client, retryOn, policy);
  }

  /** The simple name of the error the call gave, or of what it threw. */
  private static String outcome(Callable<Either<?, ?>> call) {
    try {
      return call.call().getLeft().getClass().getSimpleName();
    } catch (Exception thrown) {
      return thrown.getClass().getSimpleName();
    }
  }

  private void assertSent(int expectedRequests, int expectedDecodes) {
    assertThat(requests).as("requests sent").hasValue(expectedRequests);
    assertThat(decodes).as("times decoded").hasValue(expectedDecodes);
  }

  @ParameterizedTest(name = "{0}: {1} sent")
  @DisplayName("with an error rule alone, repeats only the errors the rule selects")
  @CsvSource({
    "BUSY_503,       3, GatewayBusy",
    "DECLINED_503,   1, Declined",
    "HTML_503,       1, ResponseErrorDecodeException",
    "DECLINED_409,   1, Declined",
    "BUSY_429,       3, GatewayBusy",
    "OTHER_JSON_503, 1, ResponseErrorDecodeException"
  })
  void errorRuleAlone(Answer given, int sent, String outcome) {
    answer = given;

    assertThat(outcome(() -> retrying(TRANSIENT).status().run())).isEqualTo(outcome);
    assertSent(sent, sent);
  }

  @ParameterizedTest(name = "{0}: {1} sent")
  @DisplayName("with a status rule beside it, repeats what does not decode by its status")
  @CsvSource({
    "BUSY_503,       3, GatewayBusy",
    "DECLINED_503,   1, Declined",
    "HTML_503,       3, ResponseErrorDecodeException",
    "DECLINED_409,   1, Declined",
    "BUSY_429,       3, GatewayBusy",
    "OTHER_JSON_503, 3, ResponseErrorDecodeException"
  })
  void errorRuleWithAStatusRule(Answer given, int sent, String outcome) {
    answer = given;

    assertThat(outcome(() -> retrying(TRANSIENT_OTHERWISE_503).status().run())).isEqualTo(outcome);
    assertSent(sent, sent);
  }

  @ParameterizedTest(name = "{0}: {1} sent")
  @DisplayName("with a status rule alone, decodes only the last response, as before")
  @CsvSource({
    "BUSY_503,       3, GatewayBusy",
    "DECLINED_503,   3, Declined",
    "HTML_503,       3, ResponseErrorDecodeException",
    "DECLINED_409,   1, Declined",
    "BUSY_429,       1, GatewayBusy",
    "OTHER_JSON_503, 3, ResponseErrorDecodeException"
  })
  void statusRuleAlone(Answer given, int sent, String outcome) {
    answer = given;
    PayApi payments =
        HkjHttpClients.withRetry(client, response -> response.statusValue() == 503, policy);

    assertThat(outcome(() -> payments.status().run())).isEqualTo(outcome);
    assertSent(sent, 1);
  }

  @ParameterizedTest(name = "{0}: {1} sent")
  @DisplayName("reads the error an @OnUndecodable method gives like any other")
  @CsvSource({
    "BUSY_503,       3, Busy",
    "DECLINED_409,   1, Unread",
    "HTML_503,       3, Unread",
    "OTHER_JSON_503, 3, Unread"
  })
  void onUndecodable(Answer given, int sent, String outcome) {
    answer = given;
    // The status rule would select nothing, so it is the error rule that repeats an Unread
    RetryOn rule =
        RetryOn.error(TolerantError.class, TolerantError::isTransient).otherwise(_ -> false);

    assertThat(outcome(() -> retrying(rule).tolerantStatus().run())).isEqualTo(outcome);
    assertSent(sent, sent);
  }

  @Nested
  @DisplayName("on a client whose methods differ")
  class OnOneClient {

    @Test
    @DisplayName("sends a POST once, though its error is selected")
    void postIsSentOnce() {
      assertThat(outcome(() -> retrying(TRANSIENT).init().run())).isEqualTo("GatewayBusy");
      assertSent(1, 1);
    }

    @Test
    @DisplayName("applies to a method that returns a VTaskPath, each time its task runs")
    void deferredMethod() {
      var task = retrying(TRANSIENT).statusLater();
      assertSent(0, 0);

      assertThat(outcome(task::unsafeRun)).isEqualTo("GatewayBusy");
      assertSent(3, 3);
      assertThat(outcome(task::unsafeRun)).isEqualTo("GatewayBusy");
      assertSent(6, 6);
    }

    @Test
    @DisplayName("applies to a method that declares one variant of the error type")
    void narrowerErrorType() {
      assertThat(outcome(() -> retrying(TRANSIENT).busyStatus().run())).isEqualTo("GatewayBusy");
      assertSent(3, 3);
    }

    @Test
    @DisplayName("leaves a method with another error type to the status rule")
    void anotherErrorType() {
      answer = Answer.LEDGER_503;

      assertThat(outcome(() -> retrying(TRANSIENT).ledger().run())).isEqualTo("LedgerError");
      assertSent(1, 1);
      assertThat(outcome(() -> retrying(TRANSIENT_OTHERWISE_503).ledger().run()))
          .isEqualTo("LedgerError");
      assertSent(4, 4);
    }

    @Test
    @DisplayName("leaves a MaybePath method, which has no error type, to the status rule")
    void noErrorType() {
      assertThatThrownBy(() -> retrying(TRANSIENT).find())
          .isInstanceOf(RestClientResponseException.class);
      assertSent(1, 0);
      assertThatThrownBy(() -> retrying(TRANSIENT_OTHERWISE_503).find())
          .isInstanceOf(RestClientResponseException.class);
      assertSent(4, 0);
    }
  }

  @Nested
  @DisplayName("whose rule throws")
  class RuleThrows {

    /** JSON of another shape binds to the record with a null code. */
    private final RetryOn throwing =
        RetryOn.error(LedgerError.class, error -> error.code().equals("BUSY"));

    @ParameterizedTest
    @DisplayName("gives the caller what the rule threw, after one request")
    @EnumSource(names = {"OTHER_JSON_409", "OTHER_JSON_503"})
    void reachesTheCaller(Answer given) {
      answer = given;

      assertThatThrownBy(() -> retrying(throwing).ledger())
          .isInstanceOf(NullPointerException.class);
      assertSent(1, 1);
      RetryOn withStatus = throwing.otherwise(response -> response.statusValue() == 503);
      assertThatThrownBy(() -> retrying(withStatus).ledger())
          .isInstanceOf(NullPointerException.class);
      assertSent(2, 2);
    }

    @Test
    @DisplayName("gives what an otherwise rule threw, after one request")
    void otherwiseReachesTheCaller() {
      IllegalStateException thrown = new IllegalStateException("no such header");
      RetryOn rule =
          TRANSIENT.otherwise(
              _ -> {
                throw thrown;
              });
      answer = Answer.HTML_503;

      assertThatThrownBy(() -> retrying(rule).status()).isSameAs(thrown);
      assertSent(1, 1);
      assertThatThrownBy(() -> retrying(rule).find()).isSameAs(thrown);
      assertSent(2, 1);
    }
  }

  @Test
  @DisplayName("waits as the Retry-After of a response it selects asks")
  void retryAfterIsRead() {
    retryAfter = "7";
    List<Duration> hints = new CopyOnWriteArrayList<>();
    RetryPolicy reading =
        policy
            .delayFrom(
                failure -> {
                  RetryAfterHint.read(failure).ifPresent(hints::add);
                  return RetryAfterHint.read(failure);
                })
            .withMaxDelay(Duration.ofMillis(1));

    HkjHttpClients.withRetry(client, TRANSIENT, reading).status();

    assertThat(hints).containsExactly(Duration.ofSeconds(7), Duration.ofSeconds(7));
    assertSent(3, 3);
  }

  @Test
  @DisplayName("serves many calls at once from one copy, decoding each response once")
  void manyCallsAtOnce() throws Exception {
    PayApi payments = retrying(TRANSIENT);
    int calls = 40;
    try (var threads = Executors.newFixedThreadPool(4)) {
      List<Callable<String>> tasks = new ArrayList<>();
      for (int i = 0; i < calls; i++) {
        tasks.add(() -> outcome(() -> payments.status().run()));
      }
      for (Future<String> outcome : threads.invokeAll(tasks)) {
        assertThat(outcome.get()).isEqualTo("GatewayBusy");
      }
    }
    assertSent(3 * calls, 3 * calls);
  }
}
