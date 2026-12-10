// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.util.Objects;
import java.util.stream.Stream;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;

/**
 * A type as a declaration writes it, read part by part: the one walk every processor that waits for
 * a later annotation-processing round reads a type with.
 *
 * <p>A type another processor generates does not exist yet in the round that writes it, and javac
 * hands the processors an error type in its place, wherever in a written type its name stands. Each
 * processor that waits for such a type asks the same question of every type it reads, and differs
 * only in what it does with the answer: which unresolved names it takes for a class it generates
 * itself, whether it reads the type-use annotations on a part, and what it does with a declared
 * type it meets. So the walk is here once, and hands each part over; the rules stay with the
 * processor that reads them.
 */
public final class WrittenType {

  private WrittenType() {}

  /**
   * A type and every type it is written from: each type argument, with those of a type javac could
   * not resolve, which it keeps; the enclosing type; an array's component; and a wildcard's bound.
   * Every part is among them, whatever its kind, so a caller reading the type-use annotations on
   * each part meets those on a primitive or a type variable too, and meets the enclosing type of a
   * type nothing encloses, which is of kind {@code NONE}. A type variable's bounds are read where
   * it is declared, so they are not among them.
   *
   * <p>The parts are read as they are asked for, so a caller looking for one part stops at it.
   *
   * @param type a type a processor reads, as a declaration writes it
   * @return the type and its parts, each before the parts it is written from, a type's arguments
   *     before its enclosing type (non-null)
   */
  public static Stream<TypeMirror> partsOf(TypeMirror type) {
    Objects.requireNonNull(type, "type");
    // Dispatched on the kind, not on the interface a mirror implements: an error type is a
    // declared type to instanceof.
    Stream<TypeMirror> inner =
        switch (type.getKind()) {
          case DECLARED, ERROR -> {
            DeclaredType declared = (DeclaredType) type;
            yield Stream.concat(
                declared.getTypeArguments().stream(), Stream.of(declared.getEnclosingType()));
          }
          case ARRAY -> Stream.of(((ArrayType) type).getComponentType());
          case WILDCARD -> {
            WildcardType wildcard = (WildcardType) type;
            yield Stream.of(wildcard.getExtendsBound(), wildcard.getSuperBound())
                .filter(Objects::nonNull);
          }
          default -> Stream.empty();
        };
    return Stream.concat(Stream.of(type), inner.flatMap(WrittenType::partsOf));
  }
}
