// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;

import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

/**
 * Tests for {@link RemovePathSourceMonadArgumentRecipe}, against the real hkj-core and hkj-api. The
 * Path a {@code RECOVERABLE @PathSource} generates is written out by hand, as 0.6.0 and 0.5.x
 * generate it, and read as source, or, as a build leaves it, from compiled classes.
 */
@DisplayName("RemovePathSourceMonadArgumentRecipe")
class RemovePathSourceMonadArgumentRecipeTest implements RewriteTest {

  /** The factories 0.6.0 generates at RECOVERABLE, over Maybe, whose MaybeMonad is a MonadError. */
  private static final String OPT_PATH_0_6 =
      """
      package com.example;

      import org.higherkindedj.hkt.Kind;
      import org.higherkindedj.hkt.Monad;
      import org.higherkindedj.hkt.MonadError;
      import org.higherkindedj.hkt.Unit;
      import org.higherkindedj.hkt.maybe.MaybeKind;

      public final class OptPath<A> {
        public static <A> OptPath<A> of(
            Kind<MaybeKind.Witness, A> kind, MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }

        @Deprecated(forRemoval = true)
        public static <A> OptPath<A> of(
            Kind<MaybeKind.Witness, A> kind,
            Monad<MaybeKind.Witness> monad,
            MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }

        public static <A> OptPath<A> pure(A value, MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }

        @Deprecated(forRemoval = true)
        public static <A> OptPath<A> pure(
            A value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }
      }
      """;

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipe(new RemovePathSourceMonadArgumentRecipe())
        .parser(JavaParser.fromJavaVersion().classpath("hkj-core", "hkj-api", "jspecify"));
  }

  @Test
  @DisplayName("of and pure drop the Monad where the call passes one instance twice")
  void dropsTheMonadWhereOneInstanceIsPassedTwice() {
    rewriteRun(
        java(OPT_PATH_0_6),
        java(
            """
            package com.example;

            import static com.example.OptPath.pure;
            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> reserved() {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }

                OptPath<Integer> priced(MaybeMonad monad) {
                    return OptPath.<Integer>of(
                        MAYBE.widen(Maybe.just(1200)),
                        monad,
                        monad);
                }

                OptPath<String> paid() {
                    return pure("paid", (MaybeMonad.INSTANCE), MaybeMonad.INSTANCE);
                }
            }
            """,
            """
            package com.example;

            import static com.example.OptPath.pure;
            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> reserved() {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), MaybeMonad.INSTANCE);
                }

                OptPath<Integer> priced(MaybeMonad monad) {
                    return OptPath.<Integer>of(
                        MAYBE.widen(Maybe.just(1200)),
                        monad);
                }

                OptPath<String> paid() {
                    return pure("paid", MaybeMonad.INSTANCE);
                }
            }
            """));
  }

  @Test
  @DisplayName("A call whose two instances are written differently, or computed, is marked")
  void marksTwoInstancesOrComputedOnes() {
    rewriteRun(
        java(OPT_PATH_0_6),
        java(
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.Monad;
            import org.higherkindedj.hkt.MonadError;
            import org.higherkindedj.hkt.Unit;
            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> composed(
                    Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), monad, monadError);
                }

                OptPath<String> computed() {
                    return OptPath.pure("paid", instance(), instance());
                }

                static MaybeMonad instance() {
                    return MaybeMonad.INSTANCE;
                }
            }
            """,
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.Monad;
            import org.higherkindedj.hkt.MonadError;
            import org.higherkindedj.hkt.Unit;
            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> composed(
                    Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), monad, monadError);
                }

                OptPath<String> computed() {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.pure("paid", instance(), instance());
                }

                static MaybeMonad instance() {
                    return MaybeMonad.INSTANCE;
                }
            }
            """));
  }

  @Test
  @DisplayName("A method reference to a deprecated form is marked")
  void marksAMethodReference() {
    rewriteRun(
        java(OPT_PATH_0_6),
        java(
            """
            package com.example;

            import java.util.function.BiFunction;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                interface Pure {
                    OptPath<String> apply(String value, MaybeMonad monad, MaybeMonad monadError);
                }

                Pure deprecated = OptPath::pure;
                BiFunction<String, MaybeMonad, OptPath<String>> oneInstance = OptPath::pure;
            }
            """,
            """
            package com.example;

            import java.util.function.BiFunction;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                interface Pure {
                    OptPath<String> apply(String value, MaybeMonad monad, MaybeMonad monadError);
                }

                Pure deprecated = /*~~(Not rewritten: a method reference to a deprecated three-argument form; call the one-instance form, which takes the MonadError alone, in a lambda instead)~~>*/OptPath::pure;
                BiFunction<String, MaybeMonad, OptPath<String>> oneInstance = OptPath::pure;
            }
            """));
  }

  @Test
  @DisplayName(
      "The three-argument forms 0.5.x generates, with no one-instance form, are left alone")
  void leavesThe05FormsAlone() {
    rewriteRun(
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.Monad;
            import org.higherkindedj.hkt.MonadError;
            import org.higherkindedj.hkt.Unit;
            import org.higherkindedj.hkt.maybe.MaybeKind;

            public final class OptPath<A> {
              public static <A> OptPath<A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return null;
              }

              public static <A> OptPath<A> pure(
                  A value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                return null;
              }
            }
            """),
        java(
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> reserved() {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }

                OptPath<String> paid() {
                    return OptPath.pure("paid", MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }
            }
            """));
  }

  @Test
  @DisplayName("A deprecated method of the same shape on a class with no one-instance form is left")
  void leavesAnotherClassOfTheSameShapeAlone() {
    rewriteRun(
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.Monad;
            import org.higherkindedj.hkt.MonadError;
            import org.higherkindedj.hkt.Unit;
            import org.higherkindedj.hkt.maybe.MaybeKind;

            public final class Factories {
              @Deprecated
              public static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              public static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind, Monad<MaybeKind.Witness> monad) {
                return kind;
              }
            }
            """),
        java(
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                @SuppressWarnings("deprecation")
                Kind<MaybeKind.Witness, String> wrapped() {
                    return Factories.of(MAYBE.widen(Maybe.just("x")), MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }
            }
            """));
  }

  @Test
  @DisplayName("Forms that differ from a generated Path's in any part of the shape are left alone")
  void leavesFormsThatDifferInShapeAlone() {
    rewriteRun(
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.Monad;
            import org.higherkindedj.hkt.MonadError;
            import org.higherkindedj.hkt.Unit;
            import org.higherkindedj.hkt.maybe.MaybeKind;

            final class NotDeprecated {
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind, MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }
            }

            final class NotStatic<A> {
              @Deprecated(forRemoval = true)
              Kind<MaybeKind.Witness, A> pure(
                  A value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                return monad.of(value);
              }

              static <A> Kind<MaybeKind.Witness, A> pure(
                  A value, MonadError<MaybeKind.Witness, Unit> monadError) {
                return monadError.of(value);
              }
            }

            final class BothDeprecated {
              @Deprecated(forRemoval = true)
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              @Deprecated(forRemoval = true)
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind, MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }
            }

            final class InstanceOneInstanceForm {
              @Deprecated(forRemoval = true)
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind, MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }
            }

            final class OtherFirstParameter {
              @Deprecated(forRemoval = true)
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              static <A> Kind<MaybeKind.Witness, A> of(
                  Object kind, MonadError<MaybeKind.Witness, Unit> monadError) {
                return null;
              }
            }

            final class OtherErrorType {
              @Deprecated(forRemoval = true)
              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind,
                  Monad<MaybeKind.Witness> monad,
                  MonadError<MaybeKind.Witness, Unit> monadError) {
                return kind;
              }

              static <A> Kind<MaybeKind.Witness, A> of(
                  Kind<MaybeKind.Witness, A> kind, MonadError<MaybeKind.Witness, String> monadError) {
                return kind;
              }
            }

            final class TwoDeprecatedOverloads {
              @Deprecated(forRemoval = true)
              static Kind<MaybeKind.Witness, Integer> pure(
                  Integer value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                return monad.of(value);
              }

              @Deprecated(forRemoval = true)
              static Kind<MaybeKind.Witness, String> pure(
                  String value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
                return monad.of(value);
              }

              static Kind<MaybeKind.Witness, String> pure(
                  String value, MonadError<MaybeKind.Witness, Unit> monadError) {
                return monadError.of(value);
              }
            }
            """),
        java(
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                void calls(Kind<MaybeKind.Witness, String> kind, MaybeMonad m) {
                    NotDeprecated.of(kind, m, m);
                    new NotStatic<String>().pure("x", m, m);
                    BothDeprecated.of(kind, m, m);
                    InstanceOneInstanceForm.of(kind, m, m);
                    OtherFirstParameter.of(kind, m, m);
                    OtherErrorType.of(kind, m, m);
                    TwoDeprecatedOverloads.pure(1, m, m);
                }
            }
            """));
  }

  @Test
  @DisplayName("A final field read twice is one instance; one that is not final is marked")
  void dropsAFinalFieldAndMarksOneThatIsNotFinal() {
    rewriteRun(
        java(OPT_PATH_0_6),
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                final MaybeMonad fixed = MaybeMonad.INSTANCE;
                MaybeMonad current = MaybeMonad.INSTANCE;

                OptPath<String> throughFinal(Kind<MaybeKind.Witness, String> kind) {
                    return OptPath.of(kind, this.fixed, this.fixed);
                }

                OptPath<String> throughNotFinal(Kind<MaybeKind.Witness, String> kind) {
                    return OptPath.of(kind, current, current);
                }

                OptPath<String> throughNotFinalTarget(Kind<MaybeKind.Witness, String> kind) {
                    return OptPath.of(kind, holder.fixed, holder.fixed);
                }

                Usage holder;
            }
            """,
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                final MaybeMonad fixed = MaybeMonad.INSTANCE;
                MaybeMonad current = MaybeMonad.INSTANCE;

                OptPath<String> throughFinal(Kind<MaybeKind.Witness, String> kind) {
                    return OptPath.of(kind, this.fixed);
                }

                OptPath<String> throughNotFinal(Kind<MaybeKind.Witness, String> kind) {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.of(kind, current, current);
                }

                OptPath<String> throughNotFinalTarget(Kind<MaybeKind.Witness, String> kind) {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.of(kind, holder.fixed, holder.fixed);
                }

                Usage holder;
            }
            """));
  }

  @Test
  @DisplayName("A field and a parameter that shadows it are two instances, so the call is marked")
  void marksAFieldBesideAParameterThatShadowsIt() {
    rewriteRun(
        java(OPT_PATH_0_6),
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                MaybeMonad m = MaybeMonad.INSTANCE;

                OptPath<String> fieldFirst(Kind<MaybeKind.Witness, String> kind, MaybeMonad m) {
                    return OptPath.of(kind, this.m, m);
                }

                OptPath<String> parameterFirst(Kind<MaybeKind.Witness, String> kind, MaybeMonad m) {
                    return OptPath.of(kind, m, this.m);
                }
            }
            """,
            """
            package com.example;

            import org.higherkindedj.hkt.Kind;
            import org.higherkindedj.hkt.maybe.MaybeKind;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                MaybeMonad m = MaybeMonad.INSTANCE;

                OptPath<String> fieldFirst(Kind<MaybeKind.Witness, String> kind, MaybeMonad m) {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.of(kind, this.m, m);
                }

                OptPath<String> parameterFirst(Kind<MaybeKind.Witness, String> kind, MaybeMonad m) {
                    return /*~~(Not rewritten: the recipe cannot tell that the Monad and the MonadError are one instance, and the one-instance form uses the MonadError for both; if they are the same, drop the Monad, and if not, pass a MonadError that also does what the Monad did)~~>*/OptPath.of(kind, m, this.m);
                }
            }
            """));
  }

  @Test
  @DisplayName("A Path read from compiled classes, as a build leaves it, is rewritten")
  void rewritesAPathReadFromCompiledClasses(@TempDir Path classes) {
    List<Path> libraries = JavaParser.dependenciesFromClasspath("hkj-core", "hkj-api", "jspecify");
    compile(OPT_PATH_0_6, "com.example.OptPath", libraries, classes);

    rewriteRun(
        spec ->
            spec.parser(
                JavaParser.fromJavaVersion()
                    .classpath(Stream.concat(libraries.stream(), Stream.of(classes)).toList())),
        java(
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> reserved() {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }

                OptPath<String> paid() {
                    return OptPath.pure("paid", MaybeMonad.INSTANCE, MaybeMonad.INSTANCE);
                }
            }
            """,
            """
            package com.example;

            import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;

            import org.higherkindedj.hkt.maybe.Maybe;
            import org.higherkindedj.hkt.maybe.MaybeMonad;

            class Usage {
                OptPath<String> reserved() {
                    return OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), MaybeMonad.INSTANCE);
                }

                OptPath<String> paid() {
                    return OptPath.pure("paid", MaybeMonad.INSTANCE);
                }
            }
            """));
  }

  /** Compiles one source into a directory of class files, as a build writes the generated Path. */
  private static void compile(String source, String className, List<Path> classpath, Path out) {
    JavaFileObject file =
        new SimpleJavaFileObject(
            URI.create("string:///" + className.replace('.', '/') + ".java"),
            JavaFileObject.Kind.SOURCE) {
          @Override
          public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
          }
        };
    String path =
        classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
    boolean compiled =
        ToolProvider.getSystemJavaCompiler()
            .getTask(
                null, null, null, List.of("-d", out.toString(), "-cp", path), null, List.of(file))
            .call();
    assertThat(compiled).as("the stand-in Path compiles").isTrue();
  }
}
