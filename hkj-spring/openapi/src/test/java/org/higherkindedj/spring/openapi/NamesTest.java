// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

@DisplayName("Names")
class NamesTest {

  @Test
  @DisplayName("Writes a type by simple names, with its type arguments")
  void simpleNames() {
    assertThat(Names.of(ResolvableType.forClass(String.class))).isEqualTo("String");
    assertThat(
            Names.of(
                ResolvableType.forClassWithGenerics(
                    Map.class,
                    ResolvableType.forClass(String.class),
                    ResolvableType.forClassWithGenerics(NonEmptyList.class, Integer.class))))
        .isEqualTo("Map<String, NonEmptyList<Integer>>");
  }

  @Test
  @DisplayName("Describes a collection or an array as a list of its element")
  void describe() {
    assertThat(
            Names.describe(ResolvableType.forClassWithGenerics(NonEmptyList.class, String.class)))
        .isEqualTo("a list of String");
    assertThat(Names.describe(ResolvableType.forClass(Integer[].class)))
        .isEqualTo("a list of Integer");
    assertThat(Names.describe(ResolvableType.forClass(String.class))).isEqualTo("String");
  }

  @Test
  @DisplayName("Joins names with commas and a final or")
  void either() {
    assertThat(Names.either(List.of())).isEmpty();
    assertThat(Names.either(List.of("A"))).isEqualTo("A");
    assertThat(Names.either(List.of("A", "B", "C"))).isEqualTo("A, B or C");
  }

  @Test
  @DisplayName("Writes an array, an unresolved type and an anonymous class")
  void unusualTypes() {
    Object anonymous = new Object() {};

    assertThat(Names.of(ResolvableType.forClass(String[].class))).isEqualTo("String[]");
    assertThat(Names.of(ResolvableType.forClass(List.class).getGeneric(0))).isEqualTo("Object");
    assertThat(Names.of(ResolvableType.forClass(anonymous.getClass())))
        .isEqualTo(anonymous.getClass().getName());
  }
}
