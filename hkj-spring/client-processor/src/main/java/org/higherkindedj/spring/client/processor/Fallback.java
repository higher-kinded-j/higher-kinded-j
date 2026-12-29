// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.spring.client.OnUndecodable;

/**
 * The method an error type marks {@link OnUndecodable}, which the generated client asks for the
 * error of a response its decoder cannot decode.
 *
 * <p>It is read from the error type a client's method declares, and from nothing that type extends
 * or permits: a static method of either gives another type. A type javac hides shows none of its
 * methods, as {@link HiddenTypes} says, so the client is generated without the one it may have.
 *
 * @param method the marked method
 * @param declines whether it returns a {@code Maybe}, whose {@code Nothing} leaves the decoder's
 *     exception to be thrown
 * @param takesFailure whether it takes the decoder's exception after the response
 */
record Fallback(ExecutableElement method, boolean declines, boolean takesFailure) {

  private static final ClassName MAYBE = ClassName.get("org.higherkindedj.hkt.maybe", "Maybe");
  private static final String RESPONSE = "org.higherkindedj.spring.client.ClientErrorResponse";
  private static final String FAILURE =
      "org.higherkindedj.spring.client.ResponseErrorDecodeException";
  private static final Set<String> UNCHECKED =
      Set.of(RuntimeException.class.getName(), Error.class.getName());
  private static final None NONE = new None();

  /** What an error type's marked methods come to. */
  sealed interface Reading permits None, Usable, Refused {}

  /** The error type marks no method. */
  record None() implements Reading {}

  /** The error type marks one method, and the generated client can call it. */
  record Usable(Fallback fallback) implements Reading {}

  /**
   * The error type marks a method the generated client cannot use, for the reason given.
   *
   * @param message the reason
   * @param ofTheType whether it is a {@link Problem}, which no client of the type could use, or
   *     stands between the method and this client alone
   */
  record Refused(String message, boolean ofTheType) implements Reading {}

  /**
   * What is wrong with the methods a type marks, whichever client declares the type.
   *
   * @param message what the method must be
   * @param at the method to report it at
   */
  record Problem(String message, ExecutableElement at) {}

  /** The methods a type marks itself, in the order it declares them. */
  static List<ExecutableElement> markedBy(TypeElement type) {
    return ElementFilter.methodsIn(type.getEnclosedElements()).stream()
        .filter(method -> method.getAnnotation(OnUndecodable.class) != null)
        .toList();
  }

  /**
   * The problem with the methods a type marks that no client could get past: more than one of them,
   * or one of a shape no generated client can call. Each rule the method breaks is named, and no
   * other. A type in its signature that javac could not resolve, or that extends one, is not a
   * problem: another processor may write it in this round, and javac's compile of the generated
   * client checks the call.
   *
   * @param type the type that marks the methods
   * @param error the error type the method must give: the one a client's method declares, or the
   *     type's erasure where no client is in hand
   */
  static Optional<Problem> problemOf(TypeElement type, TypeMirror error, Types types) {
    List<ExecutableElement> marked = markedBy(type);
    if (marked.isEmpty()) {
      return Optional.empty();
    }
    String errorName = type.getSimpleName().toString();
    if (marked.size() > 1) {
      return Optional.of(
          new Problem(
              errorName
                  + " marks more than one method @OnUndecodable: '"
                  + marked.get(0)
                  + "' and '"
                  + marked.get(1)
                  + "'. Keep one: it is asked about every response the decoder cannot decode.",
              marked.get(1)));
    }
    ExecutableElement method = marked.getFirst();
    List<String> broken = brokenBy(method, error, errorName, types);
    if (broken.isEmpty()) {
      return Optional.empty();
    }
    String rules =
        broken.size() == 1
            ? broken.getFirst()
            : String.join(", ", broken.subList(0, broken.size() - 1)) + " and " + broken.getLast();
    return Optional.of(
        new Problem(
            "@OnUndecodable method "
                + errorName
                + "."
                + method.getSimpleName()
                + " must "
                + rules
                + ", as 'static Maybe<"
                + errorName
                + "> "
                + method.getSimpleName()
                + "(ClientErrorResponse response)' does.",
            method));
  }

  /**
   * Reads the method an error type marks, for a client of the package given.
   *
   * @param error the error type a client's method declares, which names a class or an interface
   * @param clientPackage the package the generated client is written into
   */
  static Reading of(TypeMirror error, String clientPackage, Elements elements, Types types) {
    TypeElement type = (TypeElement) ((DeclaredType) error).asElement();
    List<ExecutableElement> marked = markedBy(type);
    if (marked.isEmpty()) {
      return NONE;
    }
    Optional<Problem> problem = problemOf(type, error, types);
    if (problem.isPresent()) {
      return new Refused(problem.get().message(), true);
    }
    ExecutableElement method = marked.getFirst();
    if (!isVisibleFrom(clientPackage, method, elements)) {
      return new Refused(
          "@OnUndecodable method "
              + type.getSimpleName()
              + "."
              + method.getSimpleName()
              + " is not visible to the generated client, which is in "
              + (clientPackage.isEmpty() ? "the unnamed package" : "package " + clientPackage)
              + ". Make it public.",
          false);
    }
    return new Usable(
        new Fallback(method, isMaybe(method.getReturnType()), method.getParameters().size() == 2));
  }

  /**
   * The call that gives a decoder this fallback, to follow the decoder's expression. It is a lambda
   * and not a method reference, which javac could not place between the two {@code onUndecodable}
   * overloads where the error type overloads the method's name.
   *
   * @param error the class that declares the method
   */
  CodeBlock call(ClassName error) {
    String taken = takesFailure ? "(response, undecodable)" : "(response)";
    CodeBlock asked = CodeBlock.of("$T.$L$L", error, method.getSimpleName(), taken);
    return CodeBlock.of(
        ".onUndecodable($L -> $L)",
        takesFailure ? taken : "response",
        declines ? asked : CodeBlock.of("$T.just($L)", MAYBE, asked));
  }

  /**
   * Whether a marked method of the type names a type javac has not resolved, so that {@link
   * #problemOf} cannot yet judge it.
   */
  static boolean awaits(TypeElement type) {
    return markedBy(type).stream()
        .flatMap(
            method ->
                Stream.of(
                        method.getParameters().stream().map(VariableElement::asType),
                        Stream.of(given(method)),
                        method.getThrownTypes().stream())
                    .flatMap(types -> types))
        .flatMap(named -> hierarchyOf(named, new HashSet<>()))
        .anyMatch(named -> named.getKind() == TypeKind.ERROR);
  }

  /** What a method returns, or what the {@code Maybe} it returns holds, bounds read through. */
  private static TypeMirror given(ExecutableElement method) {
    TypeMirror returned =
        isMaybe(method.getReturnType())
            ? ((DeclaredType) method.getReturnType()).getTypeArguments().getFirst()
            : method.getReturnType();
    return returned instanceof WildcardType wildcard && wildcard.getExtendsBound() != null
        ? wildcard.getExtendsBound()
        : returned;
  }

  /** The rules of its shape a marked method breaks, each as what it must do. */
  private static List<String> brokenBy(
      ExecutableElement method, TypeMirror error, String errorName, Types types) {
    TypeMirror returned =
        isMaybe(method.getReturnType())
            ? ((DeclaredType) method.getReturnType()).getTypeArguments().getFirst()
            : method.getReturnType();
    List<String> broken = new ArrayList<>();
    if (!method.getModifiers().contains(Modifier.STATIC)) {
      broken.add("be static");
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)) {
      broken.add("not be private");
    }
    if (!takesTheResponse(method)) {
      broken.add("take one ClientErrorResponse, alone or before a ResponseErrorDecodeException");
    }
    if (!gives(returned, error, types)) {
      broken.add("return " + errorName + " or Maybe<" + errorName + ">");
    }
    if (!method.getThrownTypes().stream().allMatch(Fallback::isUnchecked)) {
      broken.add("throw no checked exception");
    }
    return broken;
  }

  private static boolean takesTheResponse(ExecutableElement method) {
    List<? extends VariableElement> parameters = method.getParameters();
    return !parameters.isEmpty()
        && parameters.size() <= 2
        && isNamedOrUnresolved(parameters.getFirst().asType(), RESPONSE)
        && (parameters.size() == 1 || isNamedOrUnresolved(parameters.getLast().asType(), FAILURE));
  }

  /** Whether a type is {@code Maybe} with its type argument written, which says what it holds. */
  private static boolean isMaybe(TypeMirror type) {
    return type instanceof DeclaredType declared
        && isNamed(declared, MAYBE.canonicalName())
        && !declared.getTypeArguments().isEmpty();
  }

  private static boolean isNamedOrUnresolved(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.ERROR
        || type instanceof DeclaredType declared && isNamed(declared, qualifiedName);
  }

  /**
   * Whether what the method returns, or its {@code Maybe} holds, is the error type, or may be once
   * a type it is or extends is written. That is asked first: javac keeps its answer about the
   * supertypes of a type it reads from a class file, even one given before the type is written.
   */
  private static boolean gives(TypeMirror returned, TypeMirror error, Types types) {
    if (returned instanceof WildcardType wildcard) {
      TypeMirror bound = wildcard.getExtendsBound();
      return bound != null && gives(bound, error, types);
    }
    return hierarchyOf(returned, new HashSet<>()).anyMatch(type -> type.getKind() == TypeKind.ERROR)
        || types.isSubtype(returned, error);
  }

  private static boolean isUnchecked(TypeMirror thrown) {
    return hierarchyOf(thrown, new HashSet<>())
        .anyMatch(
            type ->
                type.getKind() == TypeKind.ERROR
                    || type instanceof DeclaredType declared
                        && UNCHECKED.stream().anyMatch(name -> isNamed(declared, name)));
  }

  /**
   * A type and all it extends, as each element declares it: {@code Types.directSupertypes} leaves
   * out an interface of a source type that javac could not resolve. Class files of two versions can
   * form a cycle, so a class met again adds nothing.
   */
  private static Stream<TypeMirror> hierarchyOf(TypeMirror type, Set<Element> met) {
    Stream<? extends TypeMirror> parents =
        switch (type.getKind()) {
          case TYPEVAR -> Stream.of(((TypeVariable) type).getUpperBound());
          case INTERSECTION -> ((IntersectionType) type).getBounds().stream();
          case DECLARED -> {
            TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
            yield met.add(element)
                ? Stream.concat(
                    Stream.of(element.getSuperclass()), element.getInterfaces().stream())
                : Stream.empty();
          }
          default -> Stream.empty();
        };
    return Stream.concat(Stream.of(type), parents.flatMap(parent -> hierarchyOf(parent, met)));
  }

  private static boolean isNamed(DeclaredType type, String qualifiedName) {
    return ((TypeElement) type.asElement()).getQualifiedName().contentEquals(qualifiedName);
  }

  /** Whether a class of {@code clientPackage} that extends nothing here can call the method. */
  private static boolean isVisibleFrom(
      String clientPackage, ExecutableElement method, Elements elements) {
    // A private one is refused before this, whichever package asks
    return method.getModifiers().contains(Modifier.PUBLIC)
        || elements.getPackageOf(method).getQualifiedName().contentEquals(clientPackage);
  }
}
