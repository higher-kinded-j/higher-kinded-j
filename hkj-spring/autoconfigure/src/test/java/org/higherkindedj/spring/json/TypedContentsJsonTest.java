// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@DisplayName("HkjJacksonModule types holding a list, a map or a NonEmptyList, under default typing")
class TypedContentsJsonTest {

  record AnyEither(Either<String, Object> value) {}

  record AnyValidated(Validated<Object, Object> value) {}

  record AnyBoth(EitherOrBoth<Object, Object> value) {}

  record AnyList(NonEmptyList<Object> value) {}

  record ListedEither(Either<String, List<String>> value) {}

  record MappedValidated(Validated<String, Map<String, String>> value) {}

  record DeclaredBoth(EitherOrBoth<List<String>, Map<String, String>> value) {}

  record ListsInList(NonEmptyList<List<String>> value) {}

  record NestedEither(Either<String, NonEmptyList<String>> value) {}

  private static final JsonMapper PLAIN =
      JsonMapper.builder().addModule(new HkjJacksonModule()).build();

  private static JsonMapper mapper(DefaultTyping typing, JsonTypeInfo.As inclusion) {
    return PLAIN
        .rebuild()
        .activateDefaultTyping(
            BasicPolymorphicTypeValidator.builder().allowIfSubType(Object.class).build(),
            typing,
            inclusion)
        .build();
  }

  static Stream<Named<JsonMapper>> namedMappers() {
    return Stream.of(DefaultTyping.JAVA_LANG_OBJECT, DefaultTyping.NON_FINAL)
        .flatMap(
            typing ->
                Stream.of(JsonTypeInfo.As.WRAPPER_ARRAY, JsonTypeInfo.As.PROPERTY)
                    .map(inclusion -> named(typing + " " + inclusion, mapper(typing, inclusion))));
  }

  static Stream<Arguments> mappers() {
    return namedMappers().map(m -> arguments(m));
  }

  private static List<String> list() {
    return new ArrayList<>(List.of("n"));
  }

  private static Map<String, String> map() {
    return new LinkedHashMap<>(Map.of("k", "v"));
  }

  static Stream<Arguments> rawValues() {
    return namedMappers()
        .flatMap(
            m ->
                Stream.of(
                        Either.right(list()),
                        Either.left(map()),
                        Validated.valid(map()),
                        Validated.invalid(NonEmptyList.of("bad")),
                        EitherOrBoth.both(list(), map()),
                        EitherOrBoth.left(NonEmptyList.of("w")),
                        NonEmptyList.of(list(), list()))
                    .map(value -> arguments(m, value)));
  }

  private static Class<?> interfaceOf(Object value) {
    return switch (value) {
      case Either<?, ?> _ -> Either.class;
      case Validated<?, ?> _ -> Validated.class;
      case EitherOrBoth<?, ?> _ -> EitherOrBoth.class;
      default -> NonEmptyList.class;
    };
  }

  @ParameterizedTest(name = "{0}: {1}")
  @MethodSource("rawValues")
  @DisplayName("round-trips a value read raw")
  void roundTripsRaw(JsonMapper mapper, Object value) {
    String json = mapper.writerFor(interfaceOf(value)).writeValueAsString(value);

    assertThat(mapper.readValue(json, interfaceOf(value))).isEqualTo(value);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("mappers")
  @DisplayName("round-trips contents typed Object in a field")
  void roundTripsObjectContents(JsonMapper mapper) {
    var either = new AnyEither(Either.right(list()));
    var validated = new AnyValidated(Validated.invalid(map()));
    var both = new AnyBoth(EitherOrBoth.both(list(), map()));
    var nel = new AnyList(NonEmptyList.of(list(), map()));

    assertThat(mapper.readValue(mapper.writeValueAsString(either), AnyEither.class))
        .isEqualTo(either);
    assertThat(mapper.readValue(mapper.writeValueAsString(validated), AnyValidated.class))
        .isEqualTo(validated);
    assertThat(mapper.readValue(mapper.writeValueAsString(both), AnyBoth.class)).isEqualTo(both);
    assertThat(mapper.readValue(mapper.writeValueAsString(nel), AnyList.class)).isEqualTo(nel);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("mappers")
  @DisplayName("round-trips declared contents in a field")
  void roundTripsDeclaredContents(JsonMapper mapper) {
    var either = new ListedEither(Either.right(list()));
    var validated = new MappedValidated(Validated.valid(map()));
    var both = new DeclaredBoth(EitherOrBoth.both(list(), map()));
    var lists = new ListsInList(NonEmptyList.of(list(), list()));
    var nested = new NestedEither(Either.right(NonEmptyList.of("a", "b")));

    assertThat(mapper.readValue(mapper.writeValueAsString(either), ListedEither.class))
        .isEqualTo(either);
    assertThat(mapper.readValue(mapper.writeValueAsString(validated), MappedValidated.class))
        .isEqualTo(validated);
    assertThat(mapper.readValue(mapper.writeValueAsString(both), DeclaredBoth.class))
        .isEqualTo(both);
    assertThat(mapper.readValue(mapper.writeValueAsString(lists), ListsInList.class))
        .isEqualTo(lists);
    assertThat(mapper.readValue(mapper.writeValueAsString(nested), NestedEither.class))
        .isEqualTo(nested);
  }
}
