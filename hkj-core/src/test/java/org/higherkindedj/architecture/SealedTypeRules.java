// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.architecture.ArchitectureTestBase.getProductionClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.util.List;
import java.util.Set;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.focus.NavigatorAffinePath;
import org.higherkindedj.optics.focus.NavigatorFocusPath;
import org.higherkindedj.optics.focus.NavigatorTraversalPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Architecture rules enforcing sealed type hierarchy conventions.
 *
 * <p>In higher-kinded-j, sealed types (algebraic data types) follow two patterns:
 *
 * <ul>
 *   <li>A variant is in the same package as its sealed type, or nested within it (like {@code
 *       Either.Left} and {@code Either.Right})
 *   <li>A variant is final, a record, or sealed itself, so the hierarchy stays closed
 * </ul>
 *
 * <p>Both rules read each sealed type's permitted subclasses, so a renamed variant, or a new sealed
 * type, is checked as well.
 */
@DisplayName("Sealed Type Hierarchy Rules")
class SealedTypeRules {

  /**
   * The capability interfaces are implemented by the Path types in {@code
   * org.higherkindedj.hkt.effect}, by design: they are not data types with variants.
   */
  private static final String CAPABILITY_PACKAGE = "org.higherkindedj.hkt.effect.capability";

  /**
   * The navigators {@code @GenerateFocus} writes extend these, so they are non-sealed on purpose.
   */
  private static final Set<String> OPEN_ON_PURPOSE =
      Set.of(
          NavigatorFocusPath.class.getName(),
          NavigatorAffinePath.class.getName(),
          NavigatorTraversalPath.class.getName());

  private static JavaClasses classes;

  @BeforeAll
  static void setup() {
    classes = getProductionClasses();
  }

  @Test
  @DisplayName("A sealed type's variants are in its package")
  void variants_are_in_their_sealed_types_package() {
    List<JavaClass> sealedTypes =
        classes.stream()
            .filter(JavaClass::isSealed)
            .filter(type -> !type.getPackageName().equals(CAPABILITY_PACKAGE))
            .toList();

    // The rule finds the sealed types itself, so check that it still finds the core data types.
    assertThat(sealedTypes)
        .extracting(JavaClass::getName)
        .contains(
            Maybe.class.getName(),
            Either.class.getName(),
            Try.class.getName(),
            Validated.class.getName());

    List<String> elsewhere =
        sealedTypes.stream()
            .flatMap(
                type ->
                    type.getPermittedSubclasses().orElseThrow().stream()
                        .filter(variant -> !variant.getPackageName().equals(type.getPackageName()))
                        .map(variant -> variant.getName() + " is a variant of " + type.getName()))
            .toList();
    assertThat(elsewhere).as("variants outside their sealed type's package").isEmpty();
  }

  @Test
  @DisplayName("A sealed type's variants are final, records or sealed")
  void variants_are_final_or_sealed() {
    List<String> open =
        classes.stream()
            .filter(JavaClass::isSealed)
            .flatMap(type -> type.getPermittedSubclasses().orElseThrow().stream())
            .filter(
                variant ->
                    !variant.getModifiers().contains(JavaModifier.FINAL) && !variant.isSealed())
            .map(JavaClass::getName)
            .filter(name -> !OPEN_ON_PURPOSE.contains(name))
            .toList();
    assertThat(open).as("variants that are neither final nor sealed").isEmpty();
  }
}
