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
 * A consumer who holds {@code CompletableFutureMonad} or {@code OptionalTMonad} by its own type can
 * pass it the functions {@code Monad} takes: each override asks for no more than the interface.
 */
@DisplayName("A nullness checker lets a monad's own type take the functions Monad takes")
class MonadOverrideNullnessTest {

  private static final JavaFileObject CALLS =
      source(
          "com.example.Calls",
          """
          package com.example;

          import java.util.Optional;
          import java.util.function.Function;
          import org.higherkindedj.hkt.Kind;
          import org.higherkindedj.hkt.future.CompletableFutureKind;
          import org.higherkindedj.hkt.future.CompletableFutureMonad;
          import org.higherkindedj.hkt.id.IdKind;
          import org.higherkindedj.hkt.optional_t.OptionalTKind;
          import org.higherkindedj.hkt.optional_t.OptionalTMonad;
          import org.jspecify.annotations.Nullable;

          class Calls {
            static Kind<CompletableFutureKind.Witness, Integer> flatMapLambda(
                CompletableFutureMonad monad, Kind<CompletableFutureKind.Witness, String> name) {
              return monad.flatMap(value -> monad.of(value.length()), name);
            }

            static Kind<CompletableFutureKind.Witness, Integer> flatMapFunction(
                CompletableFutureMonad monad,
                Function<String, Kind<CompletableFutureKind.Witness, Integer>> lookup,
                Kind<CompletableFutureKind.Witness, String> name) {
              return monad.flatMap(lookup, name);
            }

            static Kind<OptionalTKind.Witness<IdKind.Witness>, Integer> ap(
                OptionalTMonad<IdKind.Witness> monad,
                Kind<OptionalTKind.Witness<IdKind.Witness>, Function<String, Integer>> length,
                Kind<OptionalTKind.Witness<IdKind.Witness>, String> name) {
              return monad.ap(length, name);
            }

            static Kind<OptionalTKind.Witness<IdKind.Witness>, Integer> apOfNullableResult(
                OptionalTMonad<IdKind.Witness> monad,
                Kind<OptionalTKind.Witness<IdKind.Witness>, Function<String, @Nullable Integer>> ff,
                Kind<OptionalTKind.Witness<IdKind.Witness>, String> fa) {
              return monad.map(
                  o -> o.orElse(null),
                  monad.map2(ff, fa, (f, a) -> Optional.ofNullable(f.apply(a))));
            }
          }
          """);

  @ParameterizedTest(name = "{0}")
  @EnumSource(Configuration.class)
  @DisplayName("flatMap on a future, and ap on an OptionalT, take a function of non-null types")
  void overridesTakeTheInterfacesFunctions(Configuration configuration) {
    Compilation compilation = compile(configuration, CALLS);

    assertThat(compilation).succeededWithoutWarnings();
  }
}
