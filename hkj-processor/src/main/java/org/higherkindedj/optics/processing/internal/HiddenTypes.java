// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.util.Optional;
import java.util.function.Predicate;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/**
 * The types javac hides from annotation processors though a round has brought them.
 *
 * <p>Where a class file names a type that is missing until a processor writes it, as in the build
 * after a change in Gradle's incremental build, javac's Filer looks the name up as the processor
 * writes it. That lookup fails, and javac answers every processor from the failed lookup for the
 * rest of the compilation. Such a type reads as an error type, and so does each type naming it. As
 * an element it keeps its name, modifiers, annotations, permitted subtypes and record components,
 * and has no type parameters, supertypes or other members. {@code Elements.getFileObjectOf} throws
 * on it, so a processor must not ask which file such a type came from. javac's own compile reads it
 * as written.
 *
 * <p>No later round shows a hidden type, so a processor that waits for an unresolved type must not
 * wait for one. It reads what the type keeps, leaves to javac's compile a check it cannot make
 * without the rest, and says why where it cannot generate without it ({@link #BECAUSE}, {@link
 * #fix}).
 *
 * <p>A processor first called in a round after the one that brought such a type cannot tell it from
 * one never written, as javac calls a processor only once its annotation appears, so it waits there
 * as for a missing class.
 *
 * @since 0.7.0
 */
public final class HiddenTypes {

  /** Why javac hides a type a round has brought, as a refusal says it. */
  public static final String BECAUSE =
      "A class file this compilation read, such as one Gradle did not recompile, names it, and"
          + " another processor writes it. javac looked the name up as the file was written, found"
          + " nothing, and keeps that answer for every processor until the compilation ends.";

  private HiddenTypes() {}

  /**
   * The top-level type javac hides that a type belongs to: an error type whose outermost enclosing
   * type, or itself where none encloses it, is a top-level type that also reads as an error type
   * and that a round has brought as a root element. A name javac could not find in a type it can
   * read, as {@code Holder.Typo}, belongs to that type, and is not hidden. Nor is a name a
   * declaration in source wrote that no round has brought, which a later round may still resolve.
   *
   * @param type a type a processor reads; must not be null
   * @param broughtByARound whether a round the processor has seen brought a top-level type as a
   *     root; must not be null
   * @return the outermost type, the one a processor writes, where javac hides {@code type}, or
   *     empty (non-null)
   */
  public static Optional<TypeElement> hiding(
      TypeMirror type, Predicate<? super TypeElement> broughtByARound) {
    if (type.getKind() != TypeKind.ERROR) {
      return Optional.empty();
    }
    // Cast, not a pattern: an error type's element is a type.
    TypeElement outermost = outermost((TypeElement) ((DeclaredType) type).asElement());
    return outermost.getEnclosingElement() instanceof PackageElement
            && outermost.asType().getKind() == TypeKind.ERROR
            && broughtByARound.test(outermost)
        ? Optional.of(outermost)
        : Optional.empty();
  }

  /**
   * Why a generator reading a record's components, as its lenses, Focus, getters, setters, folds
   * and traversals do, cannot generate for a type javac hides, or empty where it can: where the
   * type is a record none of whose components names a type variable, which is all such a generator
   * reads. Each type variable a component names is a type parameter of the record, which javac
   * hides. A type parameter no component names leaves no trace, so a record declaring only such
   * ones is read as declaring none, and its generated code names it raw.
   *
   * @param hidden a type javac hides (see {@link #hiding}); must not be null
   * @return what javac hides that the generator needs, as a refusal says it after "javac shows
   *     annotation processors", or empty where the record's components are enough (non-null)
   */
  public static Optional<String> unreadableAsRecord(TypeElement hidden) {
    if (hidden.getKind() != ElementKind.RECORD) {
      return Optional.of("none of its type parameters, supertypes or members");
    }
    return hidden.getRecordComponents().stream()
            .flatMap(component -> WrittenType.partsOf(component.asType()))
            .anyMatch(part -> part.getKind() == TypeKind.TYPEVAR)
        ? Optional.of("none of its type parameters, which its record components name")
        : Optional.empty();
  }

  /**
   * What to do about a type javac hides, as a refusal that cannot generate without what it hides
   * says it. It names the outermost type, the one a processor writes.
   *
   * @param refused what the refusal refuses, as the fix names it, such as "it" or "the bridge";
   *     must not be null
   * @param hidden the hidden type; must not be null
   * @return the fix, as a sentence (non-null)
   */
  public static String fix(String refused, TypeElement hidden) {
    return "Build from clean, which compiles every type from source; each incremental build after"
        + " a change refuses "
        + refused
        + " again. To build incrementally, declare '"
        + outermost(hidden).getSimpleName()
        + "' in source rather than have a processor write it.";
  }

  /**
   * Whether the compiler can say which file it read an element from, as {@code
   * Elements.getFileObjectOf} asks: not for a type that reads as an error type, nor for a member of
   * one. javac answers for a member from the type declaring it, passing over one that reads as an
   * error type, and for a type it hides finds none and throws; for a type it could not find it
   * answers no file. So such an element is neither asked about nor handed to javac's Filer, which
   * asks about each element a generated file names as its origin. A package, a module, and an
   * element of a type that resolved, can be asked about.
   *
   * @param element a type, a member, a package or a module; must not be null
   * @return false where the element is a type that reads as an error type, or a member of one
   */
  public static boolean placeable(Element element) {
    // The nearest type is the one javac answers from: the element itself, or the type declaring it.
    for (Element at = element; at != null; at = at.getEnclosingElement()) {
      if (at instanceof TypeElement type) {
        return type.asType().getKind() != TypeKind.ERROR;
      }
    }
    return true;
  }

  /**
   * The outermost type enclosing a type, or the type itself where no type encloses it. Walked by
   * hand: javac's {@code Elements.getOutermostTypeElement} casts the owner of a name it could not
   * find, which is no class, to one.
   *
   * @param type a type; must not be null
   * @return the outermost type (non-null)
   */
  public static TypeElement outermost(TypeElement type) {
    TypeElement outermost = type;
    while (outermost.getEnclosingElement() instanceof TypeElement enclosing) {
      outermost = enclosing;
    }
    return outermost;
  }
}
