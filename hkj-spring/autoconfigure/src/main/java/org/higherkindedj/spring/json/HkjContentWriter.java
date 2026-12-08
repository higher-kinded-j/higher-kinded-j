// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.jsontype.TypeSerializer;

/**
 * Shared writing of the contents of the HKJ serialisers.
 *
 * <p>Under default typing, Jackson writes a type id for a value exactly where a reader of the same
 * declared type expects one. {@code JsonGenerator.writePOJO} never writes one, so a list or a map
 * held by an {@code Either} could not be read back. Each content value is written here as Jackson's
 * own collection serialisers write an element: with the type serialiser of its declared type, or of
 * {@code Object} when none is declared.
 */
final class HkjContentWriter {

  private HkjContentWriter() {}

  /**
   * Finds the declared generic type for {@code rawClass} at the current binding site, looking
   * through the content type of a collection or map holding it.
   *
   * @param property the bean property, if any
   * @param rawClass the HKJ type being serialised
   * @return the matching parameterised type, or {@code null} when unresolvable (raw write)
   */
  static @Nullable JavaType resolveTargetType(@Nullable BeanProperty property, Class<?> rawClass) {
    if (property == null) {
      return null;
    }
    for (JavaType type = property.getType(); type != null; type = type.getContentType()) {
      if (type.hasRawClass(rawClass)) {
        return type;
      }
    }
    return null;
  }

  /**
   * Writes {@code value} with the type serialiser of {@code declared}, or of {@code Object} when
   * {@code declared} is {@code null}.
   *
   * @param value the content value
   * @param declared its declared type, or {@code null} when unknown
   * @param gen the generator
   * @param ctxt the serialisation context
   */
  static void write(
      @Nullable Object value,
      @Nullable JavaType declared,
      JsonGenerator gen,
      SerializationContext ctxt) {
    if (value == null) {
      ctxt.defaultSerializeNullValue(gen);
      return;
    }
    JavaType type = declared != null ? declared : ctxt.getTypeFactory().constructType(Object.class);
    TypeSerializer typeSer = ctxt.findTypeSerializer(type);
    ValueSerializer<Object> ser = ctxt.findContentValueSerializer(value.getClass(), null);
    if (typeSer == null) {
      ser.serialize(value, gen, ctxt);
    } else {
      ser.serializeWithType(value, gen, ctxt, typeSer);
    }
  }
}
