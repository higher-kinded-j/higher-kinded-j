// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What the type utilities leave to the compiler. What they answer themselves, for a class an
 * importer generates, is tested over real specs in {@link ImportOpticsRoundsTest}.
 */
@DisplayName("CompanionAwareTypes - the compiler's type utilities, but for a generated class")
class CompanionAwareTypesTest {

  /** A question the compiler was asked, and what it answered. */
  private record Call(Method question, List<Object> arguments, Object answer) {}

  private final List<Call> calls = new ArrayList<>();

  private final Types compiler =
      (Types)
          Proxy.newProxyInstance(
              Types.class.getClassLoader(),
              new Class<?>[] {Types.class},
              (target, method, arguments) -> {
                Object answer = valueOf(method.getReturnType());
                calls.add(
                    new Call(method, arguments == null ? List.of() : List.of(arguments), answer));
                return answer;
              });

  /** Some value of a type the compiler's questions take or give. */
  private static Object valueOf(Class<?> type) {
    if (type == boolean.class) {
      return true;
    }
    if (type == TypeKind.class) {
      return TypeKind.INT;
    }
    if (type == TypeMirror[].class) {
      return new TypeMirror[0];
    }
    return type == List.class ? List.of() : model(type, TypeKind.DECLARED);
  }

  /** A type or an element that gives its kind, and is equal to itself alone. */
  private static Object model(Class<?> type, TypeKind kind) {
    return Proxy.newProxyInstance(
        type.getClassLoader(),
        new Class<?>[] {type},
        (target, method, arguments) ->
            switch (method.getName()) {
              case "getKind" -> kind;
              case "equals" -> target == arguments[0];
              case "hashCode" -> System.identityHashCode(target);
              case "toString" -> type.getSimpleName() + " of kind " + kind;
              default -> throw new AssertionError(method.getName());
            });
  }

  static Stream<Named<Method>> questions() {
    return Arrays.stream(Types.class.getMethods())
        .map(question -> Named.of(question.getName(), question));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("questions")
  @DisplayName("passes a question that names no generated class on to the compiler")
  void passesOn(Method question) throws Exception {
    Object[] arguments =
        Arrays.stream(question.getParameterTypes()).map(CompanionAwareTypesTest::valueOf).toArray();

    Object answer = question.invoke(new CompanionAwareTypes(compiler, _ -> false), arguments);

    assertThat(calls).containsExactly(new Call(question, List.of(arguments), answer));
  }

  @ParameterizedTest
  @EnumSource(names = {"ERROR", "TYPEVAR", "WILDCARD"})
  @DisplayName("leaves a generated class to the compiler beside a type its name cannot settle")
  void leavesAnOpenTypeToTheCompiler(TypeKind kind) {
    TypeMirror generated = (TypeMirror) model(TypeMirror.class, TypeKind.ERROR);
    TypeMirror open = (TypeMirror) model(TypeMirror.class, kind);
    CompanionAwareTypes types = new CompanionAwareTypes(compiler, generated::equals);

    assertThat(types.isAssignable(generated, open)).isTrue();
    assertThat(types.isAssignable(open, generated)).isTrue();
    assertThat(types.isSubtype(generated, open)).isTrue();
    assertThat(types.isSubtype(open, generated)).isTrue();

    assertThat(calls)
        .extracting(Call::arguments)
        .containsExactly(
            List.of(generated, open),
            List.of(open, generated),
            List.of(generated, open),
            List.of(open, generated));
  }
}
