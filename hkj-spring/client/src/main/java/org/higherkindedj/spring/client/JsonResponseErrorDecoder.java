// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatusCode;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.InjectableValues;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Default {@link ResponseErrorDecoder}: decodes the server's {@code {"success":false,"error":…}}
 * error envelope into a declared error type using a Jackson {@link JsonMapper}.
 *
 * <p>The {@code error} node of the envelope is bound to {@code errorType}. If the body is not the
 * envelope shape, the whole body is attempted as {@code errorType} (so a bare error object also
 * works). A concrete {@code errorType} binds directly; a sealed-interface error type needs Jackson
 * polymorphic type information ({@code @JsonTypeInfo}/{@code @JsonSubTypes}) on the hierarchy so
 * Jackson can pick the subtype, or a {@link JsonResponseErrorDecoderFactory} to select it by
 * status. Anything that cannot be bound raises {@link ResponseErrorDecodeException}, which {@link
 * #onUndecodable} can turn into a typed error.
 *
 * <p>The response's status code is offered to the binding as an injectable value, under the id
 * {@link ClientErrorResponse#STATUS}, beside any the mapper has of its own. A record that asks for
 * it with {@code @JacksonInject} is given it, as a number or as an {@code HttpStatusCode}, and any
 * other binds from the body alone. The response's {@code Retry-After} is offered the same way,
 * under {@link ClientErrorResponse#RETRY_AFTER}.
 *
 * <p>A {@link Unit} error type carries nothing to decode, so the body is not parsed: every error
 * response decodes to {@code Unit.INSTANCE}, whatever its body, just as a {@code Unit} success
 * ignores its body in {@link HkjClientExchange#eitherUnit}. A {@code Void} error type is refused
 * when the decoder is built: its only value is {@code null}, so it could decode no response.
 *
 * @param <E> the typed error this decoder produces
 */
public final class JsonResponseErrorDecoder<E> implements ResponseErrorDecoder<E> {

  private final JsonMapper mapper;
  private final Class<E> errorType;

  /**
   * Creates a decoder that binds the response error to {@code errorType}.
   *
   * @param mapper the Jackson 3.x mapper (ideally the application's, carrying {@code
   *     HkjJacksonModule})
   * @param errorType the declared error type to bind the {@code error} node to
   * @throws IllegalArgumentException if {@code errorType} is {@code Void} or {@code void}, which
   *     hold no value a decoded error could be; declare {@code Unit} for an error that carries
   *     nothing
   */
  public JsonResponseErrorDecoder(JsonMapper mapper, Class<E> errorType) {
    this.mapper = Objects.requireNonNull(mapper, "mapper");
    this.errorType = requireNonVoid(errorType);
  }

  private static <E> Class<E> requireNonVoid(Class<E> errorType) {
    Objects.requireNonNull(errorType, "errorType");
    if (holdsNoValue(errorType)) {
      throw new IllegalArgumentException(
          "JsonResponseErrorDecoder error type "
              + errorType.getSimpleName()
              + " cannot hold a value, but a Left always holds one. Replace "
              + errorType.getSimpleName()
              + " with org.higherkindedj.hkt.Unit: the decoder then reads no error body and gives"
              + " Unit.INSTANCE.");
    }
    return errorType;
  }

  /**
   * Whether {@code type} is {@code Void} or {@code void}, which hold no value a decoded error could
   * be. Shared with {@link JsonResponseErrorDecoderFactory}, which refuses such a status mapping.
   */
  static boolean holdsNoValue(Class<?> type) {
    return type == Void.class || type == void.class;
  }

  @Override
  public E decode(ClientErrorResponse response) {
    if (errorType == Unit.class) {
      return errorType.cast(Unit.INSTANCE);
    }
    String body = response.body();
    if (body == null || body.isBlank()) {
      throw new ResponseErrorDecodeException(response, null);
    }
    // Bind in a Try so a Jackson failure becomes a Left rather than a caught-and-rewrapped
    // exception; a null binding (a JSON `null` error node) reads as Nothing and is its own Left.
    // fold() then either returns the typed error or raises the decode failure, honouring the
    // non-null decode contract.
    return Try.of(() -> Maybe.fromNullable(bind(body, response)))
        .toEither(failure -> new ResponseErrorDecodeException(response, failure))
        .flatMap(
            decoded ->
                decoded.isJust()
                    ? Either.<ResponseErrorDecodeException, E>right(decoded.get())
                    : Either.<ResponseErrorDecodeException, E>left(
                        new ResponseErrorDecodeException(response, null)))
        .fold(
            failure -> {
              throw failure;
            },
            decoded -> decoded);
  }

  /** Binds the {@code error} node of the envelope (or the whole body) to {@code errorType}. */
  private @Nullable E bind(String body, ClientErrorResponse response) {
    JsonNode root = mapper.readTree(body);
    JsonNode target = Optional.ofNullable(root.get("error")).orElse(root);
    return mapper
        .readerFor(errorType)
        .with(new ResponseBeside(mapper.getInjectableValues(), response))
        .readValue(target);
  }

  /**
   * What the response says beside its body, under {@link ClientErrorResponse#STATUS} and {@link
   * ClientErrorResponse#RETRY_AFTER}, beside the mapper's own injectable values, which a reader
   * given a set of its own would otherwise lose.
   */
  static final class ResponseBeside extends InjectableValues {

    private final InjectableValues own;
    private final ClientErrorResponse response;

    ResponseBeside(@Nullable InjectableValues own, ClientErrorResponse response) {
      this.own = own == null ? InjectableValues.empty() : own;
      this.response = response;
    }

    @Override
    public InjectableValues snapshot() {
      return this;
    }

    @Override
    public @Nullable Object findInjectableValue(
        DeserializationContext context,
        Object valueId,
        BeanProperty property,
        @Nullable Object bean,
        @Nullable Boolean optional,
        @Nullable Boolean useInput) {
      if (ClientErrorResponse.STATUS.equals(valueId)) {
        return status(property.getType());
      }
      if (ClientErrorResponse.RETRY_AFTER.equals(valueId)) {
        return retryAfter(context, property);
      }
      return own.findInjectableValue(context, valueId, property, bean, optional, useInput);
    }

    /**
     * The status as an {@link HttpStatusCode} for a property typed as one, or as {@code
     * HttpStatus}, and as an {@code Integer} for any other.
     */
    private Object status(JavaType type) {
      return HttpStatusCode.class.isAssignableFrom(type.getRawClass())
          ? HttpStatusCode.valueOf(response.statusValue())
          : response.statusValue();
    }

    /**
     * The wait, or null or an empty {@code Optional} where the response names none. A null is a
     * value of any type, so a property of a type that cannot hold a wait is refused here, rather
     * than by the first response that names one.
     */
    private @Nullable Object retryAfter(DeserializationContext context, BeanProperty property) {
      JavaType type = property.getType();
      if (type.hasRawClass(Duration.class)) {
        return response.retryAfter().orElse(null);
      }
      if (type.hasRawClass(Optional.class)
          && type.containedTypeOrUnknown(0).hasRawClass(Duration.class)) {
        return response.retryAfter();
      }
      return context.reportBadDefinition(
          type,
          "'"
              + property.getName()
              + "' asks for ClientErrorResponse.RETRY_AFTER, which is a Duration or an"
              + " Optional<Duration>, not a "
              + type.toCanonical());
    }
  }
}
