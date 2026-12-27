// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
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
 */
record Fallback(ExecutableElement method, boolean declines) {

  private static final ClassName MAYBE = ClassName.get("org.higherkindedj.hkt.maybe", "Maybe");
  private static final String RESPONSE = "org.higherkindedj.spring.client.ClientErrorResponse";
  private static final Set<String> UNCHECKED =
      Set.of(RuntimeException.class.getName(), Error.class.getName());
  private static final None NONE = new None();

  /** What an error type's marked methods come to. */
  sealed interface Reading permits None, Usable, Refused {}

  /** The error type marks no method. */
  record None() implements Reading {}

  /** The error type marks one method, and the generated client can call it. */
  record Usable(Fallback fallback) implements Reading {}

  /** The error type marks a method the generated client cannot use, for the reason given. */
  record Refused(String message) implements Reading {}

  /**
   * Reads the method an error type marks. A type in its signature that javac could not resolve, or
   * that extends one, is not refused: another processor may write it in this round, and javac's
   * compile of the generated client checks the call.
   *
   * @param error the error type a client's method declares, which names a class or an interface
   * @param clientPackage the package the generated client is written into
   */
  static Reading of(TypeMirror error, String clientPackage, Elements elements, Types types) {
    TypeElement type = (TypeElement) ((DeclaredType) error).asElement();
    List<ExecutableElement> marked =
        ElementFilter.methodsIn(type.getEnclosedElements()).stream()
            .filter(method -> method.getAnnotation(OnUndecodable.class) != null)
            .toList();
    if (marked.isEmpty()) {
      return NONE;
    }
    String errorName = type.getSimpleName().toString();
    if (marked.size() > 1) {
      return new Refused(
          errorName
              + " marks more than one method @OnUndecodable: '"
              + marked.get(0)
              + "' and '"
              + marked.get(1)
              + "'. Keep one: it is asked about every response the decoder cannot decode.");
    }
    ExecutableElement method = marked.getFirst();
    String called = "@OnUndecodable method " + errorName + "." + method.getSimpleName();
    boolean declines = isMaybe(method.getReturnType());
    if (!isShaped(method, error, declines, types)) {
      return new Refused(
          called
              + " must be static, take one ClientErrorResponse, return "
              + errorName
              + " or Maybe<"
              + errorName
              + ">, and throw no checked exception, as 'static Maybe<"
              + errorName
              + "> "
              + method.getSimpleName()
              + "(ClientErrorResponse response)' does.");
    }
    if (!isVisibleFrom(clientPackage, method, elements)) {
      return new Refused(
          called
              + " is not visible to the generated client, which is in "
              + (clientPackage.isEmpty() ? "the unnamed package" : "package " + clientPackage)
              + ". Make it public.");
    }
    return new Usable(new Fallback(method, declines));
  }

  /**
   * The call that gives a decoder this fallback, to follow the decoder's expression.
   *
   * @param error the class that declares the method
   */
  CodeBlock call(ClassName error) {
    return declines
        ? CodeBlock.of(".onUndecodable($T::$L)", error, method.getSimpleName())
        : CodeBlock.of(
            ".onUndecodable(response -> $T.just($T.$L(response)))",
            MAYBE,
            error,
            method.getSimpleName());
  }

  private static boolean isShaped(
      ExecutableElement method, TypeMirror error, boolean declines, Types types) {
    TypeMirror returned =
        declines
            ? ((DeclaredType) method.getReturnType()).getTypeArguments().getFirst()
            : method.getReturnType();
    return method.getModifiers().contains(Modifier.STATIC)
        && method.getParameters().size() == 1
        && isResponse(method.getParameters().getFirst().asType())
        && gives(returned, error, types)
        && method.getThrownTypes().stream().allMatch(Fallback::isUnchecked);
  }

  /** Whether a type is {@code Maybe} with its type argument written, which says what it holds. */
  private static boolean isMaybe(TypeMirror type) {
    return type instanceof DeclaredType declared
        && isNamed(declared, MAYBE.canonicalName())
        && !declared.getTypeArguments().isEmpty();
  }

  private static boolean isResponse(TypeMirror type) {
    return type.getKind() == TypeKind.ERROR
        || type instanceof DeclaredType declared && isNamed(declared, RESPONSE);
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
    Set<Modifier> modifiers = method.getModifiers();
    return modifiers.contains(Modifier.PUBLIC)
        || !modifiers.contains(Modifier.PRIVATE)
            && elements.getPackageOf(method).getQualifiedName().contentEquals(clientPackage);
  }
}
