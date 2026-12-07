// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.generator.basejdk.ArrayGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.ListGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.OptionalGenerator;
import org.higherkindedj.optics.processing.generator.hkj.EitherGenerator;
import org.higherkindedj.optics.processing.generator.hkj.MaybeGenerator;
import org.higherkindedj.optics.processing.generator.hkj.TryGenerator;
import org.higherkindedj.optics.processing.generator.hkj.ValidatedGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A {@code modifyF} body that names a component's type names it from the package the file is
 * written into.
 *
 * <p>A traversal companion lands in the record's own package by default, and elsewhere under a
 * {@code targetPackage} or for a type reached through {@code @ImportOptics}. An annotation
 * package-private to the record's package cannot be written from such a file, so it is left off
 * there and kept at home.
 */
@DisplayName("modifyF bodies name types from the package they are written into")
class ModifyFTargetPackageTest {

  /** The record whose components each of the generators below claims. */
  private static final JavaFileObject SOURCE =
      JavaFileObjects.forSourceString(
          "com.example.Holder",
          """
          package com.example;

          import java.lang.annotation.ElementType;
          import java.lang.annotation.Target;
          import java.util.Optional;
          import org.higherkindedj.hkt.either.Either;
          import org.higherkindedj.hkt.maybe.Maybe;
          import org.higherkindedj.hkt.trymonad.Try;
          import org.higherkindedj.hkt.validated.Validated;

          public record Holder(
              Optional<@Tag @Old String> maybeName,
              Maybe<@Tag @Old String> just,
              Try<@Tag @Old String> attempt,
              Validated<String, @Tag @Old String> checked,
              Either<String, @Tag @Old String> choice,
              @Tag @Old String[] tags) {}

          @Target(ElementType.TYPE_USE)
          @interface Tag {}
          """);

  /** A public type-use annotation deprecated by its javadoc tag alone. */
  private static final JavaFileObject OLD =
      JavaFileObjects.forSourceString(
          "com.example.Old",
          """
          package com.example;

          import java.lang.annotation.ElementType;
          import java.lang.annotation.Target;

          /**
           * A mark.
           *
           * @deprecated mark nothing
           */
          @Target(ElementType.TYPE_USE)
          public @interface Old {}
          """);

  /** How a body is asked for: through the form that names no package, a package, or a context. */
  private enum Form {
    NO_PACKAGE,
    PACKAGE,
    CONTEXT
  }

  private static final Map<String, TraversableGenerator> GENERATORS =
      Map.of(
          "maybeName", new OptionalGenerator(),
          "just", new MaybeGenerator(),
          "attempt", new TryGenerator(),
          "checked", new ValidatedGenerator(),
          "choice", new EitherGenerator(),
          "tags", new ArrayGenerator());

  @Test
  @DisplayName("a body written into the record's own package keeps a package-private annotation")
  void aBodyAtHomeKeepsAPackagePrivateAnnotation() {
    assertThat(bodies(Form.NO_PACKAGE, "com.example").values())
        .allMatch(body -> body.contains("@com.example.Tag"));
    assertThat(bodies(Form.CONTEXT, "com.example").values())
        .allMatch(body -> body.contains("@com.example.Tag"));
  }

  @Test
  @DisplayName("a body written into another package leaves it off")
  void aBodyElsewhereLeavesItOff() {
    assertThat(bodies(Form.PACKAGE, "com.away").values()).noneMatch(body -> body.contains("Tag"));
    assertThat(bodies(Form.CONTEXT, "com.away").values()).noneMatch(body -> body.contains("Tag"));
  }

  @Test
  @DisplayName("a body written through a context leaves off one a javadoc tag alone deprecates")
  void aBodyThroughAContextLeavesOffAJavadocDeprecation() {
    assertThat(bodies(Form.CONTEXT, "com.example").values())
        .noneMatch(body -> body.contains("Old"));
  }

  @Test
  @DisplayName("a body written through a form with no context keeps it, reading @Deprecated alone")
  void aBodyWithNoContextKeepsAJavadocDeprecation() {
    assertThat(bodies(Form.PACKAGE, "com.example").values())
        .allMatch(body -> body.contains("@com.example.Old"));
  }

  @Test
  @DisplayName("every built-in implements the context form, and makes its other forms final")
  void everyBuiltInMakesItsFormsWithNoContextFinal() throws NoSuchMethodException {
    // A subclass's override of an older form would be passed over, as hkj's processors call the
    // context form, so it is refused at compile time instead.
    final List<Class<? extends TraversableGenerator>> builtIns =
        ServiceLoader.load(TraversableGenerator.class).stream()
            .<Class<? extends TraversableGenerator>>map(ServiceLoader.Provider::type)
            .toList();
    assertThat(builtIns).contains(ListGenerator.class, OptionalGenerator.class);
    for (Class<?> type : builtIns) {
      assertThat(
              type.getMethod(
                      "generateModifyF", RecordComponentElement.class, ClassName.class, List.class)
                  .getModifiers())
          .as(type.getSimpleName())
          .matches(Modifier::isFinal);
      assertThat(
              type.getMethod(
                      "generateModifyF",
                      RecordComponentElement.class,
                      ClassName.class,
                      List.class,
                      String.class)
                  .getModifiers())
          .as(type.getSimpleName())
          .matches(Modifier::isFinal);
      final Method contextForm =
          type.getMethod(
              "generateModifyF",
              RecordComponentElement.class,
              ClassName.class,
              List.class,
              GenerationContext.class);
      assertThat(contextForm.getModifiers())
          .as(type.getSimpleName())
          .matches(modifiers -> !Modifier.isFinal(modifiers));
      assertThat(contextForm.getDeclaringClass())
          .as(type.getSimpleName())
          .isNotEqualTo(TraversableGenerator.class);
    }
  }

  /**
   * Each generator's body for its component, asked for through {@code form}: written into {@code
   * targetPackage}, or, through the form that names no package, the record's own.
   */
  private static Map<String, String> bodies(final Form form, final String targetPackage) {
    final Map<String, String> written = new HashMap<>();

    final class Reader extends AbstractProcessor {
      @Override
      public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      @SuppressWarnings("removal") // exercises the deprecated method until its removal
      public boolean process(
          final Set<? extends TypeElement> annotations, final RoundEnvironment round) {
        for (TypeElement type : ElementFilter.typesIn(round.getRootElements())) {
          if (!type.getSimpleName().contentEquals("Holder")) {
            continue;
          }
          final ClassName recordClassName = ClassName.get(type);
          final List<? extends RecordComponentElement> components = type.getRecordComponents();
          for (RecordComponentElement component : components) {
            final TraversableGenerator generator =
                GENERATORS.get(component.getSimpleName().toString());
            final CodeBlock body =
                switch (form) {
                  case NO_PACKAGE ->
                      generator.generateModifyF(component, recordClassName, components);
                  case PACKAGE ->
                      generator.generateModifyF(
                          component, recordClassName, components, targetPackage);
                  case CONTEXT ->
                      generator.generateModifyF(
                          component,
                          recordClassName,
                          components,
                          new GenerationContext(
                              targetPackage,
                              processingEnv.getElementUtils(),
                              processingEnv.getTypeUtils()));
                };
            written.put(component.getSimpleName().toString(), body.toString());
          }
        }
        return false;
      }
    }

    assertThat(javac().withProcessors(new Reader()).compile(SOURCE, OLD)).succeeded();
    return Map.copyOf(written);
  }
}
