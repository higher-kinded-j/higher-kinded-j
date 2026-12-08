// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.higherkindedj.hkt.validated.Validated;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.WritableTypeId;
import tools.jackson.databind.SerializationContext;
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

  /** Creates a new ValidatedSerializer for the Validated type. */
  @SuppressWarnings("unchecked")
  public ValidatedSerializer() {
    super((Class<Validated<?, ?>>) (Class<?>) Validated.class);
  }

  @Override
  public void serialize(Validated<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    gen.writeStartObject();
    writeFields(value, gen);
    gen.writeEndObject();
  }

  @Override
  public void serializeWithType(
      Validated<?, ?> value, JsonGenerator gen, SerializationContext ctxt, TypeSerializer typeSer) {
    WritableTypeId typeId =
        typeSer.writeTypePrefix(
            gen, ctxt, typeSer.typeId(value, Validated.class, JsonToken.START_OBJECT));
    writeFields(value, gen);
    typeSer.writeTypeSuffix(gen, ctxt, typeId);
  }

  private static void writeFields(Validated<?, ?> value, JsonGenerator gen) {
    value.fold(
        errors -> {
          gen.writeName("valid");
          gen.writeBoolean(false);
          gen.writeName("errors");
          gen.writePOJO(errors);
          return null;
        },
        valid -> {
          gen.writeName("valid");
          gen.writeBoolean(true);
          gen.writeName("value");
          gen.writePOJO(valid);
          return null;
        });
  }
}
