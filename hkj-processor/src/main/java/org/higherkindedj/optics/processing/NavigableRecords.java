// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;

/**
 * The records whose Focus class a navigator works out from their components rather than reads, by
 * qualified name: those this round generates for, none of whose Focus classes is written yet, and
 * those an earlier round wrote one for that may name a type javac hides.
 *
 * @param generating the records this round generates for
 * @param navigatedEarlier the records an earlier round generated for, each with the components its
 *     Focus class gave a navigator
 */
record NavigableRecords(Set<String> generating, Map<String, Set<String>> navigatedEarlier) {

  NavigableRecords {
    generating = Set.copyOf(generating);
    navigatedEarlier =
        navigatedEarlier.entrySet().stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
  }

  /** Whether a record is one of these. */
  boolean contains(TypeElement record) {
    String name = record.getQualifiedName().toString();
    return generating.contains(name) || navigatedEarlier.containsKey(name);
  }

  /**
   * Whether the Focus class of one of these records may give a component a navigator: always for
   * one this round generates, which the analysis then decides, and for one an earlier round
   * generated, only where that round gave it one.
   */
  boolean mayNavigate(TypeElement record, RecordComponentElement component) {
    String name = record.getQualifiedName().toString();
    return generating.contains(name)
        || navigatedEarlier.get(name).contains(component.getSimpleName().toString());
  }
}
