// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.function.Function;
import org.higherkindedj.checker.DiagnosticMessages.Conversion;
import org.higherkindedj.hkt.effect.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("DiagnosticMessages")
class DiagnosticMessagesTest {

  @Nested
  @DisplayName("pathTypeMismatch")
  class PathTypeMismatch {

    @Test
    @DisplayName("includes method name, expected type, and actual type")
    void pathTypeMismatch_containsAllFields() {
      String message =
          DiagnosticMessages.pathTypeMismatch("via", "MaybePath", "IOPath", Conversion.NONE);

      assertThat(message)
          .contains("via()")
          .contains("MaybePath")
          .contains("IOPath")
          .contains("Path type mismatch");
    }

    @Test
    @DisplayName("includes same-type chaining rule")
    void pathTypeMismatch_includesChainRule() {
      String message =
          DiagnosticMessages.pathTypeMismatch(
              "zipWith", "MaybePath", "EitherPath", Conversion.NO_ARGUMENTS);

      assertThat(message).contains("Each Path type can only chain with the same type");
    }

    @Test
    @DisplayName("names the conversion with empty parentheses when one overload takes no arguments")
    void pathTypeMismatch_namesConversion() {
      String message =
          DiagnosticMessages.pathTypeMismatch(
              "via", "EitherPath", "ValidationPath", Conversion.NO_ARGUMENTS);

      assertThat(message).contains(" Use conversion methods like toEitherPath() to convert.");
    }

    @Test
    @DisplayName("names the conversion with an argument placeholder when every overload takes one")
    void pathTypeMismatch_namesConversionThatNeedsArguments() {
      String message =
          DiagnosticMessages.pathTypeMismatch(
              "via", "EitherPath", "MaybePath", Conversion.NEEDS_ARGUMENTS);

      assertThat(message)
          .doesNotContain("toEitherPath()")
          .contains(" Use conversion methods like toEitherPath(...) to convert.");
    }

    @Test
    @DisplayName("points to the conversions and factories in general when the actual type lacks it")
    void pathTypeMismatch_fallsBackWithoutConversion() {
      String message =
          DiagnosticMessages.pathTypeMismatch("via", "EitherPath", "ListPath", Conversion.NONE);

      assertThat(message)
          .doesNotContain("toEitherPath()")
          .contains(
              " Use conversion methods (toEitherPath, toMaybePath, etc.) or a Path factory to"
                  + " change types.");
    }

    @Test
    @DisplayName("ends the general hint as a Path's run-time mismatch message does")
    @SuppressWarnings({"rawtypes", "unchecked"}) // a raw step reaches the run-time check
    void pathTypeMismatch_fallbackMatchesTheRunTimeHint() {
      Function step = n -> Path.right(n);
      String runTime = catchThrowable(() -> Path.just(1).via(step)).getMessage();
      String runTimeHint = runTime.substring(runTime.indexOf(" Use conversion methods"));

      assertThat(
              DiagnosticMessages.pathTypeMismatch(
                  "via", "MaybePath", "EitherPath", Conversion.NONE))
          .contains("Each Path type can only chain with the same type." + runTimeHint);
    }

    @Test
    @DisplayName("works for all checked methods")
    void pathTypeMismatch_allMethods() {
      for (String method :
          new String[] {"via", "then", "zipWith", "zipWith3", "recoverWith", "orElse"}) {
        String message =
            DiagnosticMessages.pathTypeMismatch(method, "MaybePath", "IOPath", Conversion.NONE);
        assertThat(message)
            .as("Message for method %s should be non-empty", method)
            .isNotEmpty()
            .contains(method + "()");
      }
    }

    @Test
    @DisplayName("produces non-empty message for any input")
    void pathTypeMismatch_neverEmpty() {
      String message =
          DiagnosticMessages.pathTypeMismatch("custom", "TypeA", "TypeB", Conversion.NONE);
      assertThat(message).isNotEmpty();
    }

    @Test
    @DisplayName("appends a documentation link to the compiler-errors page")
    void pathTypeMismatch_includesDocLink() {
      String message =
          DiagnosticMessages.pathTypeMismatch("via", "MaybePath", "IOPath", Conversion.NONE);

      assertThat(message)
          .contains("See: ")
          .contains("https://higher-kinded-j.github.io/latest/effect/compiler_errors.html");
    }
  }

  @Nested
  @DisplayName("discardedEffect")
  class DiscardedEffect {

    @Test
    @DisplayName("preserves the bare-statement wording unchanged")
    void discardedEffect_statementWording() {
      String message = DiagnosticMessages.discardedEffect("VTask");

      assertThat(message)
          .isEqualTo(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Return it, pass it on, or run it (e.g. unsafeRun() or runSafe(), run() on a "
                  + "VTask, or an interpreter). As a bare statement it is a silent no-op. "
                  + "See: https://higher-kinded-j.github.io/latest/effect/capabilities.html#discarded-effect");
    }

    @Test
    @DisplayName("formats the void-callback wording with interface method and effect type")
    void discardedEffectInVoidCallback_formatsWording() {
      String message = DiagnosticMessages.discardedEffectInVoidCallback("VTask", "Consumer.accept");

      assertThat(message)
          .isEqualTo(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Consumer.accept returns nothing, so the VTask is dropped. "
                  + "Run it where it is built (e.g. unsafeRun() or runSafe(), run() on a VTask, "
                  + "or an interpreter), or build one from them all and run that. "
                  + "See: https://higher-kinded-j.github.io/latest/effect/capabilities.html#discarded-effect");
    }

    @Test
    @DisplayName("uses the effect type name in both positions for Deferred paths")
    void discardedEffectInVoidCallback_deferredPathName() {
      String message = DiagnosticMessages.discardedEffectInVoidCallback("IOPath", "Runnable.run");

      assertThat(message)
          .contains("This IOPath is built but never used: it describes work that has not run.")
          .contains("Runnable.run returns nothing, so the IOPath is dropped.");
    }
  }

  @Nested
  @DisplayName("withDocLink")
  class WithDocLink {

    @Test
    @DisplayName("appends 'See: <base><relativePath>'")
    void withDocLink_appendsPointer() {
      String result = DiagnosticMessages.withDocLink("Something went wrong.", "effect/foo.html");

      assertThat(result)
          .isEqualTo(
              "Something went wrong. See: https://higher-kinded-j.github.io/latest/effect/foo.html");
    }
  }
}
