// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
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
 * Jackson 3.x serialiser for {@link EitherOrBoth} (the inclusive-or).
 *
 * <p>Serialises values with a tag-based {@code kind} discriminator, since {@code EitherOrBoth} has
 * three cases:
 *
 * <pre>
 * { "kind": "left",  "left":  &lt;warnings&gt; }
 * { "kind": "right", "right": &lt;value&gt; }
 * { "kind": "both",  "left":  &lt;warnings&gt;, "right": &lt;value&gt; }
 * </pre>
 *
 * <p>This is useful when {@code EitherOrBoth} values appear nested within other objects. For
 * top-level controller return values the {@link
 * org.higherkindedj.spring.web.returnvalue.EitherOrBothPathReturnValueHandler} provides an
 * unwrapped response shaped for HTTP.
 */
public class EitherOrBothSerializer extends StdSerializer<EitherOrBoth<?, ?>> {

  private static final long serialVersionUID = 1L;

  /** Declared left/right types, or {@code null} when unknown (a raw write). */
  private final JavaType leftType;

  private final JavaType rightType;

  /** Creates a new serialiser for {@link EitherOrBoth} types. */
  public EitherOrBothSerializer() {
    this(null, null);
  }

  @SuppressWarnings("unchecked")
  private EitherOrBothSerializer(JavaType leftType, JavaType rightType) {
    super((Class<EitherOrBoth<?, ?>>) (Class<?>) EitherOrBoth.class);
    this.leftType = leftType;
    this.rightType = rightType;
  }

  @Override
  public ValueSerializer<?> createContextual(SerializationContext ctxt, BeanProperty property) {
    JavaType type = HkjContentWriter.resolveTargetType(property, EitherOrBoth.class);
    if (type != null && type.containedTypeCount() == 2) {
      return new EitherOrBothSerializer(type.containedType(0), type.containedType(1));
    }
    return this;
  }

  @Override
  public void serialize(EitherOrBoth<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    gen.writeStartObject();
    writeFields(value, gen, ctxt);
    gen.writeEndObject();
  }

  @Override
  public void serializeWithType(
      EitherOrBoth<?, ?> value,
      JsonGenerator gen,
      SerializationContext ctxt,
      TypeSerializer typeSer) {
    WritableTypeId typeId =
        typeSer.writeTypePrefix(
            gen, ctxt, typeSer.typeId(value, EitherOrBoth.class, JsonToken.START_OBJECT));
    writeFields(value, gen, ctxt);
    typeSer.writeTypeSuffix(gen, ctxt, typeId);
  }

  private void writeFields(EitherOrBoth<?, ?> value, JsonGenerator gen, SerializationContext ctxt) {
    value.<Void>fold(
        left -> {
          gen.writeName("kind");
          gen.writeString("left");
          gen.writeName("left");
          HkjContentWriter.write(left, leftType, gen, ctxt);
          return null;
        },
        right -> {
          gen.writeName("kind");
          gen.writeString("right");
          gen.writeName("right");
          HkjContentWriter.write(right, rightType, gen, ctxt);
          return null;
        },
        (left, right) -> {
          gen.writeName("kind");
          gen.writeString("both");
          gen.writeName("left");
          HkjContentWriter.write(left, leftType, gen, ctxt);
          gen.writeName("right");
          HkjContentWriter.write(right, rightType, gen, ctxt);
          return null;
        });
  }
}
