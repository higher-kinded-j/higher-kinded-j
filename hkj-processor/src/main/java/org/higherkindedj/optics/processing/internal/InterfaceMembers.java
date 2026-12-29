// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;

/**
 * The methods a spec interface has, its own and those it inherits from the interfaces it extends,
 * as a processor that reads shared declarations off mix-ins reads them.
 *
 * @since 0.7.0
 */
public final class InterfaceMembers {

  private InterfaceMembers() {}

  /**
   * The methods of an interface: its own declared methods plus everything inherited from the
   * interfaces it extends, with Java's own precedence. An override hides its parents, and javac
   * itself rejects genuinely conflicting parents. Interface statics and privates are not inherited,
   * and {@code Object}'s members are filtered by kind. Two interfaces neither of which extends the
   * other may each declare a method of one name, and both are listed.
   *
   * <p>In declaration order: the interface's own methods as it declares them, then each
   * superinterface's in the order the {@code extends} clause names them, depth first, so everything
   * one clause brings in comes before the next clause's, and an interface reached twice is read
   * where it is first reached. The order reaches what is generated, and {@code getAllMembers} does
   * not specify one, so it is imposed rather than relied upon.
   *
   * @param elements the round's element utilities; must not be null
   * @param type an interface; must not be null
   * @return its methods, in declaration order (non-null)
   */
  public static List<ExecutableElement> methodsOf(Elements elements, TypeElement type) {
    Objects.requireNonNull(elements, "elements must not be null");
    Objects.requireNonNull(type, "type must not be null");
    Map<ExecutableElement, Integer> positions = new HashMap<>();
    numberDeclarations(type, new HashSet<>(), positions);
    return ElementFilter.methodsIn(elements.getAllMembers(type)).stream()
        .filter(method -> method.getEnclosingElement().getKind() == ElementKind.INTERFACE)
        .sorted(Comparator.comparing(positions::get))
        .toList();
  }

  /**
   * Numbers the methods {@code type} declares, then those of each superinterface in turn, in the
   * order {@link #methodsOf} lists them. Every member {@code getAllMembers} returns is declared
   * somewhere on this walk, since an interface acquires members only from its superinterfaces.
   */
  private static void numberDeclarations(
      TypeElement type, Set<TypeElement> visited, Map<ExecutableElement, Integer> positions) {
    if (!visited.add(type)) {
      return;
    }
    for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
      positions.put(method, positions.size());
    }
    for (TypeMirror parent : type.getInterfaces()) {
      numberDeclarations((TypeElement) ((DeclaredType) parent).asElement(), visited, positions);
    }
  }
}
