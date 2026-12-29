// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Diagnostics - the shared what/why/fix processor message format")
class DiagnosticsTest {

  private record Printed(Diagnostic.Kind kind, String message, Element element) {}

  private final List<Printed> printed = new ArrayList<>();

  private record Located(
      Diagnostic.Kind kind,
      String message,
      Element element,
      AnnotationMirror mirror,
      AnnotationValue value) {}

  private final List<Located> located = new ArrayList<>();

  private final Messager messager =
      (Messager)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {Messager.class},
              (proxy, method, args) -> {
                if ("printMessage".equals(method.getName()) && args.length == 3) {
                  printed.add(
                      new Printed(
                          (Diagnostic.Kind) args[0], args[1].toString(), (Element) args[2]));
                } else if ("printMessage".equals(method.getName()) && args.length == 5) {
                  located.add(
                      new Located(
                          (Diagnostic.Kind) args[0],
                          args[1].toString(),
                          (Element) args[2],
                          (AnnotationMirror) args[3],
                          (AnnotationValue) args[4]));
                }
                return null;
              });

  private final Element element =
      (Element)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {Element.class},
              DiagnosticsTest::refused);

  @Test
  @DisplayName("format joins the annotation tag and the three sentences")
  void formatJoinsParts() {
    String message =
        Diagnostics.format(
            "@GenerateMapping",
            "target field 'UserDto.fullName' has no source.",
            "Found on User: [name, email, age].",
            "Add a @MapField(to=\"fullName\") method to the MappingSpec.");

    assertThat(message)
        .isEqualTo(
            "@GenerateMapping: target field 'UserDto.fullName' has no source."
                + " Found on User: [name, email, age]."
                + " Add a @MapField(to=\"fullName\") method to the MappingSpec.");
  }

  @Test
  @DisplayName("error and warning print the formatted message against the element")
  void errorAndWarningPrint() {
    Diagnostics.error(messager, element, "@GenerateFocus", "what.", "why.", "fix.");
    Diagnostics.warning(messager, element, "@GenerateFocus", "what.", "why.", "fix.");

    assertThat(printed)
        .containsExactly(
            new Printed(Diagnostic.Kind.ERROR, "@GenerateFocus: what. why. fix.", element),
            new Printed(Diagnostic.Kind.WARNING, "@GenerateFocus: what. why. fix.", element));
  }

  private static <T> T unusable(Class<T> type) {
    return type.cast(
        Proxy.newProxyInstance(
            DiagnosticsTest.class.getClassLoader(),
            new Class<?>[] {type},
            DiagnosticsTest::refused));
  }

  /**
   * What a double that answers nothing does with a call: it refuses it, other than {@code equals},
   * {@code hashCode} and {@code toString}, which it answers as an object does. A record holding the
   * double compares it with {@code equals}, which JDK 27 calls even for the same instance.
   */
  private static Object refused(Object proxy, Method method, Object[] args) {
    return switch (method.getName()) {
      case "equals" -> proxy == args[0];
      case "hashCode" -> System.identityHashCode(proxy);
      case "toString" -> "a double that answers nothing";
      default -> throw new UnsupportedOperationException(method.getName());
    };
  }

  @Test
  @DisplayName("reportAt prints the formatted message at the annotation, or at one of its values")
  void reportAtPrintsAtTheAnnotation() {
    AnnotationMirror mirror = unusable(AnnotationMirror.class);
    AnnotationValue value = unusable(AnnotationValue.class);

    Diagnostics.reportAt(
        messager, Diagnostic.Kind.WARNING, element, mirror, null, "@A", "what.", "why.", "fix.");
    Diagnostics.reportAt(
        messager, Diagnostic.Kind.ERROR, element, mirror, value, "@A", "what.", "why.", "fix.");

    assertThat(located)
        .containsExactly(
            new Located(Diagnostic.Kind.WARNING, "@A: what. why. fix.", element, mirror, null),
            new Located(Diagnostic.Kind.ERROR, "@A: what. why. fix.", element, mirror, value));
  }

  @Test
  @DisplayName("reportAt rejects a null messager, kind, element or annotation")
  void reportAtGuardsItsPosition() {
    AnnotationMirror mirror = unusable(AnnotationMirror.class);
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                Diagnostics.reportAt(
                    null, Diagnostic.Kind.NOTE, element, mirror, null, "@A", "w.", "y.", "f."))
        .withMessage("messager must not be null");
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                Diagnostics.reportAt(messager, null, element, mirror, null, "@A", "w.", "y.", "f."))
        .withMessage("kind must not be null");
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                Diagnostics.reportAt(
                    messager, Diagnostic.Kind.NOTE, null, mirror, null, "@A", "w.", "y.", "f."))
        .withMessage("element must not be null");
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                Diagnostics.reportAt(
                    messager, Diagnostic.Kind.NOTE, element, null, null, "@A", "w.", "y.", "f."))
        .withMessage("annotationMirror must not be null");
  }

  @Test
  @DisplayName("joinNames lists one, two and three names with the chosen conjunction")
  void joinNamesListsNamesAsASentence() {
    assertThat(Diagnostics.joinNames(List.of("a"), "and")).isEqualTo("a");
    assertThat(Diagnostics.joinNames(List.of("a", "b"), "and")).isEqualTo("a and b");
    assertThat(Diagnostics.joinNames(List.of("a", "b", "c"), "and")).isEqualTo("a, b and c");
    assertThat(Diagnostics.joinNames(List.of("a", "b"), "or")).isEqualTo("a or b");
    assertThat(Diagnostics.joinNames(List.of("a", "b", "c"), "or")).isEqualTo("a, b or c");
  }

  @Test
  @DisplayName("tellApart names things briefly, once each, unless two of them share a brief name")
  void tellApartUsesFullNamesOnlyWhereNeeded() {
    assertThat(tellApart("a.One", "b.Two", "a.One")).containsExactly("One", "Two");
    assertThat(tellApart("a.One", "b.One", "b.Two")).containsExactly("a.One", "b.One", "b.Two");
  }

  private static List<String> tellApart(String... names) {
    return Diagnostics.tellApart(
        List.of(names), name -> name.substring(name.indexOf('.') + 1), name -> name);
  }

  @Test
  @DisplayName("format trims and guarantees sentence-ending punctuation")
  void formatNormalisesSloppyInput() {
    assertThat(Diagnostics.format("@A", "  what without stop  ", "why?", "fix!"))
        .isEqualTo("@A: what without stop. why? fix!");
    assertThat(Diagnostics.format("@A", "what.", "", "  ")).isEqualTo("@A: what.  ");
  }

  @Test
  @DisplayName("all arguments are eagerly guarded")
  void argumentsAreGuarded() {
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.error(null, element, "@A", "w.", "y.", "f."))
        .withMessage("messager must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.warning(messager, null, "@A", "w.", "y.", "f."))
        .withMessage("element must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.format(null, "w.", "y.", "f."))
        .withMessage("annotation must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.format("@A", null, "y.", "f."))
        .withMessage("what must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.format("@A", "w.", null, "f."))
        .withMessage("why must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.format("@A", "w.", "y.", null))
        .withMessage("fix must not be null");
    Elements elements =
        (Elements)
            Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Elements.class}, (_, _, _) -> null);
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.mayWarn(null, element, "id"))
        .withMessage("elements must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.mayWarn(elements, null, "id"))
        .withMessage("declaration must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.mayWarn(elements, element, null))
        .withMessage("id must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.mayWarn(null, null, null, "id"))
        .withMessage("env must not be null");
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                Diagnostics.mayWarn(fake(ProcessingEnvironment.class, Map.of()), null, null, "id"))
        .withMessage("member must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.joinNames(null, "and"))
        .withMessage("names must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.joinNames(List.of("a"), null))
        .withMessage("conjunction must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.tellApart(null, Object::toString, Object::toString))
        .withMessage("named must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.tellApart(List.of("a"), null, Object::toString))
        .withMessage("briefly must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> Diagnostics.tellApart(List.of("a"), Object::toString, null))
        .withMessage("inFull must not be null");
  }

  /** A fake of {@code type} answering each method named in {@code answers}, by name. */
  private static <T> T fake(Class<T> type, Map<String, Object> answers) {
    return type.cast(
        Proxy.newProxyInstance(
            DiagnosticsTest.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "contentEquals" -> answers.get("toString").equals(args[0].toString());
                  default -> {
                    if (!answers.containsKey(method.getName())) {
                      throw new UnsupportedOperationException(method.getName());
                    }
                    yield answers.get(method.getName());
                  }
                }));
  }

  private static Name name(String text) {
    return fake(Name.class, Map.of("toString", text));
  }

  /**
   * A method in a package, carrying {@code @SuppressWarnings} whose value is handed over as given:
   * the shape another compiler front end may give a value javac wraps in a list.
   */
  private static Element suppressing(AnnotationValue value) {
    TypeElement annotationType =
        fake(TypeElement.class, Map.of("getQualifiedName", name("java.lang.SuppressWarnings")));
    DeclaredType declared = fake(DeclaredType.class, Map.of("asElement", annotationType));
    ExecutableElement member =
        fake(ExecutableElement.class, Map.of("getSimpleName", name("value")));
    AnnotationMirror mirror =
        fake(
            AnnotationMirror.class,
            Map.of("getAnnotationType", declared, "getElementValues", Map.of(member, value)));
    Element pkg = fake(Element.class, Map.of("getKind", ElementKind.PACKAGE));
    return fake(
        Element.class,
        Map.of(
            "getKind",
            ElementKind.METHOD,
            "getAnnotationMirrors",
            List.of(mirror),
            "getEnclosingElement",
            pkg));
  }

  /** A string value as javac hands one over, written in quotes. */
  private static AnnotationValue id(String id) {
    return fake(AnnotationValue.class, Map.of("getValue", id, "toString", "\"" + id + "\""));
  }

  @Test
  @DisplayName("suppressed reads a value handed over bare as the one id it is, and a list's each")
  void suppressedReadsABareValueAsOneId() {
    assertThat(Diagnostics.suppressed(suppressing(id("impl-constant")), "impl-constant")).isTrue();
    assertThat(Diagnostics.suppressed(suppressing(id("unchecked")), "impl-constant")).isFalse();
    AnnotationValue array =
        fake(AnnotationValue.class, Map.of("getValue", List.of(id("impl-constant"))));
    assertThat(Diagnostics.suppressed(suppressing(array), "impl-constant")).isTrue();
  }
}
