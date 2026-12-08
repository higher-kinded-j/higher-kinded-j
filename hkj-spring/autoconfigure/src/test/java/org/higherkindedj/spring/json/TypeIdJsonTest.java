// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.stream.Stream;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@DisplayName("HkjJacksonModule types written with a type id")
class TypeIdJsonTest {

  record Holder(Object value) {}

  record Annotated(@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS) Object value) {}

  private static final JsonMapper PLAIN =
      JsonMapper.builder().addModule(new HkjJacksonModule()).build();

  /** A {@code @JsonTypeInfo} on an {@code Object} field needs a validator that allows it. */
  private static final JsonMapper ALLOWING =
      PLAIN
          .rebuild()
          .polymorphicTypeValidator(
              BasicPolymorphicTypeValidator.builder().allowIfSubType(Object.class).build())
          .build();

  static Stream<Object> values() {
    return Stream.of(
        Either.right("a"),
        Either.left("e"),
        Validated.valid("a"),
        Validated.invalid("bad"),
        EitherOrBoth.left("w"),
        EitherOrBoth.right("a"),
        EitherOrBoth.both("w", "a"),
        NonEmptyList.of("a", "b"));
  }

  static Stream<Arguments> valuesUnderEachInclusion() {
    return Stream.of(
            JsonTypeInfo.As.WRAPPER_ARRAY, JsonTypeInfo.As.PROPERTY, JsonTypeInfo.As.WRAPPER_OBJECT)
        .flatMap(
            inclusion ->
                values()
                    .map(
                        value ->
                            arguments(
                                named(inclusion.name(), UnitJsonTest.typed(PLAIN, inclusion)),
                                value)));
  }

  @ParameterizedTest(name = "{0}: {1}")
  @MethodSource("valuesUnderEachInclusion")
  @DisplayName("round-trips under default typing")
  void roundTripsUnderDefaultTyping(JsonMapper typed, Object value) {
    String json = typed.writeValueAsString(new Holder(value));

    assertThat(typed.readValue(json, Holder.class).value()).isEqualTo(value);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("values")
  @DisplayName("round-trips under @JsonTypeInfo on a field")
  void roundTripsUnderJsonTypeInfo(Object value) {
    String json = ALLOWING.writeValueAsString(new Annotated(value));

    assertThat(ALLOWING.readValue(json, Annotated.class).value()).isEqualTo(value);
  }

  static Stream<Arguments> valuesWithTheirInterface() {
    return values()
        .map(
            value ->
                arguments(
                    value,
                    switch (value) {
                      case Either<?, ?> _ -> Either.class;
                      case Validated<?, ?> _ -> Validated.class;
                      case EitherOrBoth<?, ?> _ -> EitherOrBoth.class;
                      default -> NonEmptyList.class;
                    }));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("valuesWithTheirInterface")
  @DisplayName("names the interface in the type id, since only the interface has a deserialiser")
  void namesTheInterface(Object value, Class<?> iface) {
    String json = ALLOWING.writeValueAsString(new Annotated(value));

    assertThat(json).contains("\"" + iface.getName() + "\"");
  }
}
