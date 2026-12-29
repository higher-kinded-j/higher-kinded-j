// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.FreePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.higherkindedj.spring.json.HkjJacksonModule;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

/**
 * A swagger-core model converter that describes the Higher-Kinded-J types as {@link
 * HkjJacksonModule} writes them, wherever they appear in a request or response body.
 *
 * <p>Without it, springdoc reads these types as Java beans and documents shapes the JSON never has:
 * a {@code NonEmptyList} as {@code {head, tail}} rather than an array, and an {@code Either} as one
 * schema per {@code Left} and {@code Right} record. With it:
 *
 * <ul>
 *   <li>{@code Either<L, R>} is {@code {"isRight": false, "left": L}} or {@code {"isRight": true,
 *       "right": R}}.
 *   <li>{@code Validated<E, A>} is {@code {"valid": false, "errors": E}} or {@code {"valid": true,
 *       "value": A}}.
 *   <li>{@code EitherOrBoth<L, R>} is tagged by {@code kind}: {@code "left"}, {@code "right"} or
 *       {@code "both"}, with {@code left}, {@code right} or both.
 *   <li>{@code NonEmptyList<A>} is an array of {@code A} with at least one item.
 *   <li>{@code Unit} is JSON {@code null}.
 * </ul>
 *
 * <p>These are the shapes of a value nested in a body, such as an {@code Either} inside a DTO. A
 * controller method that returns one of these types directly is written by an Effect Path
 * return-value handler instead, which {@link HkjOperationCustomizer} describes. The paths those
 * handlers write, such as {@code EitherPath} and {@code VTaskPath}, are never JSON themselves, and
 * are described as an empty schema rather than read as beans.
 *
 * <p>The wire shapes hold while {@link HkjJacksonModule} is registered, which {@code
 * hkj.json.custom-serializers-enabled} switches; with it off, Jackson writes these types as beans,
 * and the converter leaves them to the rest of the chain.
 */
public final class HkjModelConverter implements ModelConverter {

  /** The paths an Effect Path return-value handler writes. */
  private static final List<Class<?>> PATHS =
      List.of(
          EitherPath.class,
          MaybePath.class,
          TryPath.class,
          ValidationPath.class,
          EitherOrBothPath.class,
          IOPath.class,
          CompletableFuturePath.class,
          VTaskPath.class,
          VStreamPath.class,
          FreePath.class);

  /**
   * The start of the property name a nested type argument is asked under. The name is never written
   * to the document.
   */
  private static final String NESTED_NAME = "hkj-nested-";

  /** What a property customiser reads for a nested type argument, as for the items of a list. */
  private static final Annotation[] NO_ANNOTATIONS = {};

  private final Schemas schemas;
  private final boolean wireShapes;
  private final AtomicLong nestedQuestions = new AtomicLong();

  /**
   * Creates a converter for a document of the given OpenAPI version.
   *
   * @param properties the HKJ configuration, for whether {@link HkjJacksonModule} is registered
   *     ({@code hkj.json.custom-serializers-enabled}); the wire shapes are described only then
   * @param specVersion the document's OpenAPI version, as {@code springdoc.api-docs.version} sets
   *     it
   */
  public HkjModelConverter(HkjProperties properties, SpecVersion specVersion) {
    this.schemas = new Schemas(Objects.requireNonNull(specVersion, "specVersion must not be null"));
    this.wireShapes =
        Objects.requireNonNull(properties, "properties must not be null")
            .getJson()
            .isCustomSerializersEnabled();
  }

  @Override
  public boolean isOpenapi31() {
    return schemas.openapi31();
  }

  @Override
  @SuppressWarnings("rawtypes") // swagger-core's converter contract returns a raw Schema
  public @Nullable Schema resolve(
      AnnotatedType annotated, ModelConverterContext context, Iterator<ModelConverter> chain) {
    Type type = annotated.getType();
    ResolvableType resolvable = type == null ? ResolvableType.NONE : Types.resolvable(type);
    Class<?> raw = resolvable.resolve();
    if (raw != null) {
      Schema<?> shape = shapeOf(raw, resolvable, annotated, context);
      if (shape != null) {
        return shape;
      }
    }
    return chain.hasNext() ? chain.next().resolve(annotated, context, chain) : null;
  }

  private @Nullable Schema<?> shapeOf(
      Class<?> raw, ResolvableType type, AnnotatedType annotated, ModelConverterContext context) {
    if (PATHS.stream().anyMatch(path -> path.isAssignableFrom(raw))) {
      // A path is never written as JSON: its handler writes its result, which the operation
      // customiser describes. Read as a bean, it would add a meaningless schema to the components.
      return schemas.any();
    }
    if (!wireShapes) {
      return null;
    }
    if (Unit.class == raw) {
      return schemas.jsonNull();
    }
    if (NonEmptyList.class == raw) {
      Schema<Object> array =
          schemas.arrayOf(nested(type.as(NonEmptyList.class), 0, annotated, context));
      array.setMinItems(1);
      return array;
    }
    if (Either.class.isAssignableFrom(raw)) {
      ResolvableType either = type.as(Either.class);
      return schemas.oneOf(
          List.of(
              tagged(
                  "isRight",
                  schemas.booleanTag(false),
                  "left",
                  nested(either, 0, annotated, context)),
              tagged(
                  "isRight",
                  schemas.booleanTag(true),
                  "right",
                  nested(either, 1, annotated, context))));
    }
    if (Validated.class.isAssignableFrom(raw)) {
      ResolvableType validated = type.as(Validated.class);
      return schemas.oneOf(
          List.of(
              tagged(
                  "valid",
                  schemas.booleanTag(false),
                  "errors",
                  nested(validated, 0, annotated, context)),
              tagged(
                  "valid",
                  schemas.booleanTag(true),
                  "value",
                  nested(validated, 1, annotated, context))));
    }
    if (EitherOrBoth.class.isAssignableFrom(raw)) {
      ResolvableType eob = type.as(EitherOrBoth.class);
      Schema<?> left = nested(eob, 0, annotated, context);
      Schema<?> right = nested(eob, 1, annotated, context);
      Map<String, Schema<?>> both = new LinkedHashMap<>();
      both.put("kind", schemas.stringTag("both"));
      both.put("left", left);
      both.put("right", right);
      return schemas.oneOf(
          List.of(
              tagged("kind", schemas.stringTag("left"), "left", left),
              tagged("kind", schemas.stringTag("right"), "right", right),
              schemas.object(both)));
    }
    return null;
  }

  /** Returns an object with a tag property followed by one value property, both required. */
  private Schema<Object> tagged(String tag, Schema<?> tagValue, String name, Schema<?> value) {
    Map<String, Schema<?>> properties = new LinkedHashMap<>();
    properties.put(tag, tagValue);
    properties.put(name, value);
    return schemas.object(properties);
  }

  /**
   * Resolves a type argument through the rest of the converter chain, as a reference when it is a
   * named model, keeping the JSON view of the property being described.
   *
   * <p>The context remembers each answer by the type asked for, and answers a type it is still
   * resolving with whatever it holds so far: nothing, or a model half built. A model that refers to
   * itself asks for its own type from inside its own resolution. So each question here is asked as
   * a property with a name no other question has, which the context keeps apart from the model
   * being built, and the chain then answers with the reference, as it does for a model's own
   * properties.
   *
   * <p>A question asked while answering one of these keeps its name. A type written as its
   * {@code @JsonValue}, or a collection of itself, leads back to itself with no model between, and
   * only the repeated question lets the context end that.
   *
   * <p>Asked as a property, the type argument is treated as one by the rest of the chain: springdoc
   * runs an application's {@code PropertyCustomizer}s on it, which see the made-up name, and reads
   * the parent of a {@code Pageable} or a {@code Sort}, so the question carries the parent of the
   * property being described, or an empty one where that has none.
   */
  private Schema<?> nested(
      ResolvableType owner, int index, AnnotatedType annotated, ModelConverterContext context) {
    ResolvableType argument = owner.getGeneric(index);
    if (argument.resolve() == null) {
      return schemas.any();
    }
    Schema<?> parent = annotated.getParent() == null ? schemas.any() : annotated.getParent();
    Schema<?> resolved =
        context.resolve(
            new AnnotatedType(Types.concrete(argument))
                .jsonViewAnnotation(annotated.getJsonViewAnnotation())
                .ctxAnnotations(NO_ANNOTATIONS)
                .schemaProperty(true)
                .propertyName(nestedName(annotated))
                .parent(parent)
                .resolveAsRef(true));
    return resolved == null ? schemas.any() : schemas.untaggedAsAnyOf(resolved);
  }

  /** Returns the name of the nested question being answered, or a new one for any other. */
  private String nestedName(AnnotatedType annotated) {
    String asked = annotated.getPropertyName();
    return asked != null && asked.startsWith(NESTED_NAME)
        ? asked
        : NESTED_NAME + nestedQuestions.incrementAndGet();
  }
}
