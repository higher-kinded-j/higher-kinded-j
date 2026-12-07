// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.type.TypeFactory;
import io.swagger.v3.core.util.Json;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

@DisplayName("Types")
class TypesTest {

  private final TypeFactory types = Json.mapper().getTypeFactory();

  /** A sealed type whose variants reach its argument in different ways. */
  sealed interface Notice<T> permits Remark, Tagged, Keyed {}

  /** A step between, which reshapes the argument. */
  sealed interface Remark<U> extends Notice<List<U>> permits Comment {}

  record Comment<V>(List<V> about) implements Remark<V> {}

  record Tagged<W>(W[] tags) implements Notice<W[]> {}

  record Keyed<K>(Map<K, String> byKey) implements Notice<Map<K, String>> {}

  private static ResolvableType notice(ResolvableType argument) {
    return ResolvableType.forClassWithGenerics(Notice.class, argument);
  }

  @Test
  @DisplayName("Reads a reflective type as Spring does")
  void reflectiveType() {
    ResolvableType listOfStrings = ResolvableType.forClassWithGenerics(List.class, String.class);

    assertThat(Types.resolvable(listOfStrings.getType()).toString())
        .isEqualTo(listOfStrings.toString());
    assertThat(Types.resolvable(String.class).resolve()).isEqualTo(String.class);
  }

  @Test
  @DisplayName("Reads a Jackson JavaType with its type arguments")
  void javaType() {
    JavaType either =
        types.constructParametricType(
            Either.class,
            types.constructType(String.class),
            types.constructCollectionType(List.class, Integer.class));

    ResolvableType read = Types.resolvable(either);

    assertThat(read.resolve()).isEqualTo(Either.class);
    assertThat(read.getGeneric(0).resolve()).isEqualTo(String.class);
    assertThat(read.getGeneric(1).resolve()).isEqualTo(List.class);
    assertThat(read.getGeneric(1).getGeneric(0).resolve()).isEqualTo(Integer.class);
  }

  @Test
  @DisplayName("Reads a JavaType with no type arguments as its class")
  void plainJavaType() {
    assertThat(Types.resolvable(types.constructType(String.class)).resolve())
        .isEqualTo(String.class);
  }

  @Test
  @DisplayName("Reads a raw generic JavaType as its class, its arguments unresolved")
  void rawGeneric() {
    ResolvableType read = Types.resolvable(types.constructType(Either.class));

    assertThat(read.resolve()).isEqualTo(Either.class);
    assertThat(read.getGeneric(0).toClass()).isEqualTo(Object.class);
  }

  /** Has the three JavaType methods, so it is read like one; each test sets what they answer. */
  public static final class LookalikeType implements Type {
    private final Class<?> raw;
    private final int count;
    private final Object contained;

    LookalikeType(Class<?> raw, int count, Object contained) {
      this.raw = raw;
      this.count = count;
      this.contained = contained;
    }

    public Class<?> getRawClass() {
      if (raw == Void.class) {
        throw new IllegalStateException("broken");
      }
      return raw;
    }

    public int containedTypeCount() {
      return count;
    }

    public Object containedType(int index) {
      return contained;
    }

    public Object getContentType() {
      return null;
    }
  }

  /** A range of values that compare with their supertypes, the usual Comparable idiom. */
  record Span<T extends Comparable<? super T>>(T lo, T hi) {}

  @Test
  @DisplayName(
      "Reads arguments that are not types as Object, and a count that does not fit as none")
  void oddArguments() {
    ResolvableType notATypeArgument = Types.resolvable(new LookalikeType(List.class, 1, "x"));
    ResolvableType wrongCount = Types.resolvable(new LookalikeType(List.class, 2, String.class));

    assertThat(notATypeArgument.getGeneric(0).resolve()).isEqualTo(Object.class);
    assertThat(wrongCount.resolve()).isEqualTo(List.class);
    assertThat(wrongCount.getGeneric(0).resolve()).isNull();
  }

  @Test
  @DisplayName("Leaves a type unread when reading it fails")
  void failingRead() {
    assertThat(Types.resolvable(new LookalikeType(Void.class, 0, null)))
        .isSameAs(ResolvableType.NONE);
  }

  /** A lookup written once for any entity type, as a generic base controller is. */
  abstract static class Lookup<T> {
    abstract Either<String, List<T>> find();
  }

  static final class IntegerLookup extends Lookup<Integer> {
    @Override
    Either<String, List<Integer>> find() {
      return Either.left("none");
    }
  }

  @Test
  @DisplayName("Makes a type concrete, replacing each variable by what it resolves to")
  void concrete() throws Exception {
    ResolvableType declared =
        ResolvableType.forMethodReturnType(
            Lookup.class.getDeclaredMethod("find"), IntegerLookup.class);

    assertThat(Types.concrete(declared.getGeneric(1)).getTypeName())
        .isEqualTo("java.util.List<java.lang.Integer>");
    assertThat(Types.concrete(ResolvableType.forClass(String[].class)).getTypeName())
        .isEqualTo("java.lang.String[]");
    assertThat(Types.concrete(ResolvableType.forClass(List.class)).getTypeName())
        .isEqualTo("java.util.List<java.lang.Object>");
    assertThat(Types.concrete(ResolvableType.NONE)).isEqualTo(Object.class);
  }

  @Test
  @DisplayName("Ends an F-bounded type variable at its raw class")
  void fBounded() {
    assertThat(Types.concrete(ResolvableType.forClass(Enum.class)).getTypeName())
        .isEqualTo("java.lang.Enum<java.lang.Enum<java.lang.Enum>>");
    assertThat(Names.of(ResolvableType.forClass(Enum.class))).isEqualTo("Enum");
    assertThat(Names.describe(ResolvableType.forClass(Enum.class))).isEqualTo("Enum");
  }

  @Test
  @DisplayName("Ends a variable that names itself through a wildcard")
  void wildcardBound() {
    ResolvableType span = ResolvableType.forClass(Span.class);

    assertThat(Types.concrete(span).getTypeName()).startsWith(Span.class.getName() + "<");
    assertThat(Names.of(span)).isEqualTo("Span");
    assertThat(Names.of(span.getGeneric(0))).startsWith("Comparable");
    assertThat(Names.describe(span.getGeneric(0))).startsWith("Comparable");
  }

  @Test
  @DisplayName("Reads a Jackson array type with its element's type arguments")
  void javaArrayType() {
    JavaType array =
        types.constructArrayType(types.constructCollectionType(List.class, String.class));

    assertThat(Types.concrete(Types.resolvable(array)).getTypeName())
        .isEqualTo("java.util.List<java.lang.String>[]");
  }

  @Test
  @DisplayName("Keeps a generic array component's type arguments")
  void genericArray() {
    ResolvableType listOfStrings = ResolvableType.forClassWithGenerics(List.class, String.class);

    assertThat(Types.concrete(ResolvableType.forArrayComponent(listOfStrings)).getTypeName())
        .isEqualTo("java.util.List<java.lang.String>[]");
  }

  @Test
  @DisplayName("Leaves any other kind of type unread")
  void unknownType() {
    Type stranger = new Type() {};

    assertThat(Types.resolvable(stranger)).isSameAs(ResolvableType.NONE);
  }

  @Test
  @DisplayName("Gives a permitted subclass the type arguments its declared supertype fixes")
  void asSubtype() {
    ResolvableType ofStrings =
        notice(ResolvableType.forClassWithGenerics(List.class, String.class));
    ResolvableType ofIntegers = notice(ResolvableType.forClass(Integer[].class));
    ResolvableType byLong =
        notice(ResolvableType.forClassWithGenerics(Map.class, Long.class, String.class));

    assertThat(Types.asSubtype(ofStrings, Comment.class).getGeneric(0).resolve())
        .isEqualTo(String.class);
    assertThat(Types.asSubtype(ofIntegers, Tagged.class).getGeneric(0).resolve())
        .isEqualTo(Integer.class);
    assertThat(Types.asSubtype(byLong, Keyed.class).getGeneric(0).resolve()).isEqualTo(Long.class);
    assertThat(Types.asSubtype(ofStrings, Notice.class)).isSameAs(ofStrings);
  }

  @Test
  @DisplayName("Reads a permitted subclass as its class when the declared type fixes nothing of it")
  void asSubtypeUnfixed() {
    ResolvableType ofStrings =
        notice(ResolvableType.forClassWithGenerics(List.class, String.class));

    // An argument of another shape, an open one, and a supertype that is not generic
    assertThat(Types.asSubtype(ofStrings, Tagged.class).getType()).isEqualTo(Tagged.class);
    assertThat(
            Types.asSubtype(notice(ResolvableType.forClass(String.class)), Comment.class).getType())
        .isEqualTo(Comment.class);
    assertThat(Types.asSubtype(ResolvableType.forClass(Notice.class), Comment.class).getType())
        .isEqualTo(Comment.class);
    assertThat(Types.asSubtype(ResolvableType.forClass(Object.class), Comment.class).getType())
        .isEqualTo(Comment.class);
  }
}
