// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.higherkindedj.hkt.validated.Validated;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.WritableTypeId;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.jsontype.TypeSerializer;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * Jackson 3.x serialiser for {@link Validated} types.
 *
 * <p>Serialises Validated values as JSON objects with the following structure:
 *
 * <pre>
 * // Valid value
 * {
 *   "valid": true,
 *   "value": &lt;value&gt;
 * }
 *
 * // Invalid value
 * {
 *   "valid": false,
 *   "errors": &lt;errors&gt;
 * }
 * </pre>
 *
 * <p>This format matches what the {@link
 * org.higherkindedj.spring.web.returnvalue.ValidationPathReturnValueHandler} produces, ensuring
 * consistency across nested and top-level Validated values.
 */
public class ValidatedSerializer extends StdSerializer<Validated<?, ?>> {

  private static final long serialVersionUID = 1L;

  /** Declared error/value types, or {@code null} when unknown (a raw write). */
  private final JavaType errorType;

  private final JavaType valueType;

  /** Creates a new ValidatedSerializer for the Validated type. */
  public ValidatedSerializer() {
    this(null, null);
  }

  @SuppressWarnings("unchecked")
  private ValidatedSerializer(JavaType errorType, JavaType valueType) {
    super((Class<Validated<?, ?>>) (Class<?>) Validated.class);
    this.errorType = errorType;
    this.valueType = valueType;
  }

  @Override
  public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
    JavaType type = HkjContentWriter.resolveTargetType(property, Validated.class);
    if (type != null && type.containedTypeCount() == 2) {
      return new ValidatedSerializer(type.containedType(0), type.containedType(1));
    }
    return this;
  }

  @Override
  public void serialize(Validated<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    gen.writeStartObject();
    writeFields(value, gen, ctxt);
    gen.writeEndObject();
  }

  @Override
  public void serializeWithType(
      Validated<?, ?> value, JsonGenerator gen, SerializationContext ctxt, TypeSerializer typeSer) {
    WritableTypeId typeId =
        typeSer.writeTypePrefix(
            gen, ctxt, typeSer.typeId(value, Validated.class, JsonToken.START_OBJECT));
    writeFields(value, gen, ctxt);
    typeSer.writeTypeSuffix(gen, ctxt, typeId);
  }

  private void writeFields(Validated<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    value.fold(
        errors -> {
          gen.writeName("valid");
          gen.writeBoolean(false);
          gen.writeName("errors");
          HkjContentWriter.write(errors, errorType, gen, ctxt);
          return null;
        },
        valid -> {
          gen.writeName("valid");
          gen.writeBoolean(true);
          gen.writeName("value");
          HkjContentWriter.write(valid, valueType, gen, ctxt);
          return null;
        });
  }
}
