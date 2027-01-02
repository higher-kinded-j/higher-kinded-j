// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.effect;

import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.CompilationSubject;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.GeneratorTestHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Structural validation tests for the {@link EffectAlgebraProcessor}.
 *
 * <p>Tests exercise code generation paths by compiling test fixtures and asserting on the structure
 * of generated output.
 */
@DisplayName("EffectAlgebra Processor Tests")
class EffectAlgebraProcessorTest {

  // ---------------------------------------------------------------------------
  // Test fixtures
  // ---------------------------------------------------------------------------

  /** Simple effect algebra with two operations. */
  private static JavaFileObject simpleEffectAlgebra() {
    return JavaFileObjects.forSourceString(
        "test.pkg.ConsoleOp",
        """
        package test.pkg;

        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface ConsoleOp<A> permits ConsoleOp.ReadLine, ConsoleOp.PrintLine {
            record ReadLine<A>() implements ConsoleOp<A> {}
            record PrintLine<A>(String message) implements ConsoleOp<A> {}
        }
        """);
  }

  /** A permit that is a final class, not a record - must be rejected. */
  private static JavaFileObject nonRecordPermitAlgebra() {
    return JavaFileObjects.forSourceString(
        "test.pkg.BadOp",
        """
        package test.pkg;

        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface BadOp<A> permits BadOp.NotARecord {
            final class NotARecord<A> implements BadOp<A> {}
        }
        """);
  }

  /** An algebra with an unrelated method - mapK detection must skip it by name. */
  private static JavaFileObject unrelatedMethodAlgebra() {
    return JavaFileObjects.forSourceString(
        "test.pkg.NamedOp",
        """
        package test.pkg;

        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface NamedOp<A> permits NamedOp.Fetch {
            default String describe() {
                return "NamedOp";
            }

            record Fetch<A>(String key) implements NamedOp<A> {}
        }
        """);
  }

  /** Effect algebra with mapK (continuation-passing style). */
  private static JavaFileObject mapKEffectAlgebra() {
    return JavaFileObjects.forSourceString(
        "test.pkg.CounterOp",
        """
        package test.pkg;

        import java.util.function.Function;
        import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

        @EffectAlgebra
        public sealed interface CounterOp<A> permits CounterOp.Increment, CounterOp.GetCount {
            <B> CounterOp<B> mapK(Function<? super A, ? extends B> f);

            record Increment<A>(Function<Void, A> k) implements CounterOp<A> {
                @Override
                public <B> CounterOp<B> mapK(Function<? super A, ? extends B> f) {
                    return new Increment<>(k.andThen(f));
                }
            }

            record GetCount<A>(Function<Integer, A> k) implements CounterOp<A> {
                @Override
                public <B> CounterOp<B> mapK(Function<? super A, ? extends B> f) {
                    return new GetCount<>(k.andThen(f));
                }
            }
        }
        """);
  }

  @Test
  @DisplayName("a non-record permit is rejected")
  void nonRecordPermitRejected() {
    Compilation compilation = compile(nonRecordPermitAlgebra());
    CompilationSubject.assertThat(compilation).failed();
    CompilationSubject.assertThat(compilation).hadErrorContaining("Permit must be a record type");
  }

  @Test
  @DisplayName("mapK detection skips unrelated methods by name")
  void mapKDetectionSkipsUnrelatedMethods() {
    Compilation compilation = compile(unrelatedMethodAlgebra());
    CompilationSubject.assertThat(compilation).succeeded();
  }

  private Compilation compile(JavaFileObject source) {
    return javac().withProcessors(new EffectAlgebraProcessor()).compile(source);
  }

  private String getGeneratedSource(Compilation compilation, String className) throws IOException {
    Optional<JavaFileObject> file = compilation.generatedSourceFile(className);
    assertThat(file).as("Generated file should exist: %s", className).isPresent();
    return file.get().getCharContent(true).toString();
  }

  // ===========================================================================
  // Kind Generation Tests
  // ===========================================================================

  @Nested
  @DisplayName("Kind Generation")
  class KindGenerationTests {

    @Test
    @DisplayName("Should generate Kind interface with Witness class")
    void generatesKindInterface() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      assertThat(compilation.errors()).isEmpty();

      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKind");

      assertThat(source).contains("public interface ConsoleOpKind<A>");
      assertThat(source).contains("extends Kind<ConsoleOpKind.Witness, A>");
      assertThat(source).contains("final class Witness");
      assertThat(source).contains("implements WitnessArity<TypeArity.Unary>");
      assertThat(source).contains("@Generated");
    }

    @Test
    @DisplayName("Witness constructor should throw UnsupportedOperationException")
    void witnessConstructorThrows() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKind");

      assertThat(source).contains("private Witness()");
      assertThat(source).contains("throw new UnsupportedOperationException");
    }
  }

  // ===========================================================================
  // KindHelper Generation Tests
  // ===========================================================================

  @Nested
  @DisplayName("KindHelper Generation")
  class KindHelperGenerationTests {

    @Test
    @DisplayName("Should generate KindHelper enum with singleton")
    void generatesKindHelperEnum() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKindHelper");

      assertThat(source).contains("public enum ConsoleOpKindHelper");
      assertThat(source).contains("CONSOLE_OP");
      assertThat(source).contains("@Generated");
    }

    @Test
    @DisplayName("Should generate Holder record")
    void generatesHolderRecord() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKindHelper");

      assertThat(source).contains("record ConsoleOpHolder<A>(ConsoleOp<A> value)");
      assertThat(source).contains("implements ConsoleOpKind<A>");
    }

    @Test
    @DisplayName("Should generate widen method with validation")
    void generatesWidenMethod() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKindHelper");

      assertThat(source).contains("public <A> Kind<ConsoleOpKind.Witness, A> widen(");
      assertThat(source).contains("ConsoleOp<A> value");
      assertThat(source).contains("Validation.kind().requireForWiden(value, ConsoleOp.class)");
      assertThat(source).contains("return new ConsoleOpHolder<>(value)");
    }

    @Test
    @DisplayName("Should generate narrow method with validation")
    void generatesNarrowMethod() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpKindHelper");

      assertThat(source).contains("public <A> ConsoleOp<A> narrow(");
      assertThat(source).contains("Kind<ConsoleOpKind.Witness, A> kind");
      assertThat(source).contains("Validation.kind().requireNonNull(kind, Operation.FROM_KIND)");
      assertThat(source).contains("return ((ConsoleOpHolder<A>) kind).value()");
      assertThat(source).contains("@SuppressWarnings(\"unchecked\")");
    }
  }

  // ===========================================================================
  // Functor Generation Tests
  // ===========================================================================

  @Nested
  @DisplayName("Functor Generation")
  class FunctorGenerationTests {

    @Test
    @DisplayName("Should generate Functor with derived switch for simple algebra")
    void generatesFunctorWithDerivedSwitch() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpFunctor");

      assertThat(source).contains("public final class ConsoleOpFunctor");
      assertThat(source).contains("implements Functor<ConsoleOpKind.Witness>");
      assertThat(source).contains("@Generated");
      assertThat(source).contains("private static final ConsoleOpFunctor INSTANCE");
      assertThat(source).contains("public static ConsoleOpFunctor instance()");
      assertThat(source).doesNotContain("op.mapK(f)");
      assertThat(source).doesNotContain("@SuppressWarnings(\"unchecked\")");
      assertThat(source).contains("case ConsoleOp.ReadLine<A> v -> new ConsoleOp.ReadLine<B>()");
      assertThat(source)
          .contains("case ConsoleOp.PrintLine<A> v -> new ConsoleOp.PrintLine<B>(v.message())");
    }

    @Test
    @DisplayName("Should compile the derived Functor without a lint warning")
    void derivedFunctorDrawsNoLintWarning() {
      // processing is left out: the generated classes carry jspecify's @NullMarked, which no
      // processor claims.
      Compilation compilation =
          javac()
              .withProcessors(new EffectAlgebraProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(simpleEffectAlgebra());

      CompilationSubject.assertThat(compilation).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("Should generate Functor with mapK delegation for continuation algebra")
    void generatesFunctorWithMapK() throws IOException {
      Compilation compilation = compile(mapKEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.CounterOpFunctor");

      assertThat(source).contains("public final class CounterOpFunctor");
      assertThat(source).contains("implements Functor<CounterOpKind.Witness>");
      // mapK delegation
      assertThat(source).contains("op.mapK(f)");
    }

    @Test
    @DisplayName("Functor map should validate arguments")
    void functorMapValidatesArgs() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpFunctor");

      assertThat(source).contains("Validation.function().require(f, \"f\", Operation.MAP)");
      assertThat(source).contains("Validation.kind().requireNonNull(fa, Operation.MAP)");
    }

    @Test
    @DisplayName("Functor map should narrow and re-widen")
    void functorMapNarrowsAndWidens() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpFunctor");

      assertThat(source).contains("ConsoleOpKindHelper.CONSOLE_OP.narrow(fa)");
    }
  }

  // ===========================================================================
  // Ops Generation Tests
  // ===========================================================================

  @Nested
  @DisplayName("Ops Generation")
  class OpsGenerationTests {

    @Test
    @DisplayName("Should generate Ops class with private constructor")
    void generatesOpsClass() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      assertThat(source).contains("public final class ConsoleOpOps");
      assertThat(source).contains("@Generated");
      assertThat(source).contains("private ConsoleOpOps()");
    }

    @Test
    @DisplayName("Should generate static factory methods for each permit")
    void generatesFactoryMethods() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      // ReadLine has no parameters
      assertThat(source).contains("public static <A> Free<ConsoleOpKind.Witness, A> readLine(");
      // PrintLine has String message
      assertThat(source).contains("public static <A> Free<ConsoleOpKind.Witness, A> printLine(");
      assertThat(source).contains("String message");
    }

    @Test
    @DisplayName("Factory methods should use Free.liftF")
    void factoryMethodsUseLiftF() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      assertThat(source)
          .contains("Free.liftF(ConsoleOpKindHelper.CONSOLE_OP.widen(op), functor())");
    }

    @Test
    @DisplayName("Should generate Bound inner class")
    void generatesBoundInnerClass() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      assertThat(source).contains("public static final class Bound<G");
      assertThat(source).contains("Inject<ConsoleOpKind.Witness, G> inject");
      assertThat(source).contains("Functor<G> functorG");
    }

    @Test
    @DisplayName("Bound methods should use Free.translate")
    void boundMethodsUseTranslate() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      assertThat(source).contains("Free.translate(standalone, this.inject::inject, this.functorG)");
    }

    @Test
    @DisplayName("Should generate boundTo factory method")
    void generatesBoundToMethod() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpOps");

      assertThat(source).contains("public static <G");
      assertThat(source).contains("Bound<G> boundTo(");
      assertThat(source).contains("return new Bound<>(inject, functorG)");
    }

    @Test
    @DisplayName("Should compile an operation with a raw component without a lint warning")
    void rawComponentDrawsNoLintWarning() throws IOException {
      Compilation compilation =
          javac()
              .withProcessors(new EffectAlgebraProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(
                  JavaFileObjects.forSourceString(
                      "test.pkg.LogOp",
                      """
                      package test.pkg;

                      import java.util.List;
                      import java.util.Optional;
                      import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                      @EffectAlgebra
                      public sealed interface LogOp<A> permits LogOp.Write {
                        @SuppressWarnings("rawtypes")
                        record Write<A>(List lines, Optional<List> tags) implements LogOp<A> {}
                      }
                      """));

      CompilationSubject.assertThat(compilation).succeededWithoutWarnings();
      assertThat(getGeneratedSource(compilation, "test.pkg.LogOpOps"))
          .contains("@SuppressWarnings(\"rawtypes\")\npublic final class LogOpOps");
    }

    @ParameterizedTest(name = "a component named {0}")
    @ValueSource(strings = {"op", "standalone", "inject", "functorG"})
    @DisplayName("Should compile where a component has the name of a variable in the Ops class")
    void componentNamedAsAGeneratedVariable(String component) {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.CalcOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface CalcOp<A> permits CalcOp.Apply {
                      record Apply<A>(String %s, Function<Integer, A> k) implements CalcOp<A> {}
                  }
                  """
                      .formatted(component)));

      CompilationSubject.assertThat(compilation).succeeded();
    }
  }

  // ===========================================================================
  // Interpreter Generation Tests
  // ===========================================================================

  @Nested
  @DisplayName("Interpreter Generation")
  class InterpreterGenerationTests {

    @Test
    @DisplayName("Should generate abstract interpreter class")
    void generatesAbstractInterpreter() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpInterpreter");

      assertThat(source).contains("public abstract class ConsoleOpInterpreter<M");
      assertThat(source).contains("implements Natural<ConsoleOpKind.Witness, M>");
      assertThat(source).contains("@Generated");
    }

    @Test
    @DisplayName("Should generate abstract handle methods per permit")
    void generatesAbstractHandleMethods() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpInterpreter");

      assertThat(source).contains("protected abstract <A> Kind<M, A> handleReadLine(");
      assertThat(source).contains("ConsoleOp.ReadLine<A> op");
      assertThat(source).contains("protected abstract <A> Kind<M, A> handlePrintLine(");
      assertThat(source).contains("ConsoleOp.PrintLine<A> op");
    }

    @Test
    @DisplayName("Should name an operation declared beside the algebra by its own name")
    void namesATopLevelPermitByItsOwnName() throws IOException {
      Compilation compilation =
          javac()
              .withProcessors(new EffectAlgebraProcessor())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(
                  JavaFileObjects.forSourceString(
                      "test.pkg.LogOp",
                      """
                      package test.pkg;

                      import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                      @EffectAlgebra
                      public sealed interface LogOp<A> permits Log {}
                      """),
                  JavaFileObjects.forSourceString(
                      "test.pkg.Log",
                      """
                      package test.pkg;

                      public record Log<A>(String message) implements LogOp<A> {}
                      """));

      CompilationSubject.assertThat(compilation).succeededWithoutWarnings();
      assertThat(getGeneratedSource(compilation, "test.pkg.LogOpInterpreter"))
          .contains("handleLog(Log<A> op)")
          .contains("case Log<A> p -> handleLog(p);");
      assertThat(getGeneratedSource(compilation, "test.pkg.LogOpOps"))
          .contains("new Log<>(message)");
    }

    @Test
    @DisplayName("Should generate apply() with switch dispatch")
    void generatesApplyWithSwitch() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpInterpreter");

      assertThat(source).contains("public <A> Kind<M, A> apply(");
      assertThat(source).contains("ConsoleOpKindHelper.CONSOLE_OP.narrow(fa)");
      assertThat(source).contains("switch (op)");
      assertThat(source).contains("handleReadLine(p)");
      assertThat(source).contains("handlePrintLine(p)");
    }

    @Test
    @DisplayName("apply() should validate input")
    void applyValidatesInput() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpInterpreter");

      assertThat(source).contains("Validation.kind().requireNonNull(fa, Operation.FROM_KIND)");
    }

    @Test
    @DisplayName("Should declare a protected constructor for subclasses")
    void declaresAProtectedConstructor() throws IOException {
      Compilation compilation = compile(simpleEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.ConsoleOpInterpreter");

      assertThat(source).contains("protected ConsoleOpInterpreter()");
    }

    @Test
    @DisplayName("Should draw no missing-explicit-ctor warning in a module that exports it")
    void noMissingConstructorWarningInAnExportingModule(@TempDir Path dir) throws IOException {
      // A public class that declares no constructor exposes the default one, which
      // -Xlint:missing-explicit-ctor reports in a named module exporting its package.
      List<Diagnostic<? extends JavaFileObject>> diagnostics =
          GeneratorTestHelper.compileModules(
              dir,
              List.of(new EffectAlgebraProcessor()),
              Map.of("effects", List.of(simpleEffectAlgebra())),
              Map.of("effects", List.of("test.pkg")),
              List.of("-Xlint:missing-explicit-ctor", "-Werror"));

      assertThat(
              diagnostics.stream()
                  .filter(diagnostic -> diagnostic.getKind() != Diagnostic.Kind.NOTE)
                  .map(diagnostic -> diagnostic.getMessage(null)))
          .isEmpty();
      assertThat(dir.resolve("out/effects/test/pkg/ConsoleOpInterpreter.class")).exists();
    }
  }

  // ===========================================================================
  // Validation Tests
  // ===========================================================================

  @Nested
  @DisplayName("Validation")
  class ValidationTests {

    @Test
    @DisplayName("Non-sealed interface should produce error")
    void nonSealedInterfaceShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public interface BadOp<A> {}
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("@EffectAlgebra can only annotate sealed interfaces");
    }

    @Test
    @DisplayName("Missing type parameter should produce error")
    void missingTypeParamShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BadOp permits BadOp.Foo {
                  record Foo() implements BadOp {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("exactly one type parameter");
    }

    @Test
    @DisplayName("Two type parameters should produce error")
    void twoTypeParamsShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BadOp<E, A> permits BadOp.Foo {
                  record Foo<E, A>() implements BadOp<E, A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("exactly one type parameter");
    }

    @Test
    @DisplayName("Non-record permit should produce error")
    void nonRecordPermitShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BadOp<A> permits BadOp.Foo {
                  final class Foo<A> implements BadOp<A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("Permit must be a record type");
    }

    @Test
    @DisplayName("Annotation on class should produce error")
    void annotationOnClassShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public class BadOp<A> {}
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("@EffectAlgebra can only annotate sealed interfaces");
    }

    @Test
    @DisplayName("All 5 files should be generated for valid algebra")
    void allFilesGenerated() {
      Compilation compilation = compile(simpleEffectAlgebra());
      assertThat(compilation.errors()).isEmpty();

      assertThat(compilation.generatedSourceFile("test.pkg.ConsoleOpKind")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.ConsoleOpKindHelper")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.ConsoleOpFunctor")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.ConsoleOpOps")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.ConsoleOpInterpreter")).isPresent();
    }

    @Test
    @DisplayName("Permit with extra type parameters should produce error")
    void extraTypeParamOnPermitShouldError() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.BadOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BadOp<A> permits BadOp.Foo {
                  record Foo<A, B>() implements BadOp<A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isNotEmpty();
      assertThat(compilation.errors().get(0).getMessage(null))
          .contains("has extra type parameters beyond <A>");
    }

    @Test
    @DisplayName("Custom targetPackage should be used for generated files")
    void customTargetPackage() {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.MyOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra(targetPackage = "test.gen")
              public sealed interface MyOp<A> permits MyOp.DoIt {
                  record DoIt<A>() implements MyOp<A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isEmpty();

      // Files should be in the custom target package
      assertThat(compilation.generatedSourceFile("test.gen.MyOpKind")).isPresent();
      assertThat(compilation.generatedSourceFile("test.gen.MyOpKindHelper")).isPresent();
      assertThat(compilation.generatedSourceFile("test.gen.MyOpFunctor")).isPresent();
      assertThat(compilation.generatedSourceFile("test.gen.MyOpOps")).isPresent();
      assertThat(compilation.generatedSourceFile("test.gen.MyOpInterpreter")).isPresent();
    }

    @Test
    @DisplayName("Algebra with consecutive uppercase produces correct singleton name")
    void consecutiveUppercaseInName() throws IOException {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.IOOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface IOOp<A> permits IOOp.Run {
                  record Run<A>() implements IOOp<A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isEmpty();

      String helperSource = getGeneratedSource(compilation, "test.pkg.IOOpKindHelper");
      // IOOp -> IOOP (consecutive uppercase chars don't get underscore between them)
      assertThat(helperSource).contains("IOOP;");
    }
  }

  // ===========================================================================
  // mapK-based Algebra Tests
  // ===========================================================================

  @Nested
  @DisplayName("Continuation-Passing Algebra")
  class MapKAlgebraTests {

    @Test
    @DisplayName("All 5 files generated for mapK algebra")
    void allFilesGenerated() {
      Compilation compilation = compile(mapKEffectAlgebra());
      assertThat(compilation.errors()).isEmpty();

      assertThat(compilation.generatedSourceFile("test.pkg.CounterOpKind")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.CounterOpKindHelper")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.CounterOpFunctor")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.CounterOpOps")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.CounterOpInterpreter")).isPresent();
    }

    @Test
    @DisplayName("Ops should have methods for each permit with correct params")
    void opsMethodsHaveCorrectParams() throws IOException {
      Compilation compilation = compile(mapKEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.CounterOpOps");

      // Increment has Function<Void, A> k parameter
      assertThat(source).contains("increment(");
      // GetCount has Function<Integer, A> k parameter
      assertThat(source).contains("getCount(");
    }

    @Test
    @DisplayName("Interpreter should have handle methods for each permit")
    void interpreterHasHandleMethods() throws IOException {
      Compilation compilation = compile(mapKEffectAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.CounterOpInterpreter");

      assertThat(source).contains("handleIncrement(");
      assertThat(source).contains("handleGetCount(");
    }
  }

  // ===========================================================================
  // Additional Coverage Tests
  // ===========================================================================

  @Nested
  @DisplayName("Additional Coverage")
  class AdditionalCoverage {

    @Test
    @DisplayName("Algebra without mapK method should generate functor with derived switch")
    void algebraWithoutMapKShouldGenerateDerivedSwitch() throws IOException {
      // The simple algebra (ConsoleOp) does not declare mapK
      // This covers the hasMapKMethod false-path
      Compilation compilation = compile(simpleEffectAlgebra());
      assertThat(compilation.errors()).isEmpty();

      String functorSource = getGeneratedSource(compilation, "test.pkg.ConsoleOpFunctor");
      assertThat(functorSource).contains("switch (op)");
      assertThat(functorSource).doesNotContain("@SuppressWarnings(\"unchecked\")");
    }

    @Test
    @DisplayName("Algebra with mapK should delegate to mapK in functor")
    void algebraWithMapKShouldDelegateInFunctor() throws IOException {
      // The mapK algebra (CounterOp) declares mapK
      // This covers the hasMapKMethod true-path (line 749)
      Compilation compilation = compile(mapKEffectAlgebra());
      assertThat(compilation.errors()).isEmpty();

      String functorSource = getGeneratedSource(compilation, "test.pkg.CounterOpFunctor");
      assertThat(functorSource).contains("mapK");
    }

    @Test
    @DisplayName("Sealed interface with only one permit should generate correctly")
    void singlePermitShouldGenerateCorrectly() throws IOException {
      var source =
          JavaFileObjects.forSourceString(
              "test.pkg.SingleOp",
              """
              package test.pkg;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface SingleOp<A> permits SingleOp.DoWork {
                  record DoWork<A>(String task, A result) implements SingleOp<A> {}
              }
              """);

      Compilation compilation = compile(source);
      assertThat(compilation.errors()).isEmpty();

      // All 5 files should be generated even for single-permit algebras
      assertThat(compilation.generatedSourceFile("test.pkg.SingleOpKind")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.SingleOpOps")).isPresent();
      assertThat(compilation.generatedSourceFile("test.pkg.SingleOpInterpreter")).isPresent();
    }
  }

  // ===========================================================================
  // Type-parameter naming
  // ===========================================================================

  @Nested
  @DisplayName("Type parameter naming")
  class TypeParameterNaming {

    /** An algebra whose parameter is named something other than A, used at several depths. */
    private JavaFileObject renamedAlgebra() {
      return JavaFileObjects.forSourceString(
          "test.pkg.RenamedOp",
          """
          package test.pkg;

          import java.util.List;
          import java.util.Map;
          import java.util.function.Function;
          import org.higherkindedj.hkt.Unit;
          import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

          @EffectAlgebra
          public sealed interface RenamedOp<T> permits RenamedOp.Only, RenamedOp.Deep {
              <B> RenamedOp<B> mapK(Function<? super T, ? extends B> f);

              record Only<T>(String text, Function<Unit, T> k) implements RenamedOp<T> {
                  @Override public <B> RenamedOp<B> mapK(Function<? super T, ? extends B> f) {
                      return new Only<>(text, k.andThen(f));
                  }
              }

              record Deep<T>(
                  List<Map<String, T>> nested,
                  T[] array,
                  Function<? super T, ? extends T> fn,
                  Function<Unit, T> k) implements RenamedOp<T> {
                  @Override public <B> RenamedOp<B> mapK(Function<? super T, ? extends B> f) {
                      throw new UnsupportedOperationException();
                  }
              }
          }
          """);
    }

    @Test
    @DisplayName("An algebra whose parameter is not named A still generates compiling code")
    void renamedParameterGenerates() {
      // A generated method declares its own <A>; copying a component type verbatim would leave
      // the algebra's own name with no declaration in scope.
      Compilation compilation = compile(renamedAlgebra());

      CompilationSubject.assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("The smart constructor spells components in terms of the generated A")
    void opsUsesGeneratedResultType() throws IOException {
      Compilation compilation = compile(renamedAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.RenamedOpOps");

      assertThat(source).contains("Function<Unit, A> k");
      assertThat(source).doesNotContain(" T ");
      assertThat(source).doesNotContain("<T>");
      assertThat(source).doesNotContain(", T>");
    }

    @Test
    @DisplayName("Substitution reaches nested arguments, arrays and wildcards")
    void substitutionReachesEveryPosition() throws IOException {
      Compilation compilation = compile(renamedAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.RenamedOpOps");

      assertThat(source).contains("List<Map<String, A>> nested");
      assertThat(source).contains("A[] array");
      assertThat(source).contains("Function<? super A, ? extends A> fn");
    }

    @Test
    @DisplayName("Bound spells them the same way")
    void boundUsesGeneratedResultType() throws IOException {
      Compilation compilation = compile(renamedAlgebra());
      String source = getGeneratedSource(compilation, "test.pkg.RenamedOpOps");

      // Bound is nested in Ops; both call sites copy component types.
      assertThat(source).contains("public <A> Free<G, A> only(String text, Function<Unit, A> k)");
    }

    @Test
    @DisplayName("A permit that drops the algebra's parameter is named at the record")
    void permitWithoutParameterIsRejected() {
      // Generated code writes Permit<A> throughout, so a permit without the parameter would
      // only fail once the generated source is compiled.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.ZeroOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface ZeroOp<A> permits ZeroOp.NoParam {
                      <B> ZeroOp<B> mapK(Function<? super A, ? extends B> f);

                      record NoParam(String only) implements ZeroOp<Unit> {
                          @Override public <B> ZeroOp<B> mapK(
                                  Function<? super Unit, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("must declare the algebra's result type parameter");
    }

    @Test
    @DisplayName("A permit that pins the algebra's result is named at the record")
    void permitWithFixedResultIsRejected() {
      // Declaring a parameter satisfies the arity check, but pinning the algebra to String
      // makes the generated "FixedOp<A> op = new Fixed<>(...)" unassignable.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.FixedOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface FixedOp<T> permits FixedOp.Fixed {
                      <B> FixedOp<B> mapK(Function<? super T, ? extends B> f);

                      record Fixed<T>(String text) implements FixedOp<String> {
                          @Override public <B> FixedOp<B> mapK(
                                  Function<? super String, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("must pass its own type parameter to FixedOp");
      // The diagnostic replaces the generated-source errors rather than adding to them.
      assertThat(
              compilation.errors().stream().map(d -> String.valueOf(d.getMessage(null))).toList())
          .noneMatch(m -> m.contains("cannot infer type arguments"));
    }

    @Test
    @DisplayName("A permit may implement other interfaces alongside the algebra")
    void permitWithExtraInterfaceIsAccepted() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.ExtraOp",
                  """
                  package test.pkg;

                  import java.io.Serializable;
                  import java.util.function.Function;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface ExtraOp<T> permits ExtraOp.Only {
                      <B> ExtraOp<B> mapK(Function<? super T, ? extends B> f);

                      record Only<T>(String text, Function<Unit, T> k)
                              implements Serializable, ExtraOp<T> {
                          @Override public <B> ExtraOp<B> mapK(
                                  Function<? super T, ? extends B> f) {
                              return new Only<>(text, k.andThen(f));
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("A permit implementing the algebra raw is named at the record")
    void permitImplementingRawAlgebraIsRejected() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.RawImplOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface RawImplOp<T> permits RawImplOp.Only {
                      <B> RawImplOp<B> mapK(Function<? super T, ? extends B> f);

                      @SuppressWarnings({"rawtypes", "unchecked"})
                      record Only<T>(String text) implements RawImplOp {
                          @Override public <B> RawImplOp<B> mapK(Function f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("must pass its own type parameter to RawImplOp");
    }

    @Test
    @DisplayName("A permit that is a class rather than a record is rejected")
    void classPermitIsRejected() {
      Compilation c =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.ClassPermitOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface ClassPermitOp<T> permits ClassPermitOp.NotARecord {
                      <B> ClassPermitOp<B> mapK(Function<? super T, ? extends B> f);

                      final class NotARecord<T> implements ClassPermitOp<T> {
                          @Override public <B> ClassPermitOp<B> mapK(
                                  Function<? super T, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));
      CompilationSubject.assertThat(c).failed();
      CompilationSubject.assertThat(c).hadErrorContaining("Permit must be a record type");
    }

    @Test
    @DisplayName("A sealed interface with no permitted subtypes is rejected")
    void noPermitsIsRejected() {
      Compilation c =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.EmptyOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface EmptyOp<T> {
                      <B> EmptyOp<B> mapK(Function<? super T, ? extends B> f);
                  }
                  """));
      CompilationSubject.assertThat(c).failed();
      CompilationSubject.assertThat(c)
          .hadErrorContaining("Sealed interface has no permitted subtypes");
    }

    @Test
    @DisplayName("A bounded algebra result parameter is named at the algebra")
    void boundedAlgebraParameterIsRejected() {
      // Kind<Witness, A> and Functor<Witness> range over every type, so a bound has nowhere to
      // live; generating anyway produced eleven errors across the generated sources.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.AllBoundedOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface AllBoundedOp<T extends Number>
                          permits AllBoundedOp.Only {
                      <B extends Number> AllBoundedOp<B> mapK(
                              Function<? super T, ? extends B> f);

                      record Only<T extends Number>(Function<Integer, T> k)
                              implements AllBoundedOp<T> {
                          @Override public <B extends Number> AllBoundedOp<B> mapK(
                                  Function<? super T, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("result type parameter must be unbounded");
    }

    @Test
    @DisplayName("An algebra parameter with several bounds is rejected too")
    void multiBoundedAlgebraParameterIsRejected() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.MultiBoundOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface MultiBoundOp<T extends Number & Comparable<T>>
                          permits MultiBoundOp.Only {
                      <B extends Number & Comparable<B>> MultiBoundOp<B> mapK(
                              Function<? super T, ? extends B> f);

                      record Only<T extends Number & Comparable<T>>(Function<Integer, T> k)
                              implements MultiBoundOp<T> {
                          @Override
                          public <B extends Number & Comparable<B>> MultiBoundOp<B> mapK(
                                  Function<? super T, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("result type parameter must be unbounded");
    }

    @Test
    @DisplayName("A bounded permit parameter is named at the record")
    void boundedPermitParameterIsRejected() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.BoundedOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface BoundedOp<T> permits BoundedOp.Only {
                      <B> BoundedOp<B> mapK(Function<? super T, ? extends B> f);

                      record Only<T extends Number>(Function<Integer, T> k)
                              implements BoundedOp<T> {
                          @Override public <B> BoundedOp<B> mapK(
                                  Function<? super T, ? extends B> f) {
                              throw new UnsupportedOperationException();
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).failed();
      CompilationSubject.assertThat(compilation)
          .hadErrorContaining("must declare its result type parameter unbounded");
    }

    @Test
    @DisplayName("An algebra already named A is unaffected")
    void conventionalNamingUnchanged() throws IOException {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "test.pkg.PlainOp",
                  """
                  package test.pkg;

                  import java.util.function.Function;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

                  @EffectAlgebra
                  public sealed interface PlainOp<A> permits PlainOp.Only {
                      <B> PlainOp<B> mapK(Function<? super A, ? extends B> f);

                      record Only<A>(String text, Function<Unit, A> k) implements PlainOp<A> {
                          @Override public <B> PlainOp<B> mapK(Function<? super A, ? extends B> f) {
                              return new Only<>(text, k.andThen(f));
                          }
                      }
                  }
                  """));

      CompilationSubject.assertThat(compilation).succeeded();
      assertThat(getGeneratedSource(compilation, "test.pkg.PlainOpOps"))
          .contains("Function<Unit, A> k");
    }
  }

  @Nested
  @DisplayName("A component typed as an inner class of a generic class")
  class InnerClassOfAGenericClass {

    private static final JavaFileObject OUTER =
        JavaFileObjects.forSourceString(
            "test.pkg.Outer",
            """
            package test.pkg;

            public class Outer<T> {
              public class Inner {}

              public class Deeper<U> {}
            }
            """);

    private static final JavaFileObject KEY_OP =
        JavaFileObjects.forSourceString(
            "test.pkg.KeyOp",
            """
            package test.pkg;

            import java.util.function.Function;
            import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

            @EffectAlgebra
            public sealed interface KeyOp<A> permits KeyOp.Get, KeyOp.Dig {
              <B> KeyOp<B> mapK(Function<? super A, ? extends B> f);

              record Get<A>(Outer<String>.Inner key, Function<String, A> k) implements KeyOp<A> {
                @Override
                public <B> KeyOp<B> mapK(Function<? super A, ? extends B> f) {
                  return new Get<>(key, k.andThen(f));
                }
              }

              record Dig<A>(Outer<String>.Deeper<Integer> key, Function<String, A> k)
                  implements KeyOp<A> {
                @Override
                public <B> KeyOp<B> mapK(Function<? super A, ? extends B> f) {
                  return new Dig<>(key, k.andThen(f));
                }
              }
            }
            """);

    @Test
    @DisplayName("keeps the enclosing class's type arguments in the generated operations")
    void keepsTheEnclosingTypeArguments() throws IOException {
      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(OUTER, KEY_OP);

      assertThat(compilation.errors()).isEmpty();
      assertThat(getGeneratedSource(compilation, "test.pkg.KeyOpOps"))
          .contains("Outer<String>.Inner key")
          .contains("Outer<String>.Deeper<Integer> key");
    }
  }
}
