// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryEvent;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("HkjClientExchange translators")
class HkjClientExchangeTest {

  record UserError(String code, String message) {}

  record UserDto(String id, String name) {}

  private static final UserDto ADA = new UserDto("1", "Ada");

  private static Supplier<ResponseEntity<UserDto>> ok(UserDto body) {
    return () -> ResponseEntity.ok(body);
  }

  private static Supplier<ResponseEntity<UserDto>> fails(HttpStatusCode status, String body) {
    return () -> {
      throw new RestClientResponseException(
          status.toString(),
          status,
          status.toString(),
          new HttpHeaders(),
          body.getBytes(StandardCharsets.UTF_8),
          StandardCharsets.UTF_8);
    };
  }

  private static Supplier<ResponseEntity<UserDto>> failsWith(RuntimeException failure) {
    return () -> {
      throw failure;
    };
  }

  private static Supplier<ResponseEntity<UserDto>> interruptedAndFailsWith(
      RuntimeException failure) {
    // A client that closes the socket leaves the caller's interrupt status set, and what it throws
    // holds no InterruptedException
    return () -> {
      Thread.currentThread().interrupt();
      throw failure;
    };
  }

  private static ResourceAccessException interruptedCall() {
    return new ResourceAccessException("I/O error", new IOException(new InterruptedException()));
  }

  private static ResourceAccessException timedOutCall() {
    return new ResourceAccessException("I/O error", new SocketTimeoutException("read timed out"));
  }

  private static final ResponseErrorDecoder<UserError> DECODER =
      response -> new UserError(String.valueOf(response.statusValue()), response.body());

  @Nested
  @DisplayName("either")
  class EitherTranslator {

    @Test
    @DisplayName("2xx becomes Right(body)")
    void successRight() {
      EitherPath<UserError, UserDto> path = HkjClientExchange.either(ok(ADA), DECODER);

      assertThatEither(path.run()).isRight().hasRight(ADA);
    }

    @Test
    @DisplayName("4xx is decoded into Left(error)")
    void failureLeft() {
      EitherPath<UserError, UserDto> path =
          HkjClientExchange.either(fails(HttpStatus.NOT_FOUND, "no user"), DECODER);

      assertThatEither(path.run())
          .isLeft()
          .hasLeftSatisfying(e -> assertThat(e.code()).isEqualTo("404"));
    }

    @Test
    @DisplayName("a 2xx response with an empty body is refused, carrying its status and headers")
    void emptyBodyRefused() {
      Supplier<ResponseEntity<UserDto>> created =
          () -> ResponseEntity.created(URI.create("/users/7")).build();

      assertThatThrownBy(() -> HkjClientExchange.either(created, DECODER))
          .isInstanceOfSatisfying(
              EmptyResponseBodyException.class,
              e -> {
                assertThat(e)
                    .isInstanceOf(RestClientException.class)
                    .hasMessageStartingWith(
                        "The 201 response had no body, but a Right needs a value");
                assertThat(e.statusCode()).isEqualTo(HttpStatus.CREATED);
                assertThat(e.headers().getLocation()).isEqualTo(URI.create("/users/7"));
              });
    }

    @Test
    @DisplayName("a decoder that returns null is rejected at the boundary")
    void nullDecoderRejected() {
      ResponseErrorDecoder<UserError> nullDecoder = response -> null;
      Supplier<ResponseEntity<UserDto>> call = fails(HttpStatus.NOT_FOUND, "x");

      assertThatThrownBy(() -> HkjClientExchange.either(call, nullDecoder))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("returned null");
    }
  }

  @Nested
  @DisplayName("eitherVTask")
  class EitherVTaskTranslator {

    @Test
    @DisplayName("defers the call and yields Right(body) when run")
    void successRight() {
      VTaskPath<Either<UserError, UserDto>> path = HkjClientExchange.eitherVTask(ok(ADA), DECODER);

      assertThatEither(path.unsafeRun()).isRight().hasRight(ADA);
    }

    @Test
    @DisplayName("yields Left(error) on a failure response")
    void failureLeft() {
      VTaskPath<Either<UserError, UserDto>> path =
          HkjClientExchange.eitherVTask(fails(HttpStatus.BAD_REQUEST, "bad"), DECODER);

      assertThatEither(path.unsafeRun())
          .isLeft()
          .hasLeftSatisfying(e -> assertThat(e.code()).isEqualTo("400"));
    }

    @Test
    @DisplayName("a 2xx response with an empty body fails the task")
    void emptyBodyFailsTheTask() {
      VTaskPath<Either<UserError, UserDto>> path =
          HkjClientExchange.eitherVTask(() -> ResponseEntity.ok(null), DECODER);

      assertThatTry(path.runSafe())
          .isFailure()
          .hasExceptionSatisfying(
              e ->
                  assertThat(e)
                      .isInstanceOf(EmptyResponseBodyException.class)
                      .hasMessageContaining("had no body"));
    }

    @Test
    @DisplayName("a 503 that is not an envelope is retried after its Retry-After")
    // A hint the retry ignores would wait out the minute-long schedule
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void undecodable503RetriedAfterItsRetryAfter() {
      AtomicInteger calls = new AtomicInteger();
      Supplier<ResponseEntity<UserDto>> unavailableOnce =
          () -> {
            if (calls.incrementAndGet() == 1) {
              HttpHeaders headers = new HttpHeaders();
              headers.add(HttpHeaders.RETRY_AFTER, "30");
              throw new RestClientResponseException(
                  "503",
                  HttpStatus.SERVICE_UNAVAILABLE,
                  "Service Unavailable",
                  headers,
                  "Service Unavailable".getBytes(StandardCharsets.UTF_8),
                  StandardCharsets.UTF_8);
            }
            return ResponseEntity.ok(ADA);
          };
      List<RetryEvent> events = new ArrayList<>();
      // The cap keeps the server's 30 seconds short; the event says the wait came from the hint
      RetryPolicy policy =
          RetryPolicy.fixed(2, Duration.ofMinutes(1))
              .withMaxDelay(Duration.ofMillis(1))
              .delayFrom(RetryAfterHint::read)
              .onRetry(events::add);

      VTaskPath<Either<UserError, UserDto>> path =
          HkjClientExchange.eitherVTask(
                  unavailableOnce,
                  new JsonResponseErrorDecoder<>(JsonMapper.builder().build(), UserError.class))
              .withRetry(policy);

      assertThatEither(path.unsafeRun()).isRight().hasRight(ADA);
      assertThat(events)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.delaySource()).isEqualTo(RetryEvent.DelaySource.HINT);
                assertThat(event.nextDelay()).isEqualTo(Duration.ofMillis(1));
                assertThat(RetryAfterHint.read(event.lastException()))
                    .contains(Duration.ofSeconds(30));
              });
    }
  }

  @Nested
  @DisplayName("maybeUnit")
  class MaybeUnitTranslator {

    @Test
    @DisplayName("2xx becomes Just(Unit.INSTANCE), whatever the body, and 404 becomes Nothing")
    void justUnitOrNothing() {
      Supplier<ResponseEntity<Void>> noContent = () -> ResponseEntity.noContent().build();

      assertThatMaybe(HkjClientExchange.maybeUnit(noContent).run())
          .isJust()
          .hasValue(Unit.INSTANCE);
      assertThatMaybe(HkjClientExchange.maybeUnit(ok(ADA)).run()).isJust().hasValue(Unit.INSTANCE);
      assertThatMaybe(HkjClientExchange.maybeUnit(fails(HttpStatus.NOT_FOUND, "gone")).run())
          .isNothing();
    }

    @Test
    @DisplayName("other failures propagate as the original exception")
    void otherFailuresPropagate() {
      Supplier<ResponseEntity<UserDto>> serverError = fails(HttpStatus.INTERNAL_SERVER_ERROR, "x");

      assertThatThrownBy(() -> HkjClientExchange.maybeUnit(serverError))
          .isInstanceOf(RestClientResponseException.class);
    }
  }

  @Nested
  @DisplayName("eitherUnit and eitherVTaskUnit")
  class UnitTranslators {

    private final Supplier<ResponseEntity<Void>> noContent =
        () -> ResponseEntity.noContent().build();

    @Test
    @DisplayName("2xx becomes Right(Unit.INSTANCE), whatever the body")
    void successRightUnit() {
      assertThatEither(HkjClientExchange.eitherUnit(noContent, DECODER).run())
          .isRight()
          .hasRight(Unit.INSTANCE);
      assertThatEither(HkjClientExchange.eitherUnit(ok(ADA), DECODER).run())
          .isRight()
          .hasRight(Unit.INSTANCE);
      assertThatEither(HkjClientExchange.eitherVTaskUnit(noContent, DECODER).unsafeRun())
          .isRight()
          .hasRight(Unit.INSTANCE);
    }

    @Test
    @DisplayName("4xx is decoded into Left(error)")
    void failureLeft() {
      assertThatEither(
              HkjClientExchange.eitherUnit(fails(HttpStatus.NOT_FOUND, "gone"), DECODER).run())
          .isLeft()
          .hasLeftSatisfying(e -> assertThat(e.code()).isEqualTo("404"));
      assertThatEither(
              HkjClientExchange.eitherVTaskUnit(fails(HttpStatus.CONFLICT, "busy"), DECODER)
                  .unsafeRun())
          .isLeft()
          .hasLeftSatisfying(e -> assertThat(e.code()).isEqualTo("409"));
    }

    @Test
    @DisplayName("a Unit error decodes to Left(Unit.INSTANCE), whatever the body")
    void unitErrorLeftUnit() {
      // No HkjJacksonModule on the mapper: the default decoder parses no body for a Unit error
      var decoder = new JsonResponseErrorDecoder<>(JsonMapper.builder().build(), Unit.class);

      assertThatEither(
              HkjClientExchange.eitherUnit(
                      fails(HttpStatus.NOT_FOUND, "{\"success\":false,\"error\":null}"), decoder)
                  .run())
          .isLeft()
          .hasLeft(Unit.INSTANCE);
      assertThatEither(
              HkjClientExchange.eitherVTaskUnit(fails(HttpStatus.SERVICE_UNAVAILABLE, ""), decoder)
                  .unsafeRun())
          .isLeft()
          .hasLeft(Unit.INSTANCE);
    }
  }

  @Nested
  @DisplayName("interrupts in the deferred translators")
  class DeferredInterrupts {

    @AfterEach
    void clearInterruptStatus() {
      Thread.interrupted();
    }

    @Test
    @DisplayName(
        "eitherVTask reports a cancelled call as an InterruptedException whose cause is the"
            + " client's exception")
    void eitherVTaskLetsAnInterruptThrough() {
      ResourceAccessException cancelled = interruptedCall();
      AtomicBoolean recovered = new AtomicBoolean();

      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(failsWith(cancelled), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(ADA);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isFalse();
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e -> assertThat(e).isInstanceOf(InterruptedException.class).hasCause(cancelled));
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName(
        "eitherVTaskUnit reports a cancelled call as an InterruptedException whose cause is the"
            + " client's exception")
    void eitherVTaskUnitLetsAnInterruptThrough() {
      ResourceAccessException cancelled = interruptedCall();
      AtomicBoolean recovered = new AtomicBoolean();

      Try<Either<UserError, Unit>> outcome =
          HkjClientExchange.eitherVTaskUnit(failsWith(cancelled), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(Unit.INSTANCE);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isFalse();
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e -> assertThat(e).isInstanceOf(InterruptedException.class).hasCause(cancelled));
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName(
        "eitherVTask reports a call that fails with the interrupt status set as an"
            + " InterruptedException, though the failure holds none")
    void eitherVTaskReadsTheInterruptStatus() {
      // HttpURLConnection on a virtual thread: the JDK closes the socket and leaves the status set
      ResourceAccessException closed =
          new ResourceAccessException("I/O error", new SocketException("Closed by interrupt"));
      AtomicBoolean recovered = new AtomicBoolean();

      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(interruptedAndFailsWith(closed), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(ADA);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isFalse();
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e -> assertThat(e).isInstanceOf(InterruptedException.class).hasCause(closed));
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName(
        "eitherVTaskUnit reports a call that fails with the interrupt status set as an"
            + " InterruptedException, though the failure holds none")
    void eitherVTaskUnitReadsTheInterruptStatus() {
      // HttpClient 5 cancels the request and throws this, bare, with the status set
      CancellationException cancelled = new CancellationException();
      AtomicBoolean recovered = new AtomicBoolean();

      Try<Either<UserError, Unit>> outcome =
          HkjClientExchange.eitherVTaskUnit(interruptedAndFailsWith(cancelled), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(Unit.INSTANCE);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isFalse();
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e -> assertThat(e).isInstanceOf(InterruptedException.class).hasCause(cancelled));
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("eitherVTask reports a client retry that an interrupt stopped as an interrupt")
    void eitherVTaskReportsAStoppedRetryAsAnInterrupt() {
      ResourceAccessException refused =
          new ResourceAccessException("I/O error", new ConnectException("Connection refused"));
      AtomicInteger attempts = new AtomicInteger();
      Supplier<ResponseEntity<UserDto>> exchange =
          () -> {
            attempts.incrementAndGet();
            Thread.currentThread().interrupt();
            throw refused;
          };
      AtomicBoolean recovered = new AtomicBoolean();

      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(
                  ExchangeRetry.of(_ -> false, RetryPolicy.fixed(3, Duration.ZERO))
                      .repeating(exchange),
                  DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(ADA);
                  })
              .runSafe();

      assertThat(attempts).hasValue(1);
      assertThat(recovered).as("handleError ran").isFalse();
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e -> {
                assertThat(e).isInstanceOf(InterruptedException.class);
                assertThat(e.getCause())
                    .isInstanceOf(RetryExhaustedException.class)
                    .hasCause(refused);
              });
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("eitherVTask reports an error response whose body an interrupt cut off")
    void eitherVTaskReadsACutOffErrorBody() {
      RestClient client = clientWhoseErrorBodyIsCutOff();
      AtomicBoolean decoded = new AtomicBoolean();

      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(
                  () -> client.get().uri("/users/1").retrieve().toEntity(UserDto.class),
                  response -> {
                    decoded.set(true);
                    return DECODER.decode(response);
                  })
              .runSafe();

      assertThat(decoded).as("the empty body was decoded").isFalse();
      assertCutOff(outcome);
    }

    @Test
    @DisplayName("eitherVTaskUnit reports an error response whose body an interrupt cut off")
    void eitherVTaskUnitReadsACutOffErrorBody() {
      RestClient client = clientWhoseErrorBodyIsCutOff();

      Try<Either<UserError, Unit>> outcome =
          HkjClientExchange.eitherVTaskUnit(
                  () -> client.delete().uri("/users/1").retrieve().toBodilessEntity(), DECODER)
              .runSafe();

      assertCutOff(outcome);
    }

    @Test
    @DisplayName("eitherVTask decodes an error response that arrived whole before the interrupt")
    void eitherVTaskDecodesAWholeErrorBody() {
      Supplier<ResponseEntity<UserDto>> refused =
          () -> {
            Thread.currentThread().interrupt();
            return fails(HttpStatus.CONFLICT, "taken").get();
          };

      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(refused, DECODER).runSafe();

      assertThatTry(outcome).isSuccess().hasValue(Either.left(new UserError("409", "taken")));
    }

    // Spring reads an error body before it throws, and gives an empty one when the read fails
    private static RestClient clientWhoseErrorBodyIsCutOff() {
      InputStream cutOff =
          new InputStream() {
            @Override
            public int read() throws IOException {
              Thread.currentThread().interrupt();
              throw new SocketException("Closed by interrupt");
            }
          };
      return RestClient.builder()
          .requestFactory(
              (uri, method) -> {
                MockClientHttpRequest request = new MockClientHttpRequest(method, uri);
                request.setResponse(
                    new MockClientHttpResponse(cutOff, HttpStatus.INTERNAL_SERVER_ERROR));
                return request;
              })
          .build();
    }

    private static void assertCutOff(Try<?> outcome) {
      assertThatTry(outcome)
          .isFailure()
          .hasExceptionSatisfying(
              e ->
                  assertThat(e)
                      .isInstanceOf(InterruptedException.class)
                      .hasCauseInstanceOf(RestClientResponseException.class));
      assertThat(Thread.interrupted()).as("the interrupt status is set").isTrue();
    }

    @Test
    @DisplayName("eitherVTask keeps a timeout, an InterruptedIOException subclass, a failure")
    void eitherVTaskKeepsATimeoutAFailure() {
      ResourceAccessException timedOut = timedOutCall();
      AtomicBoolean recovered = new AtomicBoolean();

      assertThatTry(HkjClientExchange.eitherVTask(failsWith(timedOut), DECODER).runSafe())
          .isFailure()
          .hasException(timedOut);
      Try<Either<UserError, UserDto>> outcome =
          HkjClientExchange.eitherVTask(failsWith(timedOut), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(ADA);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isTrue();
      assertThatTry(outcome)
          .isSuccess()
          .hasValueSatisfying(either -> assertThatEither(either).isRight().hasRight(ADA));
    }

    @Test
    @DisplayName("eitherVTaskUnit keeps a timeout, an InterruptedIOException subclass, a failure")
    void eitherVTaskUnitKeepsATimeoutAFailure() {
      ResourceAccessException timedOut = timedOutCall();
      AtomicBoolean recovered = new AtomicBoolean();

      assertThatTry(HkjClientExchange.eitherVTaskUnit(failsWith(timedOut), DECODER).runSafe())
          .isFailure()
          .hasException(timedOut);
      Try<Either<UserError, Unit>> outcome =
          HkjClientExchange.eitherVTaskUnit(failsWith(timedOut), DECODER)
              .handleError(
                  e -> {
                    recovered.set(true);
                    return Either.right(Unit.INSTANCE);
                  })
              .runSafe();

      assertThat(recovered).as("handleError ran").isTrue();
      assertThatTry(outcome)
          .isSuccess()
          .hasValueSatisfying(either -> assertThatEither(either).isRight().hasRight(Unit.INSTANCE));
    }
  }

  @Nested
  @DisplayName("maybe")
  class MaybeTranslator {

    @Test
    @DisplayName("2xx with a body becomes Just(body)")
    void successJust() {
      MaybePath<UserDto> path = HkjClientExchange.maybe(ok(ADA));

      assertThatMaybe(path.run()).isJust().hasValue(ADA);
    }

    @Test
    @DisplayName("2xx with an empty body becomes Nothing")
    void emptyBodyNothing() {
      MaybePath<UserDto> path = HkjClientExchange.maybe(() -> ResponseEntity.ok(null));

      assertThatMaybe(path.run()).isNothing();
    }

    @Test
    @DisplayName("404 becomes Nothing")
    void notFoundNothing() {
      MaybePath<UserDto> path = HkjClientExchange.maybe(fails(HttpStatus.NOT_FOUND, "gone"));

      assertThatMaybe(path.run()).isNothing();
    }

    @Test
    @DisplayName("other failures propagate the original exception")
    void otherFailurePropagates() {
      Supplier<ResponseEntity<UserDto>> call = fails(HttpStatus.INTERNAL_SERVER_ERROR, "boom");

      assertThatThrownBy(() -> HkjClientExchange.maybe(call))
          .isInstanceOf(RestClientResponseException.class);
    }
  }

  @Nested
  @DisplayName("maybeBody, maybeUnitBody and nothingOn404")
  class MaybeInAnEither {

    @Test
    @DisplayName("maybeBody holds the body, or Nothing where a 2xx has none")
    void bodyOrNothing() {
      ResponseEntity<Maybe<UserDto>> found =
          HkjClientExchange.maybeBody(
                  () -> ResponseEntity.status(HttpStatus.CREATED).header("X-Id", "7").body(ADA))
              .get();

      assertThatMaybe(found.getBody()).isJust().hasValue(ADA);
      assertThat(found.getStatusCode()).isEqualTo(HttpStatus.CREATED);
      assertThat(found.getHeaders().getFirst("X-Id")).isEqualTo("7");
      assertThatMaybe(HkjClientExchange.maybeBody(ok(null)).get().getBody()).isNothing();
    }

    @Test
    @DisplayName("maybeUnitBody holds Unit.INSTANCE, whatever the body")
    void unitWhateverTheBody() {
      Supplier<ResponseEntity<Void>> noContent = () -> ResponseEntity.noContent().build();

      assertThatMaybe(HkjClientExchange.maybeUnitBody(noContent).get().getBody())
          .isJust()
          .hasValue(Unit.INSTANCE);
      assertThatMaybe(HkjClientExchange.maybeUnitBody(ok(ADA)).get().getBody())
          .isJust()
          .hasValue(Unit.INSTANCE);
    }

    @Test
    @DisplayName("nothingOn404 reads a 404 as Nothing, and leaves any other failure as it is")
    void onlyA404IsNothing() {
      var notFound = HkjClientExchange.maybeBody(fails(HttpStatus.NOT_FOUND, "gone"));
      var gone = HkjClientExchange.maybeBody(fails(HttpStatus.GONE, "gone"));
      var timedOut = HkjClientExchange.maybeBody(failsWith(timedOutCall()));

      assertThatMaybe(HkjClientExchange.nothingOn404(notFound).get().getBody()).isNothing();
      assertThatThrownBy(() -> HkjClientExchange.nothingOn404(gone).get())
          .isInstanceOf(RestClientResponseException.class);
      assertThatThrownBy(() -> HkjClientExchange.nothingOn404(timedOut).get())
          .isInstanceOf(ResourceAccessException.class);
    }
  }

  @Test
  @DisplayName("the utility class cannot be instantiated")
  void cannotInstantiate() throws NoSuchMethodException {
    Constructor<HkjClientExchange> ctor = HkjClientExchange.class.getDeclaredConstructor();
    ctor.setAccessible(true);

    assertThatThrownBy(ctor::newInstance)
        .isInstanceOf(InvocationTargetException.class)
        .hasCauseInstanceOf(UnsupportedOperationException.class);
  }
}
