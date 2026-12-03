// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator;

import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.FocusProcessor;
import org.higherkindedj.optics.processing.TraversalProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

/**
 * A widened {@code PSortedSet} or {@code PSortedMap} compiles in a record named after the
 * PCollections factory its optic expression names twice.
 *
 * <p>{@code PSortedSetGenerator} and {@code PSortedMapValueGenerator} write {@code TreePSet} or
 * {@code TreePMap} twice in one expression. When the record is itself called {@code TreePSet}, the
 * Focus file names the record, so JavaPoet writes the PCollections class out in full, and a second
 * name left bare would mean the record. Each occurrence must go through {@code $T} so that JavaPoet
 * writes both the same way.
 */
@DisplayName("A widened sorted PCollections container in a record named after its factory")
class RepeatedFactoryNameFocusTest {

  /** A record named {@code name} of one component {@code f}, under {@code @GenerateFocus}. */
  private record Row(String name, String component, String importedType) {
    JavaFileObject source() {
      return JavaFileObjects.forSourceString(
          "com.example." + name,
          """
          package com.example;

          import org.higherkindedj.optics.annotations.GenerateFocus;
          import %s;

          @GenerateFocus(widenCollections = true)
          public record %s(%s f) {}
          """
              .formatted(importedType, name, component));
    }

    @Override
    public String toString() {
      return name + " (" + component + ")";
    }
  }

  /** The two reproductions, and the same components in a record of another name. */
  private static final List<Row> ROWS =
      List.of(
          new Row("TreePSet", "PSortedSet<String>", "org.pcollections.PSortedSet"),
          new Row("TreePMap", "PSortedMap<String, Integer>", "org.pcollections.PSortedMap"),
          new Row("Holder", "PSortedSet<String>", "org.pcollections.PSortedSet"),
          new Row("Scores", "PSortedMap<String, Integer>", "org.pcollections.PSortedMap"));

  @ParameterizedTest(name = "{0}")
  @FieldSource("ROWS")
  @DisplayName("should compile under -Xlint:all, with no warning in a generated file")
  void shouldCompileWithoutAWarning(Row row) {
    Compilation compilation =
        javac()
            .withProcessors(new TraversalProcessor(), new FocusProcessor())
            .withOptions("-Xlint:all")
            .compile(row.source());

    assertThat(compilation.errors().stream().map(RepeatedFactoryNameFocusTest::describe)).isEmpty();
    assertThat(
            compilation.warnings().stream()
                .filter(warning -> warning.getSource() != null)
                .filter(warning -> warning.getSource().getName().contains("SOURCE_OUTPUT"))
                .map(RepeatedFactoryNameFocusTest::describe))
        .isEmpty();
  }

  @Test
  @DisplayName("should write the PCollections factory in full both times when the record is named")
  void shouldQualifyBothOccurrencesWhenTheRecordTakesTheName() throws Exception {
    Compilation compilation =
        javac()
            .withProcessors(new TraversalProcessor(), new FocusProcessor())
            .compile(ROWS.get(0).source());

    String focus =
        compilation
            .generatedSourceFile("com.example.TreePSetFocus")
            .orElseThrow()
            .getCharContent(true)
            .toString();

    assertThat(focus)
        .contains("org.pcollections.TreePSet.from(org.pcollections.TreePSet.fromSortedSet(source)");
  }

  private static String describe(Diagnostic<? extends JavaFileObject> diagnostic) {
    String file = diagnostic.getSource() == null ? "-" : diagnostic.getSource().getName();
    return file + ":" + diagnostic.getLineNumber() + " " + diagnostic.getMessage(null);
  }
}
