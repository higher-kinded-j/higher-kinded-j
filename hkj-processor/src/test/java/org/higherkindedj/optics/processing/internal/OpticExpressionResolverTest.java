// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import static org.junit.jupiter.api.Assertions.*;

import com.palantir.javapoet.ClassName;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link OpticExpressionResolver} covering multi-import resolution, a class named more
 * than once, and the order of the arguments.
 */
@DisplayName("OpticExpressionResolver")
class OpticExpressionResolverTest {

  @Test
  @DisplayName("should resolve multiple imports in left-to-right order")
  void shouldResolveMultipleImportsInOrder() {
    String expr = "Affines.eitherRight()";
    Set<String> imports = Set.of("org.higherkindedj.optics.util.Affines");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.eitherRight()", resolved);
    assertEquals(1, args.size());
  }

  @Test
  @DisplayName("should resolve two imports ordered by position in expression")
  void shouldResolveTwoImportsOrderedByPosition() {
    String expr = "EachInstances.listEach()";
    Set<String> imports = Set.of("org.higherkindedj.optics.each.EachInstances");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.listEach()", resolved);
    assertEquals(1, args.size());
  }

  @Test
  @DisplayName("should handle empty imports set")
  void shouldHandleEmptyImports() {
    String expr = "someExpression()";
    Set<String> imports = Set.of();
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("someExpression()", resolved);
    assertTrue(args.isEmpty());
  }

  @Test
  @DisplayName("should use word-boundary matching to avoid substring replacement")
  void shouldUseWordBoundaryMatching() {
    // "List" should not match inside "ImmutableList"
    String expr = "ImmutableList.of()";
    Set<String> imports = Set.of("java.util.List");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    // "List" should not be replaced inside "ImmutableList" due to word-boundary matching
    // but since List appears as a suffix, it IS at a word boundary after "Immutable"
    // Actually, the regex uses (?<![A-Za-z0-9_]) which means the char before must not be
    // alphanumeric. 'e' before 'L' IS alphanumeric, so it should NOT match.
    assertEquals("ImmutableList.of()", resolved);
  }

  @Test
  @DisplayName("should resolve multiple imports sorted by position")
  void shouldResolveMultipleImportsSortedByPosition() {
    String expr = "Alpha.foo(Beta.bar())";
    Set<String> imports = Set.of("com.pkg.Alpha", "com.pkg.Beta");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.foo($T.bar())", resolved);
    assertEquals(2, args.size());
  }

  @Test
  @DisplayName(
      "should give each occurrence of a class named twice its own placeholder and argument")
  void shouldResolveEveryOccurrenceOfARepeatedName() {
    String expr = "TreePSet.from(TreePSet.fromSortedSet(source).comparator(), list)";
    Set<String> imports = Set.of("org.pcollections.TreePSet");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.from($T.fromSortedSet(source).comparator(), list)", resolved);
    ClassName treePSet = ClassName.get("org.pcollections", "TreePSet");
    assertEquals(List.of(treePSet, treePSet), args);
  }

  @Test
  @DisplayName("should interleave the arguments of several classes, one for each occurrence")
  void shouldInterleaveArgumentsOfSeveralClasses() {
    String expr = "Alpha.foo(Beta.bar(), Alpha.baz())";
    Set<String> imports = Set.of("com.pkg.Alpha", "com.pkg.Beta");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.foo($T.bar(), $T.baz())", resolved);
    assertEquals(
        List.of(
            ClassName.get("com.pkg", "Alpha"),
            ClassName.get("com.pkg", "Beta"),
            ClassName.get("com.pkg", "Alpha")),
        args);
  }

  @Test
  @DisplayName(
      "should keep arguments in order when a name first appears inside a longer identifier")
  void shouldKeepArgumentsInOrderWhenANameFirstAppearsInsideALongerIdentifier() {
    // "Alpha" first turns up inside "XAlpha", ahead of the "Beta" that is really there.
    String expr = "XAlpha.f(Beta.g(), Alpha.h())";
    Set<String> imports = Set.of("com.pkg.Alpha", "com.pkg.Beta");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("XAlpha.f($T.g(), $T.h())", resolved);
    assertEquals(
        List.of(ClassName.get("com.pkg", "Beta"), ClassName.get("com.pkg", "Alpha")), args);
  }

  @Test
  @DisplayName("should tell apart two names where one is a prefix of the other")
  void shouldTellApartNamesSharingAPrefix() {
    String expr = "TreePSet.of(Tree.x(), TreePSet.y())";
    Set<String> imports = Set.of("com.pkg.Tree", "org.pcollections.TreePSet");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.of($T.x(), $T.y())", resolved);
    ClassName treePSet = ClassName.get("org.pcollections", "TreePSet");
    assertEquals(List.of(treePSet, ClassName.get("com.pkg", "Tree"), treePSet), args);
  }

  @Test
  @DisplayName("should add no argument for an import whose name the expression does not use")
  void shouldAddNoArgumentForAnUnusedImport() {
    String expr = "Alpha.foo()";
    Set<String> imports = Set.of("com.pkg.Alpha", "com.pkg.Beta");
    List<Object> args = new ArrayList<>();

    String resolved = OpticExpressionResolver.resolve(expr, imports, args);

    assertEquals("$T.foo()", resolved);
    assertEquals(List.of(ClassName.get("com.pkg", "Alpha")), args);
  }
}
