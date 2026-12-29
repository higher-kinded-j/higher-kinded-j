// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/**
 * The types javac hides from annotation processors though a round has brought them.
 *
 * <p>Where a class file names a type that is missing until a processor writes it, as in the build
 * after a change in Gradle's incremental build, javac's Filer looks the name up as the processor
 * writes it. That lookup fails, and javac answers every processor from the failed lookup for the
 * rest of the compilation. Such a type reads as an error type. As an element it keeps its name,
 * kind, modifiers and annotations, and has no type parameters, superclass, interfaces or methods; a
 * type naming it keeps the type arguments its writer gave it. {@code Elements.getFileObjectOf}
 * throws on it and on its members, so the processor must not ask which file such a type came from
 * (see {@link #placeable}), and {@code Elements.getTypeElement} does not find it by name. javac's
 * own compile reads it as written.
 *
 * <p>No later round shows a hidden type, so a client naming one does not wait for it, as it does
 * for a type no round has brought yet. Where its name is all the client reads, as of a type a
 * signature restates, the client is generated as a clean build generates it. Where the client reads
 * more, it is refused with the cause and what to do ({@link #why}, {@link #fix}). Two things are
 * lost where it is generated. javac does not show whether such a type is generic, so one named raw
 * is not known to be, and the generated declarations do not suppress the {@code rawtypes} warning a
 * clean build suppresses there. Nor does it show the method such an error type marks
 * {@code @OnUndecodable}, so the client is generated without it, as {@link Fallback} says. A client
 * nested in such a type is never met, as javac's annotation scan passes over its members. Before a
 * round has brought it, a type only a base read from a class file names looks like one the
 * classpath lacks, so the client waits for the last round before it is refused for one, as {@link
 * Restating.Refuse} says.
 *
 * <p>A hidden type is told from a name javac could not find by the round that brought it: javac
 * hands each round the types it met as root elements, and one of those that reads as an error type
 * is one it hides (see {@link #bring}). A processor first called in a round after the one that
 * brought such a type cannot tell it from one never written, as javac calls a processor only once
 * its annotation appears, so a client waits there as for a missing class.
 *
 * <p>hkj-processor's {@code HiddenTypes} says the same of javac. It is copied rather than shared
 * because depending on hkj-processor would join it to this processor on the consumer's processor
 * path, as {@link TypeNames} says; if one copy changes, the other should.
 */
final class HiddenTypes {

  /** Why javac hides a type a round has brought, as a refusal says it. */
  static final String BECAUSE =
      "A class file this compilation read, such as one Gradle did not recompile, names it, and"
          + " another processor writes it. javac looked the name up as the file was written, found"
          + " nothing, and keeps that answer for every processor until the compilation ends.";

  /**
   * The top-level types javac hides that a round has brought as a root, each held as itself: javac
   * keeps one symbol for such a type until the compilation ends, and finds it by name in no round.
   */
  private final Set<TypeElement> brought = new HashSet<>();

  /**
   * Notes each top-level type this round brought that javac hides. javac found each root, so one
   * whose own type reads as an error type is no name javac could not find, and only a type it hides
   * so reads. Nothing else is read of a root: the processor decides for a client from what the
   * client reaches alone, and asks of these types only whether one the client names is among them.
   */
  void bring(RoundEnvironment round) {
    for (Element root : round.getRootElements()) {
      if (root instanceof TypeElement type && hidden(type)) {
        brought.add(type);
      }
    }
  }

  /**
   * Whether a type a round met, carrying an annotation, is one javac hides: one whose own type
   * reads as an error type. javac found it, so it is no name javac could not find.
   */
  static boolean hidden(TypeElement met) {
    return met.asType().getKind() == TypeKind.ERROR;
  }

  /**
   * The top-level type javac hides that a type belongs to: an error type whose outermost enclosing
   * type, or itself where none encloses it, is a top-level type a round has brought that reads as
   * an error type. A name javac could not find in a type it can read, as {@code Holder.Typo},
   * belongs to that type, and is not hidden. Nor is a name a declaration in source wrote that no
   * round has brought, which a later round may still resolve.
   *
   * @param type a type the processor reads
   * @return the outermost type, the one a processor writes, where javac hides {@code type}, or
   *     empty
   */
  Optional<TypeElement> hiding(TypeMirror type) {
    if (type.getKind() != TypeKind.ERROR) {
      return Optional.empty();
    }
    // Cast, not a pattern: an error type's element is a type.
    TypeElement outermost = (TypeElement) ((DeclaredType) type).asElement();
    // Walked by hand: javac's Elements.getOutermostTypeElement casts the owner of a name it could
    // not find, which is no class, to one.
    while (outermost.getEnclosingElement() instanceof TypeElement enclosing) {
      outermost = enclosing;
    }
    return outermost.getEnclosingElement() instanceof PackageElement && brought.contains(outermost)
        ? Optional.of(outermost)
        : Optional.empty();
  }

  /**
   * A type javac hides that an annotation is or names.
   *
   * @param type the hidden type, as javac names it
   * @param written the top-level type it belongs to, the one a processor writes
   */
  record Named(DeclaredType type, TypeElement written) {}

  /**
   * The first type javac hides that an annotation is or names: the annotation's own type, or a
   * class, an enum constant's type or an annotation among the values it sets, at any depth. A class
   * value naming an array is read as its element type.
   *
   * @param annotation an annotation the processor reads
   * @return the hidden type, or empty
   */
  Optional<Named> hiddenIn(AnnotationMirror annotation) {
    return typesNamedBy(annotation)
        .map(HiddenTypes::elementTypeOf)
        .flatMap(
            type -> hiding(type).map(written -> new Named((DeclaredType) type, written)).stream())
        .findFirst();
  }

  /** A type, or the element type of an array of any depth. */
  private static TypeMirror elementTypeOf(TypeMirror type) {
    TypeMirror element = type;
    while (element.getKind() == TypeKind.ARRAY) {
      element = ((ArrayType) element).getComponentType();
    }
    return element;
  }

  /** An annotation's type, and each type the values it sets name. */
  private static Stream<TypeMirror> typesNamedBy(AnnotationMirror annotation) {
    return Stream.concat(
        Stream.<TypeMirror>of(annotation.getAnnotationType()),
        annotation.getElementValues().values().stream().flatMap(HiddenTypes::typesNamedBy));
  }

  /** The types an annotation value names: a class, an enum constant's type, or an annotation's. */
  private static Stream<TypeMirror> typesNamedBy(AnnotationValue value) {
    return switch (value.getValue()) {
      case TypeMirror type -> Stream.of(type);
      case VariableElement constant -> Stream.of(constant.getEnclosingElement().asType());
      case AnnotationMirror nested -> typesNamedBy(nested);
      case List<?> values ->
          values.stream().map(AnnotationValue.class::cast).flatMap(HiddenTypes::typesNamedBy);
      default -> Stream.empty();
    };
  }

  /**
   * Why the processor cannot generate without what javac hides of a type: what javac does not show,
   * then {@link #BECAUSE}.
   *
   * @param shown what javac shows of the type, as it follows "javac shows annotation processors",
   *     such as "none of its methods"
   */
  static String why(String shown) {
    return "javac shows annotation processors " + shown + ". " + BECAUSE;
  }

  /**
   * What to do about a type javac hides, as a refusal says it.
   *
   * @param hidden the hidden top-level type, the one a processor writes
   */
  static String fix(TypeElement hidden) {
    return "Build from clean, which compiles every type from source; an incremental build that"
        + " compiles the client again refuses it again. To build incrementally, declare '"
        + hidden.getSimpleName()
        + "' in source rather than have a processor write it.";
  }

  /**
   * Whether the compiler can say which file it read an element from, as {@code
   * Elements.getFileObjectOf} asks: not for a type that reads as an error type, nor for a member of
   * one. javac answers for a member from the type declaring it, and for a type it hides finds none
   * and throws. For a name it could not find it throws too, or answers the file of the type the
   * name was looked for in. A package, a module, and an element of a type that resolved, can be
   * asked about.
   */
  static boolean placeable(Element element) {
    // The nearest type is the one javac answers from: the element itself, or the type declaring it.
    for (Element at = element; at != null; at = at.getEnclosingElement()) {
      if (at instanceof TypeElement type) {
        return type.asType().getKind() != TypeKind.ERROR;
      }
    }
    return true;
  }
}
