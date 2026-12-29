// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Finds the variants of a sealed error type that a response's status selects, from the {@link
 * ErrorStatus @ErrorStatus} each one declares.
 *
 * <p>A variant's status is the one the server finds for it, by the same search: the variant's own
 * annotation, then its interfaces', then its superclass's, through meta-annotations. A status
 * selects a variant only when no other variant declares it.
 *
 * <p>Two kinds of variant are never selected:
 *
 * <ul>
 *   <li>one that implements {@link HttpStatusCarrier}, since the server reads its status off the
 *       value and not from the annotation, so it declares none here;
 *   <li>a {@code non-sealed} abstract one, which Jackson cannot build. It still declares its
 *       status, so another variant with the same one shares it.
 * </ul>
 */
final class ErrorStatusVariants {

  private ErrorStatusVariants() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns the variant each status selects.
   *
   * @param errorType the declared error type
   * @return the variants by status, empty when {@code errorType} is not sealed
   */
  static Map<Integer, Class<?>> byStatus(Class<?> errorType) {
    if (!errorType.isSealed()) {
      return Map.of();
    }
    Set<Class<?>> variants = new LinkedHashSet<>();
    collect(errorType, variants);
    Map<Integer, Set<Class<?>>> declaring = new HashMap<>();
    for (Class<?> variant : variants) {
      ErrorStatus status = AnnotatedElementUtils.findMergedAnnotation(variant, ErrorStatus.class);
      if (status != null && !HttpStatusCarrier.class.isAssignableFrom(variant)) {
        declaring.computeIfAbsent(status.value(), _ -> new LinkedHashSet<>()).add(variant);
      }
    }
    Map<Integer, Class<?>> selected = new HashMap<>();
    declaring.forEach(
        (status, types) -> {
          Class<?> first = types.iterator().next();
          if (types.size() == 1 && isBuildable(first)) {
            selected.put(status, first);
          }
        });
    return selected;
  }

  /**
   * Adds every variant {@code type} permits, at any depth, and {@code type} itself unless it is
   * sealed and abstract, when each of its values is a value of a variant it permits. An enum counts
   * once: a constant with a body makes it sealed, but the constant's class is no variant.
   */
  private static void collect(Class<?> type, Set<Class<?>> variants) {
    boolean divided = type.isSealed() && !type.isEnum();
    if (!divided || !Modifier.isAbstract(type.getModifiers())) {
      variants.add(type);
    }
    if (divided) {
      for (Class<?> permitted : type.getPermittedSubclasses()) {
        collect(permitted, variants);
      }
    }
  }

  private static boolean isBuildable(Class<?> variant) {
    return variant.isEnum() || !Modifier.isAbstract(variant.getModifiers());
  }
}
