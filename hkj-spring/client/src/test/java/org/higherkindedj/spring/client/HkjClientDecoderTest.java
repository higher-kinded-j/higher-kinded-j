// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JacksonInject;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.OptBoolean;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.higherkindedj.hkt.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.InjectableValues;
import tools.jackson.databind.exc.InvalidDefinitionException;
import tools.jackson.databind.exc.MissingInjectableValueException;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("JSON response error decoder")
class HkjClientDecoderTest {

  record UserError(String code, String message) {}

  private final JsonMapper mapper = JsonMapper.builder().build();
  private final HttpStatusCode notFound = HttpStatus.NOT_FOUND;

  private ClientErrorResponse response(String body) {
    return new ClientErrorResponse(notFound, body, null);
  }

  @Nested
  @DisplayName("JsonResponseErrorDecoder")
  class Decoder {

    private final JsonResponseErrorDecoder<UserError> decoder =
        new JsonResponseErrorDecoder<>(mapper, UserError.class);

    @Test
    @DisplayName("decodes the {success,error} envelope into the declared error type")
    void decodesEnvelope() {
      UserError error =
          decoder.decode(
              response(
                  "{\"success\":false,\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"no user\"}}"));

      assertThat(error).isEqualTo(new UserError("NOT_FOUND", "no user"));
    }

    @Test
    @DisplayName("decodes a bare error object when there is no envelope")
    void decodesBareObject() {
      UserError error = decoder.decode(response("{\"code\":\"X\",\"message\":\"m\"}"));

      assertThat(error).isEqualTo(new UserError("X", "m"));
    }

    @Test
    @DisplayName("throws when the body is null")
    void throwsOnNullBody() {
      assertThatThrownBy(() -> decoder.decode(response(null)))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }

    @Test
    @DisplayName("throws when the body is blank")
    void throwsOnBlankBody() {
      assertThatThrownBy(() -> decoder.decode(response("   ")))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }

    @Test
    @DisplayName("throws when the error node is JSON null")
    void throwsOnNullErrorNode() {
      assertThatThrownBy(() -> decoder.decode(response("{\"success\":false,\"error\":null}")))
          .isInstanceOf(ResponseErrorDecodeException.class)
          .hasNoCause();
    }

    @Test
    @DisplayName("wraps a parse failure as a decode exception")
    void wrapsParseFailure() {
      assertThatThrownBy(() -> decoder.decode(response("not json")))
          .isInstanceOf(ResponseErrorDecodeException.class)
          .hasCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("rejects null constructor arguments")
    void rejectsNullArgs() {
      assertThatThrownBy(() -> new JsonResponseErrorDecoder<>(null, UserError.class))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(() -> new JsonResponseErrorDecoder<>(mapper, null))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("refuses a Void or void error type when built, naming Unit")
    void refusesVoid() {
      assertThatThrownBy(() -> new JsonResponseErrorDecoder<>(mapper, Void.class))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(
              "JsonResponseErrorDecoder error type Void cannot hold a value, but a Left always"
                  + " holds one. Replace Void with org.higherkindedj.hkt.Unit: the decoder then"
                  + " reads no error body and gives Unit.INSTANCE.");
      assertThatThrownBy(() -> new JsonResponseErrorDecoder<>(mapper, void.class))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(
              "JsonResponseErrorDecoder error type void cannot hold a value, but a Left always"
                  + " holds one. Replace void with org.higherkindedj.hkt.Unit: the decoder then"
                  + " reads no error body and gives Unit.INSTANCE.");
    }
  }

  @Nested
  @DisplayName("JsonResponseErrorDecoder for an error that asks for the status")
  class InjectedStatus {

    @JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        property = "type",
        visible = true,
        defaultImpl = StatusError.Other.class)
    @JsonSubTypes(@JsonSubTypes.Type(value = StatusError.NotFound.class, name = "NotFound"))
    sealed interface StatusError {
      record NotFound(@JacksonInject(ClientErrorResponse.STATUS) int status, String message)
          implements StatusError {}

      record Other(
          @JacksonInject(ClientErrorResponse.STATUS) int status, String type, String message)
          implements StatusError {}
    }

    /** A body with a status of its own, which Jackson is told not to read. */
    record OrderError(
        @JacksonInject(value = ClientErrorResponse.STATUS, useInput = OptBoolean.FALSE) int status,
        String message) {}

    record TenantError(
        @JacksonInject(ClientErrorResponse.STATUS) int status,
        @JacksonInject("tenant") String tenant,
        String message) {}

    private static ClientErrorResponse gone(String error) {
      return new ClientErrorResponse(
          HttpStatus.GONE, "{\"success\":false,\"error\":" + error + "}", null);
    }

    @Test
    @DisplayName("gives the response's status to whichever subtype the body names")
    void reachesEverySubtype() {
      JsonResponseErrorDecoder<StatusError> decoder =
          new JsonResponseErrorDecoder<>(mapper, StatusError.class);

      assertThat(decoder.decode(gone("{\"type\":\"NotFound\",\"message\":\"m\"}")))
          .isEqualTo(new StatusError.NotFound(410, "m"));
      assertThat(decoder.decode(gone("{\"type\":\"Retired\",\"message\":\"m\"}")))
          .isEqualTo(new StatusError.Other(410, "Retired", "m"));
    }

    @ParameterizedTest(name = "the body's status is {0}")
    @ValueSource(strings = {"200", "\"open\"", "null"})
    @DisplayName("with useInput FALSE, a body property of the same name is not read")
    void bodyPropertyIsNotRead(String status) {
      JsonResponseErrorDecoder<OrderError> decoder =
          new JsonResponseErrorDecoder<>(mapper, OrderError.class);

      assertThat(decoder.decode(gone("{\"status\":" + status + ",\"message\":\"m\"}")))
          .isEqualTo(new OrderError(410, "m"));
    }

    @Test
    @DisplayName("keeps the mapper's own injectable values beside it")
    void keepsTheMappersOwnValues() {
      JsonMapper withTenant =
          JsonMapper.builder()
              .injectableValues(new InjectableValues.Std().addValue("tenant", "acme"))
              .build();

      assertThat(
              new JsonResponseErrorDecoder<>(withTenant, TenantError.class)
                  .decode(gone("{\"message\":\"m\"}")))
          .isEqualTo(new TenantError(410, "acme", "m"));
    }

    @Test
    @DisplayName("an id neither it nor the mapper has is a decode failure, as Jackson reports it")
    void unknownIdFails() {
      assertThatThrownBy(
              () ->
                  new JsonResponseErrorDecoder<>(mapper, TenantError.class)
                      .decode(gone("{\"message\":\"m\"}")))
          .isInstanceOf(ResponseErrorDecodeException.class)
          .hasCauseInstanceOf(MissingInjectableValueException.class);
    }

    record AsInteger(@JacksonInject(ClientErrorResponse.STATUS) Integer status, String message) {}

    record AsLong(@JacksonInject(ClientErrorResponse.STATUS) long status, String message) {}

    record AsCode(
        @JacksonInject(ClientErrorResponse.STATUS) HttpStatusCode status, String message) {}

    record AsEnum(@JacksonInject(ClientErrorResponse.STATUS) HttpStatus status, String message) {}

    record AsText(@JacksonInject(ClientErrorResponse.STATUS) String status, String message) {}

    /** A status that a mapper with no value for the id reads from the JSON. */
    record Shared(
        @JacksonInject(value = ClientErrorResponse.STATUS, optional = OptBoolean.TRUE)
            Integer status,
        String message) {}

    @Test
    @DisplayName("gives the status as the number, or the HttpStatusCode, the component asks for")
    void givesTheTypeAsked() {
      ClientErrorResponse response = gone("{\"message\":\"m\"}");

      assertThat(new JsonResponseErrorDecoder<>(mapper, AsInteger.class).decode(response))
          .isEqualTo(new AsInteger(410, "m"));
      assertThat(new JsonResponseErrorDecoder<>(mapper, AsLong.class).decode(response))
          .isEqualTo(new AsLong(410L, "m"));
      assertThat(new JsonResponseErrorDecoder<>(mapper, AsCode.class).decode(response))
          .isEqualTo(new AsCode(HttpStatus.GONE, "m"));
      assertThat(new JsonResponseErrorDecoder<>(mapper, AsEnum.class).decode(response))
          .isEqualTo(new AsEnum(HttpStatus.GONE, "m"));
    }

    @Test
    @DisplayName(
        "gives an HttpStatusCode a status that HttpStatus does not name, and the enum none")
    void aStatusTheEnumDoesNotName() {
      ClientErrorResponse response =
          new ClientErrorResponse(HttpStatusCode.valueOf(499), "{\"message\":\"m\"}", null);

      assertThat(new JsonResponseErrorDecoder<>(mapper, AsCode.class).decode(response))
          .isEqualTo(new AsCode(HttpStatusCode.valueOf(499), "m"));
      assertThatThrownBy(
              () -> new JsonResponseErrorDecoder<>(mapper, AsEnum.class).decode(response))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }

    @Test
    @DisplayName("fails the decode for a component of a type it cannot give")
    void aTypeItCannotGive() {
      assertThatThrownBy(
              () ->
                  new JsonResponseErrorDecoder<>(mapper, AsText.class)
                      .decode(gone("{\"message\":\"m\"}")))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }

    @Test
    @DisplayName("wins over a number in the body, and fails where the body's is not a number")
    void aBodyPropertyOfTheSameName() {
      JsonResponseErrorDecoder<AsInteger> decoder =
          new JsonResponseErrorDecoder<>(mapper, AsInteger.class);

      assertThat(decoder.decode(gone("{\"status\":400,\"message\":\"m\"}")))
          .isEqualTo(new AsInteger(410, "m"));
      assertThatThrownBy(() -> decoder.decode(gone("{\"status\":\"error\",\"message\":\"m\"}")))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }

    @Test
    @DisplayName("with optional TRUE, another mapper reads the status the record wrote")
    void optionalRoundTrips() {
      Shared decoded =
          new JsonResponseErrorDecoder<>(mapper, Shared.class).decode(gone("{\"message\":\"m\"}"));

      assertThat(decoded).isEqualTo(new Shared(410, "m"));
      assertThat(mapper.readValue(mapper.writeValueAsString(decoded), Shared.class))
          .isEqualTo(decoded);
      assertThat(mapper.readValue("{\"message\":\"m\"}", Shared.class))
          .isEqualTo(new Shared(null, "m"));
    }

    @Test
    @DisplayName("is unchanged by the snapshot a mapper takes of the values it is given")
    void survivesASnapshot() {
      JsonMapper given =
          JsonMapper.builder()
              .injectableValues(new JsonResponseErrorDecoder.ResponseBeside(null, gone("{}")))
              .build();

      assertThat(given.readValue("{\"message\":\"m\"}", OrderError.class))
          .isEqualTo(new OrderError(410, "m"));
    }
  }

  @Nested
  @DisplayName("JsonResponseErrorDecoder for an error that asks for the Retry-After")
  class InjectedRetryAfter {

    record Limited(
        String message, @JacksonInject(ClientErrorResponse.RETRY_AFTER) Duration retryAfter) {}

    record MaybeLimited(
        String message,
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Optional<Duration> retryAfter) {}

    /** A body with a wait of its own, which Jackson is told not to read. */
    record HeaderOnly(
        String message,
        @JacksonInject(value = ClientErrorResponse.RETRY_AFTER, useInput = OptBoolean.FALSE)
            Duration retryAfter) {}

    /** A wait that a mapper with no value for the id reads from the JSON. */
    record Shared(
        String message,
        @JacksonInject(value = ClientErrorResponse.RETRY_AFTER, optional = OptBoolean.TRUE)
            Duration retryAfter) {}

    record Everything(
        @JacksonInject(ClientErrorResponse.STATUS) int status,
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Duration retryAfter,
        @JacksonInject("tenant") String tenant,
        String message) {}

    record AsSeconds(
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Long retryAfter, String message) {}

    record AsInstant(
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Instant retryAfter, String message) {}

    record AsObject(
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Object retryAfter, String message) {}

    record AsOptionalSeconds(
        @JacksonInject(ClientErrorResponse.RETRY_AFTER) Optional<Long> retryAfter,
        String message) {}

    private static final Duration THIRTY_SECONDS = Duration.ofSeconds(30);

    private static ClientErrorResponse limited(String error, String retryAfter) {
      HttpHeaders headers = new HttpHeaders();
      if (!retryAfter.isEmpty()) {
        headers.add(HttpHeaders.RETRY_AFTER, retryAfter);
      }
      return new ClientErrorResponse(
          HttpStatus.TOO_MANY_REQUESTS, "{\"success\":false,\"error\":" + error + "}", headers);
    }

    private <E> E decode(Class<E> errorType, String error, String retryAfter) {
      return new JsonResponseErrorDecoder<>(mapper, errorType).decode(limited(error, retryAfter));
    }

    @Test
    @DisplayName("gives the header's wait to a Duration, and to an Optional<Duration>")
    void givesTheHeadersWait() {
      assertThat(decode(Limited.class, "{\"message\":\"m\"}", "30"))
          .isEqualTo(new Limited("m", THIRTY_SECONDS));
      assertThat(decode(MaybeLimited.class, "{\"message\":\"m\"}", "30"))
          .isEqualTo(new MaybeLimited("m", Optional.of(THIRTY_SECONDS)));
    }

    @Test
    @DisplayName("gives null and an empty Optional where there is no header, or none it can read")
    void givesNoneWithoutTheHeader() {
      for (String none : List.of("", "soon")) {
        assertThat(decode(Limited.class, "{\"message\":\"m\"}", none))
            .isEqualTo(new Limited("m", null));
        assertThat(decode(MaybeLimited.class, "{\"message\":\"m\"}", none))
            .isEqualTo(new MaybeLimited("m", Optional.empty()));
      }
    }

    @Test
    @DisplayName("resolves a date once, when the error is decoded")
    void resolvesADate() {
      String nextHour =
          DateTimeFormatter.RFC_1123_DATE_TIME.format(
              ZonedDateTime.now(ZoneOffset.UTC).plusHours(1));

      assertThat(decode(Limited.class, "{\"message\":\"m\"}", nextHour).retryAfter())
          .isBetween(Duration.ofSeconds(3540), Duration.ofSeconds(3600));
    }

    @Test
    @DisplayName("wins over the body's own, which only a Duration takes where there is no header")
    void aBodyPropertyOfTheSameName() {
      String error = "{\"message\":\"m\",\"retryAfter\":5}";

      assertThat(decode(Limited.class, error, "30").retryAfter()).isEqualTo(THIRTY_SECONDS);
      assertThat(decode(MaybeLimited.class, error, "30").retryAfter()).contains(THIRTY_SECONDS);
      assertThat(decode(Limited.class, error, "").retryAfter()).isEqualTo(Duration.ofSeconds(5));
      assertThat(decode(MaybeLimited.class, error, "").retryAfter()).isEmpty();
      assertThat(decode(HeaderOnly.class, error, "").retryAfter()).isNull();
    }

    @Test
    @DisplayName("a body property that is no duration fails the decode, unless useInput is FALSE")
    void aBodyPropertyThatIsNoDuration() {
      String error = "{\"message\":\"m\",\"retryAfter\":\"soon\"}";

      for (Class<?> read : List.of(Limited.class, MaybeLimited.class)) {
        assertThatThrownBy(() -> decode(read, error, "30"))
            .isInstanceOf(ResponseErrorDecodeException.class);
      }
      assertThat(decode(HeaderOnly.class, error, "30"))
          .isEqualTo(new HeaderOnly("m", THIRTY_SECONDS));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        classes = {AsSeconds.class, AsInstant.class, AsObject.class, AsOptionalSeconds.class})
    @DisplayName("refuses a component of any other type, with the header or without it")
    void refusesAnyOtherType(Class<?> errorType) {
      for (String retryAfter : List.of("30", "")) {
        assertThatThrownBy(() -> decode(errorType, "{\"message\":\"m\"}", retryAfter))
            .isInstanceOf(ResponseErrorDecodeException.class)
            .cause()
            .isInstanceOf(InvalidDefinitionException.class)
            .hasMessageContaining(
                "'retryAfter' asks for ClientErrorResponse.RETRY_AFTER, which is a Duration or an"
                    + " Optional<Duration>, not a java.");
      }
    }

    @Test
    @DisplayName("is offered beside the status, and the mapper's own injectable values")
    void besideTheOthers() {
      JsonMapper withTenant =
          JsonMapper.builder()
              .injectableValues(new InjectableValues.Std().addValue("tenant", "acme"))
              .build();

      assertThat(
              new JsonResponseErrorDecoder<>(withTenant, Everything.class)
                  .decode(limited("{\"message\":\"m\"}", "30")))
          .isEqualTo(new Everything(429, THIRTY_SECONDS, "acme", "m"));
    }

    @Test
    @DisplayName("another mapper has none to give, and with optional TRUE reads what was written")
    void anotherMapper() {
      assertThatThrownBy(() -> mapper.readValue("{\"message\":\"m\"}", Limited.class))
          .isInstanceOf(MissingInjectableValueException.class);

      Shared decoded = decode(Shared.class, "{\"message\":\"m\"}", "30");
      assertThat(decoded).isEqualTo(new Shared("m", THIRTY_SECONDS));
      assertThat(mapper.readValue(mapper.writeValueAsString(decoded), Shared.class))
          .isEqualTo(decoded);
      assertThat(mapper.readValue("{\"message\":\"m\"}", Shared.class))
          .isEqualTo(new Shared("m", null));
    }
  }

  @Nested
  @DisplayName("JsonResponseErrorDecoder for a Unit error")
  class UnitErrorDecoder {

    // No HkjJacksonModule on the mapper: a Unit error needs nothing from the body
    private final JsonResponseErrorDecoder<Unit> decoder =
        new JsonResponseErrorDecoder<>(mapper, Unit.class);

    @ParameterizedTest(name = "body {0}")
    @NullAndEmptySource
    @ValueSource(
        strings = {
          "{\"success\":false,\"error\":null}",
          "{\"success\":false,\"error\":\"()\"}",
          "{\"success\":false,\"error\":{\"code\":\"X\"}}",
          "   ",
          "not json"
        })
    @DisplayName("decodes every error response to Unit, without parsing its body")
    void decodesEveryResponseToUnit(String body) {
      assertThat(decoder.decode(response(body))).isEqualTo(Unit.INSTANCE);
    }
  }

  @Nested
  @DisplayName("JsonResponseErrorDecoderFactory")
  class Factory {

    @Test
    @DisplayName("builds a Unit decoder that parses no body, a status mapping to Unit included")
    void buildsUnitDecoder() {
      var factory = new JsonResponseErrorDecoderFactory(mapper, Map.of(404, Unit.class));

      assertThat(factory.create(Unit.class).decode(response(""))).isEqualTo(Unit.INSTANCE);
      assertThat(factory.plain(Unit.class).decode(response(null))).isEqualTo(Unit.INSTANCE);
    }

    @Test
    @DisplayName("creates a working decoder for the requested error type")
    void createsDecoder() {
      ResponseErrorDecoderFactory factory = new JsonResponseErrorDecoderFactory(mapper);

      ResponseErrorDecoder<UserError> decoder = factory.create(UserError.class);

      assertThat(decoder.decode(response("{\"code\":\"X\",\"message\":\"m\"}")))
          .isEqualTo(new UserError("X", "m"));
    }

    @Test
    @DisplayName("rejects a null mapper")
    void rejectsNullMapper() {
      assertThatThrownBy(() -> new JsonResponseErrorDecoderFactory(null))
          .isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("ClientErrorResponse")
  class ErrorResponse {

    @Test
    @DisplayName("exposes the numeric status value")
    void statusValue() {
      assertThat(response("{}").statusValue()).isEqualTo(404);
    }

    @Test
    @DisplayName("carries optional headers")
    void carriesHeaders() {
      HttpHeaders headers = new HttpHeaders();
      headers.add("Retry-After", "30");

      ClientErrorResponse response = new ClientErrorResponse(notFound, "{}", headers);

      assertThat(response.headers()).isNotNull();
      assertThat(response.headers().getFirst("Retry-After")).isEqualTo("30");
    }

    @Test
    @DisplayName("rejects a null status")
    void rejectsNullStatus() {
      assertThatThrownBy(() -> new ClientErrorResponse(null, "{}", null))
          .isInstanceOf(NullPointerException.class);
    }
  }

  @Nested
  @DisplayName("ResponseErrorDecodeException")
  class DecodeException {

    @Test
    @DisplayName("exposes the status and response body")
    void accessors() {
      ResponseErrorDecodeException ex =
          new ResponseErrorDecodeException(notFound, "the body", new RuntimeException("boom"));

      assertThat(ex.status()).isEqualTo(notFound);
      assertThat(ex.responseBody()).isEqualTo("the body");
      assertThat(ex.getMessage()).contains("404");
      assertThat(ex.getCause()).hasMessage("boom");
      assertThat(ex.retryAfterHint()).isEmpty();
    }

    @Test
    @DisplayName("made from the response, keeps its status, body and Retry-After as a hint")
    void fromResponse() {
      HttpHeaders headers = new HttpHeaders();
      headers.add(HttpHeaders.RETRY_AFTER, "30");
      ClientErrorResponse unavailable =
          new ClientErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "down", headers);

      ResponseErrorDecodeException ex = new ResponseErrorDecodeException(unavailable, null);

      assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(ex.responseBody()).isEqualTo("down");
      assertThat(ex.getMessage()).contains("503");
      assertThat(ex.retryAfterHint()).contains(Duration.ofSeconds(30));
      assertThat(new ResponseErrorDecodeException(response("x"), null).retryAfterHint()).isEmpty();
    }

    @Test
    @DisplayName("refuses a null response")
    void refusesNullResponse() {
      assertThatThrownBy(() -> new ResponseErrorDecodeException((ClientErrorResponse) null, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("response");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Service Unavailable", "{\"success\":false,\"error\":null}"})
    @DisplayName("every decode failure carries the response's Retry-After")
    void decodeFailureCarriesRetryAfter(String body) {
      HttpHeaders headers = new HttpHeaders();
      headers.add(HttpHeaders.RETRY_AFTER, "12");
      JsonResponseErrorDecoder<UserError> decoder =
          new JsonResponseErrorDecoder<>(mapper, UserError.class);

      assertThatThrownBy(
              () ->
                  decoder.decode(
                      new ClientErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, body, headers)))
          .isInstanceOfSatisfying(
              ResponseErrorDecodeException.class,
              ex -> {
                assertThat(ex.retryAfterHint()).contains(Duration.ofSeconds(12));
                assertThat(ex.responseBody()).isEqualTo(body);
              });
    }

    @Test
    @DisplayName("keeps its status, body and Retry-After through serialisation")
    void keepsItsStateThroughSerialisation() throws Exception {
      HttpHeaders headers = new HttpHeaders();
      headers.add(HttpHeaders.RETRY_AFTER, "30");

      ResponseErrorDecodeException original =
          new ResponseErrorDecodeException(
              new ClientErrorResponse(HttpStatus.SERVICE_UNAVAILABLE, "down", headers), null);

      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
        out.writeObject(original);
      }

      try (ObjectInputStream in =
          new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
        ResponseErrorDecodeException copy = (ResponseErrorDecodeException) in.readObject();

        assertThat(copy.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(copy.responseBody()).isEqualTo("down");
        assertThat(copy.retryAfterHint()).contains(Duration.ofSeconds(30));
      }
    }
  }

  @Nested
  @DisplayName("Retry-After")
  class RetryAfter {

    private ClientErrorResponse withRetryAfter(String value) {
      HttpHeaders headers = new HttpHeaders();
      headers.add(HttpHeaders.RETRY_AFTER, value);
      return new ClientErrorResponse(notFound, "{}", headers);
    }

    @Test
    @DisplayName("parses the delta-seconds form")
    void deltaSeconds() {
      assertThat(withRetryAfter("30").retryAfter()).contains(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("is empty when the header is absent")
    void absent() {
      assertThat(new ClientErrorResponse(notFound, "{}", new HttpHeaders()).retryAfter()).isEmpty();
      assertThat(new ClientErrorResponse(notFound, "{}", null).retryAfter()).isEmpty();
    }

    @Test
    @DisplayName("is empty for an unparseable value")
    void unparseable() {
      assertThat(withRetryAfter("soon").retryAfter()).isEmpty();
      assertThat(ClientErrorResponse.parseRetryAfter("  ")).isEmpty();
    }

    @Test
    @DisplayName("parses an HTTP-date: future is positive, past clamps to zero")
    void httpDate() {
      String future =
          DateTimeFormatter.RFC_1123_DATE_TIME.format(
              ZonedDateTime.now(ZoneOffset.UTC).plusMinutes(5));
      assertThat(ClientErrorResponse.parseRetryAfter(future))
          .hasValueSatisfying(d -> assertThat(d).isPositive());

      // 21 Oct 2015 was a Wednesday (the RFC 7231 example) and is in the past → clamps to zero.
      assertThat(ClientErrorResponse.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT"))
          .contains(Duration.ZERO);
    }
  }
}
