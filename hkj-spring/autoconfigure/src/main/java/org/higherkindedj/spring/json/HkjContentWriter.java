// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.jsontype.TypeSerializer;

/** Shared writing of the contents of the HKJ serialisers. */
final class HkjContentWriter {

  private HkjContentWriter() {}

  /**
   * Writes {@code value}, declared as {@code declared}, with the type id a reader of that declared
   * type expects.
   *
   * <p>A declared type is written as a bean property is: its type serialiser, and a serialiser
   * built for the declared type narrowed to the value's class, so nested HKJ types keep their
   * content types. An undeclared ({@code Object}) value takes {@code Object}'s type serialiser,
   * which default typing gives, or else its own class's, such as one from {@code @JsonTypeInfo}.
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
    Class<?> cls = value.getClass();
    JavaType type;
    TypeSerializer typeSer;
    if (declared == null || declared.isJavaLangObject()) {
      type = ctxt.constructType(cls);
      typeSer = ctxt.findTypeSerializer(ctxt.constructType(Object.class));
      if (typeSer == null) {
        typeSer = ctxt.findTypeSerializer(type);
      }
    } else {
      type = declared.hasRawClass(cls) ? declared : ctxt.constructSpecializedType(declared, cls);
      typeSer = ctxt.findTypeSerializer(declared);
    }
    ValueSerializer<Object> ser = ctxt.findContentValueSerializer(type, null);
    if (typeSer == null) {
      ser.serialize(value, gen, ctxt);
    } else {
      ser.serializeWithType(value, gen, ctxt, typeSer);
    }
  }
}
