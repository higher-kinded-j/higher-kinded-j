// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.openrewrite;

import static org.openrewrite.java.Assertions.java;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

/** Tests for {@link WrapScopeJoinerInStructuredJoinersRecipe}. */
@DisplayName("WrapScopeJoinerInStructuredJoinersRecipe")
class WrapScopeJoinerInStructuredJoinersRecipeTest implements RewriteTest {

  // The JDK's scope as far as these tests use it, so the stubbed ones need no preview API
  private static final String JDK_SCOPE =
      """
      package java.util.concurrent;
      public interface StructuredTaskScope<T, R> extends AutoCloseable {
        interface Joiner<T, R> {}
        static <T, R> StructuredTaskScope<T, R> open(Joiner<? super T, ? extends R> joiner) {
          return null;
        }
        R join() throws InterruptedException;
        @Override void close();
      }
      """;

  // ScopeJoiner as 0.6.x declares it: joiner() gives the JDK's Joiner. A stub, so each test shows
  // the whole of what the recipe reads; one test below runs on the published library instead
  private static final String SCOPE_JOINER_AS_0_6_X =
      """
      package org.higherkindedj.hkt.vtask;
      import java.util.List;
      import java.util.concurrent.StructuredTaskScope;
      public interface ScopeJoiner<T, R> {
        StructuredTaskScope.Joiner<T, R> joiner();
        static <T> ScopeJoiner<T, List<T>> allSucceed() { return null; }
      }
      """;

  // ScopeJoiner as 0.7.0 declares it: joiner() gives Higher-Kinded-J's own
  private static final String SCOPE_JOINER_AS_0_7_0 =
      """
      package org.higherkindedj.hkt.vtask;
      import java.util.List;
      public interface ScopeJoiner<T, R> {
        interface OwnJoiner<T, R> {}
        OwnJoiner<T, R> joiner();
        static <T> ScopeJoiner<T, List<T>> allSucceed() { return null; }
      }
      """;

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipe(new WrapScopeJoinerInStructuredJoinersRecipe())
        // StructuredJoiners is in a module the project does not have until it moves to 0.7.0
        .typeValidationOptions(TypeValidation.none());
  }

  @Test
  @DisplayName(
      "a joiner() passed to StructuredTaskScope.open, or kept, becomes StructuredJoiners.of")
  void wrapsTheJdkJoiner() {
    rewriteRun(
        spec ->
            spec.parser(JavaParser.fromJavaVersion().dependsOn(JDK_SCOPE, SCOPE_JOINER_AS_0_6_X)),
        java(
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;

            class Quotes {
                List<String> byHand(ScopeJoiner<String, List<String>> policy) throws InterruptedException {
                    try (var scope = StructuredTaskScope.open(policy.joiner())) {
                        return scope.join();
                    }
                }

                StructuredTaskScope.Joiner<String, List<String>> kept() {
                    return ScopeJoiner.<String>allSucceed().joiner();
                }
            }
            """,
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;
            import org.higherkindedj.structured.StructuredJoiners;

            class Quotes {
                List<String> byHand(ScopeJoiner<String, List<String>> policy) throws InterruptedException {
                    try (var scope = StructuredTaskScope.open(StructuredJoiners.of(policy))) {
                        return scope.join();
                    }
                }

                StructuredTaskScope.Joiner<String, List<String>> kept() {
                    return StructuredJoiners.of(ScopeJoiner.<String>allSucceed());
                }
            }
            """));
  }

  @Test
  @DisplayName("the published 0.5.0 library's joiner() is rewritten as the stubbed one is")
  void wrapsTheJdkJoinerOfThePublishedLibrary() {
    rewriteRun(
        spec -> spec.parser(JavaParser.fromJavaVersion().classpath(Hkj050.classpath())),
        java(
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;

            class Quotes {
                List<String> byHand(ScopeJoiner<String, List<String>> policy) throws InterruptedException {
                    try (var scope = StructuredTaskScope.open(policy.joiner())) {
                        return scope.join();
                    }
                }
            }
            """,
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;
            import org.higherkindedj.structured.StructuredJoiners;

            class Quotes {
                List<String> byHand(ScopeJoiner<String, List<String>> policy) throws InterruptedException {
                    try (var scope = StructuredTaskScope.open(StructuredJoiners.of(policy))) {
                        return scope.join();
                    }
                }
            }
            """));
  }

  @Test
  @DisplayName("a method reference to joiner() is marked for a lambda, not rewritten")
  void marksAMethodReference() {
    rewriteRun(
        spec ->
            spec.parser(JavaParser.fromJavaVersion().dependsOn(JDK_SCOPE, SCOPE_JOINER_AS_0_6_X)),
        java(
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import java.util.function.Supplier;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;

            class Quotes {
                Supplier<StructuredTaskScope.Joiner<String, List<String>>> each(
                        ScopeJoiner<String, List<String>> policy) {
                    return policy::joiner;
                }
            }
            """,
            """
            package com.example;

            import java.util.List;
            import java.util.concurrent.StructuredTaskScope;
            import java.util.function.Supplier;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;

            class Quotes {
                Supplier<StructuredTaskScope.Joiner<String, List<String>>> each(
                        ScopeJoiner<String, List<String>> policy) {
                    return /*~~(From 0.7.0 joiner() gives Higher-Kinded-J's own joiner: write a lambda that calls StructuredJoiners.of on the ScopeJoiner)~~>*/policy::joiner;
                }
            }
            """));
  }

  @Test
  @DisplayName("on 0.7.0, where joiner() is not the JDK's, nothing changes")
  void leavesTheOwnJoinerAlone() {
    rewriteRun(
        spec -> spec.parser(JavaParser.fromJavaVersion().dependsOn(SCOPE_JOINER_AS_0_7_0)),
        java(
            """
            package com.example;

            import java.util.List;
            import org.higherkindedj.hkt.vtask.ScopeJoiner;

            class Quotes {
                Object kept(ScopeJoiner<String, List<String>> policy) {
                    return policy.joiner();
                }
            }
            """));
  }

  @Test
  @DisplayName("another type's joiner() is left alone")
  void leavesOtherJoinersAlone() {
    rewriteRun(
        spec ->
            spec.parser(JavaParser.fromJavaVersion().dependsOn(JDK_SCOPE, SCOPE_JOINER_AS_0_6_X)),
        java(
            """
            package com.example;

            import java.util.concurrent.StructuredTaskScope;

            class Own {
                StructuredTaskScope.Joiner<String, String> joiner() {
                    return null;
                }

                Object use() {
                    return this.joiner();
                }
            }
            """));
  }
}
