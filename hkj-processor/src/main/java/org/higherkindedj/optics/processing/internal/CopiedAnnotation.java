// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.util.List;
import java.util.Map;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.SimpleAnnotationValueVisitor14;

/**
 * An annotation written into generated source as its declaration wrote it.
 *
 * <p>javapoet's {@link AnnotationSpec#get(AnnotationMirror)} writes three kinds of value as source
 * that says something else, or nothing javac reads:
 *
 * <ul>
 *   <li>It leaves out an array written empty, which changes the annotation where the member's
 *       default is not empty, and does not compile where the member has no default.
 *   <li>It writes a {@code float} or {@code double} that is not finite as {@code NaN} or {@code
 *       Infinity}, which are names and not literals.
 *   <li>It writes a character outside ASCII in a string or {@code char} as it is. A line separator
 *       then cuts the literal in two, and a character the output's encoding lacks becomes {@code
 *       ?}.
 * </ul>
 *
 * <p>{@link #specOf} keeps each, at any depth. hkj-spring's client processor writes its copies the
 * same way, in its {@code AnnotationSpecs}; a change here belongs there too.
 *
 * @since 0.7.0
 */
public final class CopiedAnnotation {

  /** An array written empty. */
  private static final CodeBlock EMPTY_ARRAY = CodeBlock.of("{}");

  private CopiedAnnotation() {}

  /**
   * The annotation as written, each member in the order it was written.
   *
   * @param annotation an annotation a declaration or a type use carries
   * @return the annotation to write into generated source (non-null)
   */
  public static AnnotationSpec specOf(AnnotationMirror annotation) {
    // javapoet writes each value, one block per array element; only the values it writes wrongly,
    // and a nested annotation, which may hold one, are written here instead.
    Map<String, List<CodeBlock>> written = AnnotationSpec.get(annotation).members();
    AnnotationSpec.Builder copy =
        AnnotationSpec.builder(
            ClassName.get((TypeElement) annotation.getAnnotationType().asElement()));
    annotation
        .getElementValues()
        .forEach(
            (member, value) -> {
              String name = member.getSimpleName().toString();
              List<CodeBlock> blocks = written.getOrDefault(name, List.of());
              value.accept(
                  new SimpleAnnotationValueVisitor14<Void, Void>() {
                    @Override
                    protected Void defaultAction(Object unusedValue, Void unused) {
                      copy.addMember(name, blockOf(value, blocks.getFirst()));
                      return null;
                    }

                    @Override
                    public Void visitArray(List<? extends AnnotationValue> values, Void unused) {
                      if (values.isEmpty()) {
                        copy.addMember(name, EMPTY_ARRAY);
                      }
                      for (int i = 0; i < values.size(); i++) {
                        copy.addMember(name, blockOf(values.get(i), blocks.get(i)));
                      }
                      return null;
                    }
                  },
                  null);
            });
    return copy.build();
  }

  /** One value as written: javapoet's block, unless it is one javapoet writes wrongly. */
  private static CodeBlock blockOf(AnnotationValue value, CodeBlock written) {
    return value.accept(
        new SimpleAnnotationValueVisitor14<CodeBlock, Void>(written) {
          @Override
          public CodeBlock visitAnnotation(AnnotationMirror nested, Void unused) {
            return CodeBlock.of("$L", specOf(nested));
          }

          @Override
          public CodeBlock visitString(String string, Void unused) {
            return literal(value);
          }

          @Override
          public CodeBlock visitChar(char character, Void unused) {
            return literal(value);
          }

          @Override
          public CodeBlock visitFloat(float number, Void unused) {
            return Float.isFinite(number) ? written : notFinite(Float.class, number);
          }

          @Override
          public CodeBlock visitDouble(double number, Void unused) {
            return Double.isFinite(number) ? written : notFinite(Double.class, number);
          }
        },
        null);
  }

  /**
   * A string or {@code char} as javac writes it in source, which escapes every character outside
   * ASCII.
   */
  private static CodeBlock literal(AnnotationValue value) {
    return CodeBlock.of("$L", value.toString());
  }

  /** The constant that names a value with no literal, on the class that boxes its type. */
  private static CodeBlock notFinite(Class<?> boxed, double number) {
    String constant =
        Double.isNaN(number) ? "NaN" : number > 0 ? "POSITIVE_INFINITY" : "NEGATIVE_INFINITY";
    return CodeBlock.of("$T.$L", boxed, constant);
  }
}
