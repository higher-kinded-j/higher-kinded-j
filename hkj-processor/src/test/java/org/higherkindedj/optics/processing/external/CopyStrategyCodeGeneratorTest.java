// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.CodeBlock;
import java.util.Set;
import java.util.function.Function;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyKind;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link CopyStrategyCodeGenerator}.
 *
 * <p>These tests verify that the code generator produces correct code blocks for each copy
 * strategy.
 */
@DisplayName("CopyStrategyCodeGenerator")
class CopyStrategyCodeGeneratorTest {

  /**
   * A helper processor that runs the code generator and captures the result. This allows us to test
   * the generator within the annotation processing environment where TypeMirror is available.
   */
  private static class GeneratorTestProcessor extends AbstractProcessor {
    private final String sourceTypeName;
    private final String focusTypeName;
    private final CopyStrategyKind strategy;
    private final Function<Elements, CopyStrategyInfo> infoFactory;
    private final String fieldName;
    private String getterResult;
    private String setterResult;

    GeneratorTestProcessor(
        String sourceTypeName,
        String focusTypeName,
        CopyStrategyKind strategy,
        Function<Elements, CopyStrategyInfo> infoFactory,
        String fieldName) {
      this.sourceTypeName = sourceTypeName;
      this.focusTypeName = focusTypeName;
      this.strategy = strategy;
      this.infoFactory = infoFactory;
      this.fieldName = fieldName;
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.RELEASE_25;
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      if (roundEnv.processingOver()) {
        return false;
      }

      TypeElement sourceElement = processingEnv.getElementUtils().getTypeElement(sourceTypeName);
      TypeElement focusElement = processingEnv.getElementUtils().getTypeElement(focusTypeName);

      if (sourceElement != null && focusElement != null) {
        TypeMirror sourceType = sourceElement.asType();
        TypeMirror focusType = focusElement.asType();

        CopyStrategyInfo info = infoFactory.apply(processingEnv.getElementUtils());
        CopyStrategyCodeGenerator generator = new CopyStrategyCodeGenerator();

        CodeBlock getter = generator.generateGetterLambda(fieldName, info, sourceType);
        getterResult = getter.toString();

        CodeBlock setter =
            generator.generateSetterLambda(strategy, info, fieldName, sourceType, focusType);
        setterResult = setter.toString();
      }

      return false;
    }

    String getGetterResult() {
      return getterResult;
    }

    String getSetterResult() {
      return setterResult;
    }
  }

  private record GeneratedCode(String getter, String setter) {}

  private GeneratedCode generateCode(
      CopyStrategyKind strategy,
      CopyStrategyInfo info,
      String fieldName,
      JavaFileObject... sources) {
    return generateCode(strategy, _ -> info, fieldName, sources);
  }

  /**
   * Runs the generator over an info built inside the round, for the strategies whose values are
   * resolved types rather than plain names.
   */
  private GeneratedCode generateCode(
      CopyStrategyKind strategy,
      Function<Elements, CopyStrategyInfo> infoFactory,
      String fieldName,
      JavaFileObject... sources) {
    GeneratorTestProcessor processor =
        new GeneratorTestProcessor(
            "com.test.Person", "java.lang.String", strategy, infoFactory, fieldName);
    Compilation compilation = javac().withProcessors(processor).compile(sources);
    assertThat(compilation).succeeded();
    return new GeneratedCode(processor.getGetterResult(), processor.getSetterResult());
  }

  private static final JavaFileObject PERSON_SOURCE =
      JavaFileObjects.forSourceString(
          "com.test.Person",
          """
          package com.test;
          public record Person(String name, int age) implements Named {
              public static Builder toBuilder() { return new Builder(); }
              public static class Builder {
                  public Builder name(String name) { return this; }
                  public Person build() { return null; }
              }
          }

          // A supertype Person really has, so the cast asserted below is one javac accepts.
          interface Named { String name(); }
          """);

  @Nested
  @DisplayName("Getter Lambda Generation")
  class GetterLambdaGeneration {

    @Test
    @DisplayName("should generate record-style getter when getter is empty")
    void shouldGenerateRecordStyleGetter() {
      CopyStrategyInfo info = CopyStrategyInfo.forBuilder("", "toBuilder", "", "build", "", null);

      GeneratedCode code = generateCode(CopyStrategyKind.VIA_BUILDER, info, "name", PERSON_SOURCE);

      assertThat(code.getter()).isEqualTo("source -> source.name()");
    }

    @Test
    @DisplayName("should generate explicit getter when specified")
    void shouldGenerateExplicitGetter() {
      CopyStrategyInfo info =
          CopyStrategyInfo.forBuilder("getName", "toBuilder", "", "build", "", null);

      GeneratedCode code = generateCode(CopyStrategyKind.VIA_BUILDER, info, "name", PERSON_SOURCE);

      assertThat(code.getter()).isEqualTo("source -> source.getName()");
    }
  }

  @Nested
  @DisplayName("@ViaBuilder Setter Generation")
  class ViaBuilderSetterGeneration {

    @Test
    @DisplayName("should generate builder setter with defaults")
    void shouldGenerateBuilderSetterDefaults() {
      CopyStrategyInfo info = CopyStrategyInfo.forBuilder("", "toBuilder", "", "build", "", null);

      GeneratedCode code = generateCode(CopyStrategyKind.VIA_BUILDER, info, "name", PERSON_SOURCE);

      assertThat(code.setter())
          .isEqualTo("(source, newValue) -> source.toBuilder().name(newValue).build()");
    }

    @Test
    @DisplayName("should generate builder setter with custom methods")
    void shouldGenerateBuilderSetterCustom() {
      CopyStrategyInfo info =
          CopyStrategyInfo.forBuilder("getName", "newBuilder", "withName", "create", "", null);

      GeneratedCode code = generateCode(CopyStrategyKind.VIA_BUILDER, info, "name", PERSON_SOURCE);

      assertThat(code.setter())
          .isEqualTo("(source, newValue) -> source.newBuilder().withName(newValue).create()");
    }

    @Test
    @DisplayName("should call the builder's clear method before its setter where one is named")
    void shouldCallTheClearMethodBeforeTheSetter() {
      CopyStrategyInfo info =
          CopyStrategyInfo.forBuilder("", "toBuilder", "", "build", "clearName", null);

      GeneratedCode code = generateCode(CopyStrategyKind.VIA_BUILDER, info, "name", PERSON_SOURCE);

      assertThat(code.setter())
          .isEqualTo("(source, newValue) -> source.toBuilder().clearName().name(newValue).build()");
    }
  }

  @Nested
  @DisplayName("@Wither Setter Generation")
  class WitherSetterGeneration {

    @Test
    @DisplayName("should generate wither setter")
    void shouldGenerateWitherSetter() {
      CopyStrategyInfo info = CopyStrategyInfo.forWither("getYear", "withYear", null);

      var localDate =
          JavaFileObjects.forSourceString(
              "com.test.Person", // Using Person for simplicity in test setup
              """
              package com.test;
              public class Person {
                  private String name;
                  public String getName() { return name; }
                  public Person withName(String name) { return this; }
              }
              """);

      GeneratorTestProcessor processor =
          new GeneratorTestProcessor(
              "com.test.Person", "java.lang.String", CopyStrategyKind.WITHER, _ -> info, "year");

      Compilation compilation = javac().withProcessors(processor).compile(localDate);
      assertThat(compilation).succeeded();

      assertThat(processor.getSetterResult())
          .isEqualTo("(source, newValue) -> source.withYear(newValue)");
    }
  }

  @Nested
  @DisplayName("@ViaConstructor Setter Generation")
  class ViaConstructorSetterGeneration {

    @Test
    @DisplayName("should generate constructor setter with parameter order")
    void shouldGenerateConstructorSetterWithOrder() {
      CopyStrategyInfo info =
          CopyStrategyInfo.forConstructor(new String[] {"name", "age"}, null, null);

      GeneratedCode code =
          generateCode(CopyStrategyKind.VIA_CONSTRUCTOR, info, "name", PERSON_SOURCE);

      assertThat(code.setter())
          .isEqualTo("(source, newValue) -> new com.test.Person(newValue, source.age())");
    }
  }

  @Nested
  @DisplayName("@ViaCopyAndSet Setter Generation")
  class ViaCopyAndSetSetterGeneration {

    @Test
    @DisplayName("should generate copy and set setter")
    void shouldGenerateCopyAndSetSetter() {
      CopyStrategyInfo info = CopyStrategyInfo.forCopyAndSet(null, "setName", null, false);

      GeneratedCode code =
          generateCode(CopyStrategyKind.VIA_COPY_AND_SET, info, "name", PERSON_SOURCE);

      assertThat(code.setter()).contains("com.test.Person copy = new com.test.Person(source)");
      assertThat(code.setter()).contains("copy.setName(newValue)");
      assertThat(code.setter()).contains("return copy");
    }

    @Test
    @DisplayName("should cast the source to the configured copy constructor parameter type")
    void shouldGenerateCopyAndSetSetterWithCopyConstructor() {
      // A supertype Person actually has: the emitted cast is one javac would accept, so this
      // pins generated code rather than a string.
      GeneratedCode code =
          generateCode(
              CopyStrategyKind.VIA_COPY_AND_SET,
              elements ->
                  CopyStrategyInfo.forCopyAndSet(
                      elements.getTypeElement("com.test.Named").asType(), "setName", null, false),
              "name",
              PERSON_SOURCE);

      assertThat(code.setter())
          .contains("com.test.Person copy = new com.test.Person((com.test.Named) source)");
      assertThat(code.setter()).contains("copy.setName(newValue)");
      assertThat(code.setter()).contains("return copy");
    }

    @Test
    @DisplayName("should hand back what a wither returns where the analyser keeps it")
    void shouldHandBackWhatTheSetterReturns() {
      GeneratedCode code =
          generateCode(
              CopyStrategyKind.VIA_COPY_AND_SET,
              elements ->
                  CopyStrategyInfo.forCopyAndSet(
                      elements.getTypeElement("com.test.Named").asType(), "withName", null, true),
              "name",
              PERSON_SOURCE);

      assertThat(code.setter())
          .isEqualTo(
              "(source, newValue) -> new com.test.Person((com.test.Named) source)"
                  + ".withName(newValue)");
    }
  }

  @Nested
  @DisplayName("Error Paths")
  class ErrorPaths {

    @Test
    @DisplayName("should throw IllegalArgumentException for CopyStrategyKind.NONE")
    void shouldThrowForNoneStrategy() {
      CopyStrategyInfo info = CopyStrategyInfo.forBuilder("", "", "", "", "", null);

      // javac wraps processor exceptions in RuntimeException
      RuntimeException thrown =
          Assertions.assertThrows(
              RuntimeException.class,
              () -> generateCode(CopyStrategyKind.NONE, info, "name", PERSON_SOURCE));
      assertThat(thrown).hasCauseInstanceOf(IllegalArgumentException.class);
      assertThat(thrown.getCause()).hasMessageContaining("No copy strategy specified");
    }
  }

  @Nested
  @DisplayName("Two-parameter generateGetterLambda and getterMethodName")
  class TwoParamGetterLambda {

    @Test
    @DisplayName("should generate record-style getter via 2-param generateGetterLambda")
    void shouldGenerateRecordStyleGetterTwoParam() {
      // Test the 2-parameter overload of generateGetterLambda(fieldName, sourceType)
      // which always defaults to record-style accessors
      var testProcessor =
          new AbstractProcessor() {
            String result;
            String methodName;

            @Override
            public Set<String> getSupportedAnnotationTypes() {
              return Set.of("*");
            }

            @Override
            public SourceVersion getSupportedSourceVersion() {
              return SourceVersion.RELEASE_25;
            }

            @Override
            public boolean process(
                Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
              if (roundEnv.processingOver()) return false;
              TypeElement el = processingEnv.getElementUtils().getTypeElement("com.test.Person");
              if (el != null) {
                CopyStrategyCodeGenerator gen = new CopyStrategyCodeGenerator();
                CodeBlock getter = gen.generateGetterLambda("name", el.asType());
                result = getter.toString();
                methodName = gen.getterMethodName("name");
              }
              return false;
            }
          };

      Compilation compilation = javac().withProcessors(testProcessor).compile(PERSON_SOURCE);
      assertThat(compilation).succeeded();
      assertThat(testProcessor.result).isEqualTo("source -> source.name()");
      assertThat(testProcessor.methodName).isEqualTo("name");
    }

    @Test
    @DisplayName("should generate JavaBean-style getter method name")
    void shouldGenerateJavaBeanGetterMethodName() {
      CopyStrategyCodeGenerator gen = new CopyStrategyCodeGenerator();
      assertThat(gen.javaBeanGetterMethodName("name")).isEqualTo("getName");
      assertThat(gen.javaBeanGetterMethodName("age")).isEqualTo("getAge");
    }
  }
}
