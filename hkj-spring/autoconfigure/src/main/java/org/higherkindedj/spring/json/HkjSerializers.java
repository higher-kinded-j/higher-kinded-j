// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ser.Serializers;

/**
 * Builds each HKJ serialiser for the type Jackson is writing, as Jackson builds a serialiser for
 * one of its own collections.
 *
 * <p>Serialisation has no contextual type, so a serialiser learns its content types only from the
 * {@link JavaType} it is built for: a field's declared type, a collection's element type, the type
 * given to {@code writerFor}, or the type an HKJ serialiser writes its own contents with.
 */
final class HkjSerializers extends Serializers.Base {

  private static final long serialVersionUID = 1L;

  @Override
  public @Nullable ValueSerializer<?> findSerializer(
      SerializationConfig config,
      JavaType type,
      BeanDescription.Supplier beanDescRef,
      JsonFormat.@Nullable Value formatOverrides) {
    Class<?> raw = type.getRawClass();
    if (Either.class.isAssignableFrom(raw)) {
      JavaType either = type.findSuperType(Either.class);
      return new EitherSerializer(
          either.containedTypeOrUnknown(0), either.containedTypeOrUnknown(1));
    }
    if (Validated.class.isAssignableFrom(raw)) {
      JavaType validated = type.findSuperType(Validated.class);
      return new ValidatedSerializer(
          validated.containedTypeOrUnknown(0), validated.containedTypeOrUnknown(1));
    }
    if (EitherOrBoth.class.isAssignableFrom(raw)) {
      JavaType both = type.findSuperType(EitherOrBoth.class);
      return new EitherOrBothSerializer(
          both.containedTypeOrUnknown(0), both.containedTypeOrUnknown(1));
    }
    if (NonEmptyList.class.isAssignableFrom(raw)) {
      return new NonEmptyListSerializer(
          type.findSuperType(NonEmptyList.class).containedTypeOrUnknown(0));
    }
    return null;
  }
}
