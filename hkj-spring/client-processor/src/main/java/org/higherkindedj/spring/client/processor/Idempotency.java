// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.spring.client.Idempotent;

/**
 * Whether a client method is safe to repeat: as its {@code @Idempotent} says, or else as RFC 9110
 * section 9.2.2 defines it by the HTTP method Spring sends it with. GET, HEAD, OPTIONS, TRACE, PUT
 * and DELETE are idempotent; any other method is not, and nor is a method the processor cannot
 * read. Reading too little only runs a call once that could have been repeated, where reading too
 * much would repeat one that creates something.
 *
 * <p>Spring reads the HTTP method from the method's {@code @HttpExchange}, written directly or
 * through an annotation composed from it, and from the type-level one where the method's sets none.
 * The processor reads it as Spring does, with two exceptions it cannot read and treats as not
 * idempotent: a method that takes Spring's {@code HttpMethod} as a parameter, or an {@code
 * Optional} of one, which chooses the method at run time, and a composed annotation that declares
 * an attribute of its own for the method, which only Spring's alias resolution can read. A custom
 * {@code HttpServiceArgumentResolver} or {@code HttpRequestValues.Processor} can change the method
 * on each call, which no annotation shows, so {@code @Idempotent(false)} is how a client says so.
 */
final class Idempotency {

  private static final String ALIAS_FOR = "org.springframework.core.annotation.AliasFor";
  private static final String HTTP_METHOD = "org.springframework.http.HttpMethod";
  private static final String OPTIONAL = "java.util.Optional";
  private static final String METHOD = "method";

  /** The HTTP methods RFC 9110 section 9.2.2 defines as idempotent. */
  private static final Set<String> IDEMPOTENT =
      Set.of("GET", "HEAD", "OPTIONS", "TRACE", "PUT", "DELETE");

  private Idempotency() {
    // Utility class - prevent instantiation
  }

  /** When a retrying client repeats a method. */
  enum Repeated {
    /** After any failure its retry selects, as the method is safe to repeat. */
    WHEN_SELECTED,
    /** Only when its request never left, as the method is not safe to repeat. */
    WHEN_UNSENT,
    /** Not at all, as {@code @Idempotent(false)} says. */
    NEVER
  }

  /** What reading an element's annotations gives for its HTTP method. */
  private sealed interface Reading permits Verb, Unread {}

  /** The HTTP method is written, as {@code name}. */
  private record Verb(String name) implements Reading {}

  /** No HTTP method is written, or one is that the processor cannot read. */
  private enum Unread implements Reading {
    /** The annotation leaves the method to the type level, or there is none. */
    UNSET,
    /** A composed annotation declares an attribute of its own for the method. */
    REDEFINED
  }

  /**
   * When a retrying client repeats {@code method}.
   *
   * @param typeLevel the annotations the generated native interface carries, from which Spring
   *     reads the type-level {@code @HttpExchange}
   */
  static Repeated of(
      ClientMethod method,
      List<? extends AnnotationMirror> typeLevel,
      Elements elements,
      Types types) {
    Idempotent stated = method.element().getAnnotation(Idempotent.class);
    if (stated != null) {
      return stated.value() ? Repeated.WHEN_SELECTED : Repeated.NEVER;
    }
    if (takesItsHttpMethod(method, types)) {
      return Repeated.WHEN_UNSENT;
    }
    Reading reading = readingOf(method.element().getAnnotationMirrors(), elements);
    if (reading == Unread.UNSET) {
      reading = readingOf(typeLevel, elements);
    }
    return reading instanceof Verb(String name) && IDEMPOTENT.contains(name)
        ? Repeated.WHEN_SELECTED
        : Repeated.WHEN_UNSENT;
  }

  /**
   * Whether a parameter of the method is Spring's {@code HttpMethod}, or an {@code Optional} of
   * one, set at each call. Spring reads the parameter's type erased, so a type variable bounded by
   * {@code HttpMethod} is one too.
   */
  private static boolean takesItsHttpMethod(ClientMethod method, Types types) {
    return method.parameters().stream()
        .map(parameter -> withinOptional(parameter.type(), types))
        .anyMatch(type -> isNamed(types.erasure(type), HTTP_METHOD));
  }

  /**
   * The type to look for {@code HttpMethod} in: an {@code Optional}'s type argument, or a wildcard
   * argument's upper bound, or else the type. Spring reads a wildcard argument as {@code Object},
   * so this reads more methods as choosing their HTTP method at run time than Spring does, which
   * only sends them once.
   */
  private static TypeMirror withinOptional(TypeMirror type, Types types) {
    if (isNamed(types.erasure(type), OPTIONAL)
        && type instanceof DeclaredType declared
        && declared.getTypeArguments().size() == 1) {
      TypeMirror argument = declared.getTypeArguments().getFirst();
      if (!(argument instanceof WildcardType wildcard)) {
        return argument;
      }
      return wildcard.getExtendsBound() == null ? type : wildcard.getExtendsBound();
    }
    return type;
  }

  private static boolean isNamed(TypeMirror type, String name) {
    return type instanceof DeclaredType declared
        && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(name);
  }

  /**
   * The HTTP method an {@code @HttpExchange} written directly sets, or else the first annotation
   * composed from one. Spring refuses two that differ, so which is read changes nothing Spring
   * accepts. Reading a direct one first looks into no annotation type, as {@code HttpExchanges}
   * does, which spares a read of a type javac may warn it cannot complete.
   */
  private static Reading readingOf(
      List<? extends AnnotationMirror> annotations, Elements elements) {
    Optional<? extends AnnotationMirror> direct =
        annotations.stream()
            .filter(
                annotation ->
                    ((TypeElement) annotation.getAnnotationType().asElement())
                        .getQualifiedName()
                        .contentEquals(HttpExchanges.HTTP_EXCHANGE))
            .findFirst();
    if (direct.isPresent()) {
      return verbOf(direct.get(), elements);
    }
    for (AnnotationMirror annotation : annotations) {
      Optional<Reading> reading = lookInto(annotation, elements, new HashSet<>());
      if (reading.isPresent()) {
        return reading.get();
      }
    }
    return Unread.UNSET;
  }

  /**
   * What an annotation sets for the HTTP method, if it is {@code @HttpExchange} or composed from
   * it: as {@code HttpExchanges} looks, through annotations retained at run time, each type once.
   */
  private static Optional<Reading> lookInto(
      AnnotationMirror annotation, Elements elements, Set<TypeElement> seen) {
    DeclaredType type = annotation.getAnnotationType();
    // One the processor's earlier checks let through is kept for the compiler alone, and Spring,
    // reading by reflection, never sees it
    if (type.getKind() == TypeKind.ERROR) {
      return Optional.empty();
    }
    TypeElement element = (TypeElement) type.asElement();
    if (element.getQualifiedName().contentEquals(HttpExchanges.HTTP_EXCHANGE)) {
      return Optional.of(verbOf(annotation, elements));
    }
    if (!seen.add(element) || !HttpExchanges.retainedAtRunTime(element)) {
      return Optional.empty();
    }
    for (AnnotationMirror meta : element.getAnnotationMirrors()) {
      Optional<Reading> reading = lookInto(meta, elements, seen);
      if (reading.isPresent()) {
        return Optional.of(redefinesMethod(element) ? Unread.REDEFINED : reading.get());
      }
    }
    return Optional.empty();
  }

  /** The {@code method} an {@code @HttpExchange} is written with, or {@code UNSET} for none. */
  private static Reading verbOf(AnnotationMirror exchange, Elements elements) {
    return elements.getElementValuesWithDefaults(exchange).entrySet().stream()
        .filter(entry -> entry.getKey().getSimpleName().contentEquals(METHOD))
        .map(entry -> entry.getValue().getValue())
        .filter(value -> value instanceof String name && !name.isBlank())
        .<Reading>map(value -> new Verb((String) value))
        .findFirst()
        .orElse(Unread.UNSET);
  }

  /**
   * Whether a composed annotation declares an attribute of its own for the HTTP method: one named
   * {@code method}, or one {@code @AliasFor} points at an attribute of that name.
   */
  private static boolean redefinesMethod(TypeElement composed) {
    return ElementFilter.methodsIn(composed.getEnclosedElements()).stream()
        .anyMatch(
            attribute ->
                attribute.getSimpleName().contentEquals(METHOD) || aliasesMethod(attribute));
  }

  private static boolean aliasesMethod(ExecutableElement attribute) {
    return attribute.getAnnotationMirrors().stream()
        .filter(
            mirror ->
                ((TypeElement) mirror.getAnnotationType().asElement())
                    .getQualifiedName()
                    .contentEquals(ALIAS_FOR))
        .flatMap(mirror -> mirror.getElementValues().entrySet().stream())
        .filter(
            entry ->
                entry.getKey().getSimpleName().contentEquals("attribute")
                    || entry.getKey().getSimpleName().contentEquals("value"))
        .map(entry -> entry.getValue().getValue())
        .anyMatch(METHOD::equals);
  }
}
