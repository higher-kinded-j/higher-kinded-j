// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.effect;

import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.CompilationSubject;
import com.google.testing.compile.JavaFileObjects;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.RuntimeCompilationHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Runtime and compile-time tests for the {@code Functor} that {@link EffectAlgebraProcessor}
 * derives for an algebra that does not declare {@code mapK}.
 */
@DisplayName("Derived EffectAlgebra Functor Tests")
class DerivedEffectFunctorTest {

  private static final JavaFileObject STORE_OP =
      JavaFileObjects.forSourceString(
          "test.pkg.StoreOp",
          """
          package test.pkg;

          import java.util.function.Function;
          import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

          @EffectAlgebra
          public sealed interface StoreOp<A> permits StoreOp.Load {
              record Load<R>(String id, Function<String, R> k) implements StoreOp<R> {}
          }
          """);

  private static final JavaFileObject STORE_RUNNER =
      JavaFileObjects.forSourceString(
          "test.pkg.StoreRunner",
          """
          package test.pkg;

          import java.util.function.Function;
          import org.higherkindedj.hkt.Kind;
          import org.higherkindedj.hkt.free.Free;
          import org.higherkindedj.hkt.id.Id;
          import org.higherkindedj.hkt.id.IdKind;
          import org.higherkindedj.hkt.id.IdKindHelper;
          import org.higherkindedj.hkt.id.IdMonad;

          public final class StoreRunner {
              private StoreRunner() {}

              public static String run() {
                  Free<StoreOpKind.Witness, String> program =
                      StoreOpOps.load("a", Function.identity());
                  StoreOpInterpreter<IdKind.Witness> interpreter =
                      new StoreOpInterpreter<>() {
                          @Override
                          protected <A> Kind<IdKind.Witness, A> handleLoad(StoreOp.Load<A> op) {
                              return Id.of(op.k().apply("value"));
                          }
                      };
                  return IdKindHelper.ID.unwrap(program.foldMap(interpreter, IdMonad.instance()));
              }
          }
          """);

  @Test
  @DisplayName("maps a continuation operation whose result type parameter is renamed")
  void mapsContinuationWithRenamedTypeParameter() throws Exception {
    var result =
        RuntimeCompilationHelper.compileWith(new EffectAlgebraProcessor(), STORE_OP, STORE_RUNNER);

    assertThat(result.invokeStatic("test.pkg.StoreRunner", "run")).isEqualTo("value");
  }

  @Nested
  @DisplayName("Mapping Shapes")
  class MappingShapes {

    @Test
    @DisplayName("maps a bare result type component with f.apply")
    void mapsBareTypeVariableComponent() throws Exception {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.PureOp",
              """
              package test.pkg;

              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface PureOp<A> permits PureOp.Emit {
                  record Emit<R>(R value) implements PureOp<R> {}
              }
              """);
      JavaFileObject runner =
          JavaFileObjects.forSourceString(
              "test.pkg.PureRunner",
              """
              package test.pkg;

              import org.higherkindedj.hkt.Kind;

              public final class PureRunner {
                  private PureRunner() {}

                  public static int run() {
                      Kind<PureOpKind.Witness, String> initial =
                          PureOpKindHelper.PURE_OP.widen(new PureOp.Emit<>("hello"));
                      Kind<PureOpKind.Witness, Integer> mapped =
                          PureOpFunctor.instance().map(String::length, initial);
                      PureOp.Emit<Integer> emit =
                          (PureOp.Emit<Integer>) PureOpKindHelper.PURE_OP.narrow(mapped);
                      return emit.value();
                  }
              }
              """);

      var result =
          RuntimeCompilationHelper.compileWith(new EffectAlgebraProcessor(), algebra, runner);

      assertThat(result.invokeStatic("test.pkg.PureRunner", "run")).isEqualTo(5);
    }

    @Test
    @DisplayName("composes every continuation when an operation has several")
    void composesMultipleContinuations() throws Exception {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.BranchOp",
              """
              package test.pkg;

              import java.util.function.Function;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BranchOp<A> permits BranchOp.Try {
                  record Try<A>(
                      String name,
                      Function<String, A> onOk,
                      Function<Integer, A> onErr,
                      A fallback) implements BranchOp<A> {}
              }
              """);
      JavaFileObject runner =
          JavaFileObjects.forSourceString(
              "test.pkg.BranchRunner",
              """
              package test.pkg;

              import org.higherkindedj.hkt.Kind;

              public final class BranchRunner {
                  private BranchRunner() {}

                  public static String run() {
                      BranchOp<Integer> op =
                          new BranchOp.Try<>("op", String::length, code -> code * 2, 7);
                      Kind<BranchOpKind.Witness, String> mapped =
                          BranchOpFunctor.instance()
                              .map(n -> "n=" + n, BranchOpKindHelper.BRANCH_OP.widen(op));
                      BranchOp.Try<String> result =
                          (BranchOp.Try<String>) BranchOpKindHelper.BRANCH_OP.narrow(mapped);
                      return result.name()
                          + ":" + result.onOk().apply("abcd")
                          + ":" + result.onErr().apply(3)
                          + ":" + result.fallback();
                  }
              }
              """);

      var result =
          RuntimeCompilationHelper.compileWith(new EffectAlgebraProcessor(), algebra, runner);

      assertThat(result.invokeStatic("test.pkg.BranchRunner", "run")).isEqualTo("op:n=4:n=6:n=7");
    }

    @Test
    @DisplayName("copies operations that do not reference the result type unchanged")
    void copiesUnchangedOperations() throws Exception {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.StopOp",
              """
              package test.pkg;

              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface StopOp<A> permits StopOp.Halt {
                  record Halt<A>(int code, String reason) implements StopOp<A> {}
              }
              """);
      JavaFileObject runner =
          JavaFileObjects.forSourceString(
              "test.pkg.StopRunner",
              """
              package test.pkg;

              import org.higherkindedj.hkt.Kind;

              public final class StopRunner {
                  private StopRunner() {}

                  public static String run() {
                      Kind<StopOpKind.Witness, Integer> initial =
                          StopOpKindHelper.STOP_OP.widen(new StopOp.Halt<>(42, "done"));
                      Kind<StopOpKind.Witness, String> mapped =
                          StopOpFunctor.instance().map(Object::toString, initial);
                      StopOp.Halt<String> halt =
                          (StopOp.Halt<String>) StopOpKindHelper.STOP_OP.narrow(mapped);
                      return halt.code() + ":" + halt.reason();
                  }
              }
              """);

      var result =
          RuntimeCompilationHelper.compileWith(new EffectAlgebraProcessor(), algebra, runner);

      assertThat(result.invokeStatic("test.pkg.StopRunner", "run")).isEqualTo("42:done");
    }

    @Test
    @DisplayName("copies a raw Function component unchanged without unchecked suppression")
    void copiesRawFunctionComponentUnchanged() throws Exception {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.RawFnOp",
              """
              package test.pkg;

              import java.util.function.Function;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              @SuppressWarnings("rawtypes")
              public sealed interface RawFnOp<A> permits RawFnOp.Hold {
                  record Hold<A>(Function callback) implements RawFnOp<A> {}
              }
              """);
      JavaFileObject runner =
          JavaFileObjects.forSourceString(
              "test.pkg.RawFnRunner",
              """
              package test.pkg;

              import java.util.function.Function;
              import org.higherkindedj.hkt.Kind;

              @SuppressWarnings({"rawtypes", "unchecked"})
              public final class RawFnRunner {
                  private RawFnRunner() {}

                  public static Object run() {
                      Function fn = x -> x + "!";
                      Kind<RawFnOpKind.Witness, Integer> initial =
                          RawFnOpKindHelper.RAW_FN_OP.widen(new RawFnOp.Hold<>(fn));
                      Kind<RawFnOpKind.Witness, String> mapped =
                          RawFnOpFunctor.instance().map(Object::toString, initial);
                      RawFnOp.Hold<String> hold =
                          (RawFnOp.Hold<String>) RawFnOpKindHelper.RAW_FN_OP.narrow(mapped);
                      return hold.callback().apply("ok");
                  }
              }
              """);

      var result =
          RuntimeCompilationHelper.compileWith(new EffectAlgebraProcessor(), algebra, runner);

      assertThat(result.invokeStatic("test.pkg.RawFnRunner", "run")).isEqualTo("ok!");
    }
  }

  @Nested
  @DisplayName("Refusals")
  class Refusals {

    @ParameterizedTest(name = "refuses component type {0}")
    @ValueSource(
        strings = {
          "java.util.List<A>",
          "java.util.Optional<A>",
          "java.util.function.Function<A, String>",
          "java.util.function.Function<A, A>",
          "java.util.function.Function<String, java.util.List<A>>",
          "java.util.function.Function<String, ? extends A>",
          "A[]"
        })
    @DisplayName("refuses unsupported component types with a diagnostic on the operation")
    void refusesUnsupportedComponentTypes(String componentType) {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.BatchOp",
              """
              package test.pkg;

              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BatchOp<A> permits BatchOp.Each {
                  record Each<A>(%s held) implements BatchOp<A> {}
              }
              """
                  .formatted(componentType));

      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(algebra);

      CompilationSubject.assertThat(compilation).failed();
      assertThat(compilation.errors()).hasSize(1);
      assertThat(compilation.errors().getFirst().getMessage(null))
          .contains("the Functor of 'BatchOp' cannot map operation 'Each'")
          .contains("component 'held'")
          .contains("mapK");
      assertThat(compilation.errors().getFirst().getLineNumber()).isEqualTo(7);
    }

    @Test
    @DisplayName("refuses an inner class whose enclosing type references the result parameter")
    void refusesEnclosingTypeReferencingResultParameter() {
      JavaFileObject outer =
          JavaFileObjects.forSourceString(
              "test.pkg.Outer",
              """
              package test.pkg;

              public class Outer<T> {
                  public class Inner {}
              }
              """);
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.OuterOp",
              """
              package test.pkg;

              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface OuterOp<A> permits OuterOp.Wrap {
                  record Wrap<A>(Outer<A>.Inner inner) implements OuterOp<A> {}
              }
              """);

      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(outer, algebra);

      CompilationSubject.assertThat(compilation).failed();
      assertThat(compilation.errors()).hasSize(1);
      assertThat(compilation.errors().getFirst().getMessage(null))
          .contains("the Functor of 'OuterOp' cannot map operation 'Wrap'")
          .contains("component 'inner'")
          .contains("mapK");
    }

    @Test
    @DisplayName("refuses a custom Function subtype whose return type andThen cannot preserve")
    void refusesCustomFunctionSubtype() {
      JavaFileObject customFn =
          JavaFileObjects.forSourceString(
              "test.pkg.NamedFn",
              """
              package test.pkg;

              import java.util.function.Function;

              @FunctionalInterface
              public interface NamedFn<X, Y> extends Function<X, Y> {}
              """);
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.CustomFnOp",
              """
              package test.pkg;

              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface CustomFnOp<A> permits CustomFnOp.Call {
                  record Call<A>(NamedFn<String, A> k) implements CustomFnOp<A> {}
              }
              """);

      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(customFn, algebra);

      CompilationSubject.assertThat(compilation).failed();
      assertThat(compilation.errors()).hasSize(1);
      assertThat(compilation.errors().getFirst().getMessage(null))
          .contains("the Functor of 'CustomFnOp' cannot map operation 'Call'")
          .contains("component 'k'")
          .contains("mapK");
    }

    @Test
    @DisplayName("reports every invalid component and generates no files for the algebra")
    void reportsAllInvalidComponentsAndGeneratesNothing() {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.MultiBadOp",
              """
              package test.pkg;

              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface MultiBadOp<A> permits MultiBadOp.First, MultiBadOp.Second {
                  record First<A>(List<A> items, Optional<A> maybe) implements MultiBadOp<A> {}
                  record Second<A>(A[] values) implements MultiBadOp<A> {}
              }
              """);

      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(algebra);

      CompilationSubject.assertThat(compilation).failed();
      assertThat(compilation.errors()).hasSize(3);
      assertThat(compilation.errors())
          .extracting(d -> d.getLineNumber())
          .containsExactly(9L, 9L, 10L);
    }
  }

  @Nested
  @DisplayName("Explicit mapK and Suppressions")
  class ExplicitMapKAndSuppressions {

    @Test
    @DisplayName("keeps delegating to explicit mapK even when a component is List<A>")
    void keepsExplicitMapKWithUnmappableComponent() throws Exception {
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.BatchMapKOp",
              """
              package test.pkg;

              import java.util.List;
              import java.util.function.Function;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface BatchMapKOp<A> permits BatchMapKOp.Each {
                  <B> BatchMapKOp<B> mapK(Function<? super A, ? extends B> f);

                  record Each<A>(List<A> items) implements BatchMapKOp<A> {
                      @Override
                      public <B> BatchMapKOp<B> mapK(Function<? super A, ? extends B> f) {
                          return new Each<>(items.stream().<B>map(f).toList());
                      }
                  }
              }
              """);

      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(algebra);

      CompilationSubject.assertThat(compilation).succeeded();
      String functor =
          compilation
              .generatedSourceFile("test.pkg.BatchMapKOpFunctor")
              .orElseThrow()
              .getCharContent(true)
              .toString();
      assertThat(functor).contains("op.mapK(f)");
      assertThat(functor).doesNotContain("switch (op)");
    }

    @Test
    @DisplayName("compiles derived Functor with raw and deprecated components under -Werror")
    void compilesWithRawAndDeprecatedComponentsUnderWerror() {
      JavaFileObject legacy =
          JavaFileObjects.forSourceString(
              "test.pkg.Legacy",
              """
              package test.pkg;

              @Deprecated
              public class Legacy {}
              """);
      JavaFileObject algebra =
          JavaFileObjects.forSourceString(
              "test.pkg.MixedOp",
              """
              package test.pkg;

              import java.util.List;
              import java.util.function.Function;
              import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

              @EffectAlgebra
              public sealed interface MixedOp<A> permits MixedOp.Use {
                  @Deprecated
                  @SuppressWarnings({"rawtypes", "deprecation"})
                  record Use<A>(List raw, Legacy legacy, Function<String, A> k)
                      implements MixedOp<A> {}
              }
              """);

      Compilation compilation =
          javac()
              .withProcessors(new EffectAlgebraProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(legacy, algebra);

      CompilationSubject.assertThat(compilation).succeededWithoutWarnings();
    }
  }
}
