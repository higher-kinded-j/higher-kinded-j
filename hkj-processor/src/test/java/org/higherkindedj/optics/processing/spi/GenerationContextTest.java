// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.spi;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.google.testing.compile.JavaFileObjects;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("GenerationContext")
class GenerationContextTest {

  /** Element utilities nothing here reads: the context is refused before it could. */
  private static final Elements UNREAD = unread(Elements.class);

  /** Type utilities nothing here reads. */
  private static final Types UNREAD_TYPES = unread(Types.class);

  private static <T> T unread(Class<T> utilities) {
    return utilities.cast(
        Proxy.newProxyInstance(
            utilities.getClassLoader(),
            new Class<?>[] {utilities},
            (proxy, method, args) -> {
              throw new AssertionError("nothing here reads them: " + method.getName());
            }));
  }

  @Test
  @DisplayName("hands back the package and element utilities it was made with")
  void handsBackWhatItWasMadeWith() {
    GenerationContext context = new GenerationContext("com.example", UNREAD, UNREAD_TYPES);

    assertThat(context.targetPackage()).isEqualTo("com.example");
    assertThat(context.elements()).isSameAs(UNREAD);
  }

  @Test
  @DisplayName("is a final class, not a record, so it can grow without breaking a plugin")
  void isAFinalClassNotARecord() {
    assertThat(GenerationContext.class.isRecord()).isFalse();
    assertThat(Modifier.isFinal(GenerationContext.class.getModifiers())).isTrue();
  }

  @Test
  @DisplayName("refuses a null package, naming it")
  void refusesANullPackage() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext(null, UNREAD, UNREAD_TYPES))
        .withMessage("targetPackage");
  }

  @Test
  @DisplayName("refuses null element utilities, naming them")
  void refusesNullElements() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext("com.example", null, UNREAD_TYPES))
        .withMessage("elements");
  }

  @Test
  @DisplayName("refuses null type utilities, naming them")
  void refusesNullTypes() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext("com.example", UNREAD, null))
        .withMessage("types");
  }

  /**
   * Names the subject's type arguments and its type parameter through a context made by {@code
   * make}, keyed by field name, and by {@code T} for the parameter's declaration.
   */
  private static Map<String, String> named(
      Function<ProcessingEnvironment, GenerationContext> make) {
    Map<String, String> names = new LinkedHashMap<>();
    var reader =
        new AbstractProcessor() {
          @Override
          public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
          }

          @Override
          public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
          }

          @Override
          public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            TypeElement subject =
                processingEnv.getElementUtils().getTypeElement("com.test.Subject");
            if (subject != null) {
              GenerationContext context = make.apply(processingEnv);
              for (VariableElement field : ElementFilter.fieldsIn(subject.getEnclosedElements())) {
                names.put(
                    field.getSimpleName().toString(),
                    context
                        .resolvedTypeNameOf(
                            ((DeclaredType) field.asType()).getTypeArguments().getFirst())
                        .toString());
              }
              names.put(
                  "T",
                  context
                      .typeVariableOf(subject.getTypeParameters().getFirst())
                      .bounds()
                      .toString());
            }
            return false;
          }
        };
    assertThat(
            javac()
                .withProcessors(reader)
                .compile(
                    JavaFileObjects.forSourceString(
                        "com.test.Tag",
                        """
                        package com.test;
                        import java.lang.annotation.ElementType;
                        import java.lang.annotation.Target;
                        @Target(ElementType.TYPE_USE)
                        public @interface Tag {}
                        """),
                    JavaFileObjects.forSourceString(
                        "com.test.Subject",
                        """
                        package com.test;
                        import java.util.List;
                        @SuppressWarnings("unused")
                        public abstract class Subject<T extends @Tag Object> {
                            List<? extends @Tag String> tagged;
                            List<?> any;
                        }
                        """)))
        .succeeded();
    return names;
  }

  /** What every context names, whichever constructor made it. */
  private static final Map<String, String> EXPECTED =
      Map.of(
          "tagged", "java.lang. @com.test.Tag String",
          "any", "java.lang.Object",
          "T", "[java.lang. @com.test.Tag Object]");

  @Test
  @DisplayName("names a type argument and declares a type parameter for its package")
  void namesATypeArgumentAndAParameter() {
    assertThat(
            named(
                env ->
                    new GenerationContext("com.test", env.getElementUtils(), env.getTypeUtils())))
        .containsExactlyInAnyOrderEntriesOf(EXPECTED);
  }

  @Nested
  @DisplayName("made with no type utilities, as before 0.7.0")
  @SuppressWarnings("removal") // pins the deprecated constructor until its removal
  class WithoutTypes {

    @Test
    @DisplayName("hands back the package and element utilities it was made with")
    void handsBackWhatItWasMadeWith() {
      GenerationContext context = new GenerationContext("com.example", UNREAD);

      assertThat(context.targetPackage()).isEqualTo("com.example");
      assertThat(context.elements()).isSameAs(UNREAD);
    }

    @Test
    @DisplayName("names a type argument and declares a type parameter as one made with them")
    void namesAsOneMadeWithThem() {
      assertThat(named(env -> new GenerationContext("com.test", env.getElementUtils())))
          .containsExactlyInAnyOrderEntriesOf(EXPECTED);
    }

    @Test
    @DisplayName("refuses a null package or null element utilities, naming each")
    void refusesNulls() {
      assertThatNullPointerException()
          .isThrownBy(() -> new GenerationContext(null, UNREAD))
          .withMessage("targetPackage");
      assertThatNullPointerException()
          .isThrownBy(() -> new GenerationContext("com.example", null))
          .withMessage("elements");
    }
  }
}
