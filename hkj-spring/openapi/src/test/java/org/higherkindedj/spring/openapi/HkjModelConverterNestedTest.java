// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeMap;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.ResolvableType;

/**
 * How {@link HkjModelConverter} asks the rest of the chain for a type argument, which the
 * converters after it rely on: springdoc's own read a property's parent, and swagger-core's context
 * tells two questions apart by their names.
 */
@DisplayName("HkjModelConverter asks for a nested type argument")
class HkjModelConverterNestedTest {

  /** Records each question that reaches the end of the chain, and answers it as a string. */
  private static final class Recording implements ModelConverter {

    private final List<AnnotatedType> asked = new ArrayList<>();

    @Override
    @SuppressWarnings("rawtypes") // swagger-core's converter contract returns a raw Schema
    public Schema resolve(
        AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
      asked.add(type);
      return new StringSchema();
    }
  }

  private static List<AnnotatedType> askedFor(ResolvableType type) {
    Recording recording = new Recording();
    ModelConverterContext context =
        new ModelConverterContextImpl(
            List.of(new HkjModelConverter(new HkjProperties(), SpecVersion.V30), recording));

    context.resolve(new AnnotatedType(type.getType()));

    return recording.asked;
  }

  @Test
  @DisplayName("as a property with a parent, which springdoc's Pageable and Sort converters read")
  void asAPropertyWithAParent() {
    List<AnnotatedType> asked =
        askedFor(ResolvableType.forClassWithGenerics(NonEmptyList.class, String.class));

    assertThat(asked)
        .singleElement()
        .satisfies(
            question -> {
              assertThat(question.getType()).isEqualTo(String.class);
              assertThat(question.isSchemaProperty()).isTrue();
              assertThat(question.isResolveAsRef()).isTrue();
              assertThat(question.getParent()).isNotNull();
              // Empty, as for a list's items: a property customiser may read them unguarded
              assertThat(question.getCtxAnnotations()).isEmpty();
            });
  }

  @Test
  @DisplayName("under a name of its own, so the context keeps each answer apart")
  void underANameOfItsOwn() {
    List<AnnotatedType> asked =
        askedFor(ResolvableType.forClassWithGenerics(Either.class, String.class, String.class));

    assertThat(asked).hasSize(2);
    assertThat(asked).extracting(AnnotatedType::getPropertyName).doesNotHaveDuplicates();
    assertThat(asked.get(0)).isNotEqualTo(asked.get(1));
  }

  /** An expression, which Jackson writes as its value: it leads to itself with no model between. */
  record Expression(@JsonValue Either<Integer, NonEmptyList<Expression>> value) {}

  /** A directory listing, a map of itself. */
  @SuppressWarnings("serial") // never serialised by the JDK
  static class Listing extends TreeMap<String, Either<String, Listing>> {}

  @ParameterizedTest
  @ValueSource(classes = {Expression.class, Listing.class})
  @DisplayName("a finite number of times, for a type that leads to itself with no model between")
  void endsACycleWithNoModelInIt(Class<?> type) {
    ModelConverterContext context =
        new ModelConverterContextImpl(
            List.of(
                new HkjModelConverter(new HkjProperties(), SpecVersion.V30),
                new ModelResolver(Json.mapper())));

    assertThat(context.resolve(new AnnotatedType(type).resolveAsRef(true))).isNotNull();
  }
}
