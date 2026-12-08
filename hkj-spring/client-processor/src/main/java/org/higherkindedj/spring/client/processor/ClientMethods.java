// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/**
 * Reads the methods a client interface must implement, as the client inherits them, and answers
 * questions about how the client reaches each one. This is javax.lang.model reading alone; the
 * processor decides what an answer means for the client and reports it.
 */
final class ClientMethods {

  private ClientMethods() {
    // Utility class - prevent instantiation
  }

  /**
   * What an {@code extends} clause binds a type variable to, and the interface the clause belongs
   * to.
   */
  private record Binding(TypeElement writer, TypeMirror argument) {}

  /**
   * The abstract methods the generated client must implement, including those inherited from
   * super-interfaces, so a client interface that {@code extends} a shared base still generates a
   * complete native interface and facade. Each is read as a member of the client, so a generic
   * base's type variables come back as the type arguments the client gives it. {@code
   * default}/{@code static}/{@link Object} methods are excluded.
   *
   * <p>Each entry holds every declaration of one method the client implements, grouped by erased
   * signature: {@code getAllMembers} does not collapse the same method declared independently in
   * two unrelated super-interfaces (a diamond), nor two methods of one generic interface that the
   * client's type arguments make the same, and the client implements each only once. The
   * declaration {@code getAllMembers} lists first comes first.
   */
  static List<List<ClientMethod>> inheritedBy(TypeElement client, Elements elements, Types types) {
    DeclaredType owner = (DeclaredType) client.asType();
    // getAllMembers has no guaranteed order across compilers/runs; key the groups by a stable key
    // so the generated sources are deterministic (reproducible builds, no spurious diffs / cache
    // misses).
    Map<String, List<ClientMethod>> groups = new TreeMap<>();
    for (Element member : elements.getAllMembers(client)) {
      if (member.getKind() == ElementKind.METHOD
          && member.getModifiers().contains(Modifier.ABSTRACT)
          && !isObjectMethod(member)) {
        ExecutableElement method = (ExecutableElement) member;
        TypeElement declaring = (TypeElement) method.getEnclosingElement();
        // javac erases a member read through a raw type only where its own interface is generic:
        // a non-generic base reached through a raw interface in between keeps its types.
        Optional<ClientMethod.RawClause> rawClause =
            declaring.getTypeParameters().isEmpty()
                ? Optional.empty()
                : rawClauseTo(client, declaring, types, new HashSet<>());
        // Total: asMemberOf answers with an ExecutableType for a method, and every member here is
        // one the client has, so it can always be read as one of the client's.
        ExecutableType signature =
            rawClause.isPresent()
                ? (ExecutableType) method.asType()
                : (ExecutableType) types.asMemberOf(owner, method);
        ClientMethod clientMethod = new ClientMethod(method, signature, owner, rawClause);
        groups
            .computeIfAbsent(erasedSignature(clientMethod, types), key -> new ArrayList<>())
            .add(clientMethod);
      }
    }
    return groups.values().stream().map(List::copyOf).toList();
  }

  /**
   * Every method the client's implementation of one method overrides: each of its declarations, and
   * each method of an interface in the client's hierarchy that one of them overrides in turn. An
   * interface that redeclares a method hides the declaration it overrides from {@code
   * getAllMembers}, but an implementation of the one overrides the other too, and javac reads a
   * deprecation from each.
   *
   * @param client the client interface
   * @param declarations the declarations of one method, as {@link #inheritedBy} groups them
   * @param elements the round's element utilities
   * @return the methods overridden, each once, in no order a caller should rely on
   */
  static Stream<ExecutableElement> overriddenBy(
      TypeElement client, List<ClientMethod> declarations, Elements elements) {
    Name name = declarations.getFirst().element().getSimpleName();
    return hierarchyOf(client, new LinkedHashSet<>()).stream()
        .flatMap(type -> ElementFilter.methodsIn(type.getEnclosedElements()).stream())
        .filter(method -> method.getSimpleName().equals(name))
        .filter(
            method ->
                declarations.stream()
                    .map(ClientMethod::element)
                    .anyMatch(
                        declaration ->
                            declaration.equals(method)
                                || elements.overrides(declaration, method, client)));
  }

  /**
   * Whether the client's implementation of one method takes its last parameter as varargs: where
   * any of its declarations does. A call through the client can then pass the elements one by one,
   * as javac finds that declaration among the client's members, and a varargs implementation takes
   * an array as well, so it accepts every call the client does.
   *
   * @param declarations the declarations of one method, as {@link #inheritedBy} groups them
   * @return true when any declaration is varargs
   */
  static boolean takesVarargs(List<ClientMethod> declarations) {
    return declarations.stream().anyMatch(declaration -> declaration.element().isVarArgs());
  }

  /**
   * Whether a method the client's implementation of one method overrides takes its last parameter
   * otherwise than the implementation does, as {@link #takesVarargs} decides it: as varargs where
   * the implementation takes an array, or the other way round. javac reports the implementation
   * then, under {@code overrides}. A client may redeclare a base's varargs method with an array, or
   * inherit one method from two bases that differ.
   *
   * @param client the client interface
   * @param declarations the declarations of one method, as {@link #inheritedBy} groups them
   * @param elements the round's element utilities
   * @return true when one of the methods overridden differs
   */
  static boolean differsInVarargs(
      TypeElement client, List<ClientMethod> declarations, Elements elements) {
    boolean varargs = takesVarargs(declarations);
    return overriddenBy(client, declarations, elements)
        .anyMatch(method -> method.isVarArgs() != varargs);
  }

  /** An interface and every interface it extends, each once, the interface itself first. */
  private static Set<TypeElement> hierarchyOf(TypeElement type, Set<TypeElement> visited) {
    if (visited.add(type)) {
      for (TypeMirror parent : type.getInterfaces()) {
        hierarchyOf((TypeElement) ((DeclaredType) parent).asElement(), visited);
      }
    }
    return visited;
  }

  /**
   * A name + erased-parameter-types key, so diamond-inherited duplicates collapse to one method.
   * The parameter types are the client's: {@code get(ID)} in a {@code Repo<ID>} the client extends
   * as {@code Repo<String>} is the same method as another base's {@code get(String)}, though the
   * two declarations erase differently.
   */
  private static String erasedSignature(ClientMethod method, Types types) {
    StringBuilder key = new StringBuilder(method.element().getSimpleName().toString()).append('(');
    for (ClientMethod.Parameter parameter : method.parameters()) {
      key.append(erasureOf(parameter, types)).append(',');
    }
    return key.append(')').toString();
  }

  /**
   * A parameter's erasure as the client has the method.
   *
   * <p>A type variable of the method's own erases to its leftmost bound, but javac rebuilds a bound
   * of interfaces alone with {@code Object} in front when it substitutes inside it, and the rebuilt
   * bound erases to {@code Object}. The leftmost bound is found as {@link TypeNames} pairs bounds,
   * from the end, so {@code <X extends Comparable<T> & Serializable>} still erases to {@code
   * Comparable}. A leftmost bound that is another of the method's variables erases as that one
   * does, so {@code <P extends Map<String, T> & Serializable, Q extends P>} erases {@code Q} to
   * {@code Map} too.
   */
  static TypeMirror erasureOf(ClientMethod.Parameter parameter, Types types) {
    return erasure(parameter.type(), types);
  }

  private static TypeMirror erasure(TypeMirror type, Types types) {
    if (type.getKind() == TypeKind.TYPEVAR && declaredByMethod((TypeVariable) type)) {
      TypeVariable variable = (TypeVariable) type;
      TypeMirror upperBound = variable.getUpperBound();
      List<? extends TypeMirror> bounds =
          upperBound.getKind() == TypeKind.INTERSECTION
              ? ((IntersectionType) upperBound).getBounds()
              : List.of(upperBound);
      int declared = ((TypeParameterElement) variable.asElement()).getBounds().size();
      // Ends: javac refuses a cycle of bounds among one method's type parameters.
      return erasure(bounds.get(Math.max(bounds.size() - declared, 0)), types);
    }
    if (type.getKind() == TypeKind.ARRAY) {
      return types.getArrayType(erasure(((ArrayType) type).getComponentType(), types));
    }
    return types.erasure(type);
  }

  private static boolean isObjectMethod(Element method) {
    return method.getEnclosingElement() instanceof TypeElement type
        && type.getQualifiedName().contentEquals("java.lang.Object");
  }

  /**
   * The first generic interface the client names without type arguments on its way to the interface
   * that declares an inherited method, if it names one, with the interface whose clause names it
   * so. A client's own methods are reached through nothing. Each interface is searched once, so a
   * hierarchy of diamonds costs one visit per interface.
   */
  private static Optional<ClientMethod.RawClause> rawClauseTo(
      TypeElement from, TypeElement declaring, Types types, Set<TypeElement> visited) {
    if (!visited.add(from)) {
      return Optional.empty();
    }
    TypeMirror target = types.erasure(declaring.asType());
    for (TypeMirror parent : from.getInterfaces()) {
      if (!types.isSubtype(types.erasure(parent), target)) {
        continue;
      }
      TypeElement extended = (TypeElement) ((DeclaredType) parent).asElement();
      if (RawTypes.isRaw(parent)) {
        return Optional.of(new ClientMethod.RawClause(from, extended));
      }
      Optional<ClientMethod.RawClause> deeper = rawClauseTo(extended, declaring, types, visited);
      if (deeper.isPresent()) {
        return deeper;
      }
    }
    return Optional.empty();
  }

  /**
   * A type as one declaration writes it, with that declaration: the interface that declares a
   * method, or the one whose {@code extends} clause binds a type variable to it.
   */
  record Written(TypeMirror type, TypeElement writer) {}

  /**
   * The interface that wrote the type at one position of a method's return type, as {@link
   * #writtenAt} finds it.
   *
   * @param path the type-argument index at each level from the return type to the position,
   *     outermost first
   */
  static TypeElement writerOf(ClientMethod method, List<Integer> path) {
    return writtenAt(method, path).writer();
  }

  /**
   * The type at one position of a method's return type, as the declaration that wrote it names it,
   * with that declaration.
   *
   * <p>Where the method's declaration names a type there, the method's own interface wrote it.
   * Where it names a type variable, the {@code extends} clause that binds the variable wrote what
   * stands in its place, and a clause that binds it to a variable of its own interface hands the
   * question on to the clause that binds that one. A client that binds a base's {@code E} to a type
   * it misspells wrote that type in source, where javac reports it, though the base and its
   * declaration were read from a class file.
   *
   * @param path the type-argument index at each level from the return type to the position,
   *     outermost first
   */
  static Written writtenAt(ClientMethod method, List<Integer> path) {
    Map<Element, Binding> bindings = bindingsOf(clientOf(method));
    Written current = new Written(method.element().getReturnType(), method.declaring());
    for (int index : path) {
      current = bound(current, bindings);
      if (current.type().getKind() != TypeKind.DECLARED) {
        return current;
      }
      List<? extends TypeMirror> arguments = ((DeclaredType) current.type()).getTypeArguments();
      if (index >= arguments.size()) {
        return current;
      }
      current = new Written(arguments.get(index), current.writer());
    }
    return bound(current, bindings);
  }

  /**
   * Every type the declaration of a method writes, each with the declaration that wrote it: its
   * return type, its parameter types and the bounds of its own type parameters, each read as {@link
   * #within} reads it.
   */
  static Stream<Written> writtenBy(ClientMethod method) {
    ExecutableElement element = method.element();
    TypeElement declaring = method.declaring();
    return Stream.of(
            Stream.of(element.getReturnType()),
            element.getParameters().stream().map(Element::asType),
            element.getTypeParameters().stream()
                .flatMap(parameter -> parameter.getBounds().stream()))
        .flatMap(types -> types)
        .flatMap(type -> within(method, new Written(type, declaring)));
  }

  /**
   * A type a method's declaration writes, then each type it is made of, depth first, each with the
   * declaration that wrote it: the type's enclosing type, its type arguments, an array's component
   * and a wildcard's bounds. Where it names a type variable an {@code extends} clause binds, the
   * variable comes first, as a type-use annotation on it is the declaration's own, and then what
   * the clause writes in its place, as {@link #writtenAt} follows it. A type variable of the
   * method's own is not followed: its bounds are written where it is declared.
   */
  static Stream<Written> within(ClientMethod method, Written written) {
    return within(written, bindingsOf(clientOf(method)));
  }

  /**
   * A type, then each type it is made of, depth first, as {@link #within(ClientMethod, Written)}
   * reads them, following no binding: for a type that names no variable a clause binds, such as the
   * bound of a client's own type parameter or an argument an {@code extends} clause writes.
   */
  static Stream<Written> within(Written written) {
    return within(written, Map.of());
  }

  private static Stream<Written> within(Written written, Map<Element, Binding> bindings) {
    return Stream.concat(
        Stream.of(written),
        bindingOf(written, bindings)
            .map(next -> within(next, bindings))
            .orElseGet(() -> partsOf(written).flatMap(part -> within(part, bindings))));
  }

  /**
   * The types a type is made of, each written by the same declaration: its enclosing type, its type
   * arguments, an array's component, or a wildcard's bounds. javac keeps the type arguments of a
   * type it could not resolve, so they are read too.
   */
  private static Stream<Written> partsOf(Written written) {
    TypeMirror type = written.type();
    Stream<TypeMirror> parts =
        switch (type.getKind()) {
          case DECLARED, ERROR ->
              Stream.concat(
                  Stream.of(((DeclaredType) type).getEnclosingType())
                      .filter(enclosing -> enclosing.getKind() == TypeKind.DECLARED),
                  ((DeclaredType) type).getTypeArguments().stream().map(TypeMirror.class::cast));
          case ARRAY -> Stream.of(((ArrayType) type).getComponentType());
          case WILDCARD ->
              Stream.of(
                      ((WildcardType) type).getExtendsBound(),
                      ((WildcardType) type).getSuperBound())
                  .filter(Objects::nonNull);
          default -> Stream.empty();
        };
    return parts.map(part -> new Written(part, written.writer()));
  }

  /**
   * What stands in place of a type variable an {@code extends} clause binds, with the clause's
   * interface, following each binding to a variable in turn; any other type as it is.
   */
  private static Written bound(Written written, Map<Element, Binding> bindings) {
    Written current = written;
    for (Optional<Written> next = bindingOf(current, bindings);
        next.isPresent();
        next = bindingOf(current, bindings)) {
      current = next.get();
    }
    return current;
  }

  /** What one {@code extends} clause binds a type variable to, if the type is one it binds. */
  private static Optional<Written> bindingOf(Written written, Map<Element, Binding> bindings) {
    return written.type().getKind() == TypeKind.TYPEVAR
        ? Optional.ofNullable(bindings.get(((TypeVariable) written.type()).asElement()))
            .map(binding -> new Written(binding.argument(), binding.writer()))
        : Optional.empty();
  }

  /** The client interface a method is read as a member of. */
  private static TypeElement clientOf(ClientMethod method) {
    return (TypeElement) method.owner().asElement();
  }

  /**
   * What each {@code extends} clause among the client's interfaces, and theirs in turn, binds each
   * type parameter to, the first binding of a parameter kept. A raw clause binds nothing.
   *
   * <p>A clause names only the variables of the interface it belongs to, which a clause nearer the
   * client binds in turn, so following the bindings from any variable ends; {@link #bound} needs no
   * guard. The naming walk in {@link TypeNames} reads the same clauses and keeps the guard against
   * a cycle that its original in {@code hkj-processor} has, where a spec's clauses can bind each
   * way round.
   */
  private static Map<Element, Binding> bindingsOf(TypeElement client) {
    Map<Element, Binding> bindings = new HashMap<>();
    bindClauses(client, new HashSet<>(), bindings);
    return Map.copyOf(bindings);
  }

  private static void bindClauses(
      TypeElement type, Set<TypeElement> visited, Map<Element, Binding> bindings) {
    if (!visited.add(type)) {
      return;
    }
    for (TypeMirror parent : type.getInterfaces()) {
      DeclaredType clause = (DeclaredType) parent;
      TypeElement extended = (TypeElement) clause.asElement();
      List<? extends TypeParameterElement> parameters = extended.getTypeParameters();
      List<? extends TypeMirror> arguments = clause.getTypeArguments();
      if (arguments.size() == parameters.size()) {
        for (int index = 0; index < parameters.size(); index++) {
          bindings.putIfAbsent(parameters.get(index), new Binding(type, arguments.get(index)));
        }
      }
      bindClauses(extended, visited, bindings);
    }
  }

  /**
   * The first type variable of an interface that a method's signature names. Read through a raw
   * type, the signature is the declaration, and nothing binds such a variable.
   */
  static Optional<TypeVariable> interfaceVariableIn(ClientMethod method) {
    return method.written().stream()
        .flatMap(ClientMethods::typeVariablesIn)
        .filter(variable -> !declaredByMethod(variable))
        .findFirst();
  }

  /**
   * The client's type parameter that one of the method's own hides, where the method's signature
   * names the client's: the generated client declares both in one scope, where the method's wins. A
   * method that hides a name its signature never uses restates as it is.
   */
  static Optional<TypeParameterElement> hiddenClientParameter(
      ClientMethod method, TypeElement client) {
    List<TypeVariable> named =
        method.written().stream().flatMap(ClientMethods::typeVariablesIn).toList();
    return method.signature().getTypeVariables().stream()
        .map(own -> own.asElement().getSimpleName())
        .flatMap(
            name ->
                client.getTypeParameters().stream()
                    .filter(parameter -> parameter.getSimpleName().contentEquals(name)))
        .filter(
            parameter ->
                named.stream().anyMatch(variable -> variable.asElement().equals(parameter)))
        .map(parameter -> (TypeParameterElement) parameter)
        .findFirst();
  }

  /**
   * Every type variable a type names, at any depth: in its type arguments, its enclosing type, an
   * array's component, a wildcard's bounds and an intersection's arms. A variable's own bounds are
   * not followed, as they belong to its declaration, and a recursive bound such as {@code <X
   * extends Comparable<X>>} would lead back to it.
   */
  private static Stream<TypeVariable> typeVariablesIn(TypeMirror type) {
    return switch (type.getKind()) {
      case TYPEVAR -> Stream.of((TypeVariable) type);
      case DECLARED -> {
        DeclaredType declared = (DeclaredType) type;
        yield Stream.concat(
                Stream.of(declared.getEnclosingType()), declared.getTypeArguments().stream())
            .flatMap(ClientMethods::typeVariablesIn);
      }
      case ARRAY -> typeVariablesIn(((ArrayType) type).getComponentType());
      case WILDCARD -> {
        WildcardType wildcard = (WildcardType) type;
        yield Stream.of(wildcard.getExtendsBound(), wildcard.getSuperBound())
            .filter(Objects::nonNull)
            .flatMap(ClientMethods::typeVariablesIn);
      }
      case INTERSECTION ->
          ((IntersectionType) type).getBounds().stream().flatMap(ClientMethods::typeVariablesIn);
      default -> Stream.empty();
    };
  }

  /** Whether a type variable is one a method declares, rather than a class or an interface. */
  private static boolean declaredByMethod(TypeVariable variable) {
    return ((TypeParameterElement) variable.asElement()).getGenericElement().getKind()
        == ElementKind.METHOD;
  }
}
