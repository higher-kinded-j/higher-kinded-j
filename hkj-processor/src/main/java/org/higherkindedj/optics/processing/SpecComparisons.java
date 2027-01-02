// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.internal.WrittenType;

/**
 * The declaration paths available to a spec in this round. Asking javac for a subtype through a
 * class file too soon can leave the answer false even after another processor writes the missing
 * parent. A path already present suffices, even if a different parent is missing.
 */
final class SpecComparisons {
  private final BinarySupertypes binary;
  private final Types types;
  private final WaitingImporters waiting;
  // A declaration has the same parents for every use in this read. Never carry it into another
  // round.
  private final Map<TypeElement, Boolean> pending = new HashMap<>();

  SpecComparisons(Elements elements, Types types, WaitingImporters waiting) {
    binary = new BinarySupertypes(elements);
    this.types = types;
    this.waiting = waiting;
  }

  /**
   * Answers only where subtyping and assignment agree. False means no path this round, so a silent
   * read can try again. Empty leaves the original question to javac, in particular where assignment
   * may use an unchecked conversion.
   */
  Optional<Boolean> answer(TypeMirror from, TypeMirror to) {
    if (!(from instanceof DeclaredType)
        || !(to instanceof DeclaredType)
        || WrittenType.partsOf(from).noneMatch(this::pending)) {
      return Optional.empty();
    }
    return reaches(from, to, new HashSet<>());
  }

  private boolean pending(TypeMirror part) {
    if (part.getKind() != TypeKind.DECLARED) {
      return false;
    }
    var declaration = (TypeElement) ((DeclaredType) part).asElement();
    return pending.computeIfAbsent(declaration, ignored -> waiting.missingSupertype(part));
  }

  private Optional<Boolean> reaches(TypeMirror from, TypeMirror to, Set<TypeElement> path) {
    if (!(from instanceof DeclaredType actual)
        || !(to instanceof DeclaredType target)
        || from.getKind() != TypeKind.DECLARED
        || to.getKind() != TypeKind.DECLARED) {
      return Optional.empty();
    }
    if (types.isSameType(actual, target)
        || ((TypeElement) target.asElement())
            .getQualifiedName()
            .contentEquals("java.lang.Object")) {
      return Optional.of(true);
    }
    TypeElement declaration = (TypeElement) actual.asElement();
    if (declaration.getTypeParameters().size() != actual.getTypeArguments().size()) {
      return Optional.empty();
    }
    if (actual.getEnclosingType() instanceof DeclaredType
        || target.getEnclosingType() instanceof DeclaredType) {
      return Optional.empty();
    }
    if (declaration.equals(target.asElement())) {
      return arguments(actual, target);
    }
    if (!path.add(declaration)) {
      return Optional.empty();
    }
    // A diamond can reach the same declaration with different bindings. Guard only this path.
    Optional<Boolean> result = Optional.of(false);
    for (DeclaredType parent : binary.parents(declaration).toList()) {
      var match = reaches(bind(actual, parent), target, new HashSet<>(path));
      if (match.orElse(false)) {
        return match;
      }
      if (match.isEmpty()) {
        result = Optional.empty();
      }
    }
    return result;
  }

  /** Arguments are invariant unless the requested argument has a wildcard bound. */
  private Optional<Boolean> arguments(DeclaredType actual, DeclaredType target) {
    var required = target.getTypeArguments();
    if (required.isEmpty()) {
      return Optional.of(true);
    }
    var supplied = actual.getTypeArguments();
    for (int i = 0; i < required.size(); i++) {
      TypeMirror value = supplied.get(i);
      TypeMirror goal = required.get(i);
      if (types.isSameType(value, goal)) {
        continue;
      }
      if (value instanceof WildcardType || value instanceof TypeVariable) {
        return Optional.empty();
      }
      if (!(goal instanceof WildcardType bound)) {
        return Optional.empty();
      }
      Optional<Boolean> fits = Optional.of(true);
      if (bound.getExtendsBound() != null) {
        fits = reaches(value, bound.getExtendsBound(), new HashSet<>());
      } else if (bound.getSuperBound() != null) {
        fits = reaches(bound.getSuperBound(), value, new HashSet<>());
      }
      if (!fits.orElse(false)) {
        return fits;
      }
    }
    return Optional.of(true);
  }

  /** Bind the parameters of a declared parent without asking javac for direct supertypes. */
  private TypeMirror bind(DeclaredType self, TypeMirror type) {
    if (type instanceof TypeVariable variable) {
      int index =
          ((TypeElement) self.asElement()).getTypeParameters().indexOf(variable.asElement());
      return index < 0 ? type : self.getTypeArguments().get(index);
    }
    if (type instanceof DeclaredType parent
        && !parent.getTypeArguments().isEmpty()
        && parent.getEnclosingType().getKind() == TypeKind.NONE) {
      TypeMirror[] arguments =
          parent.getTypeArguments().stream()
              .map(argument -> bind(self, argument))
              .toArray(TypeMirror[]::new);
      return types.getDeclaredType((TypeElement) parent.asElement(), arguments);
    }
    return type;
  }
}
