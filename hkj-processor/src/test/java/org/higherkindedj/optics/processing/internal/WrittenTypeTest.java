// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import com.google.testing.compile.JavaFileObjects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for {@link WrittenType#partsOf}, driven through a real compilation so the type
 * mirrors are javac's own, an error type among them. The subject declares one field per shape, and
 * the parts of each field's type are captured under the field's name, in the order handed over.
 */
@DisplayName("WrittenType.partsOf")
class WrittenTypeTest {

  /** One part, as its kind and how javac prints it. */
  private record Part(TypeKind kind, String written) {}

  private static Part part(TypeKind kind, String written) {
    return new Part(kind, written);
  }

  /**
   * Captures the parts of each field's type, those of a walk opening no unresolved type, and the
   * first part alone, keyed by field name.
   */
  private static final class CapturingProcessor extends AbstractProcessor {
    private final Map<String, List<Part>> parts = new LinkedHashMap<>();
    private final Map<String, List<Part>> resolvedOpened = new LinkedHashMap<>();
    private final Map<String, Part> first = new LinkedHashMap<>();

    /** One field's type as javac's own mirror, for a call only its arguments' checks read. */
    private TypeMirror sample;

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
      TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Shapes");
      if (subject != null && parts.isEmpty()) {
        ElementFilter.fieldsIn(subject.getEnclosedElements())
            .forEach(
                field -> {
                  String name = field.getSimpleName().toString();
                  sample = field.asType();
                  parts.put(
                      name,
                      WrittenType.partsOf(field.asType()).map(CapturingProcessor::read).toList());
                  resolvedOpened.put(
                      name,
                      WrittenType.partsOf(field.asType(), part -> part.getKind() != TypeKind.ERROR)
                          .map(CapturingProcessor::read)
                          .toList());
                  first.put(
                      name,
                      WrittenType.partsOf(field.asType())
                          .filter(part -> part.getKind() == TypeKind.ERROR)
                          .findFirst()
                          .map(CapturingProcessor::read)
                          .orElse(null));
                });
      }
      return false;
    }

    private static Part read(TypeMirror part) {
      return new Part(part.getKind(), part.toString());
    }
  }

  private static final CapturingProcessor CAPTURED = new CapturingProcessor();

  @BeforeAll
  static void compile() {
    javac()
        .withProcessors(CAPTURED)
        .compile(
            JavaFileObjects.forSourceString(
                "com.test.Outer",
                """
                package com.test;

                public class Outer<T> {
                  public class Inner {}
                }
                """),
            JavaFileObjects.forSourceString(
                "com.test.Shapes",
                """
                package com.test;

                import java.util.List;
                import java.util.Map;

                public class Shapes<V> {
                  int primitive;
                  V variable;
                  String plain;
                  Map<String, List<Integer>> nested;
                  List<String>[] array;
                  Map<? extends Number, ? super Integer> bounded;
                  List<?> unbounded;
                  Outer<String>.Inner enclosed;
                  Missing<String, Absent> unresolved;
                  List<Missing<String>[]> within;
                }
                """));
  }

  private static List<Part> partsOf(String field) {
    return CAPTURED.parts.get(field);
  }

  @Test
  @DisplayName("a primitive or a type variable is its own only part")
  void aLeafIsItsOwnOnlyPart() {
    assertThat(partsOf("primitive")).containsExactly(part(TypeKind.INT, "int"));
    assertThat(partsOf("variable")).containsExactly(part(TypeKind.TYPEVAR, "V"));
  }

  @Test
  @DisplayName("a declared type is followed by its arguments, then its enclosing type")
  void aDeclaredTypeIsFollowedByItsArgumentsThenItsEnclosingType() {
    assertThat(partsOf("plain"))
        .containsExactly(part(TypeKind.DECLARED, "java.lang.String"), part(TypeKind.NONE, "none"));
    assertThat(partsOf("nested"))
        .extracting(Part::written)
        .containsExactly(
            "java.util.Map<java.lang.String,java.util.List<java.lang.Integer>>",
            "java.lang.String",
            "none",
            "java.util.List<java.lang.Integer>",
            "java.lang.Integer",
            "none",
            "none",
            "none");
    assertThat(partsOf("enclosed"))
        .extracting(Part::written)
        .containsExactly(
            "com.test.Outer<java.lang.String>.Inner",
            "com.test.Outer<java.lang.String>",
            "java.lang.String",
            "none",
            "none");
  }

  @Test
  @DisplayName("an array is followed by its component")
  void anArrayIsFollowedByItsComponent() {
    assertThat(partsOf("array"))
        .extracting(Part::kind)
        .containsExactly(
            TypeKind.ARRAY, TypeKind.DECLARED, TypeKind.DECLARED, TypeKind.NONE, TypeKind.NONE);
  }

  @Test
  @DisplayName("a wildcard is followed by the bound it has, and by nothing where it has none")
  void aWildcardIsFollowedByItsBound() {
    assertThat(partsOf("bounded"))
        .extracting(Part::written)
        .containsExactly(
            "java.util.Map<? extends java.lang.Number,? super java.lang.Integer>",
            "? extends java.lang.Number",
            "java.lang.Number",
            "none",
            "? super java.lang.Integer",
            "java.lang.Integer",
            "none",
            "none");
    assertThat(partsOf("unbounded"))
        .extracting(Part::kind)
        .containsExactly(TypeKind.DECLARED, TypeKind.WILDCARD, TypeKind.NONE);
  }

  @Test
  @DisplayName("a type javac could not resolve is followed by the arguments it was written with")
  void anUnresolvedTypeIsFollowedByItsArguments() {
    assertThat(partsOf("unresolved"))
        .filteredOn(part -> part.kind() != TypeKind.NONE)
        .containsExactly(
            part(TypeKind.ERROR, "Missing<java.lang.String,Absent>"),
            part(TypeKind.DECLARED, "java.lang.String"),
            part(TypeKind.ERROR, "Absent"));
  }

  @Test
  @DisplayName("a caller looking for one part is handed the outermost first")
  void theOutermostMatchingPartComesFirst() {
    assertThat(CAPTURED.first.get("unresolved"))
        .isEqualTo(part(TypeKind.ERROR, "Missing<java.lang.String,Absent>"));
    assertThat(CAPTURED.first.get("within").kind()).isEqualTo(TypeKind.ERROR);
    assertThat(CAPTURED.first.get("plain")).isNull();
  }

  @Test
  @DisplayName("a part the caller does not open is handed over, and nothing written inside it")
  void aPartNotOpenedIsHandedOverAlone() {
    assertThat(CAPTURED.resolvedOpened.get("unresolved"))
        .containsExactly(part(TypeKind.ERROR, "Missing<java.lang.String,Absent>"));
    assertThat(CAPTURED.resolvedOpened.get("within"))
        .extracting(Part::kind)
        .containsExactly(TypeKind.DECLARED, TypeKind.ARRAY, TypeKind.ERROR, TypeKind.NONE);
    assertThat(CAPTURED.resolvedOpened.get("nested")).isEqualTo(partsOf("nested"));
  }

  @Test
  @DisplayName("a null type or a null rule for opening a part is rejected")
  void aNullTypeIsRejected() {
    assertThatNullPointerException()
        .isThrownBy(() -> WrittenType.partsOf(null))
        .withMessage("type");
    assertThatNullPointerException()
        .isThrownBy(() -> WrittenType.partsOf(null, part -> true))
        .withMessage("type");
    assertThatNullPointerException()
        .isThrownBy(() -> WrittenType.partsOf(CAPTURED.sample, null))
        .withMessage("opens");
  }
}
