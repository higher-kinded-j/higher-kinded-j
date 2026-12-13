// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import java.util.List;
import java.util.stream.Stream;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * The function a generated optic reads its focus through: the reference {@code Person::name}, or
 * the lambda {@code (Person source) -> source.name()} where javac could not choose the method the
 * reference names.
 *
 * <p>javac reads {@code Person::name} as a {@code Function<Person, String>} by two searches (JLS
 * 15.13.1): one for a static method that a {@code Person} can be passed to, and one for an instance
 * method called on a {@code Person}. Where a static {@code name(Person)} sits beside the accessor,
 * both searches find a method, javac chooses neither, and the reference does not compile wherever
 * it is written. A static {@code name(Object)}, {@code name(Person...)}, {@code name(Person,
 * String...)} or {@code <T> name(T)} breaks it the same way. A static {@code name(String)} cannot
 * take a {@code Person}, so it leaves the reference unambiguous. The lambda passes no argument, so
 * a static method that takes one cannot bind it.
 *
 * <p>Any other method named after the accessor, static or instance, leaves the reference inexact:
 * javac resolves it only once the call it is passed to knows the {@code Person}. A call in a {@code
 * return}, or passed to a parameter whose type is known, takes its type arguments from that target.
 * A call nested in another call's receiver has none, as {@code Lens.of(...)} has none in {@code
 * FocusPath.of(Lens.of(...), "name").some(...)}, so a generator writing one names them where {@link
 * #overloaded} says the reference is inexact.
 *
 * <p>The lambda is written where the reference would be ambiguous, and the reference is kept for a
 * type with no other method of the accessor's name. Only the methods the generated class can call
 * take part, as javac reads them: a {@code private} static method, or a package-private one in
 * another package, is not one of the reference's candidates. Nor is a superinterface's static
 * method, which the type does not inherit.
 *
 * <p>Where javac may hide a method of the type ({@link HiddenTypes#hidesMethods}), another of the
 * accessor's name may be among what it hides, so the lambda is written, and the read is taken for
 * an inexact one: both compile whether or not there is one.
 *
 * @see ProcessorUtils#canonicalArgument
 * @since 0.6.0
 */
public final class AccessorFunction {

  private AccessorFunction() {}

  /**
   * The function reading {@code accessor} off {@code type}, for a class generated into {@code
   * targetPackage}, passed to a call that takes its type arguments from a target type or names
   * them.
   *
   * @param elements the round's element utilities; must not be null
   * @param types the round's type utilities; must not be null
   * @param type the type the focus is read off; must not be null
   * @param typeName how the generated code writes {@code type}, with its type arguments; must not
   *     be null
   * @param accessor the name of the zero-parameter instance method the focus is read through; must
   *     not be null
   * @param targetPackage the package the generated class is written into; must not be null
   * @return {@code Person::name}, or {@code (Person source) -> source.name()} where a static method
   *     that one argument of {@code type} can be passed to makes the reference ambiguous, or may
   */
  public static CodeBlock of(
      Elements elements,
      Types types,
      TypeElement type,
      TypeName typeName,
      String accessor,
      String targetPackage) {
    TypeMirror argument = types.erasure(type.asType());
    boolean ambiguous =
        HiddenTypes.hidesMethods(types, type.asType())
            || named(elements, type, accessor, targetPackage)
                .anyMatch(
                    method ->
                        method.getModifiers().contains(Modifier.STATIC)
                            && takesOne(types, method, argument));
    return ambiguous
        ? CodeBlock.of("($T source) -> source.$L()", typeName, accessor)
        : CodeBlock.of("$T::$L", typeName, accessor);
  }

  /**
   * Whether {@code type} has another method named {@code accessor}, besides the accessor itself,
   * that a class generated into {@code targetPackage} can call, or may have one javac hides. The
   * function {@link #of} gives is then inexact, and a call it is passed to must take its type
   * arguments from a target type or name them.
   *
   * @param elements the round's element utilities; must not be null
   * @param types the round's type utilities; must not be null
   * @param type the type the focus is read off; must not be null
   * @param accessor the name of the zero-parameter instance method the focus is read through; must
   *     not be null
   * @param targetPackage the package the generated class is written into; must not be null
   * @return true when another method the generated class can call shares the accessor's name, or
   *     may
   */
  public static boolean overloaded(
      Elements elements, Types types, TypeElement type, String accessor, String targetPackage) {
    return HiddenTypes.hidesMethods(types, type.asType())
        || named(elements, type, accessor, targetPackage).count() > 1;
  }

  /** The methods of {@code type} named {@code accessor} that the generated class can call. */
  private static Stream<ExecutableElement> named(
      Elements elements, TypeElement type, String accessor, String targetPackage) {
    return ElementFilter.methodsIn(elements.getAllMembers(type)).stream()
        .filter(method -> method.getSimpleName().contentEquals(accessor))
        .filter(method -> ProcessorUtils.callableFrom(elements, method, targetPackage));
  }

  /**
   * Whether one argument of the type {@code argument} can be passed to {@code method}: through its
   * only parameter, as an element of its only variable-arity one, or through a first parameter
   * followed by an empty variable-arity one.
   */
  private static boolean takesOne(Types types, ExecutableElement method, TypeMirror argument) {
    List<? extends VariableElement> parameters = method.getParameters();
    if (!method.isVarArgs()) {
      return parameters.size() == 1 && accepts(types, parameters.getFirst().asType(), argument);
    }
    return switch (parameters.size()) {
      case 1 ->
          accepts(types, ((ArrayType) parameters.getFirst().asType()).getComponentType(), argument);
      case 2 -> accepts(types, parameters.getFirst().asType(), argument);
      default -> false;
    };
  }

  /**
   * Whether {@code argument} can be passed where {@code parameter} is declared. A type variable
   * takes it where each of its bounds does, and every type is read erased. Erasure can count a
   * method javac would not, such as a {@code name(Box<String>)} beside a {@code Box<T>}, but never
   * leaves one out, and the lambda compiles wherever the reference does.
   */
  private static boolean accepts(Types types, TypeMirror parameter, TypeMirror argument) {
    TypeMirror bound =
        parameter.getKind() == TypeKind.TYPEVAR
            ? ((TypeVariable) parameter).getUpperBound()
            : parameter;
    List<? extends TypeMirror> bounds =
        bound.getKind() == TypeKind.INTERSECTION
            ? ((IntersectionType) bound).getBounds()
            : List.of(bound);
    return bounds.stream().allMatch(each -> types.isAssignable(argument, types.erasure(each)));
  }
}
