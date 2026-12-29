// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import javax.annotation.processing.Processor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A type-use annotation is copied with the values its declaration wrote, where javapoet's own copy
 * would say something else or would not compile. Each generated file is compiled here too, so a
 * copy javac refuses fails the test.
 */
@DisplayName("A copied type-use annotation keeps the values it was written with")
class CopiedAnnotationValuesTest {

  private static Compilation compile(Processor processor, String generate, String record) {
    return javac()
        .withProcessors(processor)
        .compile(
            JavaFileObjects.forSourceString(
                "com.example.Shapes",
                """
                package com.example;

                import java.lang.annotation.ElementType;
                import java.lang.annotation.Target;
                import java.util.List;
                import org.higherkindedj.optics.annotations.%s;

                @Target(ElementType.TYPE_USE)
                @interface Allowed {
                  String[] values();

                  int[] codes() default {1, 2};
                }

                @Target(ElementType.TYPE_USE)
                @interface Range {
                  double min() default 0;

                  double max() default 1;

                  float[] steps() default {};
                }

                @Target(ElementType.TYPE_USE)
                @interface Within {
                  Range value();
                }

                @Target(ElementType.TYPE_USE)
                @interface Text {
                  String value() default "";

                  char mark() default ' ';
                }

                @%s
                %s
                """
                    .formatted(generate, generate, record)));
  }

  @Test
  @DisplayName("an array written empty is kept, where its member has no default")
  void emptyArrayWithNoDefault() {
    Compilation compilation =
        compile(
            new LensProcessor(),
            "GenerateLenses",
            "record Person(@Allowed(values = {}) String name) {}");

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation,
        "com.example.PersonLenses",
        "public static Lens<Person, @Allowed(values = {}) String> name()");
  }

  @Test
  @DisplayName("an array written empty is kept, where its member's default is not empty")
  void emptyArrayOverADefault() {
    Compilation compilation =
        compile(
            new LensProcessor(),
            "GenerateLenses",
            "record Person(List<@Allowed(values = \"a\", codes = {}) String> tags) {}");

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation,
        "com.example.PersonLenses",
        "Lens<Person, List<@Allowed(values = \"a\", codes = {}) String>> tags()");
  }

  @Test
  @DisplayName("an infinite or NaN double is written as the constant that holds it")
  void notFiniteDouble() {
    Compilation compilation =
        compile(
            new LensProcessor(),
            "GenerateLenses",
            """
            record Reading(
                @Range(min = Double.NEGATIVE_INFINITY, max = Double.POSITIVE_INFINITY) Double value,
                @Range(min = Double.NaN, max = 2.5) Double other) {}
            """);

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation,
        "com.example.ReadingLenses",
        "@Range(min = Double.NEGATIVE_INFINITY, max = Double.POSITIVE_INFINITY) Double> value()");
    assertGeneratedCodeContains(
        compilation,
        "com.example.ReadingLenses",
        "@Range(min = Double.NaN, max = 2.5) Double> other()");
  }

  @Test
  @DisplayName("an infinite or NaN float is written so too, in an array and in a nested annotation")
  void notFiniteFloatAtDepth() {
    Compilation compilation =
        compile(
            new FocusProcessor(),
            "GenerateFocus",
            """
            record Reading(
                @Range(steps = {0.5f, Float.NaN, Float.NEGATIVE_INFINITY}) Double value,
                @Within(@Range(steps = {}, max = Float.POSITIVE_INFINITY)) Double other) {}
            """);

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation,
        "com.example.ReadingFocus",
        "@Range(steps = {0.5f, Float.NaN, Float.NEGATIVE_INFINITY}) Double> value()");
    assertGeneratedCodeContains(
        compilation,
        "com.example.ReadingFocus",
        "@Within(@Range(steps = {}, max = Double.POSITIVE_INFINITY)) Double> other()");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "@Text(\"a\\u2028b\")",
        "@Text(mark = '\\u2029')",
        "@Text(\"\\udc00x\")",
        "@Text(mark = '\\ud800')",
        "@Text(\"caf\\u00e9\")"
      })
  @DisplayName("a character outside ASCII is written as its escape")
  void characterOutsideAscii(String annotation) {
    Compilation compilation =
        compile(
            new LensProcessor(),
            "GenerateLenses",
            "record Person(" + annotation + " String name) {}");

    assertThat(compilation).succeeded();
    assertGeneratedCodeContains(
        compilation,
        "com.example.PersonLenses",
        "public static Lens<Person, " + annotation + " String> name()");
  }
}
