// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Structural and diagnostic tests for the accumulator-stage generator (issue #581).
 *
 * <p>The generated family compiles to a full {@code SUCCESS}: hkj-core is on the compile-testing
 * classpath at test runtime, and the emitted stages are self-consistent, so this suite pins both
 * the generated surface and the generated-to-generated cross-stage references.
 */
@DisplayName("Accumulator Generator Tests")
class AccumulatorGeneratorTest {

  private static String packageFor(String simpleName) {
    if (simpleName.startsWith("ValidationPath")) {
      return "org.higherkindedj.hkt.effect.";
    }
    if (simpleName.startsWith("Validated")) {
      return "org.higherkindedj.hkt.validated.";
    }
    return "org.higherkindedj.hkt.eitherorboth.";
  }

  private static Compilation compilation;

  @BeforeAll
  static void compileOnce() {
    compilation =
        javac()
            .withProcessors(new AccumulatorProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.trigger.package-info",
                    """
                    @GenerateAccumulators(minArity = 1, maxArity = 12)
                    package com.example.trigger;

                    import org.higherkindedj.optics.annotations.GenerateAccumulators;
                    """));
  }

  private static String generatedSource(String simpleName) throws IOException {
    Optional<JavaFileObject> file =
        compilation.generatedSourceFile(packageFor(simpleName) + simpleName);
    assertThat(file).as("Generated file should exist: %s", simpleName).isPresent();
    return file.get().getCharContent(true).toString();
  }

  @Test
  @DisplayName("The generated families compile to a full SUCCESS")
  void compilationSucceeds() {
    assertThat(compilation).succeeded();
  }

  @Test
  @DisplayName("All six families are generated across the arity range")
  void allFamiliesGenerated() throws IOException {
    for (String family :
        List.of(
            "ValidatedAccum",
            "ValidatedFields",
            "ValidationPathAccum",
            "ValidationPathFields",
            "EitherOrBothAccum",
            "EitherOrBothFields")) {
      for (int arity : List.of(1, 2, 6, 12)) {
        assertThat(generatedSource(family + arity)).contains("@Generated");
      }
    }
  }

  @Nested
  @DisplayName("Stage surface")
  class StageSurface {

    @Test
    @DisplayName("Arity 1 exposes apply(Function); arity 2 BiFunction; arity 3+ FunctionN")
    void applyAritiesMatchFunctionShapes() throws IOException {
      assertThat(generatedSource("ValidatedAccum1"))
          .contains("apply(Function<? super A, ? extends R> f)");
      assertThat(generatedSource("ValidatedAccum2"))
          .contains("apply(BiFunction<? super A, ? super B, ? extends R> f)");
      assertThat(generatedSource("ValidatedAccum3"))
          .contains("apply(Function3<? super A, ? super B, ? super C, ? extends R> f)");
      assertThat(generatedSource("ValidatedAccum12")).contains("Function12<");
    }

    @Test
    @DisplayName("The terminal arity only completes the assembly: no and(), no field()")
    void terminalArityHasNoGrowth() throws IOException {
      for (String family :
          List.of(
              "ValidatedAccum12",
              "ValidatedFields12",
              "ValidationPathAccum12",
              "ValidationPathFields12",
              "EitherOrBothAccum12",
              "EitherOrBothFields12")) {
        String source = generatedSource(family);
        assertThat(source).doesNotContain(" and(").doesNotContain(" field(String label");
        assertThat(source).contains("apply(");
      }
    }

    @Test
    @DisplayName("Fields flavour labels via FieldError.at; Accum flavour has no field()")
    void fieldsFlavourLabelsAccumFlavourDoesNot() throws IOException {
      assertThat(generatedSource("ValidatedFields2"))
          .contains("field(String label,")
          .contains("errors.map(err -> err.at(label))");
      assertThat(generatedSource("ValidatedAccum2")).doesNotContain(" field(String label");
    }

    @Test
    @DisplayName(
        "Fields flavour ends in a guarded construct beside apply, at every carrier; Accum does"
            + " not")
    void fieldsFlavourHasConstruct() throws IOException {
      assertThat(generatedSource("ValidatedFields1"))
          .contains("construct(Function<? super A, ? extends R> f, String fallbackMessage)")
          .contains("accumulated.flatMap(")
          .contains("constructed = f.apply(t);")
          .contains("return Validated.validNel(constructed);")
          .contains("catch (RuntimeException refused)")
          .contains("message == null || message.isBlank() ? fallbackMessage : message");
      assertThat(generatedSource("ValidatedFields3"))
          .contains("construct(Function3<? super A, ? super B, ? super C, ? extends R> f,")
          .contains("constructed = f.apply(t._1(), t._2(), t._3());");
      assertThat(generatedSource("ValidationPathFields2"))
          .contains("import org.higherkindedj.hkt.validated.Validated;")
          .contains("Path.validatedNel(\n        accumulated.run().flatMap(");
      assertThat(generatedSource("EitherOrBothFields2"))
          .contains("accumulated.flatMap(\n        NonEmptyList.semigroup(),")
          .contains("EitherOrBoth.left(NonEmptyList.single(FieldError.of(");
      assertThat(generatedSource("ValidatedFields12"))
          .contains("Terminal stage: {@code apply} or {@code construct} only.");
      assertThat(generatedSource("ValidatedAccum12"))
          .contains("Terminal stage: {@code apply} only.")
          .doesNotContain("construct(");
      assertThat(generatedSource("ValidationPathAccum2"))
          .doesNotContain("import org.higherkindedj.hkt.validated.Validated;");
    }

    @Test
    @DisplayName("Accum flavour is generic in the error payload X; Fields flavour is not")
    void errorChannelGenerics() throws IOException {
      assertThat(generatedSource("ValidatedAccum2"))
          .contains("class ValidatedAccum2<X, A, B>")
          .contains("NonEmptyList<X>");
      assertThat(generatedSource("ValidatedFields2"))
          .contains("class ValidatedFields2<A, B>")
          .contains("NonEmptyList<FieldError>");
    }
  }

  @Nested
  @DisplayName("Carrier delegation")
  class CarrierDelegation {

    @Test
    @DisplayName("Validated stages merge via ap with the NEL semigroup, accumulator function-side")
    void validatedMergesViaAp() throws IOException {
      assertThat(generatedSource("ValidatedAccum2"))
          .contains("value.ap(")
          .contains("NonEmptyList.semigroup()");
    }

    @Test
    @DisplayName("ValidationPath stages merge via zipWithAccum")
    void validationPathMergesViaZipWithAccum() throws IOException {
      assertThat(generatedSource("ValidationPathAccum2"))
          .contains("accumulated.zipWithAccum(")
          .contains("ValidationPath<NonEmptyList<X>,");
    }

    @Test
    @DisplayName("EitherOrBoth stages merge via the core type's zipWithAccum")
    void eitherOrBothMergesViaZipWithAccum() throws IOException {
      String source = generatedSource("EitherOrBothAccum2");
      assertThat(source)
          .contains("accumulated.zipWithAccum(")
          .contains("NonEmptyList.semigroup(),")
          .doesNotContain(".run()");
    }

    @Test
    @DisplayName("EitherOrBoth fields() labels the warning channel via mapLeft")
    void eitherOrBothFieldsLabelsViaMapLeft() throws IOException {
      assertThat(generatedSource("EitherOrBothFields2"))
          .contains("value.mapLeft(errors -> errors.map(err -> err.at(label)))");
    }

    @Test
    @DisplayName("ValidationPath fields() re-wraps the labelled value via Path.validatedNel")
    void validationPathFieldsRewraps() throws IOException {
      assertThat(generatedSource("ValidationPathFields2")).contains("Path.validatedNel(");
    }
  }

  @Nested
  @DisplayName("Diagnostics (what / why / fix)")
  class Diagnostics {

    private Compilation compileTrigger(String annotationArgs) {
      return javac()
          .withProcessors(new AccumulatorProcessor())
          .compile(
              JavaFileObjects.forSourceString(
                  "com.example.bad.package-info",
                  """
                  @GenerateAccumulators(%s)
                  package com.example.bad;

                  import org.higherkindedj.optics.annotations.GenerateAccumulators;
                  """
                      .formatted(annotationArgs)));
    }

    @Test
    @DisplayName("minArity below 1 is rejected with a what/why/fix message")
    void minArityTooLow() {
      Compilation bad = compileTrigger("minArity = 0, maxArity = 12");
      assertThat(bad).failed();
      assertThat(bad).hadErrorContaining("minArity was 0");
      assertThat(bad).hadErrorContaining("Fix: set minArity between 1 and 16");
    }

    @Test
    @DisplayName("maxArity above 16 is rejected with a what/why/fix message")
    void maxArityTooHigh() {
      Compilation bad = compileTrigger("minArity = 1, maxArity = 17");
      assertThat(bad).failed();
      assertThat(bad).hadErrorContaining("maxArity was 17");
      assertThat(bad).hadErrorContaining("nest a sub-record");
    }

    @Test
    @DisplayName("maxArity below minArity is rejected with a what/why/fix message")
    void maxBelowMin() {
      Compilation bad = compileTrigger("minArity = 5, maxArity = 3");
      assertThat(bad).failed();
      assertThat(bad).hadErrorContaining("maxArity (3) was less than minArity (5)");
      assertThat(bad).hadErrorContaining("Fix: set maxArity >= minArity");
    }
  }

  /**
   * The tuples a ladder past the For-comprehension range needs. hkj-core's own build writes them,
   * so these compile without hkj-core on the classpath, as that build does, and the compilation
   * fails for want of hkj-core: only what is generated is looked at.
   */
  @Nested
  @DisplayName("Tuples past the For-comprehension range")
  class TupleGap {

    private static final JavaFileObject WIDE =
        JavaFileObjects.forSourceString(
            "com.example.wide.package-info",
            """
            @GenerateAccumulators(minArity = 13, maxArity = 14)
            package com.example.wide;

            import org.higherkindedj.optics.annotations.GenerateAccumulators;
            """);

    @Test
    @DisplayName("are written where no generator has written them, as in hkj-core's own build")
    void writtenWhereNoneExists(@TempDir Path dir) throws IOException {
      Reprocessing.Run run = Reprocessing.withoutCore(dir, List.of(WIDE), List.of());

      assertThat(run.generated())
          .containsKeys(
              "org/higherkindedj/hkt/tuple/Tuple13.java",
              "org/higherkindedj/hkt/tuple/Tuple14.java");
    }

    @Test
    @DisplayName(
        "are not written again where a generator wrote them, as hkj-core's on the classpath")
    void notWrittenWhereGenerated() {
      Compilation compiled = javac().withProcessors(new AccumulatorProcessor()).compile(WIDE);

      assertThat(compiled).succeeded();
      assertThat(compiled.generatedSourceFile("org.higherkindedj.hkt.tuple.Tuple13")).isEmpty();
    }
  }
}
