// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.higherkindedj.optics.processing.NullAwayCompiler.compile;
import static org.higherkindedj.optics.processing.NullAwayCompiler.source;

import com.google.testing.compile.Compilation;
import java.util.List;
import javax.annotation.processing.Processor;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.NullAwayCompiler.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Optics instantiated at a nullable type pass a JSpecify nullness checker, both where a consumer
 * writes them and where a generator emits them.
 *
 * <p>The checker is NullAway in JSpecify mode, configured as a consumer runs it: only
 * {@code @NullMarked} code is checked, and generated code is checked like any other. Inside a
 * {@code @NullMarked} scope an unbounded {@code <A>} means {@code <A extends Object>}, so {@code
 * Lens<Config, @Nullable String>} is legal only because the optic declares {@code A
 * extends @Nullable Object}. Nothing else in the build runs a nullness checker, so a declaration
 * that rejects a nullable type argument fails only here.
 *
 * <p>Every fixture runs twice: in JSpecify mode alone, and with the two options the book tells a
 * consumer to add, since an optic that passes one and fails the other breaks a build that follows
 * the book.
 */
@DisplayName("A nullness checker accepts optics at a nullable type")
@ParameterizedClass(name = "{0}")
@EnumSource(Configuration.class)
class NullableFocusNullnessTest {

  private final Configuration configuration;

  NullableFocusNullnessTest(Configuration configuration) {
    this.configuration = configuration;
  }

  /** What a consumer checking every source file, generated ones included, would see. */
  private Compilation compileChecked(List<Processor> processors, JavaFileObject... sources) {
    return compile(configuration, processors, List.of(), sources);
  }

  private Compilation compileChecked(JavaFileObject... sources) {
    return compileChecked(List.of(), sources);
  }

  /**
   * As {@link #compileChecked(List, JavaFileObject...)}, but with the generated classes left
   * unchecked, as a consumer who excludes generated code has them. Their signatures are still read
   * as annotated, so a use site is held to the types they declare.
   */
  private Compilation compileCheckedOutsideGenerated(
      List<Processor> processors, JavaFileObject... sources) {
    return compile(
        configuration,
        processors,
        List.of(
            "-XepOpt:NullAway:ExcludedClassAnnotations=org.higherkindedj.optics.annotations.Generated"),
        sources);
  }

  @Nested
  @DisplayName("where a null stays refused")
  class StillRefused {

    @Test
    @DisplayName("At's value sits inside an Optional, so it stays non-null")
    void atKeepsANonNullValue() {
      // An Optional cannot hold null, so At's A keeps the implicit non-null bound. The rejection
      // is also the proof that the checker ran at all.
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.MapSlot",
                  """
                  package com.example;

                  import java.util.Map;
                  import org.higherkindedj.optics.At;
                  import org.jspecify.annotations.Nullable;

                  class MapSlot {
                    @Nullable At<Map<String, String>, String, @Nullable String> slot;
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "type variable A of type org.higherkindedj.optics.At does not have a @Nullable upper"
                  + " bound");
    }

    @Test
    @DisplayName("Edit.set writes through a nullable focus, but never a null value")
    void editSetRefusesANullValue() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.ClearKey",
                  """
                  package com.example;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.edit.Edit;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.jspecify.annotations.Nullable;

                  class ClearKey {
                    record Config(@Nullable String apiKey) {}

                    static Edit<Config> clear() {
                      FocusPath<Config, @Nullable String> apiKey =
                          FocusPath.of(Lens.of(Config::apiKey, (c, k) -> new Config(k)));
                      return Edit.set(apiKey, null);
                    }
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("passing @Nullable parameter 'null' where @NonNull is required");
    }

    @Test
    @DisplayName("a bridge that holds the focus as it is takes no nullable focus into its type")
    void aBridgeThatHoldsTheFocusRefusesANullableOne() {
      // An Effect Path, Either, Try, Id and Free keep a non-null value, so a bridge with no way to
      // say what a null focus becomes cannot type one: the one-argument conversion's result cannot
      // be written, and a FocusPath at a nullable focus is refused at the call.
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Holds",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.free.OpticPrograms;
                  import org.jspecify.annotations.Nullable;

                  class Holds {
                    record Config(@Nullable String apiKey) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (c, k) -> new Config(k));
                    static final FocusPath<Config, @Nullable String> KEY = FocusPath.of(API_KEY);

                    static void use(Config config) {
                      EitherPath<String, String> converted = KEY.toEitherPath(config);
                      EitherPath<String, Config> path = Path.right(config);
                      var focused = path.focus(KEY);
                      var program = OpticPrograms.get(config, API_KEY);
                    }
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "EitherPath<String, @Nullable String> cannot be converted to EitherPath<String,"
                  + " String>");
      assertThat(compilation)
          .hadErrorContaining(
              "FocusPath<Config, @Nullable String> cannot be converted to FocusPath<Config,"
                  + " String>");
      assertThat(compilation)
          .hadErrorContaining(
              "Lens<Config, @Nullable String> cannot be converted to Lens<Config, String>");
    }

    @Test
    @DisplayName("a validator sees the nullable focus, so dereferencing it unchecked is refused")
    void aValidatorSeesTheNullableFocus() {
      // The bridges hand a validator the focus as it is: its implicit parameter is typed
      // @Nullable, so a dereference without a check is reported, while a checked one passes.
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Unchecked",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.extensions.LensExtensions;
                  import org.jspecify.annotations.Nullable;

                  class Unchecked {
                    record Config(@Nullable String apiKey) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (c, k) -> new Config(k));

                    static Either<String, Config> trimmed(Config config) {
                      return LensExtensions.modifyEither(
                          API_KEY, k -> Either.right(k.trim()), config);
                    }
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("dereferenced expression 'k' is @Nullable");
    }

    @Test
    @DisplayName("a Right or a Success always holds a value, so a nullable one cannot build it")
    void aSuccessRefusesANullableValue() {
      // Each factory, and of on a monad that refuses null, takes a non-null value, so each call
      // with a nullable one is reported on its own line.
      JavaFileObject builds =
          source(
              "com.example.Builds",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.either.Either;
              import org.higherkindedj.hkt.either.EitherMonad;
              import org.higherkindedj.hkt.either_t.EitherT;
              import org.higherkindedj.hkt.id.IdKind;
              import org.higherkindedj.hkt.id.IdMonad;
              import org.higherkindedj.hkt.trymonad.Try;
              import org.higherkindedj.hkt.trymonad.TryKindHelper;
              import org.jspecify.annotations.Nullable;

              class Builds {
                static void build(@Nullable String raw) {
                  Either.<String, String>right(raw);
                  Try.<String>success(raw);
                  Path.<String, String>right(raw);
                  Path.<String>success(raw);
                  TryKindHelper.TRY.<String>success(raw);
                  EitherT.<IdKind.Witness, String, String>right(IdMonad.instance(), raw);
                  EitherMonad.<String>instance().<String>of(raw);
                }
              }
              """);

      Compilation compilation = compileChecked(builds);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(7);
      for (int line = 15; line <= 21; line++) {
        assertThat(compilation)
            .hadErrorContaining("passing @Nullable parameter 'raw' where @NonNull is required")
            .inFile(builds)
            .onLine(line);
      }
    }

    @Test
    @DisplayName("the value a Right or a Success hands back needs no null check")
    void aSuccessHandsBackANonNullValue() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Reads",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.trymonad.Try;

                  class Reads {
                    static int read(Either<String, String> either, Try<String> attempt)
                        throws Throwable {
                      return either.getRight().length()
                          + attempt.get().length()
                          + attempt.orElseGet(() -> "fallback").length();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a Left always holds an error, so a nullable one cannot build it")
    void aFailureRefusesANullableError() {
      JavaFileObject builds =
          source(
              "com.example.Fails",
              """
              package com.example;

              import org.higherkindedj.hkt.either.Either;
              import org.higherkindedj.hkt.either.EitherMonad;
              import org.higherkindedj.hkt.either_t.EitherT;
              import org.higherkindedj.hkt.id.IdKind;
              import org.higherkindedj.hkt.id.IdMonad;
              import org.higherkindedj.hkt.maybe.Maybe;
              import org.jspecify.annotations.Nullable;

              class Fails {
                static void fail(@Nullable String raw) {
                  Either.<String, String>left(raw);
                  EitherT.<IdKind.Witness, String, String>left(IdMonad.instance(), raw);
                  EitherMonad.<String>instance().<String>raiseError(raw);
                  Maybe.<String>nothing().<String>toEither(raw);
                }
              }
              """);

      Compilation compilation = compileChecked(builds);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(4);
      for (int line = 13; line <= 16; line++) {
        assertThat(compilation)
            .hadErrorContaining("passing @Nullable parameter 'raw' where @NonNull is required")
            .inFile(builds)
            .onLine(line);
      }
    }

    @Test
    @DisplayName("the error a Left hands back needs no null check")
    void aFailureHandsBackANonNullError() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.ReadsError",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.either.Either;

                  class ReadsError {
                    static int read(Either<String, String> either) {
                      return either.getLeft().length();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("an error is never null, so no MonadError raises a nullable one")
    void raiseErrorRefusesANullableError() {
      JavaFileObject raises =
          source(
              "com.example.Raises",
              """
              package com.example;

              import org.higherkindedj.hkt.MonadError;
              import org.higherkindedj.hkt.TypeArity;
              import org.higherkindedj.hkt.Unit;
              import org.higherkindedj.hkt.WitnessArity;
              import org.higherkindedj.hkt.id.IdMonad;
              import org.higherkindedj.hkt.maybe.MaybeMonad;
              import org.higherkindedj.hkt.maybe_t.MaybeTMonad;
              import org.higherkindedj.hkt.optional.OptionalMonad;
              import org.higherkindedj.hkt.optional_t.OptionalTMonad;
              import org.jspecify.annotations.Nullable;

              class Raises {
                static <F extends WitnessArity<TypeArity.Unary>, E> void raise(
                    MonadError<F, E> errors, @Nullable E raw, @Nullable Unit none) {
                  errors.<String>raiseError(raw);
                  MaybeMonad.INSTANCE.<String>raiseError(none);
                  OptionalMonad.INSTANCE.<String>raiseError(none);
                  new MaybeTMonad<>(IdMonad.instance()).<String>raiseError(none);
                  new OptionalTMonad<>(IdMonad.instance()).<String>raiseError(none);
                }
              }
              """);

      Compilation compilation = compileChecked(raises);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(5);
      assertThat(compilation)
          .hadErrorContaining("passing @Nullable parameter 'raw' where @NonNull is required")
          .inFile(raises)
          .onLine(17);
      for (int line = 18; line <= 21; line++) {
        assertThat(compilation)
            .hadErrorContaining("passing @Nullable parameter 'none' where @NonNull is required")
            .inFile(raises)
            .onLine(line);
      }
    }

    @Test
    @DisplayName("a lazy computation always gives a value, so a nullable one cannot build it")
    void aComputationRefusesANullableValue() {
      // A value factory takes a non-null value, and a hand-written task or IO must return one
      JavaFileObject builds =
          source(
              "com.example.Computes",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.io.IO;
              import org.higherkindedj.hkt.lazy.Lazy;
              import org.higherkindedj.hkt.state.State;
              import org.higherkindedj.hkt.vstream.VStream;
              import org.higherkindedj.hkt.vtask.VTask;
              import org.jspecify.annotations.Nullable;

              class Computes {
                static void build(@Nullable String raw) {
                  VTask.<String>succeed(raw);
                  State.<Integer, String>pure(raw);
                  Lazy.<String>now(raw);
                  VStream.<String>succeed(raw);
                  Path.<String>ioPure(raw);
                  VTask<String> task = () -> raw;
                  IO<String> io = () -> raw;
                }
              }
              """);

      Compilation compilation = compileChecked(builds);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(7);
      for (int line = 13; line <= 17; line++) {
        assertThat(compilation)
            .hadErrorContaining("passing @Nullable parameter 'raw' where @NonNull is required")
            .inFile(builds)
            .onLine(line);
      }
      for (int line = 18; line <= 19; line++) {
        assertThat(compilation)
            .hadErrorContaining("returning @Nullable expression")
            .inFile(builds)
            .onLine(line);
      }
    }

    @Test
    @DisplayName("the value a lazy computation hands back needs no null check")
    void aComputationHandsBackANonNullValue() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.ReadsComputations",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.lazy.Lazy;
                  import org.higherkindedj.hkt.reader.Reader;
                  import org.higherkindedj.hkt.state.State;
                  import org.higherkindedj.hkt.vtask.VTask;
                  import org.higherkindedj.hkt.writer.Writer;

                  class ReadsComputations {
                    static int read(
                        VTask<String> task,
                        Lazy<String> lazy,
                        State<Integer, String> state,
                        Reader<Integer, String> reader,
                        Writer<String, String> writer)
                        throws Throwable {
                      return task.run().length()
                          + lazy.force().length()
                          + state.run(0).value().length()
                          + reader.run(0).length()
                          + writer.run().length();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("written by hand")
  class HandWritten {

    @Test
    @DisplayName("every optic type takes a nullable focus and a nullable source")
    void everyOpticAdmitsANullableTypeArgument() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Instantiations",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Map;
                  import org.higherkindedj.hkt.Kind;
                  import org.higherkindedj.hkt.id.IdKind;
                  import org.higherkindedj.optics.Affine;
                  import org.higherkindedj.optics.At;
                  import org.higherkindedj.optics.Each;
                  import org.higherkindedj.optics.Fold;
                  import org.higherkindedj.optics.Getter;
                  import org.higherkindedj.optics.Iso;
                  import org.higherkindedj.optics.Ixed;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.Optic;
                  import org.higherkindedj.optics.Prism;
                  import org.higherkindedj.optics.Setter;
                  import org.higherkindedj.optics.Traversal;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.higherkindedj.optics.indexed.IndexedFold;
                  import org.higherkindedj.optics.indexed.IndexedLens;
                  import org.higherkindedj.optics.indexed.IndexedTraversal;
                  import org.jspecify.annotations.Nullable;

                  class Instantiations {
                    record Config(@Nullable String apiKey) {}

                    @Nullable Optic<@Nullable Config, @Nullable Config, @Nullable String, @Nullable String>
                        optic;
                    @Nullable Lens<@Nullable Config, @Nullable String> lens;
                    @Nullable Getter<@Nullable Config, @Nullable String> getter;
                    @Nullable Setter<@Nullable Config, @Nullable String> setter;
                    @Nullable Fold<@Nullable Config, @Nullable String> fold;
                    @Nullable Traversal<@Nullable Config, @Nullable String> traversal;
                    @Nullable Iso<@Nullable String, @Nullable String> iso;
                    @Nullable Prism<@Nullable String, @Nullable String> prism;
                    @Nullable Affine<@Nullable String, @Nullable String> affine;
                    @Nullable Each<List<@Nullable String>, @Nullable String> each;
                    @Nullable Ixed<Map<String, @Nullable String>, String, @Nullable String> ixed;
                    @Nullable IndexedLens<String, @Nullable Config, @Nullable String> indexedLens;
                    @Nullable IndexedFold<Integer, @Nullable Config, @Nullable String> indexedFold;
                    @Nullable IndexedTraversal<Integer, @Nullable Config, @Nullable String>
                        indexedTraversal;
                    @Nullable FocusPath<@Nullable Config, @Nullable String> focusPath;
                    @Nullable AffinePath<@Nullable Config, @Nullable String> affinePath;
                    @Nullable TraversalPath<@Nullable Config, @Nullable String> traversalPath;
                    @Nullable Kind<IdKind.Witness, @Nullable String> kind;
                    @Nullable At<@Nullable Map<String, String>, String, String> nullableSourceAt;
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("the shipped factories and documented shapes type as written")
    void shippedFactoriesTypeAsWritten() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Shapes",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.hkt.effect.MaybePath;
                  import org.higherkindedj.optics.Affine;
                  import org.higherkindedj.optics.Fold;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.Prism;
                  import org.higherkindedj.optics.Traversal;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.higherkindedj.optics.util.Affines;
                  import org.higherkindedj.optics.util.Prisms;
                  import org.higherkindedj.optics.util.Traversals;
                  import org.jspecify.annotations.Nullable;

                  class Shapes {
                    record Config(@Nullable String apiKey) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (config, apiKey) -> new Config(apiKey));

                    static void use(Config config, List<@Nullable String> tags) {
                      Config cleared = API_KEY.set(null, config);
                      @Nullable String apiKey = API_KEY.get(cleared);

                      // The nullable source the two shipped null-rulers declare.
                      Affine<@Nullable String, String> present = Affines.nullable();
                      Prism<@Nullable String, String> notNull = Prisms.notNull();
                      Affine<Config, String> presentKey = API_KEY.andThen(present);
                      Affine<Config, String> notNullKey = API_KEY.andThen(notNull);

                      // An Optional cannot hold null, so a read through one is typed non-null.
                      Optional<String> first = API_KEY.asFold().preview(config);
                      Optional<String> some = presentKey.getOptional(config);

                      // The documented Focus shapes.
                      FocusPath<Config, @Nullable String> apiKeyPath = FocusPath.of(API_KEY);
                      AffinePath<Config, String> safeApiKey = apiKeyPath.nullable();
                      AffinePath<Config, @Nullable String> apiKeyAffine = apiKeyPath.asAffine();
                      Optional<String> read = apiKeyAffine.getOptional(config);
                      MaybePath<String> maybe = apiKeyPath.toMaybePath(config);

                      // A nullable element, reached by the element traversal.
                      Traversal<List<@Nullable String>, @Nullable String> elements =
                          Traversals.forList();
                      TraversalPath<List<@Nullable String>, @Nullable String> each =
                          TraversalPath.of(elements);
                      List<@Nullable String> all = each.getAll(tags);
                      Optional<String> firstTag = each.preview(tags);
                      Fold<List<@Nullable String>, @Nullable String> tagFold = elements.asFold();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("the factories and helpers over a nullable element type as written")
    void factoriesAndHelpersTypeAsWritten() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Helpers",
                  """
                  package com.example;

                  import java.util.Collection;
                  import java.util.List;
                  import java.util.Map;
                  import java.util.Optional;
                  import java.util.Set;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
                  import org.higherkindedj.hkt.validated.FieldError;
                  import org.higherkindedj.hkt.validated.Validated;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.optics.Affine;
                  import org.higherkindedj.optics.At;
                  import org.higherkindedj.optics.Each;
                  import org.higherkindedj.optics.EachIndexed;
                  import org.higherkindedj.optics.Ixed;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.Prism;
                  import org.higherkindedj.optics.Traversal;
                  import org.higherkindedj.optics.at.AtInstances;
                  import org.higherkindedj.optics.each.EachInstances;
                  import org.higherkindedj.optics.Getter;
                  import org.higherkindedj.optics.Iso;
                  import org.higherkindedj.optics.Setter;
                  import org.higherkindedj.optics.edit.Edit;
                  import org.higherkindedj.optics.edit.FallibleEdit;
                  import org.higherkindedj.optics.extensions.TraversalExtensions;
                  import org.higherkindedj.optics.indexed.IndexedLens;
                  import org.higherkindedj.optics.indexed.Pair;
                  import org.higherkindedj.optics.extensions.FoldExtensions;
                  import org.higherkindedj.optics.extensions.LensExtensions;
                  import org.higherkindedj.optics.fluent.OpticOps;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.FocusPaths;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.higherkindedj.optics.indexed.IndexedTraversal;
                  import org.higherkindedj.optics.ixed.IxedInstances;
                  import org.higherkindedj.optics.util.Affines;
                  import org.higherkindedj.optics.util.IndexedTraversals;
                  import org.higherkindedj.optics.util.ListPrisms;
                  import org.higherkindedj.optics.util.ListTraversals;
                  import org.higherkindedj.optics.util.Prisms;
                  import org.higherkindedj.optics.util.Traversals;
                  import org.jspecify.annotations.Nullable;

                  class Helpers {
                    record Config(@Nullable String apiKey, List<@Nullable String> tags) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (c, apiKey) -> new Config(apiKey, c.tags()));
                    // NullAway does not carry a nested @Nullable into an implicit lambda parameter.
                    static final Lens<Config, List<@Nullable String>> TAGS =
                        Lens.of(
                            Config::tags,
                            (Config c, List<@Nullable String> tags) -> new Config(c.apiKey(), tags));

                    static void use(Config config, Map<String, @Nullable String> labels) {
                      // Element traversals and their Each instances.
                      Traversal<Set<@Nullable String>, @Nullable String> set = Traversals.forSet();
                      Traversal<Collection<@Nullable String>, @Nullable String> collection =
                          Traversals.forCollection();
                      Traversal<@Nullable String[], @Nullable String> array = Traversals.forArray();
                      Traversal<Map<String, @Nullable String>, @Nullable String> values =
                          Traversals.forMapValues();
                      Traversal<List<@Nullable String>, @Nullable String> firstTwo =
                          ListTraversals.taking(2);
                      IndexedTraversal<Integer, List<@Nullable String>, @Nullable String> indexed =
                          IndexedTraversals.forList();
                      EachIndexed<Integer, List<@Nullable String>, @Nullable String> listEach =
                          EachInstances.listEach();
                      Each<Map<String, @Nullable String>, @Nullable String> mapEach =
                          EachInstances.mapValuesEach();
                      Traversal<List<@Nullable String>, @Nullable String> fromEach = listEach.each();

                      // Positional optics: nullable element, focus read as absent.
                      Affine<List<@Nullable String>, @Nullable String> head = Affines.listHead();
                      Prism<List<@Nullable String>, @Nullable String> last = Prisms.listLast();
                      Affine<List<@Nullable String>, @Nullable String> listHead = ListPrisms.head();
                      Affine<List<@Nullable String>, @Nullable String> at =
                          FocusPaths.listAt(0);
                      Optional<String> first = head.getOptional(config.tags());

                      // A nullable source.
                      Affine<@Nullable String, String> nonNull = FocusPaths.nullable();
                      Prism<@Nullable String, Unit> isNull = Prisms.only(null);
                      Prism<@Nullable CharSequence, String> isString =
                          Prisms.instanceOf(String.class);

                      // At and Ixed: a nullable map value reads as absent.
                      At<Map<String, @Nullable String>, String, String> label = AtInstances.mapAt();
                      Optional<String> named = label.get("name", labels);
                      Ixed<Map<String, @Nullable String>, String, String> ix = IxedInstances.mapIx();
                      Ixed<List<@Nullable String>, Integer, String> listIx = IxedInstances.listIx();
                      Optional<String> second = IxedInstances.get(listIx, 1, config.tags());

                      // The Focus DSL's list navigation.
                      FocusPath<Config, List<@Nullable String>> tags = FocusPath.of(TAGS);
                      TraversalPath<Config, @Nullable String> eachTag =
                          tags.each(EachInstances.<@Nullable String>listEach());
                      AffinePath<Config, @Nullable String> firstTag =
                          tags.via(FocusPaths.<@Nullable String>listHead());
                      AffinePath<Config, String> apiKey =
                          AffinePath.ofNullable(
                              Config::apiKey, (c, k) -> new Config(k, c.tags()));

                      // Helpers that read through an Optional or a Maybe.
                      Optional<String> previewed = OpticOps.preview(config, API_KEY.asFold());
                      @Nullable String read = OpticOps.getting(config).through(API_KEY);
                      Maybe<String> maybe = LensExtensions.getMaybe(API_KEY, config);
                      Maybe<String> maybeTag =
                          FoldExtensions.previewMaybe(TAGS.asFold().andThen(fromEach.asFold()), config);

                      // The factories and compositions over a nullable focus.
                      Prism<@Nullable String, String> prismOf =
                          Prism.of(Optional::ofNullable, k -> k);
                      Affine<Config, @Nullable String> affineOf =
                          Affine.of(
                              c -> Optional.ofNullable(c.apiKey()),
                              (Config c, @Nullable String k) -> new Config(k, c.tags()));
                      Iso<@Nullable String, Optional<String>> iso =
                          Iso.of(Optional::ofNullable, (Optional<String> o) -> o.orElse(null));
                      Getter<Config, @Nullable String> getter = Getter.of(Config::apiKey);
                      Setter<Config, @Nullable String> setter =
                          Setter.fromGetSet(
                              Config::apiKey,
                              (Config c, @Nullable String k) -> new Config(k, c.tags()));
                      IndexedLens<String, Config, @Nullable String> indexedLens =
                          IndexedLens.from("apiKey", API_KEY);
                      Lens<Config, Pair<@Nullable String, List<@Nullable String>>> both =
                          Lens.paired(
                              API_KEY,
                              TAGS,
                              (Config c, @Nullable String k, List<@Nullable String> t) ->
                                  new Config(k, t));
                      Pair<@Nullable String, String> pair = Pair.of(null, "b");
                      IndexedTraversal<Pair<Integer, Integer>, List<List<@Nullable String>>, @Nullable String>
                          nested =
                              IndexedTraversals.<List<@Nullable String>>forList()
                                  .iandThen(IndexedTraversals.<@Nullable String>forList());
                      Prism<List<@Nullable String>, Pair<@Nullable String, List<@Nullable String>>>
                          cons = ListPrisms.cons();
                      Prism<List<@Nullable String>, Pair<@Nullable String, List<@Nullable String>>>
                          listCons = FocusPaths.listCons();
                      AffinePath<Config, @Nullable String> someKey =
                          FocusPath.<Config>identity().some(affineOf);
                      AffinePath<@Nullable CharSequence, String> isText =
                          AffinePath.instanceOf(String.class);
                      Maybe<List<@Nullable String>> allTags =
                          TraversalExtensions.getAllMaybe(Traversals.forList(), config.tags());

                      // An edit writes a non-null value through a nullable focus.
                      Edit<Config> setKey = Edit.set(FocusPath.of(API_KEY), "key");
                      Edit<Config> clearKey = Edit.modify(FocusPath.of(API_KEY), k -> null);
                      Edit<Config> maybeKey = Edit.setIfPresent(FocusPath.of(API_KEY), null);
                      FallibleEdit<Config> parsedKey =
                          Edit.parseIfPresent(
                              FocusPath.of(API_KEY),
                              " key ",
                              (String raw) ->
                                  Validated.<NonEmptyList<FieldError>, String>valid(raw.trim()));
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("the bridges into an effect type say what a nullable focus becomes")
    void effectBridgesTypeAsWritten() {
      // A function over a nullable focus that returns a generic call declares its parameter,
      // which NullAway otherwise reads as non-null (FocusInferenceNullnessTest).
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Bridges",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.hkt.free.Free;
                  import org.higherkindedj.hkt.Monoids;
                  import org.higherkindedj.hkt.effect.EitherOrBothPath;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.hkt.effect.IOPath;
                  import org.higherkindedj.hkt.effect.ListPath;
                  import org.higherkindedj.hkt.effect.MaybePath;
                  import org.higherkindedj.hkt.effect.NonDetPath;
                  import org.higherkindedj.hkt.effect.OptionalPath;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.effect.StreamPath;
                  import org.higherkindedj.hkt.effect.TryPath;
                  import org.higherkindedj.hkt.effect.VStreamPath;
                  import org.higherkindedj.hkt.effect.VTaskPath;
                  import org.higherkindedj.hkt.effect.ValidationPath;
                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.effect.PathOps;
                  import org.higherkindedj.hkt.expression.FilterableSteps2;
                  import org.higherkindedj.hkt.expression.For;
                  import org.higherkindedj.hkt.expression.ForPath;
                  import org.higherkindedj.hkt.expression.MaybePathSteps2;
                  import org.higherkindedj.hkt.maybe.MaybeKind;
                  import org.higherkindedj.hkt.maybe.MaybeKindHelper;
                  import org.higherkindedj.hkt.maybe.MaybeMonad;
                  import org.higherkindedj.hkt.state_op.StateOpKind;
                  import org.higherkindedj.hkt.state_op.StateOps;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.hkt.validated.Validated;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.Prism;
                  import org.higherkindedj.optics.each.EachInstances;
                  import org.higherkindedj.optics.extensions.LensExtensions;
                  import org.higherkindedj.optics.extensions.PrismExtensions;
                  import org.higherkindedj.optics.extensions.TraversalExtensions;
                  import org.higherkindedj.optics.fluent.OpticOps;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.higherkindedj.optics.free.OpticOpKind;
                  import org.higherkindedj.optics.free.OpticPrograms;
                  import org.higherkindedj.optics.util.Prisms;
                  import org.higherkindedj.optics.util.Traversals;
                  import org.jspecify.annotations.Nullable;

                  class Bridges {
                    record Config(@Nullable String apiKey) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (c, k) -> new Config(k));
                    static final FocusPath<Config, @Nullable String> KEY = FocusPath.of(API_KEY);
                    static final AffinePath<Config, @Nullable String> SOME_KEY = KEY.asAffine();

                    static void use(Config config, List<@Nullable String> tags) {
                      // From an optic: a null focus becomes an error, or absent.
                      EitherPath<String, String> keyed = KEY.toEitherPath(config, "no key");
                      EitherPath<String, String> lazily = KEY.toEitherPath(config, () -> "no key");
                      TryPath<String> tried = KEY.toTryPath(config, IllegalStateException::new);
                      EitherPath<String, String> affine = SOME_KEY.toEitherPath(config, "no key");

                      TraversalPath<List<@Nullable String>, @Nullable String> each =
                          TraversalPath.of(Traversals.forList());
                      ListPath<String> listed = each.toListPath(tags);
                      NonDetPath<String> choices = each.toNonDetPath(tags);
                      StreamPath<String> streamed = each.toStreamPath(tags);
                      VStreamPath<String> vstreamed = each.toVStreamPath(tags);
                      String folded = each.fold(Monoids.string(), tags);
                      VTaskPath<List<Integer>> lengths =
                          each.traverseWith(
                              t -> Path.vtaskPure(t == null ? 0 : t.length()), tags);

                      // From an Effect Path: focus reads a null focus as absent.
                      MaybePath<String> maybe = Path.just(config).focus(KEY);
                      OptionalPath<String> optional = Path.present(config).focus(KEY);
                      MaybePath<String> maybeAffine = Path.just(config).focus(SOME_KEY);
                      OptionalPath<String> optionalAffine = Path.present(config).focus(SOME_KEY);
                      EitherPath<String, String> either =
                          Path.<String, Config>right(config).focus(SOME_KEY, "no key");
                      EitherPath<String, String> ruledOut =
                          Path.<String, Config>right(config).focus(KEY.nullable(), "no key");
                      // nullable() keeps the focus type, so a chained call infers it.
                      EitherPath<String, Integer> chainedLength =
                          Path.<String, Config>right(config)
                              .focus(KEY.nullable(), "no key")
                              .map(k -> k.length());
                      TryPath<String> tryFocus =
                          Path.success(config).focus(SOME_KEY, IllegalStateException::new);
                      IOPath<String> io =
                          Path.ioPure(config).focus(SOME_KEY, IllegalStateException::new);
                      VTaskPath<String> task =
                          Path.vtaskPure(config).focus(SOME_KEY, IllegalStateException::new);
                      VStreamPath<String> stream = Path.vstreamPure(config).focus(SOME_KEY);
                      MaybePath<String> id = Path.id(config).focus(SOME_KEY);
                      ValidationPath<String, String> valid =
                          Path.<String, Config>valid(config, (a, b) -> a + b)
                              .focus(SOME_KEY, "no key");
                      EitherOrBothPath<String, String> both =
                          Path.<String, Config>right(config, (a, b) -> a + b)
                              .focus(SOME_KEY, "no key");
                      MaybePathSteps2<Config, String> matched =
                          ForPath.from(Path.just(config)).match(SOME_KEY);
                      VTaskPath<Optional<Integer>> keyLength =
                          SOME_KEY.traverseWith(k -> Path.vtaskPure(k.length()), config);

                      // Helpers that hand a focus to Either, Validated or Maybe.
                      Either<String, String> got = LensExtensions.getEither(API_KEY, "none", config);
                      Validated<String, String> checked =
                          LensExtensions.getValidated(API_KEY, "none", config);
                      Either<String, Config> modified =
                          LensExtensions.modifyEither(
                              API_KEY,
                              (@Nullable String k) -> Either.right(k == null ? "key" : k),
                              config);
                      Maybe<Config> maybeModified =
                          OpticOps.modifyMaybe(
                              config,
                              API_KEY,
                              (@Nullable String k) -> Maybe.just(k == null ? "key" : k));
                      Either<String, Config> opsModified =
                          OpticOps.modifyEither(
                              config,
                              API_KEY,
                              k -> Either.<String, String>right(k == null ? "key" : k));
                      Validated<List<String>, List<@Nullable String>> all =
                          OpticOps.modifyAllValidated(
                              tags,
                              Traversals.<@Nullable String>forList(),
                              t -> Validated.<String, String>valid(t == null ? "-" : t));
                      Either<String, List<@Nullable String>> extended =
                          TraversalExtensions.modifyAllEither(
                              Traversals.<@Nullable String>forList(),
                              t -> Either.<String, String>right(t == null ? "-" : t),
                              tags);

                      // A prism, and the Each bridges, at a nullable element.
                      Prism<List<@Nullable String>, @Nullable String> head = Prisms.listHead();
                      Either<String, String> first = PrismExtensions.getEither(head, "none", tags);
                      VStreamPath<String> fromEach =
                          VStreamPath.fromEach(tags, EachInstances.<@Nullable String>listEach());
                      EitherPath<String, List<String>> traversed =
                          PathOps.traverseEachEither(
                              tags,
                              EachInstances.<@Nullable String>listEach(),
                              t -> Path.<String, String>right(t == null ? "-" : t));
                      Free<StateOpKind.Witness<List<@Nullable String>>, Optional<String>> peeked =
                          StateOps.preview(head);
                      FilterableSteps2<MaybeKind.Witness, List<@Nullable String>, String> forMatched =
                          For.from(MaybeMonad.INSTANCE, MaybeKindHelper.MAYBE.just(tags)).match(head);

                      // Optic programs: a read that can be absent, and the writes.
                      Free<OpticOpKind.Witness, Optional<String>> previewed =
                          OpticPrograms.preview(config, API_KEY.asFold());
                      Free<OpticOpKind.Witness, List<@Nullable String>> gotAll =
                          OpticPrograms.getAll(tags, Traversals.<@Nullable String>forList());
                      Free<OpticOpKind.Witness, Config> cleared =
                          OpticPrograms.set(config, API_KEY, null);
                      Free<OpticOpKind.Witness, Integer> counted =
                          OpticPrograms.count(tags, Traversals.<@Nullable String>forList());
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("every helper that hands a focus to an effect type takes a nullable one")
    void effectHelpersTypeAsWritten() {
      // Each call is refused on a declaration that keeps the focus non-null. A function that sees
      // only a matched focus, as a prism's does, takes it non-null, so it dereferences unchecked.
      // One that sees a nullable focus and returns a generic call declares its parameter, which
      // NullAway otherwise reads as non-null (FocusInferenceNullnessTest).
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.EffectHelpers",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.hkt.Semigroups;
                  import org.higherkindedj.hkt.TypeArity;
                  import org.higherkindedj.hkt.WitnessArity;
                  import org.higherkindedj.hkt.effect.CompletableFuturePath;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.hkt.effect.ListPath;
                  import org.higherkindedj.hkt.effect.MaybePath;
                  import org.higherkindedj.hkt.effect.NonDetPath;
                  import org.higherkindedj.hkt.effect.OptionalPath;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.effect.PathOps;
                  import org.higherkindedj.hkt.effect.TryPath;
                  import org.higherkindedj.hkt.effect.VStreamPath;
                  import org.higherkindedj.hkt.effect.VTaskPath;
                  import org.higherkindedj.hkt.effect.ValidationPath;
                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.expression.ForIndexed;
                  import org.higherkindedj.hkt.expression.ForPath;
                  import org.higherkindedj.hkt.expression.ForState;
                  import org.higherkindedj.hkt.expression.ForTraversal;
                  import org.higherkindedj.hkt.expression.OptionalPathSteps2;
                  import org.higherkindedj.hkt.free.Free;
                  import org.higherkindedj.hkt.id.Id;
                  import org.higherkindedj.hkt.id.IdKind;
                  import org.higherkindedj.hkt.id.IdMonad;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.hkt.maybe.MaybeKind;
                  import org.higherkindedj.hkt.maybe.MaybeKindHelper;
                  import org.higherkindedj.hkt.maybe.MaybeMonad;
                  import org.higherkindedj.hkt.state_op.StateOpKind;
                  import org.higherkindedj.hkt.state_op.StateOps;
                  import org.higherkindedj.hkt.trymonad.Try;
                  import org.higherkindedj.hkt.validated.Validated;
                  import org.higherkindedj.optics.Iso;
                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.Prism;
                  import org.higherkindedj.optics.Traversal;
                  import org.higherkindedj.optics.each.EachInstances;
                  import org.higherkindedj.optics.extensions.LensExtensions;
                  import org.higherkindedj.optics.extensions.PrismExtensions;
                  import org.higherkindedj.optics.extensions.TraversalExtensions;
                  import org.higherkindedj.optics.fluent.OpticOps;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.free.OpticOpKind;
                  import org.higherkindedj.optics.free.OpticPrograms;
                  import org.higherkindedj.optics.util.IndexedTraversals;
                  import org.higherkindedj.optics.util.Prisms;
                  import org.higherkindedj.optics.util.Traversals;
                  import org.jspecify.annotations.Nullable;

                  class EffectHelpers {
                    record Config(@Nullable String apiKey, List<@Nullable String> tags) {}

                    record Outer(Config config) {}

                    static final Lens<Config, @Nullable String> API_KEY =
                        Lens.of(Config::apiKey, (c, k) -> new Config(k, c.tags()));
                    // NullAway does not carry a nested @Nullable into an implicit lambda parameter.
                    static final Lens<Config, List<@Nullable String>> TAGS =
                        Lens.of(
                            Config::tags,
                            (Config c, List<@Nullable String> t) -> new Config(c.apiKey(), t));
                    static final AffinePath<Config, @Nullable String> SOME_KEY =
                        FocusPath.of(API_KEY).asAffine();
                    static final Traversal<List<@Nullable String>, @Nullable String> ELEMS =
                        Traversals.<@Nullable String>forList();
                    static final Prism<List<@Nullable String>, @Nullable String> HEAD =
                        Prisms.listHead();
                    static final Lens<Outer, Config> CONFIG =
                        Lens.of(Outer::config, (o, c) -> new Outer(c));
                    static final Lens<Config, Config> SELF = Lens.of(c -> c, (c, n) -> n);

                    static <G extends WitnessArity<TypeArity.Unary>> void use(
                        Config config,
                        List<@Nullable String> tags,
                        StateOps.Bound<List<@Nullable String>, G> bound) {
                      // LensExtensions: the function sees the focus as it is.
                      Maybe<Config> lm =
                          LensExtensions.modifyMaybe(API_KEY, (@Nullable String k) -> Maybe.just(k == null ? "x" : k), config);
                      Validated<String, Config> lv =
                          LensExtensions.modifyValidated(
                              API_KEY, (@Nullable String k) -> Validated.valid(k == null ? "x" : k), config);
                      Try<Config> lt =
                          LensExtensions.modifyTry(API_KEY, (@Nullable String k) -> Try.success(k == null ? "x" : k), config);
                      Either<String, Config> ls =
                          LensExtensions.setIfValid(
                              API_KEY, (@Nullable String k) -> Either.right(k == null ? "x" : k), null, config);

                      // PrismExtensions: only a matched, non-null focus reaches the function.
                      Validated<String, String> pv = PrismExtensions.getValidated(HEAD, "none", tags);
                      Maybe<List<@Nullable String>> pm =
                          PrismExtensions.modifyMaybe(HEAD, k -> Maybe.just(k.trim()), tags);
                      Either<String, List<@Nullable String>> pe =
                          PrismExtensions.modifyEither(HEAD, "none", k -> Either.right(k.trim()), tags);
                      Validated<String, List<@Nullable String>> pval =
                          PrismExtensions.modifyValidated(
                              HEAD, "none", k -> Validated.valid(k.trim()), tags);

                      // TraversalExtensions.
                      Maybe<List<@Nullable String>> tm =
                          TraversalExtensions.modifyAllMaybe(
                              ELEMS, (@Nullable String t) -> Maybe.just(t == null ? "-" : t), tags);
                      Validated<List<String>, List<@Nullable String>> tv =
                          TraversalExtensions.modifyAllValidated(
                              ELEMS, (@Nullable String t) -> Validated.valid(t == null ? "-" : t), tags);
                      List<@Nullable String> tw =
                          TraversalExtensions.modifyWherePossible(
                              ELEMS, (@Nullable String t) -> Maybe.just(t == null ? "-" : t), tags);
                      int tc =
                          TraversalExtensions.<String, List<@Nullable String>, @Nullable String>countValid(
                              ELEMS, t -> Either.right(t == null ? "-" : t), tags);
                      List<String> tce =
                          TraversalExtensions
                              .<String, List<@Nullable String>, @Nullable String>collectErrors(
                                  ELEMS, t -> Either.right(t == null ? "-" : t), tags);

                      // OpticOps and its fluent mirror.
                      Either<String, List<@Nullable String>> oae =
                          OpticOps.modifyAllEither(tags, ELEMS, (@Nullable String t) -> Either.right(t == null ? "-" : t));
                      Either<String, Config> be =
                          OpticOps.modifyingWithValidation(config)
                              .throughEither(API_KEY, (@Nullable String k) -> Either.right(k == null ? "x" : k));
                      Maybe<Config> bm =
                          OpticOps.modifyingWithValidation(config)
                              .throughMaybe(API_KEY, (@Nullable String k) -> Maybe.just(k == null ? "x" : k));
                      Validated<List<String>, List<@Nullable String>> bav =
                          OpticOps.modifyingWithValidation(tags)
                              .allThroughValidated(ELEMS, (@Nullable String t) -> Validated.valid(t == null ? "-" : t));
                      Either<String, List<@Nullable String>> bae =
                          OpticOps.modifyingWithValidation(tags)
                              .allThroughEither(ELEMS, (@Nullable String t) -> Either.right(t == null ? "-" : t));

                      // PathOps over an Each: the function sees each element as it is.
                      MaybePath<List<String>> pom =
                          PathOps.traverseEachMaybe(
                              tags,
                              EachInstances.<@Nullable String>listEach(),
                              (@Nullable String t) -> Path.just(t == null ? "-" : t));
                      ValidationPath<String, List<String>> pov =
                          PathOps.traverseEachValidated(
                              tags,
                              EachInstances.<@Nullable String>listEach(),
                              (@Nullable String t) -> Path.valid(t == null ? "-" : t, Semigroups.string()),
                              Semigroups.string());
                      TryPath<List<String>> pot =
                          PathOps.traverseEachTry(
                              tags,
                              EachInstances.<@Nullable String>listEach(),
                              (@Nullable String t) -> Path.success(t == null ? "-" : t));
                      MaybePath<List<Integer>> lengths =
                          PathOps.traverseMaybe(tags, t -> Path.just(t == null ? 0 : t.length()));

                      // StateOps and its Bound mirror.
                      Free<StateOpKind.Witness<List<@Nullable String>>, List<@Nullable String>> st =
                          StateOps.traverseOver(ELEMS, t -> t == null ? "-" : t);
                      Free<G, Optional<String>> bp = bound.preview(HEAD);
                      Free<G, List<@Nullable String>> bt =
                          bound.traverseOver(ELEMS, t -> t == null ? "-" : t);

                      // The comprehensions.
                      OptionalPathSteps2<Config, String> om =
                          ForPath.from(Path.present(config)).match(SOME_KEY);
                      ForState.Steps<MaybeKind.Witness, Config> steps =
                          ForState.withState(MaybeMonad.INSTANCE, MaybeKindHelper.MAYBE.just(config))
                              .update(API_KEY, null)
                              .modify(API_KEY, k -> k == null ? "x" : k)
                              .fromThen(c -> MaybeKindHelper.MAYBE.just("k"), API_KEY)
                              .traverse(TAGS, ELEMS, (@Nullable String t) -> MaybeKindHelper.MAYBE.just(t == null ? "-" : t));

                      // ForState through plain Steps, FilterableSteps and both zoomed kinds.
                      Traversal<Config, @Nullable String> eachTag = TAGS.andThen(ELEMS);
                      Iso<@Nullable String, @Nullable String> same = Iso.of(k -> k, k -> k);
                      ForState.Steps<IdKind.Witness, Config> plain =
                          ForState.withState(IdMonad.instance(), Id.of(config))
                              .update(API_KEY, null)
                              .modify(API_KEY, k -> k == null ? "x" : k)
                              .fromThen(c -> Id.of("k"), API_KEY)
                              .traverse(TAGS, ELEMS, (@Nullable String t) -> Id.of(t == null ? "-" : t))
                              .traverseOver(eachTag, (@Nullable String t) -> Id.of(t == null ? "-" : t))
                              .modifyThrough(eachTag, t -> t)
                              .modifyThrough(SELF.asTraversal(), API_KEY, k -> k)
                              .modifyVia(API_KEY, same, k -> k)
                              .updateVia(API_KEY, same, null);
                      ForState.FilterableSteps<MaybeKind.Witness, Config> matchedState =
                          ForState.withState(MaybeMonad.INSTANCE, MaybeKindHelper.MAYBE.just(config))
                              .matchThen(TAGS, HEAD, API_KEY)
                              .matchThen(c -> Optional.ofNullable(c.apiKey()), API_KEY)
                              .traverseOver(
                                  eachTag, (@Nullable String t) -> MaybeKindHelper.MAYBE.just(t == null ? "-" : t));
                      var zoomed =
                          ForState.withState(IdMonad.instance(), Id.of(new Outer(config)))
                              .zoom(CONFIG)
                              .update(API_KEY, null)
                              .modify(API_KEY, k -> k)
                              .fromThen(c -> Id.of("k"), API_KEY);
                      var filterableZoomed =
                          ForState.withState(
                                  MaybeMonad.INSTANCE, MaybeKindHelper.MAYBE.just(new Outer(config)))
                              .zoom(CONFIG)
                              .update(API_KEY, null)
                              .modify(API_KEY, k -> k)
                              .fromThen(c -> MaybeKindHelper.MAYBE.just("k"), API_KEY);

                      // ForTraversal and ForIndexed write through a lens to a nullable field.
                      var traversed =
                          ForTraversal.over(
                                  Traversals.<Config>forList(), List.of(config), IdMonad.instance())
                              .modify(API_KEY, k -> k)
                              .set(API_KEY, null);
                      var indexed =
                          ForIndexed.overIndexed(
                                  IndexedTraversals.<Config>forList(), List.of(config), IdMonad.instance())
                              .modify(API_KEY, (i, k) -> k)
                              .set(API_KEY, i -> null);

                      // PathOps' list traversers take a nullable element. Par.traverse does too, but
                      // Par is compiled with preview features, which this compiler cannot load.
                      EitherPath<String, List<Integer>> le =
                          PathOps.traverseEither(tags, t -> Path.right(t == null ? 0 : t.length()));
                      ValidationPath<String, List<Integer>> lva =
                          PathOps.traverseValidated(
                              tags,
                              t -> Path.valid(t == null ? 0 : t.length(), Semigroups.string()),
                              Semigroups.string());
                      TryPath<List<Integer>> ltr =
                          PathOps.traverseTry(tags, t -> Path.success(t == null ? 0 : t.length()));
                      OptionalPath<List<Integer>> lo =
                          PathOps.traverseOptional(tags, t -> Path.present(t == null ? 0 : t.length()));
                      NonDetPath<List<Integer>> ln =
                          PathOps.traverseNonDet(
                              tags, t -> Path.list(List.of(t == null ? 0 : t.length())));
                      ListPath<List<Integer>> ll =
                          PathOps.traverseListPath(
                              tags, t -> Path.listPath(List.of(t == null ? 0 : t.length())));
                      VTaskPath<List<Integer>> lvt =
                          PathOps.traverseVTask(tags, t -> Path.vtaskPure(t == null ? 0 : t.length()));
                      VTaskPath<List<Integer>> lvp =
                          PathOps.traverseVTaskPar(
                              tags, t -> Path.vtaskPure(t == null ? 0 : t.length()));
                      CompletableFuturePath<List<Integer>> lf =
                          PathOps.traverseFuture(
                              tags, t -> CompletableFuturePath.completed(t == null ? 0 : t.length()));
                      VStreamPath<Integer> lvs =
                          PathOps.traverseVStream(
                              tags, t -> Path.vstreamPure(t == null ? 0 : t.length()));

                      // The OpticPrograms the bridge fixture leaves out.
                      Free<OpticOpKind.Witness, Optional<String>> pt = OpticPrograms.preview(tags, ELEMS);
                      Free<OpticOpKind.Witness, Config> md = OpticPrograms.modify(config, API_KEY, k -> k);
                      Free<OpticOpKind.Witness, List<@Nullable String>> sa =
                          OpticPrograms.setAll(tags, ELEMS, null);
                      Free<OpticOpKind.Witness, List<@Nullable String>> ma =
                          OpticPrograms.modifyAll(tags, ELEMS, t -> t);
                      Free<OpticOpKind.Witness, Boolean> ex =
                          OpticPrograms.exists(tags, ELEMS, t -> t == null);
                      Free<OpticOpKind.Witness, Boolean> al = OpticPrograms.all(tags, ELEMS, t -> t != null);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a factory whose function may return null takes one that never does")
    void aMayReturnNullFactoryTakesANeverNullFunction() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.MayReturnNull",
                  """
                  package com.example;

                  import java.util.function.Function;
                  import java.util.function.Supplier;
                  import org.higherkindedj.hkt.effect.context.JavaOptionalContext;
                  import org.higherkindedj.hkt.effect.context.OptionalContext;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.jspecify.annotations.Nullable;

                  class MayReturnNull {
                    record Box(@Nullable String s) {}

                    static void pass(
                        Supplier<String> never,
                        Supplier<@Nullable String> maybe,
                        Function<Box, String> neverGet,
                        Function<Box, @Nullable String> maybeGet) {
                      OptionalContext.io(never);
                      OptionalContext.io(maybe);
                      OptionalContext.io(() -> "x");
                      JavaOptionalContext.io(never);
                      JavaOptionalContext.io(maybe);
                      AffinePath.ofNullable(neverGet, (box, s) -> new Box(s));
                      AffinePath.ofNullable(maybeGet, (box, s) -> new Box(s));
                      AffinePath.ofNullable(Box::s, (box, s) -> new Box(s));
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("emitted by a generator")
  class Generated {

    private static final String BOX =
        """
        package com.example;

        import java.util.List;
        import org.jspecify.annotations.Nullable;
        import org.higherkindedj.optics.annotations.%s;

        @%s
        public record Box<T extends @Nullable Object>(
            T value, @Nullable String label, List<@Nullable String> tags) {}
        """;

    private static JavaFileObject box(String annotation) {
      return source("com.example.Box", BOX.formatted(annotation, annotation));
    }

    private static JavaFileObject uses(String imports, String body) {
      return source(
          "com.example.Uses",
          """
          package com.example;

          import java.util.List;
          import java.util.Optional;
          %s
          import org.jspecify.annotations.Nullable;

          class Uses {
            static void use(Box<@Nullable String> box) {
          %s
            }
          }
          """
              .formatted(imports, body));
    }

    @Test
    @DisplayName("@GenerateLenses: the lens and the wither over a nullable component")
    void lenses() {
      Compilation compilation =
          compileChecked(
              List.of(new LensProcessor()),
              box("GenerateLenses"),
              uses(
                  "import org.higherkindedj.optics.Lens;",
                  """
                  Lens<Box<@Nullable String>, @Nullable String> label = BoxLenses.label();
                  Lens<Box<@Nullable String>, @Nullable String> value = BoxLenses.value();
                  Box<@Nullable String> cleared =
                      BoxLenses.withLabel(value.set(null, label.set(null, box)), null);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateGetters: the getter over a nullable component")
    void getters() {
      Compilation compilation =
          compileChecked(
              List.of(new GetterProcessor()),
              box("GenerateGetters"),
              uses(
                  "import org.higherkindedj.optics.Getter;",
                  """
                  Getter<Box<@Nullable String>, @Nullable String> label = BoxGetters.label();
                  @Nullable String read = label.get(box);
                  Optional<String> first = label.preview(box);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateSetters: the setter over a nullable component")
    void setters() {
      Compilation compilation =
          compileChecked(
              List.of(new SetterProcessor()),
              box("GenerateSetters"),
              uses(
                  "import org.higherkindedj.optics.Setter;",
                  """
                  Setter<Box<@Nullable String>, @Nullable String> label = BoxSetters.label();
                  Box<@Nullable String> cleared = label.set(null, box);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateFolds: the folds over a nullable component and nullable elements")
    void folds() {
      // A generated fold applies a Function<? super @Nullable String, ? extends M>, and NullAway
      // 0.14 does not carry the @Nullable through a ? super wildcard: it reports the call, though
      // the same call through a Function<@Nullable String, M> passes. So the generated body goes
      // unchecked, and the use site still holds its signatures to account.
      Compilation compilation =
          compileCheckedOutsideGenerated(
              List.of(new FoldProcessor()),
              box("GenerateFolds"),
              uses(
                  "import org.higherkindedj.optics.Fold;",
                  """
                  Fold<Box<@Nullable String>, @Nullable String> label = BoxFolds.label();
                  Fold<Box<@Nullable String>, @Nullable String> tags = BoxFolds.tags();
                  List<@Nullable String> all = tags.getAll(box);
                  Optional<String> first = tags.preview(box);
                  Optional<String> labelled = label.find(l -> l != null, box);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateTraversals: the traversal over a list of nullable elements")
    void traversals() {
      // The generated body hands traverseList a Function<@Nullable String, Kind<F, @Nullable
      // String>>, and NullAway 0.14 does not infer a type argument through the wildcards of
      // traverseList's parameters: it settles on String. So, as for folds, the generated body goes
      // unchecked and the use site holds the signature to account.
      Compilation compilation =
          compileCheckedOutsideGenerated(
              List.of(new TraversalProcessor()),
              box("GenerateTraversals"),
              uses(
                  "import org.higherkindedj.optics.Traversal;",
                  """
                  Traversal<Box<@Nullable String>, @Nullable String> tags = BoxTraversals.tags();
                  Optional<String> first = tags.asFold().preview(box);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateFocus: a widened nullable component, and a nullable element")
    void focus() {
      // A nullable component widens through nullable(), which rules the null out, so the focus is
      // non-null; a nullable element is not consumed by anything, so each() arrives at it as is.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              box("GenerateFocus"),
              uses(
                  """
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.TraversalPath;""",
                  """
                  FocusPath<Box<@Nullable String>, @Nullable String> value = BoxFocus.value();
                  Box<@Nullable String> cleared = value.set(null, box);
                  AffinePath<Box<@Nullable String>, String> label = BoxFocus.label();
                  Optional<String> read = label.getOptional(cleared);
                  TraversalPath<Box<@Nullable String>, @Nullable String> tags = BoxFocus.tags();
                  List<@Nullable String> all = tags.getAll(box);
                  Optional<String> first = tags.preview(box);
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName(
        "@GenerateFocus: a widened path over a nullable type variable inside its container")
    void focusWidensOverANullableTypeVariable() {
      // Inferred from the read alone, the lens would hold a List<T>, and each() would not take it:
      // the generated lens names its type arguments, List<@Nullable T> among them.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              source(
                  "com.example.Bag",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus
                  public record Bag<T extends @Nullable Object>(
                      List<@Nullable T> items,
                      Optional<List<@Nullable T>> later,
                      List<? extends @Nullable T> loose,
                      List<? super @Nullable T> sink,
                      List<@Nullable T[]> arrays,
                      List<Shell<@Nullable T>.Inner> inners) {}
                  """),
              source(
                  "com.example.Shell",
                  """
                  package com.example;

                  import org.jspecify.annotations.Nullable;

                  public class Shell<V extends @Nullable Object> {
                    public class Inner {}
                  }
                  """),
              source(
                  "com.example.Uses",
                  """
                  package com.example;

                  import java.util.List;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.jspecify.annotations.Nullable;

                  class Uses {
                    static void use(Bag<@Nullable String> bag) {
                      TraversalPath<Bag<@Nullable String>, @Nullable String> items = BagFocus.items();
                      List<@Nullable String> all = items.getAll(bag);
                      Bag<@Nullable String> cleared = items.setAll(null, bag);
                      TraversalPath<Bag<@Nullable String>, @Nullable String> later = BagFocus.later();
                      List<@Nullable String> pending = later.getAll(cleared);
                      TraversalPath<Bag<@Nullable String>, @Nullable String> loose = BagFocus.loose();
                      List<@Nullable String> any = loose.getAll(bag);
                      TraversalPath<Bag<@Nullable String>, @Nullable String[]> arrays =
                          BagFocus.arrays();
                      List<@Nullable String[]> rows = arrays.getAll(bag);
                      TraversalPath<Bag<@Nullable String>, Object> sink = BagFocus.sink();
                      List<Object> sunk = sink.getAll(bag);
                      TraversalPath<Bag<@Nullable String>, Shell<@Nullable String>.Inner> inners =
                          BagFocus.inners();
                      List<Shell<@Nullable String>.Inner> held = inners.getAll(bag);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateFocus: a navigator into a generic record with a nullable type argument")
    void focusNavigatesIntoANullableTypeArgument() {
      // The navigator's type arguments are written out, so the nullable argument is the one the
      // static method declares, whatever a diamond would infer.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              box("GenerateFocus"),
              source(
                  "com.example.Rack",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus
                  public record Rack(
                      Box<@Nullable String> box,
                      List<Box<@Nullable String>> boxes,
                      Optional<Box<@Nullable String>> spare,
                      List<Optional<Box<@Nullable String>>> pending,
                      List<@Nullable Box<@Nullable String>> sparse) {}
                  """),
              source(
                  "com.example.Shed",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateFocus;

                  @GenerateFocus
                  public record Shed(Rack rack) {}
                  """),
              source(
                  "com.example.Yard",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.optics.annotations.GenerateFocus;

                  @GenerateFocus
                  public record Yard(List<Rack> racks, Optional<Rack> spareRack) {}
                  """),
              source(
                  "com.example.RackUses",
                  """
                  package com.example;

                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.FocusPath;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.jspecify.annotations.Nullable;

                  class RackUses {
                    static void use() {
                      FocusPath<Rack, @Nullable String> box = RackFocus.box().value();
                      TraversalPath<Rack, @Nullable String> boxes = RackFocus.boxes().value();
                      AffinePath<Rack, @Nullable String> spare = RackFocus.spare().value();
                      TraversalPath<Rack, @Nullable String> pending = RackFocus.pending().value();
                      TraversalPath<Rack, @Nullable String> sparse = RackFocus.sparse().value();
                      TraversalPath<Shed, @Nullable String> composed = ShedFocus.rack().boxes().value();
                      // Hops that widen the path hand on a navigator's form, which takes the
                      // nullable type argument the navigator does.
                      TraversalPath<Yard, @Nullable String> racked = YardFocus.racks().box().value();
                      TraversalPath<Yard, @Nullable String> spares = YardFocus.racks().spare().value();
                      AffinePath<Yard, @Nullable String> spareBox = YardFocus.spareRack().box().value();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName(
        "@GenerateFocus: a nullable container, a nullable inner one, and nullable elements")
    void focusRulesOutANullContainer() {
      // A container the path steps into is ruled out first when it may be null, at any layer, and a
      // navigator passes over a null element, so each path arrives at a non-null focus.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              source(
                  "com.example.Shelf",
                  """
                  package com.example;

                  import java.util.List;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus(widenCollections = true)
                  public record Shelf(
                      @Nullable List<String> names,
                      String @Nullable [] tags,
                      List<@Nullable List<String>> rows,
                      String[] @Nullable [] grid) {}
                  """),
              source(
                  "com.example.Leaf",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateFocus;

                  @GenerateFocus
                  public record Leaf(String name) {}
                  """),
              source(
                  "com.example.Crate",
                  """
                  package com.example;

                  import java.util.Map;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus(widenCollections = true)
                  public record Crate(@Nullable Leaf[] row, Map<String, @Nullable Leaf> byName) {}
                  """),
              source(
                  "com.example.Uses",
                  """
                  package com.example;

                  import java.util.List;
                  import org.higherkindedj.optics.focus.TraversalPath;

                  class Uses {
                    static void use(Shelf shelf, Crate crate) {
                      TraversalPath<Shelf, String> names = ShelfFocus.names();
                      TraversalPath<Shelf, String> tags = ShelfFocus.tags();
                      TraversalPath<Shelf, String> rows = ShelfFocus.rows();
                      TraversalPath<Shelf, String> grid = ShelfFocus.grid();
                      List<String> all = names.getAll(shelf);
                      TraversalPath<Crate, String> row = CrateFocus.row().name();
                      TraversalPath<Crate, String> byName = CrateFocus.byName().name();
                      List<String> read = row.getAll(crate);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateFocus: a nullable raw or wildcard container, outer or inner")
    void focusCastsANullableWildcardContainer() {
      // The instance cast to a wildcard container is cast to it without the @Nullable: the step
      // before has ruled the null out, so the path focuses the container without it.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              source(
                  "com.example.Leaf",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateFocus;

                  @GenerateFocus
                  public record Leaf(String name) {}
                  """),
              source(
                  "com.example.Bin",
                  """
                  package com.example;

                  import java.util.List;
                  import java.util.Optional;
                  import org.higherkindedj.hkt.Kind;
                  import org.higherkindedj.hkt.list.ListKind;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus
                  public record Bin(
                      @Nullable List<? extends Leaf> leaves,
                      List<@Nullable List<? extends Leaf>> rows,
                      @Nullable Optional<? extends Leaf> spare,
                      List<@Nullable Optional<? extends Leaf>> pending,
                      @Nullable Kind<ListKind.Witness, ? extends Leaf> kinds) {}
                  """),
              source(
                  "com.example.BinUses",
                  """
                  package com.example;

                  import java.util.List;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.TraversalPath;

                  class BinUses {
                    static void use(Bin bin) {
                      TraversalPath<Bin, Leaf> leaves = BinFocus.leaves();
                      TraversalPath<Bin, Leaf> rows = BinFocus.rows();
                      AffinePath<Bin, Leaf> spare = BinFocus.spare();
                      TraversalPath<Bin, Leaf> pending = BinFocus.pending();
                      TraversalPath<Bin, Leaf> kinds = BinFocus.kinds();
                      List<Leaf> all = leaves.getAll(bin);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("@GenerateFocus: a nullable raw or wildcard Maybe, Set or Collection")
    void focusCastsANullableWildcardMaybeSetOrCollection() {
      // An Optional or a Maybe holds no null, so the instance cast to one with a nullable bound is
      // typed for the bound without its @Nullable; a Set or a Collection keeps it.
      Compilation compilation =
          compileChecked(
              List.of(new FocusProcessor()),
              source(
                  "com.example.Leaf",
                  """
                  package com.example;

                  import org.higherkindedj.optics.annotations.GenerateFocus;

                  @GenerateFocus
                  public record Leaf(String name) {}
                  """),
              source(
                  "com.example.Crate",
                  """
                  package com.example;

                  import java.util.Collection;
                  import java.util.List;
                  import java.util.Optional;
                  import java.util.Set;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.optics.annotations.GenerateFocus;
                  import org.jspecify.annotations.Nullable;

                  @GenerateFocus
                  public record Crate(
                      @Nullable Set<? extends Leaf> bag,
                      List<@Nullable Set<? extends Leaf>> bags,
                      @Nullable Maybe<? extends Leaf> spare,
                      List<@Nullable Maybe<?>> pending,
                      @Nullable Collection<? extends Leaf> pile,
                      Set<? extends @Nullable String> labels,
                      Maybe<? extends @Nullable String> note,
                      Optional<? extends @Nullable String> memo) {}
                  """),
              source(
                  "com.example.CrateUses",
                  """
                  package com.example;

                  import java.util.List;
                  import org.higherkindedj.optics.focus.AffinePath;
                  import org.higherkindedj.optics.focus.TraversalPath;
                  import org.jspecify.annotations.Nullable;

                  class CrateUses {
                    static void use(Crate crate) {
                      TraversalPath<Crate, Leaf> bag = CrateFocus.bag();
                      TraversalPath<Crate, Leaf> bags = CrateFocus.bags();
                      AffinePath<Crate, Leaf> spare = CrateFocus.spare();
                      TraversalPath<Crate, Object> pending = CrateFocus.pending();
                      TraversalPath<Crate, Leaf> pile = CrateFocus.pile();
                      TraversalPath<Crate, @Nullable String> labels = CrateFocus.labels();
                      AffinePath<Crate, String> note = CrateFocus.note();
                      AffinePath<Crate, String> memo = CrateFocus.memo();
                      List<Leaf> all = bag.getAll(crate);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("an exit from a core type")
  class Exits {

    @Test
    @DisplayName("a fold or foldFailureFirst takes a nullable result type, and can return null")
    void aFoldTakesANullableResultType() {
      // A fold holds nothing, so its result type is the caller's. NullAway does not infer a
      // nullable one from a function that returns null, so each call names it.
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Exits",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.WitnessArity;
                  import org.higherkindedj.hkt.effect.EitherOrBothPath;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.hkt.effect.MaybePath;
                  import org.higherkindedj.hkt.effect.OptionalPath;
                  import org.higherkindedj.hkt.effect.TryPath;
                  import org.higherkindedj.hkt.effect.ValidationPath;
                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.eitherf.EitherF;
                  import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.hkt.trymonad.Try;
                  import org.higherkindedj.hkt.validated.Validated;
                  import org.jspecify.annotations.Nullable;

                  class Exits {
                    static @Nullable Integer either(Either<String, Integer> e) {
                      return e.<@Nullable Integer>fold(_ -> null, v -> v);
                    }

                    static @Nullable Integer validated(Validated<String, Integer> v) {
                      return v.<@Nullable Integer>fold(_ -> null, a -> a);
                    }

                    static @Nullable Integer eitherOrBoth(EitherOrBoth<String, Integer> b) {
                      return b.<@Nullable Integer>fold(_ -> null, v -> v, (_, v) -> v);
                    }

                    static <F extends WitnessArity<?>, G extends WitnessArity<?>>
                        @Nullable String eitherF(EitherF<F, G, String> e) {
                      return e.<@Nullable String>fold(_ -> null, _ -> "right");
                    }

                    static @Nullable Integer attempt(Try<Integer> t) {
                      return t.<@Nullable Integer>foldFailureFirst(_ -> null, v -> v);
                    }

                    static @Nullable Integer attemptFold(Try<Integer> t) {
                      return t.<@Nullable Integer>fold(_ -> null, v -> v);
                    }

                    static @Nullable Integer eitherPath(EitherPath<String, Integer> p) {
                      return p.<@Nullable Integer>fold(_ -> null, v -> v);
                    }

                    static @Nullable Integer validationPath(ValidationPath<String, Integer> p) {
                      return p.<@Nullable Integer>fold(_ -> null, v -> v);
                    }

                    static @Nullable Integer eitherOrBothPath(EitherOrBothPath<String, Integer> p) {
                      return p.<@Nullable Integer>fold(_ -> null, v -> v, (_, v) -> v);
                    }

                    static @Nullable Integer tryPath(TryPath<Integer> p) {
                      return p.<@Nullable Integer>foldFailureFirst(_ -> null, v -> v);
                    }

                    static @Nullable Integer tryPathFold(TryPath<Integer> p) {
                      return p.<@Nullable Integer>fold(_ -> null, v -> v);
                    }

                    static @Nullable Integer maybe(Maybe<Integer> m) {
                      return m.<@Nullable Integer>fold(() -> null, v -> v);
                    }

                    static @Nullable Integer maybePath(MaybePath<Integer> p) {
                      return p.<@Nullable Integer>fold(() -> null, v -> v);
                    }

                    static @Nullable Integer optionalPath(OptionalPath<Integer> p) {
                      return p.<@Nullable Integer>fold(() -> null, v -> v);
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a fold to a non-null type still needs no null check")
    void aFoldToANonNullTypeStaysNonNull() {
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.NonNull",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.trymonad.Try;

                  class NonNull {
                    static int length(Either<String, String> e, Try<String> t) {
                      String folded = e.fold(l -> l, r -> r);
                      return folded.length() + t.fold(_ -> "", v -> v).length();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("hkj-test assertions")
  class TestAssertions {

    @Test
    @DisplayName("take a nullable actual, as AssertJ's assertThat does")
    void takeANullableActual() {
      // hkj-test marks its packages @NullMarked, so a checker reading the jar from the classpath
      // holds each call to what the signature says.
      Compilation compilation =
          compileChecked(
              source(
                  "com.example.Checks",
                  """
                  package com.example;

                  import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
                  import static org.higherkindedj.hkt.assertions.IOAssert.assertThatIO;
                  import static org.higherkindedj.hkt.assertions.IdAssert.assertThatId;
                  import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
                  import static org.higherkindedj.hkt.assertions.VTaskAssert.assertThatVTask;

                  import org.higherkindedj.hkt.id.Id;
                  import org.higherkindedj.hkt.io.IO;
                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.maybe.Maybe;
                  import org.higherkindedj.hkt.vtask.VTask;
                  import org.jspecify.annotations.Nullable;

                  class Checks {
                    static void check(
                        @Nullable Either<String, Integer> either,
                        @Nullable Maybe<Integer> maybe,
                        @Nullable IO<Integer> io,
                        @Nullable VTask<Integer> task) {
                      assertThatEither(either).isNull();
                      assertThatMaybe(maybe).isNull();
                      assertThatIO(io).isNull();
                      assertThatVTask(task).isNull();
                      assertThatEither(Either.<String, Integer>right(1)).isRight().hasRight(1);
                      assertThatId(Id.<@Nullable String>of(null)).hasValue(null);
                    }

                    static @Nullable Throwable thrown(org.higherkindedj.hkt.assertions.IOAssert<Integer> assertion) {
                      assertion.withMessage(null);
                      return assertion.getException();
                    }
                  }
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("still refuse a null expected value, and a thrown exception may be absent")
    void refuseANullExpectedValue() {
      JavaFileObject checks =
          source(
              "com.example.Refuses",
              """
              package com.example;

              import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

              import org.higherkindedj.hkt.assertions.IOAssert;
              import org.higherkindedj.hkt.either.Either;
              import org.jspecify.annotations.Nullable;

              class Refuses {
                static void check(Either<String, Integer> either) {
                  assertThatEither(either).hasRight(null);
                }

                static Throwable thrown(IOAssert<Integer> io) {
                  return io.getException();
                }
              }
              """);

      Compilation compilation = compileChecked(checks);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation)
          .hadErrorContaining("passing @Nullable parameter 'null' where @NonNull is required")
          .inFile(checks)
          .onLine(11);
      assertThat(compilation)
          .hadErrorContaining("returning @Nullable expression")
          .inFile(checks)
          .onLine(15);
    }
  }
}
