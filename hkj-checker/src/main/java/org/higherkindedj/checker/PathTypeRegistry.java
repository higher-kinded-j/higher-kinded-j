// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Static registry of all concrete Path types and their relationships.
 *
 * <p>This registry is used by the {@link PathTypeMismatchChecker} to determine whether two types
 * belong to the same Path family. It maps each fully qualified class name to its Path category, the
 * simple name of the Path type it is read as, and provides lookup methods for type comparison. An
 * implementation of a Path interface, such as {@code DefaultVStreamPath}, is read as that
 * interface, as javac reads it in a chain and as the run-time mismatch message names it.
 */
public final class PathTypeRegistry {

  private PathTypeRegistry() {}

  /** The sealed Path root: every concrete Path type is assignable to it. */
  public static final String CHAINABLE_FQN = "org.higherkindedj.hkt.effect.capability.Chainable";

  /**
   * The capability marking paths whose work has not run yet. Narrower than {@link #CHAINABLE_FQN}:
   * an eager path such as {@code MaybePath} holds a value that already exists.
   */
  public static final String DEFERRED_FQN = "org.higherkindedj.hkt.effect.capability.Deferred";

  /** The lazy task that methods such as {@code Ref.set} and {@code Promise.complete} build. */
  public static final String VTASK_FQN = "org.higherkindedj.hkt.vtask.VTask";

  /** Maps fully qualified class names to their Path categories. */
  private static final Map<String, String> QUALIFIED_TO_CATEGORY =
      Map.ofEntries(
          Map.entry("org.higherkindedj.hkt.effect.MaybePath", "MaybePath"),
          Map.entry("org.higherkindedj.hkt.effect.EitherPath", "EitherPath"),
          Map.entry("org.higherkindedj.hkt.effect.TryPath", "TryPath"),
          Map.entry("org.higherkindedj.hkt.effect.IOPath", "IOPath"),
          Map.entry("org.higherkindedj.hkt.effect.VTaskPath", "VTaskPath"),
          Map.entry("org.higherkindedj.hkt.effect.DefaultVTaskPath", "VTaskPath"),
          Map.entry("org.higherkindedj.hkt.effect.ValidationPath", "ValidationPath"),
          Map.entry("org.higherkindedj.hkt.effect.EitherOrBothPath", "EitherOrBothPath"),
          Map.entry("org.higherkindedj.hkt.effect.VResultPath", "VResultPath"),
          Map.entry("org.higherkindedj.hkt.effect.IdPath", "IdPath"),
          Map.entry("org.higherkindedj.hkt.effect.OptionalPath", "OptionalPath"),
          Map.entry("org.higherkindedj.hkt.effect.GenericPath", "GenericPath"),
          Map.entry("org.higherkindedj.hkt.effect.TrampolinePath", "TrampolinePath"),
          Map.entry("org.higherkindedj.hkt.effect.FreePath", "FreePath"),
          Map.entry("org.higherkindedj.hkt.effect.FreeApPath", "FreeApPath"),
          Map.entry("org.higherkindedj.hkt.effect.ListPath", "ListPath"),
          Map.entry("org.higherkindedj.hkt.effect.StreamPath", "StreamPath"),
          Map.entry("org.higherkindedj.hkt.effect.VStreamPath", "VStreamPath"),
          Map.entry("org.higherkindedj.hkt.effect.DefaultVStreamPath", "VStreamPath"),
          Map.entry("org.higherkindedj.hkt.effect.NonDetPath", "NonDetPath"),
          Map.entry("org.higherkindedj.hkt.effect.ReaderPath", "ReaderPath"),
          Map.entry("org.higherkindedj.hkt.effect.WithStatePath", "WithStatePath"),
          Map.entry("org.higherkindedj.hkt.effect.WriterPath", "WriterPath"),
          Map.entry("org.higherkindedj.hkt.effect.LazyPath", "LazyPath"),
          Map.entry("org.higherkindedj.hkt.effect.CompletableFuturePath", "CompletableFuturePath"),
          Map.entry("org.higherkindedj.hkt.expression.ForPath", "ForPath"),
          Map.entry("org.higherkindedj.optics.focus.FocusPath", "FocusPath"),
          Map.entry("org.higherkindedj.optics.focus.AffinePath", "AffinePath"),
          Map.entry("org.higherkindedj.optics.focus.TraversalPath", "TraversalPath"));

  /** The Path categories: each registered type's simple name, or its interface's. */
  private static final Set<String> CATEGORIES = Set.copyOf(QUALIFIED_TO_CATEGORY.values());

  /**
   * Returns the total number of registered Path types, an implementation of a Path interface
   * counted beside the interface.
   *
   * @return the count of registered Path types
   */
  public static int registeredTypeCount() {
    return QUALIFIED_TO_CATEGORY.size();
  }

  /**
   * Returns an unmodifiable set of all Path categories: the simple names of the registered Path
   * types, apart from an implementation, which is read as its interface.
   *
   * @return set of simple names
   */
  public static Set<String> allSimpleNames() {
    return CATEGORIES;
  }

  /**
   * Checks whether the given fully qualified type name is a registered Path type.
   *
   * @param qualifiedName the fully qualified class name
   * @return true if it is a registered Path type
   */
  public static boolean isPathType(String qualifiedName) {
    return QUALIFIED_TO_CATEGORY.containsKey(qualifiedName);
  }

  /**
   * Checks whether the given simple name is a Path category.
   *
   * @param simpleName the simple class name
   * @return true if it names a Path category
   */
  public static boolean isPathTypeBySimpleName(String simpleName) {
    return CATEGORIES.contains(simpleName);
  }

  /**
   * Returns the Path category for a given fully qualified type name: its simple name, or for an
   * implementation of a Path interface, the interface's, so {@code DefaultVStreamPath} is read as
   * {@code VStreamPath}.
   *
   * @param qualifiedName the fully qualified class name
   * @return the category if registered, or empty if not a known Path type
   */
  public static Optional<String> getPathCategory(String qualifiedName) {
    return Optional.ofNullable(QUALIFIED_TO_CATEGORY.get(qualifiedName));
  }

  /**
   * Checks whether two fully qualified type names belong to the same Path family.
   *
   * <p>Two types are in the same family if they resolve to the same category in the registry. For
   * example, "org.higherkindedj.hkt.effect.MaybePath" and itself are the same family, and so are
   * "org.higherkindedj.hkt.effect.DefaultVStreamPath" and
   * "org.higherkindedj.hkt.effect.VStreamPath".
   *
   * @param qualifiedName1 the first fully qualified class name
   * @param qualifiedName2 the second fully qualified class name
   * @return true if both are registered Path types with the same category
   */
  public static boolean areSamePathFamily(String qualifiedName1, String qualifiedName2) {
    String category1 = QUALIFIED_TO_CATEGORY.get(qualifiedName1);
    String category2 = QUALIFIED_TO_CATEGORY.get(qualifiedName2);
    if (category1 == null || category2 == null) {
      return false;
    }
    return category1.equals(category2);
  }

  /**
   * Returns the name a Path gives its conversion into the given Path type: {@code toEitherPath} for
   * {@code EitherPath}. The name says nothing about whether a given Path has the method: each Path
   * declares only the conversions it supports, so a caller reads that from the Path's own members.
   *
   * @param targetType the simple name of the target Path type
   * @return the conversion method's name
   */
  public static String conversionMethodName(String targetType) {
    return "to" + targetType;
  }
}
