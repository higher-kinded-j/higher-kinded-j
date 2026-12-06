// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.util.List;
import java.util.Locale;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("PathTypeMismatchChecker")
class PathTypeMismatchCheckerTest {

  /**
   * Compiles the given source with the HKJChecker plugin enabled.
   *
   * <p>Note: The compile-testing library runs javac in-process. We pass the plugin argument to
   * activate our checker.
   */
  private Compilation compileWithChecker(JavaFileObject... sources) {
    return javac()
        // Isolate the checker under test: several fixtures here are bare discarded
        // statements, which the discarded-effect check (rightly) also flags.
        .withOptions(
            "-Xplugin:HKJChecker disable=discarded-effect", "--enable-preview", "--release", "25")
        .compile(sources);
  }

  @Nested
  @DisplayName("correct usage")
  class CorrectUsageTests {

    @Test
    @DisplayName("compiles without errors when no Path types are used")
    void correctUsage_noPathTypes_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.SimpleCode",
              """
              package test;

              public class SimpleCode {
                  public void doSomething() {
                      int x = 1 + 2;
                      String s = String.valueOf(x);
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("compiles without errors when Path-like method names are used on non-Path types")
    void correctUsage_nonPathVia_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.NonPathVia",
              """
              package test;

              public class NonPathVia {
                  public String via(java.util.function.Function<String, String> f) {
                      return f.apply("hello");
                  }

                  public void test() {
                      via(s -> s.toUpperCase());
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("correct usage with real Path types")
  class CorrectPathUsageTests {

    @Test
    @DisplayName("compiles without errors when same Path type is used throughout via chain")
    void correctUsage_sameTypeVia_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.SameTypeVia",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class SameTypeVia {
                  public void sameTypeChaining() {
                      Path.just(1).via(_ -> Path.just(2));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("compiles without errors when same Path type is used in zipWith")
    void correctUsage_sameTypeZipWith_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.SameTypeZipWith",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class SameTypeZipWith {
                  public void sameTypeZipWith() {
                      Path.just(1).zipWith(Path.just(2), Integer::sum);
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("compiles without errors when same Path type is used in then")
    void correctUsage_sameTypeThen_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.SameTypeThen",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class SameTypeThen {
                  public void sameTypeThen() {
                      Path.just(1).then(() -> Path.just(2));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("mismatch detection")
  class MismatchDetectionTests {

    @Test
    @DisplayName("reports error when via lambda returns a different Path type")
    void mismatch_inVia_reportsError() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchVia",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class MismatchVia {
                  public void mismatchedVia() {
                      Path.just(1).via(_ -> Path.io(() -> 2));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in via()");
      assertThat(compilation).hadErrorContaining("expected MaybePath but received IOPath");
    }

    @Test
    @DisplayName("names the interface a DefaultVStreamPath step implements")
    void mismatch_defaultVStreamPathStep_namesItsInterface() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchImplementation",
              """
              package test;

              import org.higherkindedj.hkt.effect.DefaultVStreamPath;
              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.vstream.VStream;

              public class MismatchImplementation {
                  public void mismatched() {
                      Path.just(1).via(a -> new DefaultVStreamPath<>(VStream.of(a)));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("expected MaybePath but received VStreamPath");
    }

    @Test
    @DisplayName("reports error when zipWith argument is a different Path type")
    void mismatch_inZipWith_reportsError() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchZipWith",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class MismatchZipWith {
                  public void mismatchedZipWith() {
                      Path.just(1).zipWith(Path.right("x"), (a, b) -> a + b.length());
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in zipWith()");
      assertThat(compilation).hadErrorContaining("expected MaybePath but received EitherPath");
    }

    @Test
    @DisplayName("reports error when then supplier returns a different Path type")
    void mismatch_inThen_reportsError() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchThen",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class MismatchThen {
                  public void mismatchedThen() {
                      Path.right("a").then(() -> Path.just(1));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in then()");
      assertThat(compilation).hadErrorContaining("expected EitherPath but received MaybePath");
    }

    @Test
    @DisplayName("reports error when recoverWith lambda returns a different Path type")
    void mismatch_inRecoverWith_reportsError() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchRecoverWith",
              """
              package test;

              import org.higherkindedj.hkt.Semigroup;
              import org.higherkindedj.hkt.effect.Path;

              public class MismatchRecoverWith {
                  private static final Semigroup<String> CONCAT = (a, b) -> a + b;

                  public void mismatchedRecoverWith() {
                      Path.right(1).recoverWith(_ -> Path.valid(42, CONCAT));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in recoverWith()");
      assertThat(compilation).hadErrorContaining("expected EitherPath but received ValidationPath");
    }

    @Test
    @DisplayName("reports error when orElse supplier returns a different Path type")
    void mismatch_inOrElse_reportsError() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MismatchOrElse",
              """
              package test;

              import org.higherkindedj.hkt.Semigroup;
              import org.higherkindedj.hkt.effect.Path;

              public class MismatchOrElse {
                  private static final Semigroup<String> CONCAT = (a, b) -> a + b;

                  public void mismatchedOrElse() {
                      Path.<String, Integer>right(1).orElse(() -> Path.valid(2, CONCAT));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Path type mismatch in orElse()");
      assertThat(compilation).hadErrorContaining("expected EitherPath but received ValidationPath");
    }
  }

  @Nested
  @DisplayName("steps javac's own message does not name")
  class StepsResolvedFromSource {

    @Test
    @DisplayName("a method-reference step is read from the referenced method's return type")
    void methodReference() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.MethodRefStep",
              """
              package test;

              import org.higherkindedj.hkt.effect.IOPath;
              import org.higherkindedj.hkt.effect.Path;

              public class MethodRefStep {
                  IOPath<Integer> load(Integer id) { return Path.io(() -> id); }

                  public Object run() {
                      return Path.just(1).via(this::load);
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in via(): expected MaybePath but received IOPath");
    }

    @Test
    @DisplayName("an accumulating method's other path is checked")
    void accumulating() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.AccumulatingKinds",
              """
              package test;

              import org.higherkindedj.hkt.Semigroup;
              import org.higherkindedj.hkt.effect.Path;

              public class AccumulatingKinds {
                  static final Semigroup<String> JOIN = (a, b) -> a + b;

                  public Object run() {
                      return Path.valid(1, JOIN).zipWithAccum(Path.right(2, JOIN), Integer::sum);
                  }

                  public Object alongside() {
                      return Path.valid(1, JOIN).andAlso(Path.right(2, JOIN));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in zipWithAccum(): expected ValidationPath but received"
                  + " EitherOrBothPath");
      assertThat(compilation).hadErrorContaining("Path type mismatch in andAlso()");
    }

    @Test
    @DisplayName("a VResultPath chain is checked")
    void vresultPath() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.VResultStep",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.effect.VResultPath;

              public class VResultStep {
                  public Object run(VResultPath<String, Integer> found) {
                      return found.via(n -> Path.<String, Integer>right(n));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in via(): expected VResultPath but received EitherPath");
    }
  }

  @Nested
  @DisplayName("the conversion the note names")
  class ConversionNote {

    private static final String GENERAL_HINT =
        "Use conversion methods (toEitherPath, toMaybePath, etc.) or a Path factory to change"
            + " types.";

    private Compilation compileStep(String chain, String step) {
      return compileWithChecker(
          JavaFileObjects.forSourceString(
              "test.Step",
              """
              package test;

              import java.util.List;
              import org.higherkindedj.hkt.effect.Path;

              public class Step {
                  public Object run() {
                      return %s.via(n -> %s);
                  }
              }
              """
                  .formatted(chain, step)));
    }

    private List<String> mismatchNotes(Compilation compilation) {
      return compilation.errors().stream()
          .map(error -> error.getMessage(Locale.ROOT))
          .filter(message -> message.startsWith("Path type mismatch"))
          .toList();
    }

    @Test
    @DisplayName("names the conversion with empty parentheses when one overload takes no arguments")
    void stepHasTheConversion() {
      Compilation compilation = compileStep("Path.<String, Integer>right(1)", "Path.validNel(n)");

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in via(): expected EitherPath but received ValidationPath. Each"
                  + " Path type can only chain with the same type. Use conversion methods like"
                  + " toEitherPath() to convert.");
    }

    @Test
    @DisplayName("names the conversion with an argument placeholder when every overload takes one")
    void stepHasTheConversionOnlyWithArguments() {
      Compilation compilation = compileStep("Path.<String, Integer>right(1)", "Path.just(n)");

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in via(): expected EitherPath but received MaybePath. Each Path"
                  + " type can only chain with the same type. Use conversion methods like"
                  + " toEitherPath(...) to convert.");
      Assertions.assertThat(mismatchNotes(compilation))
          .isNotEmpty()
          .noneMatch(note -> note.contains("toEitherPath()"));
    }

    /**
     * A stand-in for a registered Path type, which the checker knows by its qualified name. Its
     * {@code toEitherPath} has an overload with no parameters beside ones with parameters, its
     * {@code toMaybePath} takes a lone varargs parameter, and its {@code toTryPath} takes a
     * parameter before its varargs one. No Path type in hkj-core declares any of these.
     */
    private static final JavaFileObject OVERLOADED_CONVERSIONS =
        JavaFileObjects.forSourceString(
            "org.higherkindedj.hkt.effect.FreeApPath",
            """
            package org.higherkindedj.hkt.effect;

            public final class FreeApPath<F, A> {
                public static <F, A> FreeApPath<F, A> make() {
                    return new FreeApPath<>();
                }

                public <E> EitherPath<E, A> toEitherPath(E error) {
                    return null;
                }

                public <E> EitherPath<E, A> toEitherPath() {
                    return null;
                }

                public <E> EitherPath<E, A> toEitherPath(E error, String reason) {
                    return null;
                }

                public MaybePath<A> toMaybePath(Object... reasons) {
                    return null;
                }

                public TryPath<A> toTryPath(String reason, Object... details) {
                    return null;
                }
            }
            """);

    @Test
    @DisplayName(
        "names the conversion with empty parentheses when it has overloads with and without arguments")
    void stepHasTheConversionWithAndWithoutArguments() {
      Compilation compilation =
          compileWithChecker(
              OVERLOADED_CONVERSIONS,
              JavaFileObjects.forSourceString(
                  "test.Step",
                  """
                  package test;

                  import org.higherkindedj.hkt.effect.FreeApPath;
                  import org.higherkindedj.hkt.effect.Path;

                  public class Step {
                      public Object run() {
                          return Path.<String, Integer>right(1).via(n -> FreeApPath.make());
                      }
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Path type mismatch in via(): expected EitherPath but received FreeApPath. Each Path"
                  + " type can only chain with the same type. Use conversion methods like"
                  + " toEitherPath() to convert.");
    }

    @ParameterizedTest(name = "{1} in {0} chain")
    @CsvSource(
        delimiter = '|',
        value = {
          "Path.just(1)               | toMaybePath()",
          "Path.success(1)            | toTryPath(...)"
        })
    @DisplayName(
        "reads a varargs conversion as callable with no arguments only when that is its one parameter")
    void stepHasAVarargsConversion(String chain, String conversion) {
      Compilation compilation =
          compileWithChecker(
              OVERLOADED_CONVERSIONS,
              JavaFileObjects.forSourceString(
                  "test.Step",
                  """
                  package test;

                  import org.higherkindedj.hkt.effect.FreeApPath;
                  import org.higherkindedj.hkt.effect.Path;

                  public class Step {
                      public Object run() {
                          return %s.via(n -> FreeApPath.make());
                      }
                  }
                  """
                      .formatted(chain)));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("Use conversion methods like " + conversion + " to convert.");
    }

    @ParameterizedTest(name = "{3} step in {2} chain")
    @CsvSource(
        delimiter = '|',
        value = {
          "Path.<String, Integer>right(1) | Path.listPath(List.of(n)) | EitherPath | ListPath",
          "Path.just(1)                   | Path.vtaskPure(n)         | MaybePath  | VTaskPath"
        })
    @DisplayName("gives the general hint when the step's Path lacks a conversion another Path has")
    void stepLacksTheConversion(String chain, String step, String expected, String received) {
      Compilation compilation = compileStep(chain, step);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "expected %s but received %s. Each Path type can only chain with the same type. %s"
                  .formatted(expected, received, GENERAL_HINT));
      Assertions.assertThat(mismatchNotes(compilation))
          .isNotEmpty()
          .noneMatch(note -> note.contains("to" + expected + "()"));
    }

    @Test
    @DisplayName("points to the conversions and factories in general for a target none leads into")
    void noConversionLeadsIntoTheTarget() {
      Compilation compilation = compileStep("Path.<String, Integer>readerPure(1)", "Path.just(n)");

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "expected ReaderPath but received MaybePath. Each Path type can only chain with the"
                  + " same type. "
                  + GENERAL_HINT);
    }
  }

  @Nested
  @DisplayName("no false positives")
  class NoFalsePositiveTests {

    @Test
    @DisplayName("a return inside a nested lambda is not read as the step's own")
    void noFalsePositive_nestedLambdaReturn_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.NestedReturn",
              """
              package test;

              import java.util.function.Supplier;
              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.hkt.effect.MaybePath;
              import org.higherkindedj.hkt.effect.Path;

              public class NestedReturn {
                  public EitherPath<String, Integer> run(EitherPath<String, Integer> chain) {
                      return chain.via(x -> {
                          Supplier<MaybePath<Integer>> inner = () -> { return Path.just(1); };
                          inner.get();
                          return Path.right(x);
                      });
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("does not report error for generic Chainable receiver")
    void noFalsePositive_genericReceiver_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.GenericReceiver",
              """
              package test;

              import org.higherkindedj.hkt.effect.capability.Chainable;

              public class GenericReceiver {
                  public <P, A> void genericReceiver(Chainable<P, A> path, Chainable<P, A> next) {
                      path.via(_ -> next);
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName(
        "a DefaultVStreamPath step in a VStreamPath chain is the VStreamPath it implements")
    void noFalsePositive_defaultVStreamPathStep_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.ImplementationStep",
              """
              package test;

              import org.higherkindedj.hkt.effect.DefaultVStreamPath;
              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.effect.VStreamPath;
              import org.higherkindedj.hkt.vstream.VStream;

              public class ImplementationStep {
                  public VStreamPath<Integer> step() {
                      return Path.vstreamOf(1, 2).via(a -> new DefaultVStreamPath<>(VStream.of(a)));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a DefaultVStreamPath receiver takes a VStreamPath step")
    void noFalsePositive_defaultVStreamPathReceiver_compiles() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.ImplementationReceiver",
              """
              package test;

              import org.higherkindedj.hkt.effect.DefaultVStreamPath;
              import org.higherkindedj.hkt.effect.Path;
              import org.higherkindedj.hkt.effect.VStreamPath;

              public class ImplementationReceiver {
                  public VStreamPath<Integer> receiver(DefaultVStreamPath<Integer> path) {
                      return path.via(a -> Path.vstreamOf(a, a));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("plugin registration")
  class PluginRegistration {

    @Test
    @DisplayName("plugin loads and processes source without crashing")
    void plugin_loadsSuccessfully() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.Empty",
              """
              package test;
              public class Empty {}
              """);

      Compilation compilation = compileWithChecker(source);
      assertThat(compilation).succeeded();
    }
  }

  @Nested
  @DisplayName("diagnostic location")
  class DiagnosticLocation {

    @Test
    @DisplayName("the mismatch is anchored to the offending source line")
    void mismatch_carriesSourcePosition() {
      JavaFileObject source =
          JavaFileObjects.forSourceString(
              "test.Anchored",
              """
              package test;

              import org.higherkindedj.hkt.effect.Path;

              public class Anchored {
                  public void mismatched() {
                      var p = Path.just(1).via(_ -> Path.io(() -> 2));
                  }
              }
              """);

      Compilation compilation = compileWithChecker(source);

      // Without the compilation unit javac prints the message with no file:line and no
      // caret, leaving the reader to find the call site by hand.
      assertThat(compilation)
          .hadErrorContaining("Path type mismatch in via()")
          .inFile(source)
          .onLine(7);
    }
  }
}
