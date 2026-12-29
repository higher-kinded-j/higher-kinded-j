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
 * Which focus NullAway infers where a helper hands a nullable focus to a consumer's function, and
 * the function is an implicit lambda returning a generic call, as {@code k -> Maybe.just(k == null
 * ? "x" : k)}, as the book's "What a nullness checker sees" says.
 *
 * <p>In either configuration, NullAway infers the focus from the call the lambda returns, reads it
 * as non-null, and reports the optic, which declares it nullable. A lambda that declares its
 * parameter, or a call that names its type argument, passes. The test pins NullAway as the build
 * resolves it: a release that takes the focus's type from the optic fails it, and the book's
 * section needs the same change.
 */
@DisplayName("A nullness checker reads a nullable focus as non-null through a consumer's function")
class FocusInferenceNullnessTest {

  /**
   * A nullable focus handed to an implicit lambda returning a generic call, through a lens, a
   * traversal and an {@code Each}, on lines 24 to 27, and the two ways to say what the lambda
   * takes, on lines 31 to 34.
   */
  private static final JavaFileObject FUNCTIONS =
      source(
          "com.example.Functions",
          """
          package com.example;

          import java.util.List;
          import org.higherkindedj.hkt.effect.Path;
          import org.higherkindedj.hkt.effect.PathOps;
          import org.higherkindedj.hkt.maybe.Maybe;
          import org.higherkindedj.optics.Lens;
          import org.higherkindedj.optics.Traversal;
          import org.higherkindedj.optics.each.EachInstances;
          import org.higherkindedj.optics.extensions.LensExtensions;
          import org.higherkindedj.optics.extensions.TraversalExtensions;
          import org.higherkindedj.optics.util.Traversals;
          import org.jspecify.annotations.Nullable;

          class Functions {
            record Config(@Nullable String apiKey) {}

            static final Lens<Config, @Nullable String> API_KEY =
                Lens.of(Config::apiKey, (c, k) -> new Config(k));
            static final Traversal<List<@Nullable String>, @Nullable String> ELEMS =
                Traversals.<@Nullable String>forList();

            static void inferred(Config config, List<@Nullable String> tags) {
              LensExtensions.modifyMaybe(API_KEY, k -> Maybe.just(k == null ? "x" : k), config);
              TraversalExtensions.modifyAllMaybe(ELEMS, t -> Maybe.just(t == null ? "-" : t), tags);
              PathOps.traverseEachMaybe(
                  tags, EachInstances.<@Nullable String>listEach(), t -> Path.just(t == null ? "-" : t));
            }

            static void said(Config config) {
              LensExtensions.modifyMaybe(
                  API_KEY, (@Nullable String k) -> Maybe.just(k == null ? "x" : k), config);
              LensExtensions.modifyMaybe(
                  API_KEY, k -> Maybe.<String>just(k == null ? "x" : k), config);
            }
          }
          """);

  @ParameterizedTest(name = "{0}")
  @EnumSource(Configuration.class)
  @DisplayName(
      "NullAway reads a nullable focus as non-null where an implicit lambda over it returns a"
          + " generic call")
  void anImplicitLambdaReturningACallReadsTheFocusAsNonNull(Configuration configuration) {
    Compilation compilation = compile(configuration, FUNCTIONS);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorCount(3);
    assertThat(compilation)
        .hadErrorContaining(
            "Lens<Config, @Nullable String> cannot be converted to Lens<Config, String>")
        .inFile(FUNCTIONS)
        .onLine(24);
    assertThat(compilation)
        .hadErrorContaining("cannot be converted to Traversal<List<@Nullable String>, String>")
        .inFile(FUNCTIONS)
        .onLine(25);
    assertThat(compilation)
        .hadErrorContaining("cannot be converted to Each<List<@Nullable String>, String>")
        .inFile(FUNCTIONS)
        .onLine(27);
  }
}
