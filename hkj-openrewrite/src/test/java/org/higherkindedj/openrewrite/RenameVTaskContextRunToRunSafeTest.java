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
 * Tests for the declarative {@code RenameVTaskContextRunToRunSafe} recipe, run through {@code
 * MigrateDeprecationsTo0_8_0}, against the real hkj-core and hkj-api.
 */
@DisplayName("RenameVTaskContextRunToRunSafe")
class RenameVTaskContextRunToRunSafeTest implements RewriteTest {

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipeFromResources("org.higherkindedj.openrewrite.MigrateDeprecationsTo0_8_0")
        .parser(JavaParser.fromJavaVersion().classpath("hkj-core", "hkj-api", "jspecify"));
  }

  @Test
  @DisplayName("VTaskContext.run() becomes runSafe(), as a call and as a method reference")
  void renamesACallAndAMethodReference() {
    rewriteRun(
        java(
            """
            package com.example;

            import java.util.function.Supplier;
            import org.higherkindedj.hkt.effect.context.VTaskContext;
            import org.higherkindedj.hkt.trymonad.Try;

            class Usage {
                Try<Integer> doubled(VTaskContext<Integer> price) {
                    return price.map(n -> n * 2).run();
                }

                Supplier<Try<Integer>> later(VTaskContext<Integer> price) {
                    return price::run;
                }
            }
            """,
            """
            package com.example;

            import java.util.function.Supplier;
            import org.higherkindedj.hkt.effect.context.VTaskContext;
            import org.higherkindedj.hkt.trymonad.Try;

            class Usage {
                Try<Integer> doubled(VTaskContext<Integer> price) {
                    return price.map(n -> n * 2).runSafe();
                }

                Supplier<Try<Integer>> later(VTaskContext<Integer> price) {
                    return price::runSafe;
                }
            }
            """));
  }

  @Test
  @DisplayName("Every other run() is left alone, as is runOrThrow()")
  void leavesEveryOtherRunAlone() {
    rewriteRun(
        java(
            """
            package com.example;

            import org.higherkindedj.hkt.effect.VTaskPath;
            import org.higherkindedj.hkt.effect.context.VTaskContext;
            import org.higherkindedj.hkt.vtask.VTask;

            class Usage {
                void others(
                        VTaskPath<Integer> path,
                        VTask<Integer> task,
                        Runnable job,
                        VTaskContext<Integer> context)
                        throws Throwable {
                    path.run();
                    task.run();
                    job.run();
                    context.runOrThrow();
                }
            }
            """));
  }
}
