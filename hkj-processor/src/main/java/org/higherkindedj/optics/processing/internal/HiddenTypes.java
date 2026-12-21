// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.Types;

/**
 * The types javac hides from annotation processors though a round has brought them.
 *
 * <p>Where a class file names a type that is missing until a processor writes it, as in the build
 * after a change in Gradle's incremental build, javac's Filer looks the name up as the processor
 * writes it. That lookup fails, and javac answers every processor from the failed lookup for the
 * rest of the compilation. Such a type reads as an error type, and so does each type naming it. As
 * an element it keeps its name, kind, modifiers, annotations, permitted subtypes and record
 * components, and has no type parameters, supertypes or other members, so javac's annotation scan
 * finds nothing annotated inside it. {@code Elements.getFileObjectOf} throws on it and on its
 * members, so a processor must not ask which file such a type came from (see {@link #placeable}),
 * and {@code Elements.getTypeElement} does not find it by name. javac's own compile reads it as
 * written.
 *
 * <p>No later round shows a hidden type, so a processor that waits for an unresolved type must not
 * wait for one. It reads what the type keeps, leaves to javac's compile a check it cannot make
 * without the rest, and says why where it cannot generate without it ({@link #why}, {@link #fix}).
 * A member it does not see is one the type may have, so where generated code turns on there being
 * none, as a call does on an overload that would take it, the code is written to compile and bind
 * alike either way (see {@link #hidesMethods}). One that holds such a type for a later round holds
 * it as itself, and so one nested in it (see {@link #nestedInHidden}).
 *
 * <p>A processor first called in a round after the one that brought such a type cannot tell it from
 * one never written, as javac calls a processor only once its annotation appears, so it waits there
 * as for a missing class.
 *
 * <p>The {@code @HkjHttpClient} processor keeps a copy of this class, as it does not depend on this
 * module; if one copy changes, the other should.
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
   * Whether an element a round met, carrying an annotation or held from an earlier round, is a type
   * javac hides: one whose own type reads as an error type. javac found it, so it is no name javac
   * could not find, and only a type it hides so reads.
   *
   * @param met an element a round met; must not be null
   * @return true where {@code met} is a type javac hides
   */
  public static boolean hidden(Element met) {
    Objects.requireNonNull(met, "met must not be null");
    return met instanceof TypeElement type && type.asType().getKind() == TypeKind.ERROR;
  }

  /**
   * Whether a type is nested in one that reads as an error type, as one nested in a type javac
   * hides is. javac finds such a type by name in no later round either, though it may show it
   * whole, so a processor holding it for a later round holds it as itself. The test is wider than
   * {@link #hiding}: it asks neither that the outermost type is top-level nor that a round brought
   * it. That costs nothing where it is asked: a name nested in one javac could not find shows no
   * annotations, so no processor meets it, and javac keeps one symbol for a type across rounds, so
   * holding any type as itself finds what a lookup would.
   *
   * @param type a type; must not be null
   * @return true where {@code type} is nested in a type that reads as an error type
   */
  public static boolean nestedInHidden(TypeElement type) {
    TypeElement outermost = outermost(type);
    return !outermost.equals(type) && outermost.asType().getKind() == TypeKind.ERROR;
  }

  /**
   * Why a refusal cannot generate for a type javac hides: what javac does not show, then {@link
   * #BECAUSE}.
   *
   * @param shown what javac shows of the type, as it follows "javac shows annotation processors",
   *     such as "none of its methods"; must not be null
   * @return the reason, as sentences (non-null)
   */
  public static String why(String shown) {
    Objects.requireNonNull(shown, "shown must not be null");
    return "javac shows annotation processors " + shown + ". " + BECAUSE;
  }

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
    Objects.requireNonNull(type, "type must not be null");
    Objects.requireNonNull(broughtByARound, "broughtByARound must not be null");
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
   * A type and each of its supertypes, once each, nearest first. Nothing is read beyond one that
   * reads as an error type, as javac shows none of its supertypes.
   *
   * @param types the round's type utilities; must not be null
   * @param type a class or interface type, or a type variable, whose bounds are read as its
   *     supertypes; must not be null
   * @return the types, {@code type} first; unmodifiable (non-null)
   */
  public static List<TypeMirror> hierarchyOf(Types types, TypeMirror type) {
    Objects.requireNonNull(types, "types must not be null");
    Objects.requireNonNull(type, "type must not be null");
    List<TypeMirror> met = new ArrayList<>(List.of(type));
    Set<Element> seen = new HashSet<>();
    // Grows as it is walked: each type adds the supertypes no earlier one had.
    for (int at = 0; at < met.size(); at++) {
      if (met.get(at) instanceof TypeVariable variable) {
        // directSupertypes fails the build on a bound missing from the classpath, unless javac has
        // been asked for its kind, which settles it as an error type.
        variable.getUpperBound().getKind();
      }
      types.directSupertypes(met.get(at)).stream()
          .filter(supertype -> seen.add(types.asElement(supertype)))
          .forEach(met::add);
    }
    return List.copyOf(met);
  }

  /**
   * Whether a type may have a method javac does not show: where it, or a supertype of it, reads as
   * an error type, as one javac hides does. A generated call to one of its methods may then have an
   * overload to bind that {@code Elements.getAllMembers} leaves out.
   *
   * @param types the round's type utilities; must not be null
   * @param type a class or interface type; must not be null
   * @return true where a method of {@code type} may be missing from what javac shows
   */
  public static boolean hidesMethods(Types types, TypeMirror type) {
    return hierarchyOf(types, type).stream().anyMatch(met -> met.getKind() == TypeKind.ERROR);
  }

  /**
   * What javac hides of a type that a generator reading a record's components needs, as its lenses,
   * Focus, getters, setters, folds, traversals and imports do, or empty where what javac shows is
   * enough: where the type is a record that declares no type parameter. javac hides the type
   * parameters, so one is seen only through a type variable a component names, or through type
   * arguments a type naming the record gives it, as a class file writes {@code LaterLine<String>}.
   * A type parameter seen neither way leaves no trace, so such a record is read as declaring none,
   * and its generated code names it raw.
   *
   * @param hidden a type javac hides; must not be null
   * @param namedWithArguments whether a record component of a type the processor read in the same
   *     round names {@code hidden} with type arguments
   * @return what javac hides that the generator needs, as it follows "javac shows annotation
   *     processors" in {@link #why}, or empty where the record's components are enough (non-null)
   */
  public static Optional<String> unreadableAsRecord(
      TypeElement hidden, boolean namedWithArguments) {
    Objects.requireNonNull(hidden, "hidden must not be null");
    if (hidden.getKind() != ElementKind.RECORD) {
      return Optional.of("none of its type parameters, supertypes or members");
    }
    if (hidden.getRecordComponents().stream()
        .flatMap(component -> WrittenType.partsOf(component.asType()))
        .anyMatch(part -> part.getKind() == TypeKind.TYPEVAR)) {
      return Optional.of("none of the type parameters its record components name");
    }
    return namedWithArguments
        ? Optional.of("none of the type parameters a type naming it gives arguments to")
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
    Objects.requireNonNull(refused, "refused must not be null");
    Objects.requireNonNull(hidden, "hidden must not be null");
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
   * error type, and for a type it hides finds none and throws. For a name it could not find it
   * throws too, or answers the file of the type the name was looked for in. So such an element is
   * neither asked about nor handed to javac's Filer, which asks about each element a generated file
   * names as its origin. A package, a module, and an element of a type that resolved, can be asked
   * about.
   *
   * @param element a type, a member, a package or a module; must not be null
   * @return false where the element is a type that reads as an error type, or a member of one
   */
  public static boolean placeable(Element element) {
    Objects.requireNonNull(element, "element must not be null");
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
    Objects.requireNonNull(type, "type must not be null");
    TypeElement outermost = type;
    while (outermost.getEnclosingElement() instanceof TypeElement enclosing) {
      outermost = enclosing;
    }
    return outermost;
  }
}
