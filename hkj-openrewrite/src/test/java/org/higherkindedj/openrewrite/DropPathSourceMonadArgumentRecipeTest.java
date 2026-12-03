// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import static org.openrewrite.java.Assertions.java;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

/**
 * Tests for {@link DropPathSourceMonadArgumentRecipe}, against the real hkj-core and hkj-api. The
 * Path a {@code RECOVERABLE @PathSource} generates is written out by hand, as 0.6.0 and 0.5.x
 * generate it.
 */
@DisplayName("DropPathSourceMonadArgumentRecipe")
class DropPathSourceMonadArgumentRecipeTest implements RewriteTest {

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

        @Deprecated(since = "0.6.0", forRemoval = true)
        public static <A> OptPath<A> of(
            Kind<MaybeKind.Witness, A> kind,
            Monad<MaybeKind.Witness> monad,
            MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }

        public static <A> OptPath<A> pure(A value, MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }

        @Deprecated(since = "0.6.0", forRemoval = true)
        public static <A> OptPath<A> pure(
            A value, Monad<MaybeKind.Witness> monad, MonadError<MaybeKind.Witness, Unit> monadError) {
          return null;
        }
      }
      """;

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipe(new DropPathSourceMonadArgumentRecipe())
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
                    return /*~~(Not rewritten: the Monad and the MonadError are written differently, or computed, and the one-instance form composes the Path with the MonadError; once they are the same instance, drop the Monad)~~>*/OptPath.of(MAYBE.widen(Maybe.just("SKU-42")), monad, monadError);
                }

                OptPath<String> computed() {
                    return /*~~(Not rewritten: the Monad and the MonadError are written differently, or computed, and the one-instance form composes the Path with the MonadError; once they are the same instance, drop the Monad)~~>*/OptPath.pure("paid", instance(), instance());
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
}
