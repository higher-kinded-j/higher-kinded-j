// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.WritableTypeId;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.jsontype.TypeSerializer;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * Jackson 3.x serialiser for {@link NonEmptyList} types.
 *
 * <p>Serialises a {@code NonEmptyList} as a plain JSON array of its elements, in order ({@code
 * head} followed by {@code tail}). For example {@code NonEmptyList.of("a", "b")} becomes {@code
 * ["a", "b"]}. This is the natural wire shape for a {@code NonEmptyList<Error>} accumulating-error
 * channel crossing an HTTP boundary.
 *
 * @see NonEmptyListDeserializer
 */
public class NonEmptyListSerializer extends StdSerializer<NonEmptyList<?>> {

  private static final long serialVersionUID = 1L;

  /** Declared element type, or {@code null} when unknown (a raw write). */
  private final JavaType elementType;

  /** Creates a new NonEmptyListSerializer for the NonEmptyList type. */
  public NonEmptyListSerializer() {
    this(null);
  }

  @SuppressWarnings("unchecked")
  NonEmptyListSerializer(JavaType elementType) {
    super((Class<NonEmptyList<?>>) (Class<?>) NonEmptyList.class);
    this.elementType = elementType;
  }

  @Override
  public void serialize(NonEmptyList<?> value, JsonGenerator gen, SerializationContext ctxt) {
    gen.writeStartArray();
    writeElements(value, gen, ctxt);
    gen.writeEndArray();
  }

  @Override
  public void serializeWithType(
      NonEmptyList<?> value, JsonGenerator gen, SerializationContext ctxt, TypeSerializer typeSer) {
    WritableTypeId typeId =
        typeSer.writeTypePrefix(
            gen, ctxt, typeSer.typeId(value, NonEmptyList.class, JsonToken.START_ARRAY));
    writeElements(value, gen, ctxt);
    typeSer.writeTypeSuffix(gen, ctxt, typeId);
  }

  private void writeElements(NonEmptyList<?> value, JsonGenerator gen, SerializationContext ctxt) {
    for (Object element : value.toJavaList()) {
      HkjContentWriter.write(element, elementType, gen, ctxt);
    }
  }
}
