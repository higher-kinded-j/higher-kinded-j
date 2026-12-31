// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.spring.client.ClientErrorResponse;
import org.higherkindedj.spring.client.HkjHttpClients;
import org.higherkindedj.spring.client.JsonResponseErrorDecoderFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The generated {@link UserClientApi} client given a retry by {@link HkjHttpClients#withRetry},
 * against a {@link MockRestServiceServer}: the GET {@code getUser} is repeated, and the POST {@code
 * create} is sent once, from the same client. A request the server does not expect fails the test,
 * so each test also proves how many requests were sent.
 */
@DisplayName("UserClientApi (generated) with HkjHttpClients.withRetry")
class UserClientApiWithRetryTest {

  private static final String USER =
      "{\"id\":\"1\",\"email\":\"alice@example.com\",\"firstName\":\"Alice\",\"lastName\":\"Smith\"}";
  private static final String UNAVAILABLE =
      "{\"success\":false,\"error\":{\"userId\":\"1\",\"message\":\"try again later\"}}";
  private static final String NOT_FOUND =
      "{\"success\":false,\"error\":{\"userId\":\"1\",\"message\":\"no user 1\"}}";

  private static final NewUser GRACE = new NewUser("grace@example.com", "Grace", "Hopper");
  private static final Duration NO_WAIT = Duration.ZERO;

  /** Repeat a 503, and nothing else the server answers with. */
  private static final Predicate<ClientErrorResponse> UNAVAILABLE_ONLY =
      response -> response.statusValue() == 503;

  private final JsonMapper jsonMapper = JsonMapper.builder().build();

  /** Three attempts, with no wait, repeating a transport failure and no other thrown failure. */
  private final RetryPolicy policy =
      RetryPolicy.fixed(3, Duration.ZERO).retryIf(HkjHttpClients::isTransportFailure);

  private MockRestServiceServer server;
  private UserClientApi client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://users.test");
    server = MockRestServiceServer.bindTo(builder).build();
    HttpServiceProxyFactory factory =
        HttpServiceProxyFactory.builderFor(RestClientAdapter.create(builder.build())).build();
    client =
        new UserClientApiClient(
            factory.createClient(UserClientApiHttpExchange.class),
            new JsonResponseErrorDecoderFactory(jsonMapper));
  }

  private void expectGet(ResponseCreator response) {
    server
        .expect(requestTo("http://users.test/api/users/1"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(response);
  }

  private void expectPost(ResponseCreator response) {
    server
        .expect(requestTo("http://users.test/api/users"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(response);
  }

  private static DefaultResponseCreator unavailable() {
    return withStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .body(UNAVAILABLE)
        .contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  @DisplayName("a GET is repeated after a selected 503 until the server answers")
  void getIsRepeated() {
    expectGet(unavailable());
    expectGet(unavailable());
    expectGet(withSuccess(USER, MediaType.APPLICATION_JSON));

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(retrying.getUser("1").run())
        .isRight()
        .hasRight(new UserDto("1", "alice@example.com", "Alice", "Smith"));
    server.verify();
  }

  @Test
  @DisplayName("a POST from the same client is sent once, though its 503 is selected")
  void postIsSentOnce() {
    expectPost(unavailable());

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(retrying.create(GRACE).unsafeRun())
        .isLeft()
        .hasLeftSatisfying(error -> assertThat(error.message()).isEqualTo("try again later"));
    server.verify();
  }

  @Test
  @DisplayName("given an unsentPolicy, a POST is repeated after a refused connection")
  void refusedPostIsRepeated() {
    expectPost(withException(new ConnectException("Connection refused")));
    expectPost(withSuccess(USER, MediaType.APPLICATION_JSON));

    UserClientApi retrying =
        HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy, RetryPolicy.fixed(3, NO_WAIT));

    assertThatEither(retrying.create(GRACE).unsafeRun()).isRight();
    server.verify();
  }

  @Test
  @DisplayName("given an unsentPolicy, a POST is still sent once after a read timeout")
  void timedOutPostIsSentOnce() {
    expectPost(withException(new SocketTimeoutException("Read timed out")));

    UserClientApi retrying =
        HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy, RetryPolicy.fixed(3, NO_WAIT));

    assertThatThrownBy(() -> retrying.create(GRACE).unsafeRun())
        .hasRootCauseInstanceOf(SocketTimeoutException.class);
    server.verify();
  }

  @Test
  @DisplayName("once the attempts run out, the last 503 is decoded into a Left")
  void lastResponseIsDecoded() {
    expectGet(unavailable());
    expectGet(unavailable());
    expectGet(unavailable());

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(retrying.getUser("1").run())
        .isLeft()
        .hasLeftSatisfying(error -> assertThat(error.message()).isEqualTo("try again later"));
    server.verify();
  }

  @Test
  @DisplayName("an error response retryOn does not select is decoded at once")
  void unselectedResponseIsNotRepeated() {
    expectGet(
        withStatus(HttpStatus.NOT_FOUND).body(NOT_FOUND).contentType(MediaType.APPLICATION_JSON));

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(retrying.getUser("1").run())
        .isLeft()
        .hasLeftSatisfying(error -> assertThat(error.message()).isEqualTo("no user 1"));
    server.verify();
  }

  @Test
  @DisplayName(
      "selecting no response, a transport failure is repeated and an error response is not")
  void policyAloneRepeatsFailures() {
    expectGet(withException(new IOException("connection reset")));
    expectGet(unavailable());

    UserClientApi retrying = HkjHttpClients.withRetry(client, _ -> false, policy);

    assertThatEither(retrying.getUser("1").run()).isLeft();
    server.verify();
  }

  @Test
  @DisplayName("a transport failure that outlasts the attempts is thrown, its cause kept")
  void exhaustedFailureIsThrown() {
    expectGet(withException(new IOException("connection reset")));
    expectGet(withException(new IOException("connection reset")));
    expectGet(withException(new IOException("connection reset")));

    UserClientApi retrying = HkjHttpClients.withRetry(client, _ -> false, policy);

    assertThatThrownBy(() -> retrying.getUser("1"))
        .isInstanceOf(RetryExhaustedException.class)
        .hasCauseInstanceOf(ResourceAccessException.class);
    server.verify();
  }

  @Test
  @DisplayName("a success whose connection drops while its body is read is requested again")
  void droppedBodyIsRepeated() {
    expectGet(
        request -> {
          InputStream dropping =
              new InputStream() {
                @Override
                public int read() throws IOException {
                  throw new IOException("connection reset");
                }
              };
          MockClientHttpResponse response = new MockClientHttpResponse(dropping, HttpStatus.OK);
          response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
          return response;
        });
    expectGet(withSuccess(USER, MediaType.APPLICATION_JSON));

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(retrying.getUser("1").run()).isRight();
    server.verify();
  }

  @Test
  @DisplayName("a success whose body is not valid JSON is not requested again")
  void unreadableSuccessIsNotRepeated() {
    expectGet(withSuccess("{not json", MediaType.APPLICATION_JSON));

    UserClientApi retrying = HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatThrownBy(() -> retrying.getUser("1")).isInstanceOf(RestClientException.class);
    server.verify();
  }

  @Test
  @DisplayName("the client given keeps sending each request once")
  void clientGivenIsUnchanged() {
    expectGet(unavailable());

    HkjHttpClients.withRetry(client, UNAVAILABLE_ONLY, policy);

    assertThatEither(client.getUser("1").run()).isLeft();
    server.verify();
  }

  @Test
  @DisplayName("the policy waits as the 503's Retry-After asks, up to its maximum delay")
  void retryAfterIsRead() {
    expectGet(unavailable().header(HttpHeaders.RETRY_AFTER, "30"));
    expectGet(withSuccess(USER, MediaType.APPLICATION_JSON));
    List<RetryEvent> events = new CopyOnWriteArrayList<>();

    UserClientApi retrying =
        HkjHttpClients.withRetry(
            client,
            UNAVAILABLE_ONLY,
            policy
                .delayFrom(RetryAfterHint::read)
                .withMaxDelay(Duration.ofMillis(1))
                .onRetry(events::add));

    assertThatEither(retrying.getUser("1").run()).isRight();
    assertThat(events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.delaySource()).isEqualTo(RetryEvent.DelaySource.HINT);
              assertThat(event.nextDelay()).isEqualTo(Duration.ofMillis(1));
              assertThat(event.lastException()).hasMessageContaining("503");
            });
    server.verify();
  }
}
