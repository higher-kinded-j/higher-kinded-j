// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.Optional;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/**
 * What the generated client does with a type javac could not resolve, decided once for every place
 * that asks: the wait for a later round, the refusal of a client that cannot have the type, and the
 * type javac hides though a round brought it, which is neither waited for nor missing. {@link
 * Copying} decides the same for each annotation a declaration the client restates carries.
 *
 * <p>The types are those the client restates in its signatures, and those it reads to restate the
 * rest: an interface it extends, an annotation through which a base may carry the type-level
 * {@code @HttpExchange} the native interface restates, and the class an {@code @OnStatus} maps a
 * status to. javac hands over such a class written in source with no type when it could not resolve
 * it, so there the wait is {@link Copying}'s, which reads the provenance the same way.
 *
 * <p>A type javac hides is decided first, as {@link HiddenTypes} says, whoever names it. For any
 * other, the decision is read from whether the declaration naming the type, its writer, was read
 * from source or from a class file, as {@link ClassFiles#readFrom} says. A later round can resolve
 * only what source names, and javac reports in source a name it could not resolve. A class file can
 * name a type its own module could see and this compilation cannot, and javac reports nothing about
 * it, or one a later round brings, which javac then hides. The processor refuses the client for
 * such a type that no round brings, wherever it reads one: the method's error type, an
 * {@code @OnStatus} error type, a type the success type, a parameter's type or a bound of the
 * method's own type parameter names at any depth, and the annotation through which a base may carry
 * {@code @HttpExchange}. The generated client would otherwise fail to compile.
 *
 * @param classFiles the compilation's class files
 * @param hidden the types javac hides though a round has brought them
 */
record Restating(ClassFiles classFiles, HiddenTypes hidden) {

  private static final Restate RESTATE = new Restate();

  /** What the generated client does with one type. */
  sealed interface Decision permits Restate, Await, Refuse, Hidden {}

  /**
   * javac resolved the type itself, so the client restates it, or reads it, as it stands. A type
   * made of others, such as a parameterised type or an array, may still name one javac could not
   * resolve, and a caller that restates the parts asks about each.
   */
  record Restate() implements Decision {}

  /** The client waits for a later round to bring {@code missing}, which source names. */
  record Await(DeclaredType missing) implements Decision {}

  /**
   * The client cannot have {@code missing}, which a class file names, unless a later round brings
   * it. Another processor may write it, and nothing tells one it will from one a dependency should
   * have supplied, so a client refused for nothing else is read again each round, as {@link
   * Reports#mayLift} says. javac hides such a type once a round has brought it, and the next
   * decision is {@link Hidden}. One no round brings is refused in the last, as missing from the
   * classpath.
   */
  record Refuse(DeclaredType missing) implements Decision {}

  /**
   * No round shows more than the name of {@code type}, which javac hides though a round brought
   * {@code written}, the top-level type a processor wrote that it belongs to, as {@link
   * HiddenTypes} says. Once a round has brought it, the client neither waits for it nor takes it
   * for one the classpath lacks, whether source or a class file names it: it restates it by name,
   * and is refused where it reads more of it.
   */
  record Hidden(DeclaredType type, TypeElement written) implements Decision {}

  /**
   * What the generated client does with {@code type} itself, which {@code writer} names: one javac
   * resolved is restated; one it hides is {@link Hidden}, whoever names it; any other it could not
   * resolve is waited for where the writer is source, and refused where the writer is a class file.
   *
   * @param type the type as its writer names it
   * @param writer the declaration naming it: a method, for a type its signature or annotations
   *     name; or a type, for one the bounds of its type parameters, its {@code extends} clause or
   *     its annotations name, or one a method it declares names, as {@link ClientMethods#writtenAt}
   *     finds it
   * @return the decision
   */
  Decision decide(TypeMirror type, Element writer) {
    if (type.getKind() != TypeKind.ERROR) {
      return RESTATE;
    }
    DeclaredType missing = (DeclaredType) type;
    Optional<TypeElement> hiding = hidden.hiding(type);
    if (hiding.isPresent()) {
      return new Hidden(missing, hiding.get());
    }
    return classFiles.readFrom(writer) ? new Refuse(missing) : new Await(missing);
  }
}
