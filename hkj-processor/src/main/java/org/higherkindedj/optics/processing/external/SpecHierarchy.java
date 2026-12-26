// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * How a spec interface reaches {@code OpticsSpec<S>}, and the interfaces it extends on the way.
 *
 * <p>A spec is an interface that reaches {@code OpticsSpec}, in its own {@code extends} clause or
 * through an interface it extends. Every other interface it reaches is a mix-in, whose optic
 * methods the spec has as its own.
 *
 * <p>Two walks answer two questions. {@link #superInterfaces} and {@link #isSpecInterface} read
 * declarations alone, and may be asked in a round where a type is still missing: javac keeps its
 * first answer about the supertypes of a type read from a class file for the rest of the
 * compilation, so asking {@link Types} for them that early would leave the answer short in every
 * later round. {@link #opticsSpecOf} asks {@link Types}, which binds the type arguments on the way,
 * and is for a spec whose every interface resolves.
 */
public final class SpecHierarchy {

  private static final String OPTICS_SPEC_FQN = "org.higherkindedj.optics.annotations.OpticsSpec";

  private SpecHierarchy() {}

  /**
   * Whether a type is a spec interface: an interface reaching {@code OpticsSpec}, itself or through
   * an interface it extends.
   *
   * @param type the type to ask about
   * @return true for a spec interface
   */
  public static boolean isSpecInterface(TypeElement type) {
    return type.getKind() == ElementKind.INTERFACE
        && superInterfaces(type).stream().anyMatch(SpecHierarchy::isOpticsSpec);
  }

  /** Whether a type is {@code OpticsSpec} itself. */
  private static boolean isOpticsSpec(TypeElement type) {
    return type.getQualifiedName().contentEquals(OPTICS_SPEC_FQN);
  }

  /**
   * The interfaces a type inherits, directly or through another, each once, nearest first and in
   * the order the clauses name them. Read off the declarations, as the class description says.
   *
   * @param type the type to read
   * @return its super-interfaces, {@code OpticsSpec} included where it reaches it (non-null)
   */
  public static List<TypeElement> superInterfaces(TypeElement type) {
    List<TypeElement> met = new ArrayList<>(extendedBy(type));
    Set<TypeElement> found = new LinkedHashSet<>();
    // Grows as it is walked: each interface adds the ones it extends.
    for (int at = 0; at < met.size(); at++) {
      TypeElement current = met.get(at);
      if (found.add(current)) {
        met.addAll(extendedBy(current));
      }
    }
    return List.copyOf(found);
  }

  /**
   * The {@code OpticsSpec} a type reaches through its supertypes, under the type arguments it is
   * reached with, or empty where it reaches none. The type itself is not asked, and each supertype
   * is walked once however many paths lead to it. A clause the type declares itself is found before
   * one it reaches through another.
   *
   * @param types the type utilities from the processing environment
   * @param type the type to read
   * @return the clause, or empty (non-null)
   */
  public static Optional<DeclaredType> opticsSpecOf(Types types, TypeElement type) {
    Deque<TypeMirror> pending = new ArrayDeque<>(List.of(type.asType()));
    Set<Element> walked = new HashSet<>();
    while (!pending.isEmpty()) {
      for (TypeMirror supertype : types.directSupertypes(pending.pop())) {
        // The supertypes of a class or interface are classes or interfaces.
        DeclaredType declared = (DeclaredType) supertype;
        TypeElement element = (TypeElement) declared.asElement();
        if (isOpticsSpec(element)) {
          return Optional.of(declared);
        }
        if (walked.add(element)) {
          pending.add(declared);
        }
      }
    }
    return Optional.empty();
  }

  /**
   * The interfaces a type's own {@code extends} clause names that lead to one it inherits: the
   * inherited interface itself, and each that extends it in turn. Read off the declarations, as the
   * class description says.
   *
   * @param type the type whose clause is wanted
   * @param inherited one of its {@link #superInterfaces}
   * @return the interfaces the clause names, in its order (non-null)
   */
  public static List<TypeElement> extendedToReach(TypeElement type, TypeElement inherited) {
    return extendedBy(type).stream().filter(named -> reaches(named, inherited)).toList();
  }

  /**
   * The interfaces a spec can stop extending to be rid of one it inherits, as {@link
   * #extendedToReach} gives them, or none where it would then be no spec: one that reaches {@code
   * OpticsSpec} through them alone.
   *
   * @param spec the spec interface
   * @param inherited one of its {@link #superInterfaces}
   * @return the interfaces to leave off, in the order its clause names them (non-null)
   */
  static List<TypeElement> removableToLose(TypeElement spec, TypeElement inherited) {
    List<TypeElement> leading = extendedToReach(spec, inherited);
    boolean staysASpec =
        extendedBy(spec).stream()
            .filter(named -> !leading.contains(named))
            .anyMatch(named -> isOpticsSpec(named) || isSpecInterface(named));
    return staysASpec ? leading : List.of();
  }

  /**
   * Whether a spec declares {@code OpticsSpec} in its own {@code extends} clause, rather than
   * reaching it through an interface it extends.
   */
  static boolean declaresOpticsSpec(TypeElement spec) {
    return extendedBy(spec).stream().anyMatch(SpecHierarchy::isOpticsSpec);
  }

  /**
   * The first raw clause on the way from a spec to an interface it inherits, or empty where every
   * clause names its type arguments.
   *
   * <p>Rawness erases everything beyond it: a spec extending a raw {@code Mid} reads erased members
   * from the {@code Identified<S>} above it, though {@code Mid} names that one's argument. The
   * first raw clause is the one to correct, and no later one can stand in for it.
   *
   * @param spec the spec interface, whose every super-interface resolves
   * @param inherited an interface it inherits
   * @return the clause, with the interface that writes it
   */
  static Optional<ExtendsClause> rawClauseTo(TypeElement spec, TypeElement inherited) {
    return clausesTo(spec, inherited)
        .filter(clause -> ProcessorUtils.isRaw(clause.written()))
        .map(clause -> new ExtendsClause(clause.extender(), clause.named()))
        .findFirst();
  }

  /**
   * The clauses that give the type parameters of an inherited interface their arguments: each one
   * naming type arguments on a way from a spec to it, whichever of them is at fault where the
   * outcome is wrong.
   *
   * @param spec the spec interface, whose every super-interface resolves
   * @param inherited an interface it inherits
   * @return the clauses, the nearest first (non-null)
   */
  static List<Clause> clausesNamingArgumentsTo(TypeElement spec, TypeElement inherited) {
    return clausesTo(spec, inherited)
        .filter(clause -> !clause.written().getTypeArguments().isEmpty())
        .toList();
  }

  /** The clauses on every way from a type to an interface it inherits, the nearest first. */
  private static Stream<Clause> clausesTo(TypeElement type, TypeElement inherited) {
    return Stream.concat(Stream.of(type), superInterfaces(type).stream())
        .flatMap(SpecHierarchy::clausesOf)
        .filter(clause -> reaches(clause.named(), inherited));
  }

  private static boolean reaches(TypeElement type, TypeElement inherited) {
    return type.equals(inherited) || superInterfaces(type).contains(inherited);
  }

  private static List<TypeElement> extendedBy(TypeElement type) {
    return clausesOf(type).map(Clause::named).toList();
  }

  /**
   * The clauses a type writes itself.
   *
   * <p>Nothing is asked of a clause here but the interface it names. One a class file writes may
   * name a type javac has not found, and asking javac for that type's parameters, as asking whether
   * the clause is raw does, stops the compilation.
   */
  private static Stream<Clause> clausesOf(TypeElement extender) {
    // A super-interface is a class or interface type, one that does not resolve included.
    return extender.getInterfaces().stream()
        .map(written -> new Clause(extender, (DeclaredType) written));
  }

  /**
   * An {@code extends} clause, by the two interfaces it joins.
   *
   * @param extender the interface that writes the clause
   * @param named the interface it names
   */
  record ExtendsClause(TypeElement extender, TypeElement named) {}

  /**
   * An {@code extends} clause as it is written.
   *
   * @param extender the interface that writes the clause
   * @param written the type it names, with its type arguments
   */
  record Clause(TypeElement extender, DeclaredType written) {

    TypeElement named() {
      return (TypeElement) written.asElement();
    }
  }
}
