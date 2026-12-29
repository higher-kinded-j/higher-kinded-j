// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.higherkindedj.optics.processing.NullAwayCompiler.compile;
import static org.higherkindedj.optics.processing.NullAwayCompiler.source;

import com.google.testing.compile.Compilation;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.NullAwayCompiler.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A consumer can hand a nullable value to an effect Path's {@code equals}, as to any object's: the
 * parameter of {@code Object.equals} admits null, and so does each Path's override.
 */
@DisplayName("A nullness checker lets a nullable value reach a Path's equals")
class PathEqualsNullnessTest {

  /** Each public Path, compared with a value that may be null. */
  private static final JavaFileObject COMPARED =
      source(
          "com.example.Compared",
          """
          package com.example;

          import org.higherkindedj.hkt.effect.*;
          import org.higherkindedj.hkt.id.IdKind;
          import org.jspecify.annotations.Nullable;

          class Compared {
            static void compare(
                @Nullable Object other,
                CompletableFuturePath<String> future,
                EitherOrBothPath<String, String> eitherOrBoth,
                EitherPath<String, String> either,
                FreeApPath<IdKind.Witness, String> freeAp,
                FreePath<IdKind.Witness, String> free,
                GenericPath<IdKind.Witness, String> generic,
                IdPath<String> id,
                IOPath<String> io,
                LazyPath<String> lazy,
                ListPath<String> list,
                MaybePath<String> maybe,
                NonDetPath<String> nonDet,
                OptionalPath<String> optional,
                ReaderPath<String, String> reader,
                TrampolinePath<String> trampoline,
                TryPath<String> tryPath,
                ValidationPath<String, String> validation,
                VResultPath<String, String> vresult,
                WithStatePath<String, String> withState,
                WriterPath<String, String> writer) {
              future.equals(other);
              eitherOrBoth.equals(other);
              either.equals(other);
              freeAp.equals(other);
              free.equals(other);
              generic.equals(other);
              id.equals(other);
              io.equals(other);
              lazy.equals(other);
              list.equals(other);
              maybe.equals(other);
              nonDet.equals(other);
              optional.equals(other);
              reader.equals(other);
              trampoline.equals(other);
              tryPath.equals(other);
              validation.equals(other);
              vresult.equals(other);
              withState.equals(other);
              writer.equals(other);
            }
          }
          """);

  @ParameterizedTest(name = "{0}")
  @EnumSource(Configuration.class)
  @DisplayName("each public Path's equals takes a nullable value")
  void equalsTakesANullableValue(Configuration configuration) {
    Compilation compilation = compile(configuration, COMPARED);

    assertThat(compilation).succeededWithoutWarnings();
  }
}
