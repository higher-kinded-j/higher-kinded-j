// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A widened Focus path whose component's type holds a nullable type variable at any depth, as
 * {@code List<@Nullable T>}, {@code List<@Nullable T[]>} and {@code List<Shell<@Nullable T>.Inner>}
 * do, names its lens's type arguments: {@code Lens.<Holder<T>, List<@Nullable T>>of(...)}. A
 * nullness checker that infers the lens from its read alone, as NullAway does, would read that
 * argument as {@code T}, and the widening's step would not take the lens. Any other component keeps
 * {@code Lens.of(...)}. The suite in {@code nullnessTest} runs NullAway over the result.
 */
@DisplayName(
    "A widened path names its lens's type arguments over a nullable type variable or a wildcard")
class FocusNullableTypeVariableTest {

  private static Compilation compilation;

  @BeforeAll
  static void compile() {
    compilation =
        javac()
            .withProcessors(new FocusProcessor(), new CompanionAnnotationProcessor())
            .withOptions("-Xlint:all", "-Werror")
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.Holder",
                    """
                    package com.example;

                    import java.util.List;
                    import java.util.Optional;
                    import org.higherkindedj.optics.annotations.GenerateFocus;
                    import org.jspecify.annotations.Nullable;

                    @GenerateFocus
                    public record Holder<T extends @Nullable Object>(
                        List<@Nullable T> items,
                        Optional<List<@Nullable T>> later,
                        List<? extends @Nullable T> loose,
                        List<? super @Nullable T> sink,
                        List<T> plain,
                        List<@Nullable String> words,
                        List<? extends String> bounded,
                        List<?> any,
                        List<int[]> rows,
                        List<@Nullable T[]> arrays,
                        List<T[]> plainArrays,
                        List<Shell<@Nullable T>.Inner> inners,
                        List<Shell<T>.Inner> plainInners) {}
                    """),
                JavaFileObjects.forSourceString(
                    "com.example.Shell",
                    """
                    package com.example;

                    import org.jspecify.annotations.Nullable;

                    public class Shell<V extends @Nullable Object> {
                      public class Inner {}
                    }
                    """));
    assertThat(compilation).succeeded();
  }

  private static String generated() throws IOException {
    return compilation
        .generatedSourceFile("com.example.HolderFocus")
        .orElseThrow()
        .getCharContent(true)
        .toString();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"items", "later", "loose", "sink", "arrays", "inners", "bounded", "any"})
  @DisplayName(
      "a nullable type variable at any depth, through an array's component or an enclosing type,"
          + " or a wildcard argument, names them")
  void aNullableTypeVariableNamesTheTypeArguments(String component) throws IOException {
    assertThat(generated())
        .containsPattern("Lens\\.<Holder<T>, .*>of\\(Holder<T>::" + component + ",");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"plain", "words", "rows", "plainArrays", "plainInners"})
  @DisplayName(
      "a type variable left unannotated, a nullable argument of another kind, and an array"
          + " argument keep Lens.of")
  void anyOtherComponentKeepsLensOf(String component) throws IOException {
    assertThat(generated()).contains("Lens.of(Holder<T>::" + component + ",");
  }
}
