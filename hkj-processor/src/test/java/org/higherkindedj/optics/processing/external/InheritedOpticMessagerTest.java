// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Where {@link InheritedOpticMessager} sends a message and how it words it. {@code SpecMixinTest}
 * reads the messages of whole compilations; this holds each form of the call to the same answer.
 */
@DisplayName("InheritedOpticMessager")
class InheritedOpticMessagerTest {

  /** One message as the compiler's messager is given it. */
  private record Sent(Kind kind, String message, List<Object> at) {}

  private static final TypeElement MIXIN =
      fake(TypeElement.class, Map.of("getSimpleName", name("Identified")));
  private static final TypeElement SPEC =
      fake(TypeElement.class, Map.of("getSimpleName", name("OrderOpticsSpec")));
  private static final ExecutableElement METHOD =
      fake(
          ExecutableElement.class,
          Map.of("getSimpleName", name("id"), "getEnclosingElement", MIXIN));

  private static List<Sent> sent(Consumer<Messager> report) {
    List<Sent> sent = new ArrayList<>();
    Messager compiler =
        (Messager)
            Proxy.newProxyInstance(
                InheritedOpticMessagerTest.class.getClassLoader(),
                new Class<?>[] {Messager.class},
                (_, _, args) -> {
                  List<Object> given = Arrays.asList(args);
                  sent.add(
                      new Sent(
                          (Kind) given.get(0),
                          given.get(1).toString(),
                          given.subList(2, given.size())));
                  return null;
                });
    report.accept(new InheritedOpticMessager(compiler, SPEC, METHOD, "Lens<Order, Long> id()"));
    return sent;
  }

  static Stream<Arguments> everyForm() {
    return Stream.<Arguments>of(
        form("nowhere", messager -> messager.printMessage(Kind.ERROR, "Wrong.")),
        form("at the method", messager -> messager.printMessage(Kind.ERROR, "Wrong.", METHOD)),
        form(
            "at its annotation",
            messager -> messager.printMessage(Kind.ERROR, "Wrong.", METHOD, null)),
        form(
            "at an annotation's value",
            messager -> messager.printMessage(Kind.ERROR, "Wrong.", METHOD, null, null)));
  }

  private static Arguments form(String where, Consumer<Messager> report) {
    return Arguments.arguments(where, report);
  }

  @ParameterizedTest(name = "a message sent {0}")
  @MethodSource("everyForm")
  @DisplayName("goes to the spec, whichever way it is sent")
  void everyFormGoesToTheSpec(String where, Consumer<Messager> report) {
    assertThat(sent(report))
        .containsExactly(
            new Sent(
                Kind.ERROR,
                "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Identified'."
                    + " Wrong. Where another annotation suits it, declare 'Lens<Order, Long> id()'"
                    + " on 'OrderOpticsSpec' with that one, which replaces the one it inherits.",
                List.<Object>of(SPEC)));
  }

  @Test
  @DisplayName("the tag is written once, and a message with no full stop is ended")
  void tagOnceAndEnded() {
    assertThat(sent(messager -> messager.printMessage(Kind.ERROR, "@ImportOptics: Wrong")))
        .extracting(Sent::message)
        .containsExactly(
            "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Identified'."
                + " Wrong. Where another annotation suits it, declare 'Lens<Order, Long> id()' on"
                + " 'OrderOpticsSpec' with that one, which replaces the one it inherits.");
  }

  @Test
  @DisplayName("a warning says how to keep it quiet, rather than how to replace the optic")
  void warningOffersSuppression() {
    assertThat(sent(messager -> messager.printMessage(Kind.WARNING, "Odd.", METHOD)))
        .containsExactly(
            new Sent(
                Kind.WARNING,
                "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Identified'."
                    + " Odd. On 'OrderOpticsSpec', @SuppressWarnings keeps it quiet for that spec"
                    + " alone.",
                List.<Object>of(SPEC)));
  }

  /** An element or name answering the methods named in {@code answers}, equal only to itself. */
  private static <T> T fake(Class<T> type, Map<String, Object> answers) {
    return type.cast(
        Proxy.newProxyInstance(
            InheritedOpticMessagerTest.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "equals" -> proxy == args[0];
                  case "hashCode" -> System.identityHashCode(proxy);
                  case "toString" -> answers.getOrDefault("toString", type.getSimpleName());
                  default -> answers.get(method.getName());
                }));
  }

  private static Name name(String text) {
    return fake(Name.class, Map.of("toString", text));
  }
}
