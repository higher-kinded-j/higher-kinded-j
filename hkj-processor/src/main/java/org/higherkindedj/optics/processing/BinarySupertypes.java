// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/** The class files crossed in one scan, stopping at each declaration in source. */
final class BinarySupertypes {
  private final Elements elements;
  private final Set<TypeElement> crossed = new HashSet<>();

  BinarySupertypes(Elements elements) {
    this.elements = elements;
  }

  void follow(TypeElement start, Consumer<TypeElement> reached) {
    var pending = new ArrayDeque<TypeElement>();
    pending.add(start);
    while (!pending.isEmpty()) {
      TypeElement type = pending.remove();
      if (!crossed.add(type)) {
        continue;
      }
      parents(type)
          .map(parent -> (TypeElement) parent.asElement())
          .forEach(
              parent -> {
                if (ProcessorUtils.compiledFromSource(elements, parent)) {
                  reached.accept(parent);
                } else {
                  // The name resolved above. Cross its declaration without opening its members.
                  pending.add(parent);
                }
              });
    }
  }

  /** Resolved links, retaining arguments for a spec that compares parameterised types. */
  Stream<DeclaredType> parents(TypeElement type) {
    return Stream.concat(Stream.of(type.getSuperclass()), type.getInterfaces().stream())
        .filter(parent -> declared(parent).isPresent())
        .map(DeclaredType.class::cast);
  }

  /**
   * The declaration a superclass or an interface names, or empty where javac resolves the name to
   * no such declaration. Asking javac for the kind of an unresolved parent can hide it even after
   * its writer runs, so only a name javac resolves to this declaration counts. A same-named type in
   * another module is no substitute, and asking the parent for its module also hides a missing
   * type.
   */
  Optional<TypeElement> declared(TypeMirror parent) {
    return Optional.of(parent)
        .filter(DeclaredType.class::isInstance)
        .map(named -> (TypeElement) ((DeclaredType) named).asElement())
        .filter(named -> named.equals(elements.getTypeElement(named.getQualifiedName())));
  }
}
