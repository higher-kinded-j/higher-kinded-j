// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Integration tests proving plugin-argument configuration takes effect through a real compilation.
 *
 * <p>The {@code -Xplugin} value must be a single option string; javac splits it on whitespace into
 * the plugin name followed by the checker arguments.
 */
@DisplayName("CheckerConfig (integration)")
class CheckerConfigIntegrationTest {

  /**
   * A source that triggers the path-type-mismatch check (MaybePath receiver, IOPath in via). The
   * receiver is raw, so javac accepts the call and the checker's diagnostic is the only one.
   */
  private static JavaFileObject mismatchSource() {
    return JavaFileObjects.forSourceString(
        "test.MismatchVia",
        """
        package test;

        import org.higherkindedj.hkt.effect.MaybePath;
        import org.higherkindedj.hkt.effect.Path;

        public class MismatchVia {
            public void mismatchedVia() {
                ((MaybePath) Path.just(1)).via(_ -> Path.io(() -> 2));
            }
        }
        """);
  }

  private static Compilation compileWith(String pluginOption) {
    return javac().withOptions(pluginOption, "--release", "25").compile(mismatchSource());
  }

  @Nested
  @DisplayName("baseline")
  class Baseline {

    @Test
    @DisplayName("without config the mismatch is a build-failing error")
    void noConfig_isError() {
      Compilation compilation = compileWith("-Xplugin:HKJChecker");

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in via()");
    }
  }

  @Nested
  @DisplayName("disable")
  class Disable {

    @Test
    @DisplayName("disable=path-type-mismatch suppresses the diagnostic entirely")
    void disable_suppressesDiagnostic() {
      // The fixture is both a type mismatch and a discarded effect; disable both so
      // this asserts only that disabling path-type-mismatch removes its diagnostic.
      Compilation compilation =
          compileWith("-Xplugin:HKJChecker disable=path-type-mismatch,discarded-effect");

      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("severity")
  class Severity {

    @Test
    @DisplayName("severity=warn downgrades the error to a non-fatal warning")
    void severityWarn_downgradesToWarning() {
      Compilation compilation = compileWith("-Xplugin:HKJChecker severity=warn");

      assertThat(compilation).succeeded();
      assertThat(compilation).hadWarningContaining("Path type mismatch in via()");
    }

    @Test
    @DisplayName("the downgraded warning still carries the documentation link")
    void severityWarn_keepsDocLink() {
      Compilation compilation = compileWith("-Xplugin:HKJChecker severity=warn");

      assertThat(compilation)
          .hadWarningContaining(
              "https://higher-kinded-j.github.io/latest/effect/compiler_errors.html");
    }
  }

  @Nested
  @DisplayName("the note on an ignored argument")
  class IgnoredArgument {

    private static final String SAID = "HKJChecker ignored part of its argument.";

    /** A source that earns no note from javac itself. */
    private static JavaFileObject plain(String name) {
      return JavaFileObjects.forSourceString("test." + name, "package test; class " + name + " {}");
    }

    private static Compilation compilePlain(String pluginOption) {
      return javac().withOptions(pluginOption, "--release", "25").compile(plain("Plain"));
    }

    @Test
    @DisplayName("a misspelt id gets one note, which names it and lists the checks")
    void misspeltId_isNamed() {
      Compilation compilation = compilePlain("-Xplugin:HKJChecker severity:map-nest-effect=error");

      assertThat(compilation).succeeded();
      assertThat(compilation).hadNoteCount(1);
      assertThat(compilation).hadNoteContaining(SAID + " No check is called map-nest-effect.");
      assertThat(compilation)
          .hadNoteContaining(
              "The checks are: discarded-effect, effect-composition, error-type-mismatch, "
                  + "free-switch-exhaustive, kind-value-narrow, map-nests-effect, "
                  + "migration-nudge, path-type-mismatch, raw-kind, transformer-missing-monad, "
                  + "via-non-path, witness-arity. See: ");
    }

    @Test
    @DisplayName("the note names only the ids no check has")
    void disableList_namesTheUnknownId() {
      Compilation compilation = compilePlain("-Xplugin:HKJChecker disable=raw-kind,nudge");

      assertThat(compilation).hadNoteCount(1);
      assertThat(compilation).hadNoteContaining("No check is called nudge.");
    }

    @Test
    @DisplayName("directives nothing is read from are named as written")
    void unreadDirectives_areNamed() {
      Compilation compilation =
          compilePlain("-Xplugin:HKJChecker severity=fatal disabled=raw-kind verbose");

      assertThat(compilation).hadNoteCount(1);
      assertThat(compilation)
          .hadNoteContaining("Not read: severity=fatal disabled=raw-kind verbose.");
    }

    @Test
    @DisplayName("under -Werror a misspelt id is a note and the compile passes")
    void underWerror_passes() {
      Compilation compilation =
          javac()
              .withOptions("-Xplugin:HKJChecker disable=nudge", "--release", "25", "-Werror")
              .compile(plain("Plain"));

      assertThat(compilation).succeeded();
      assertThat(compilation).hadNoteContaining(SAID);
    }

    @Test
    @DisplayName("two source files get one note")
    void twoFiles_oneNote() {
      Compilation compilation =
          javac()
              .withOptions("-Xplugin:HKJChecker disable=nudge", "--release", "25")
              .compile(plain("First"), plain("Second"));

      assertThat(compilation).hadNoteCount(1);
    }

    @Test
    @DisplayName("a build with every check disabled still hears about a misspelt id")
    void everyCheckDisabled_stillNoted() {
      Compilation compilation =
          compilePlain(
              "-Xplugin:HKJChecker disable=discarded-effect,effect-composition,"
                  + "error-type-mismatch,free-switch-exhaustive,kind-value-narrow,"
                  + "map-nests-effect,migration-nudge,path-type-mismatch,raw-kind,"
                  + "transformer-missing-monad,via-non-path,witness-arity,nudge");

      assertThat(compilation).hadNoteCount(1);
      assertThat(compilation).hadNoteContaining("No check is called nudge.");
    }

    @Test
    @DisplayName("an argument the checker reads in full gets no note")
    void readInFull_noNote() {
      Compilation compilation =
          compilePlain(
              "-Xplugin:HKJChecker severity=warn disable=raw-kind "
                  + "severity:map-nests-effect=error");

      assertThat(compilation).succeeded();
      assertThat(compilation).hadNoteCount(0);
    }
  }
}
