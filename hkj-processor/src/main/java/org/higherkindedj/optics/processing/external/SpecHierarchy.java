// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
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
    return reached(type).stream().map(Reached::type).toList();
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
   * The interface a type's own {@code extends} clause names on the shortest way to one it inherits:
   * the inherited interface itself, or the one that brings it in. Read off the declarations, as the
   * class description says.
   *
   * @param type the type whose clause is wanted
   * @param inherited one of its {@link #superInterfaces}
   * @return the interface the clause names (non-null)
   */
  public static TypeElement extendedToReach(TypeElement type, TypeElement inherited) {
    return waysTo(type, inherited).findFirst().orElseThrow().getFirst().named();
  }

  /**
   * Whether a spec declares {@code OpticsSpec} in its own {@code extends} clause, rather than
   * reaching it through an interface it extends.
   */
  static boolean declaresOpticsSpec(TypeElement spec) {
    return spec.getInterfaces().stream()
        .anyMatch(clause -> isOpticsSpec((TypeElement) ((DeclaredType) clause).asElement()));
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
    return clauseTo(spec, inherited, ProcessorUtils::isRaw);
  }

  /**
   * The first clause on the way from a spec to an interface it inherits that names a raw type,
   * among its type arguments or as the interface it extends.
   *
   * @param spec the spec interface, whose every super-interface resolves
   * @param inherited an interface it inherits
   * @return the clause, with the interface that writes it, or empty where none names one
   */
  static Optional<ExtendsClause> clauseNamingRawTo(TypeElement spec, TypeElement inherited) {
    return clauseTo(spec, inherited, written -> ProcessorUtils.firstRawIn(written) != null);
  }

  private static Optional<ExtendsClause> clauseTo(
      TypeElement spec, TypeElement inherited, Predicate<DeclaredType> wanted) {
    return waysTo(spec, inherited)
        .flatMap(List::stream)
        .filter(clause -> wanted.test(clause.written()))
        .map(clause -> new ExtendsClause(clause.extender(), clause.named()))
        .findFirst();
  }

  /** The clauses that lead from a type to an interface it inherits, or nothing for any other. */
  private static Stream<List<Clause>> waysTo(TypeElement type, TypeElement inherited) {
    return reached(type).stream()
        .filter(reached -> reached.type().equals(inherited))
        .map(Reached::way);
  }

  /**
   * An {@code extends} clause, by the two interfaces it joins.
   *
   * @param extender the interface that writes the clause
   * @param named the interface it names
   */
  record ExtendsClause(TypeElement extender, TypeElement named) {}

  /** An {@code extends} clause as {@code extender} writes it. */
  private record Clause(TypeElement extender, DeclaredType written) {

    TypeElement named() {
      return (TypeElement) written.asElement();
    }
  }

  /** An interface a type inherits, and the clauses that lead to it, the type's own first. */
  private record Reached(TypeElement type, List<Clause> way) {}

  /**
   * The interfaces a type inherits, breadth first, so each is met by the shortest way to it.
   *
   * <p>Nothing is asked of a clause here but the interface it names. One a class file writes may
   * name a type javac has not found, and asking javac for that type's parameters, as asking whether
   * the clause is raw does, stops the compilation.
   */
  private static List<Reached> reached(TypeElement start) {
    List<Reached> met = new ArrayList<>(clausesOf(new Reached(start, List.of())));
    List<Reached> found = new ArrayList<>();
    Set<Element> seen = new HashSet<>();
    // Grows as it is walked: each interface adds the ones it extends.
    for (int at = 0; at < met.size(); at++) {
      Reached current = met.get(at);
      if (seen.add(current.type())) {
        found.add(current);
        met.addAll(clausesOf(current));
      }
    }
    return List.copyOf(found);
  }

  private static List<Reached> clausesOf(Reached extender) {
    return extender.type().getInterfaces().stream()
        // A super-interface is a class or interface type, one that does not resolve included.
        .map(written -> new Clause(extender.type(), (DeclaredType) written))
        .map(
            clause ->
                new Reached(
                    clause.named(),
                    Stream.concat(extender.way().stream(), Stream.of(clause)).toList()))
        .toList();
  }
}
