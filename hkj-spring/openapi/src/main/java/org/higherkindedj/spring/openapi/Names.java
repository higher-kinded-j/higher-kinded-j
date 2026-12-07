// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.ResolvableType;

/**
 * Writes a type for a reader of the document: an error type by its simple name, which is also the
 * name of its schema, and a collection as the JSON array it is written as.
 */
final class Names {

  /** How deep collections of collections are described, which also ends an F-bounded element. */
  private static final int MAX_DEPTH = 4;

  private Names() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns the type's simple name, with its type arguments when it has them.
   *
   * @param type the type
   * @return the name, such as {@code UserNotFoundError} or {@code Box<String>}
   */
  static String of(ResolvableType type) {
    return of(type, Set.<Type>of());
  }

  /** Names {@code type}, writing an F-bounded variable or wildcard met again as its raw class. */
  private static String of(ResolvableType type, Set<Type> naming) {
    if (type.isArray()) {
      return of(type.getComponentType(), naming) + "[]";
    }
    Class<?> raw = type.resolve();
    if (raw == null) {
      return "Object";
    }
    String name = raw.getSimpleName().isEmpty() ? raw.getName() : raw.getSimpleName();
    // A class token's own variables, as a sealed type's permitted subclass gives them, say nothing
    if (!type.hasGenerics() || type.hasUnresolvableGenerics() || naming.size() >= MAX_DEPTH) {
      return name;
    }
    Set<Type> deeper = naming;
    if (type.getType() instanceof TypeVariable<?> || type.getType() instanceof WildcardType) {
      if (naming.contains(type.getType())) {
        return name;
      }
      deeper = new HashSet<>(naming);
      deeper.add(type.getType());
    }
    Set<Type> inner = deeper;
    return name
        + Arrays.stream(type.getGenerics())
            .map(generic -> of(generic, inner))
            .collect(Collectors.joining(", ", "<", ">"));
  }

  /**
   * Returns the type as a document reader sees it: a collection or an array, which the handlers
   * write as a JSON array, as {@code a list of} its element, and any other type by {@link #of}.
   *
   * @param type the type
   * @return the description, such as {@code UserNotFoundError} or {@code a list of String}
   */
  static String describe(ResolvableType type) {
    return describe(type, 0);
  }

  /** Describes {@code type}, naming it by {@link #of} past a few levels of nested collections. */
  private static String describe(ResolvableType type, int depth) {
    Class<?> raw = type.toClass();
    if (depth < MAX_DEPTH && raw.isArray()) {
      return "a list of " + describe(type.getComponentType(), depth + 1);
    }
    if (depth < MAX_DEPTH && Iterable.class.isAssignableFrom(raw)) {
      return "a list of " + describe(type.as(Iterable.class).getGeneric(0), depth + 1);
    }
    return of(type);
  }

  /**
   * Joins names for a reader: {@code A}, {@code A or B}, or {@code A, B or C}.
   *
   * @param names the names
   * @return the joined names, empty for none
   */
  static String either(List<String> names) {
    return names.size() <= 1
        ? String.join("", names)
        : String.join(", ", names.subList(0, names.size() - 1)) + " or " + names.getLast();
  }
}
