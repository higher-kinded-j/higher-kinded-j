// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.higherkindedj.hkt.either.Either;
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
 * Jackson serialiser for {@link Either} types.
 *
 * <p>Serialises Either values as JSON objects with the following structure:
 *
 * <pre>
 * // Right value
 * {
 *   "isRight": true,
 *   "right": &lt;value&gt;
 * }
 *
 * // Left value
 * {
 *   "isRight": false,
 *   "left": &lt;error&gt;
 * }
 * </pre>
 *
 * <p>This serialiser is useful when Either values appear nested within other objects. For top-level
 * controller return values, the {@link
 * org.higherkindedj.spring.web.returnvalue.EitherPathReturnValueHandler} provides a cleaner
 * unwrapped format using the Effect Path API.
 */
public class EitherSerializer extends StdSerializer<Either<?, ?>> {

  private static final long serialVersionUID = 1L;

  /** Declared left/right types, or {@code null} when unknown (a raw write). */
  private final JavaType leftType;

  private final JavaType rightType;

  /** Creates a new EitherSerializer for {@link Either} types. */
  public EitherSerializer() {
    this(null, null);
  }

  @SuppressWarnings("unchecked")
  private EitherSerializer(JavaType leftType, JavaType rightType) {
    super((Class<Either<?, ?>>) (Class<?>) Either.class);
    this.leftType = leftType;
    this.rightType = rightType;
  }

  @Override
  public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
    JavaType type = HkjContentWriter.resolveTargetType(property, Either.class);
    if (type != null && type.containedTypeCount() == 2) {
      return new EitherSerializer(type.containedType(0), type.containedType(1));
    }
    return this;
  }

  @Override
  public void serialize(Either<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    gen.writeStartObject();
    writeFields(value, gen, ctxt);
    gen.writeEndObject();
  }

  @Override
  public void serializeWithType(
      Either<?, ?> value, JsonGenerator gen, SerializationContext ctxt, TypeSerializer typeSer) {
    WritableTypeId typeId =
        typeSer.writeTypePrefix(
            gen, ctxt, typeSer.typeId(value, Either.class, JsonToken.START_OBJECT));
    writeFields(value, gen, ctxt);
    typeSer.writeTypeSuffix(gen, ctxt, typeId);
  }

  private void writeFields(Either<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    value.fold(
        left -> {
          gen.writeName("isRight");
          gen.writeBoolean(false);
          gen.writeName("left");
          HkjContentWriter.write(left, leftType, gen, ctxt);
          return null;
        },
        right -> {
          gen.writeName("isRight");
          gen.writeBoolean(true);
          gen.writeName("right");
          HkjContentWriter.write(right, rightType, gen, ctxt);
          return null;
        });
  }
}
