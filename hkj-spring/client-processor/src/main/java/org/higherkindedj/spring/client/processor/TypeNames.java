// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/**
 * Names a type as the author wrote it, with its type-use annotations kept.
 *
 * <p>{@link TypeName#get(TypeMirror)} rebuilds a name from the element alone and never consults
 * {@link TypeMirror#getAnnotationMirrors()} at any depth, so every type-use annotation on a
 * declaration is dropped on the way into generated source. A client is generated into the annotated
 * interface's own package, which is the consumer's to mark: under a {@code @NullMarked} {@code
 * package-info} or {@code module-info}, an unannotated type <em>means</em> non-null, so a dropped
 * {@code @Nullable} does not leave the contract unstated - it states the opposite of what the
 * author wrote, on a facade that is meant to mirror their interface exactly.
 *
 * <p>Both {@code typeNameOf} forms are copies of the ones in {@code hkj-processor}'s {@code
 * ProcessorUtils} that name a type for a known package and take {@code Types} and {@code Elements},
 * kept rather than shared. Sharing would mean depending on that module, which is an annotation
 * processor: it would join this one on the consumer's processor path and generate optics they never
 * asked for. The walk they perform is javapoet's own; if one copy changes, the other should, and
 * {@code ProcessorUtils} points back here. Which annotations the client can write is read by {@link
 * AnnotationSpecs#writesCleanlyIn}, the counterpart of {@code ProcessorUtils}' {@code
 * writableFrom}. Both forms are needed: a client restates each method as a member of the client
 * interface, read under the type arguments the client gives the interfaces it extends, and that
 * reading drops what the plain form keeps. The member form of {@link #typeVariableOf(TypeVariable,
 * TypeParameterElement, DeclaredType, String, Elements, Types)} has no counterpart there: it
 * follows the loop {@code PathProcessor} writes a bridge's type parameters with, but pairs the
 * bounds from the end, for the reason the method gives.
 */
final class TypeNames {

  private TypeNames() {
    // Utility class - prevent instantiation
  }

  /**
   * The name of a type as written, with its type-use annotations kept, for a client written into
   * {@code targetPackage}.
   *
   * <p>An annotation is kept only where that package can write it cleanly, as {@link
   * AnnotationSpecs#writesCleanlyIn} reads it. One javac could not resolve, which is one missing
   * from the compile classpath, as an annotation a base interface in a jar was compiled against can
   * be, and one private or package-private to another package are left off, as either fails the
   * build compiling the client. So is one whose arguments name a class, an enum constant or an
   * annotation that fails the same test, as {@code @Tag(Internal.class)} does where {@code
   * Internal} is package-private to another package. The package matters because a client restates
   * the methods it inherits, which a base interface in another package may have annotated with
   * something only that package can name.
   *
   * <p>So is one a class file wrote against another version of a type than this classpath has,
   * where javac would not take it as written, and one naming a constant javac has not resolved yet,
   * which would be written with the wrong value. That covers a member left to its default whose type
   * this classpath lacks, a class value its member's bound no longer takes, and an annotation type
   * whose {@code @Target} here leaves out type uses.
   *
   * <p>One deprecated anywhere in its nesting, or in a member its arguments set, is left off too,
   * as it would draw a warning in the client, whether {@code @Deprecated} or a javadoc {@code
   * @deprecated} tag alone deprecates it. A declaration annotation the client copies is kept with
   * that warning suppressed instead, since leaving it off changes the request Spring sends. Of the
   * type-use annotations, Spring reads only jspecify's {@code @Nullable}, which is current, so
   * leaving a deprecated one off changes nothing it sends, and hkj-processor leaves the same one off
   * the optics it generates.
   *
   * <p>A type read with {@link Types#asMemberOf} has already lost the annotations written on a type
   * variable's use; name one of those with {@link #typeNameOf(TypeMirror, TypeMirror, DeclaredType,
   * String, Elements, Types)}.
   *
   * @param type the type to name; must not be null
   * @param client the client, whose member types hide a name of theirs; must not be null
   * @param targetPackage the package the client is written into; must not be null
   * @param elements the round's element utilities, which read a deprecation; must not be null
   * @param types the round's type utilities, which read a class value against its member's bound;
   *     must not be null
   * @return its name, annotated as the source annotated it wherever the client can say so
   *     (non-null)
   */
  static TypeName typeNameOf(
      TypeMirror type, TypeElement client, String targetPackage, Elements elements, Types types) {
    return new Naming(Map.of(), memberTypesOf(client, elements), targetPackage, elements, types)
        .name(type, type);
  }

  /**
   * The name of a member's type read under an owner, with the type-use annotations its declaration
   * wrote kept, for a client written into {@code targetPackage}.
   *
   * <p>{@link Types#asMemberOf} replaces each type variable a member's type names with what the
   * owner binds it to, and javac's substitution drops any annotation written on that use of the
   * variable: {@code EitherPath<ApiErr, @Nullable T>} comes back as {@code EitherPath<ApiErr, T>},
   * even under the declaring interface itself, where {@code T} is bound to {@code T}. An annotation
   * on a variable's use applies to whatever replaces the variable, so this walks the substituted
   * type beside the declared one and writes each such annotation onto the replacement, unless the
   * replacement already carries one of the same annotation type.
   *
   * <p>The variable may be bound on the way, by a supertype clause between the member and the
   * owner: under {@code Mid<M> extends Repo<@Nullable M>}, the member's {@code T} is Mid's
   * {@code @Nullable M} before it is the owner's anything. The walk follows the owner's
   * superinterface clauses as written, from the variable to what each clause binds it to, and keeps
   * what each of them wrote. Where the declaration and the substituted type part company, below a
   * replaced variable, it goes on with the substituted type alone. Annotations are kept as {@link
   * #typeNameOf(TypeMirror, TypeElement, String, Elements, Types)} keeps them.
   *
   * @param type the member's type as the owner has it, {@code asMemberOf}'s answer; must not be
   *     null
   * @param declared the same type as the member declares it, such as its own {@code
   *     getReturnType()}; must not be null
   * @param owner the instantiation the member was read under; must not be null
   * @param targetPackage the package the client is written into; must not be null
   * @param elements the round's element utilities, which read a deprecation; must not be null
   * @param types the round's type utilities, which read a class value against its member's bound;
   *     must not be null
   * @return its name, annotated as the source annotated it wherever the client can say so
   *     (non-null)
   */
  static TypeName typeNameOf(
      TypeMirror type,
      TypeMirror declared,
      DeclaredType owner,
      String targetPackage,
      Elements elements,
      Types types) {
    return typeNameOf(type, declared, owner, targetPackage, elements, types, Set.of());
  }

  /**
   * Like {@link #typeNameOf(TypeMirror, TypeMirror, DeclaredType, String, Elements, Types)}, but
   * omits the annotation types in {@code omitted} from the part of the type that an annotation
   * written in front of the parameter already annotates (the component type of an array, the
   * enclosing type of an inner class, or the type itself otherwise), while keeping them anywhere
   * else in the name.
   *
   * @param type the type as the owner has it; must not be null
   * @param declared the same type as the member declares it; must not be null
   * @param owner the instantiation the member was read under; must not be null
   * @param targetPackage the package the client is written into; must not be null
   * @param elements the round's element utilities; must not be null
   * @param types the round's type utilities; must not be null
   * @param omitted annotation types already written on the parameter; must not be null
   * @return its name, annotated without duplicating the parameter's own copy (non-null)
   */
  static TypeName typeNameOf(
      TypeMirror type,
      TypeMirror declared,
      DeclaredType owner,
      String targetPackage,
      Elements elements,
      Types types,
      Set<TypeName> omitted) {
    return namingUnder(owner, targetPackage, elements, types).name(type, declared, omitted);
  }

  /**
   * The name of a class as its raw type is written in the client's facade, which a class literal
   * needs.
   *
   * @param type the class to name; must not be null
   * @param client the client, whose member types hide a name of theirs; must not be null
   * @param elements the round's element utilities; must not be null
   * @return its name, in full where a member type of the client hides it (non-null)
   */
  static ClassName classNameOf(TypeElement type, TypeElement client, Elements elements) {
    return spelled(ClassName.get(type), memberTypesOf(client, elements));
  }

  /** The simple names of the types the client declares and inherits, which its facade inherits. */
  private static Set<String> memberTypesOf(TypeElement client, Elements elements) {
    return ElementFilter.typesIn(elements.getAllMembers(client)).stream()
        .map(member -> member.getSimpleName().toString())
        .collect(Collectors.toUnmodifiableSet());
  }

  /**
   * The class's name, spelled in full where the facade would read its first part as one of {@code
   * memberTypes}. javapoet writes a class of the file's own package by its simple name, and a
   * nested class under an import of the outermost one, whatever the facade inherits. It writes a
   * name with no package as it stands, so the whole name goes there.
   */
  private static ClassName spelled(ClassName name, Set<String> memberTypes) {
    return memberTypes.contains(name.topLevelClassName().simpleName())
        ? ClassName.get("", name.canonicalName())
        : name;
  }

  /** The walk that names what is read under {@code owner}, the client's own type. */
  private static Naming namingUnder(
      DeclaredType owner, String targetPackage, Elements elements, Types types) {
    return new Naming(
        clausesOf(owner),
        memberTypesOf((TypeElement) owner.asElement(), elements),
        targetPackage,
        elements,
        types);
  }

  /**
   * What the owner, and each superinterface clause below it as written, binds each type parameter
   * to: the owner's own arguments, then every clause reached from its type, the first binding of a
   * parameter kept. A variable bound to itself, as the declaring type's own instantiation binds
   * each, leads nowhere and is left out; so is a raw clause, which binds nothing.
   */
  private static Map<Element, TypeMirror> clausesOf(DeclaredType owner) {
    Map<Element, TypeMirror> clauses = new HashMap<>();
    bindClause(owner, clauses);
    bindSupertypeClauses((TypeElement) owner.asElement(), new HashSet<>(), clauses);
    return Map.copyOf(clauses);
  }

  private static void bindSupertypeClauses(
      TypeElement type, Set<TypeElement> visited, Map<Element, TypeMirror> clauses) {
    if (!visited.add(type)) {
      return;
    }
    for (TypeMirror parent : type.getInterfaces()) {
      DeclaredType clause = (DeclaredType) parent;
      bindClause(clause, clauses);
      bindSupertypeClauses((TypeElement) clause.asElement(), visited, clauses);
    }
  }

  private static void bindClause(DeclaredType clause, Map<Element, TypeMirror> clauses) {
    List<? extends TypeParameterElement> parameters =
        ((TypeElement) clause.asElement()).getTypeParameters();
    List<? extends TypeMirror> arguments = clause.getTypeArguments();
    if (arguments.size() != parameters.size()) {
      return;
    }
    for (int index = 0; index < parameters.size(); index++) {
      TypeMirror argument = arguments.get(index);
      if (!(argument instanceof TypeVariable variable
          && variable.asElement().equals(parameters.get(index)))) {
        clauses.putIfAbsent(parameters.get(index), argument);
      }
    }
  }

  /**
   * One naming walk: the supertype clauses a variable may be bound through, the names of the
   * client's member types, which hide any other class of theirs, the package the client is written
   * into, which decides the annotations it can carry, and the round's element and type utilities,
   * which read a deprecation and a class value's bound.
   */
  private record Naming(
      Map<Element, TypeMirror> clauses,
      Set<String> memberTypes,
      String targetPackage,
      Elements elements,
      Types types) {

    /**
     * The declaration's counterpart of {@code type}, where it is of the same kind, or {@code type}
     * itself where the two part company: below a variable nothing binds, the declaration has no
     * parts of its own, and the walk goes on with the substituted type alone.
     */
    private static TypeMirror sameKindOr(TypeMirror declared, TypeMirror type) {
      return declared.getKind() == type.getKind() ? declared : type;
    }

    TypeName name(TypeMirror type, TypeMirror declared) {
      return name(type, declared, Set.of());
    }

    TypeName name(TypeMirror type, TypeMirror declared, Set<TypeName> omitted) {
      Map<Element, AnnotationMirror> annotations = new LinkedHashMap<>();
      type.getAnnotationMirrors()
          .forEach(
              annotation ->
                  annotations.putIfAbsent(annotation.getAnnotationType().asElement(), annotation));
      // A variable's use keeps what was written on it, and so does each clause binding it on the
      // way to the owner; the last of them is what the substituted type stands in for. Each
      // variable is followed once, so a cycle of clauses stops where it closes.
      TypeMirror twin = declared;
      Set<Element> followed = new HashSet<>();
      while (twin.getKind() == TypeKind.TYPEVAR
          && followed.add(((TypeVariable) twin).asElement())) {
        twin.getAnnotationMirrors()
            .forEach(
                annotation ->
                    annotations.putIfAbsent(
                        annotation.getAnnotationType().asElement(), annotation));
        TypeMirror bound = clauses.get(((TypeVariable) twin).asElement());
        if (bound == null) {
          break;
        }
        twin = bound;
      }
      boolean handsDown =
          type.getKind() == TypeKind.ARRAY
              || (type.getKind() == TypeKind.DECLARED
                  && ((DeclaredType) type).getEnclosingType().getKind() == TypeKind.DECLARED);
      List<AnnotationSpec> specs =
          annotations.values().stream()
              .filter(
                  annotation ->
                      AnnotationSpecs.writesCleanlyIn(annotation, targetPackage, elements, types))
              .map(AnnotationSpecs::copyOf)
              .filter(spec -> handsDown || !omitted.contains(spec.type()))
              .map(this::spelledOut)
              .toList();
      // Dispatch on the kind, as javapoet's own visitor does, rather than on the interface: javac's
      // intersection implements DeclaredType, so a pattern switch would send one down the declared
      // arm and ask it for a class element it does not have.
      TypeName name =
          switch (type.getKind()) {
            case ARRAY -> arrayNameOf((ArrayType) type, twin, omitted);
            case WILDCARD -> wildcardNameOf((WildcardType) type, twin);
            case DECLARED, ERROR -> declaredNameOf((DeclaredType) type, twin, omitted);
            default -> TypeName.get(type);
          };
      return specs.isEmpty() ? name : name.annotated(specs);
    }

    /** The annotation, with its type's name in full where a member type of the client hides it. */
    private AnnotationSpec spelledOut(AnnotationSpec spec) {
      AnnotationSpec.Builder copy =
          AnnotationSpec.builder(spelled((ClassName) spec.type(), memberTypes));
      spec.members()
          .forEach((name, values) -> values.forEach(value -> copy.addMember(name, value)));
      return copy.build();
    }

    private TypeName arrayNameOf(ArrayType array, TypeMirror declared, Set<TypeName> omitted) {
      ArrayType twin = (ArrayType) sameKindOr(declared, array);
      return ArrayTypeName.of(name(array.getComponentType(), twin.getComponentType(), omitted));
    }

    private TypeName declaredNameOf(
        DeclaredType declared, TypeMirror written, Set<TypeName> omitted) {
      // The declaration corresponds part for part only where it names the same shape: a raw read
      // of a generic type drops the arguments.
      DeclaredType sameKind = (DeclaredType) sameKindOr(written, declared);
      DeclaredType twin =
          sameKind.getTypeArguments().size() == declared.getTypeArguments().size()
              ? sameKind
              : declared;
      TypeElement element = (TypeElement) declared.asElement();
      ClassName rawType = spelled(ClassName.get(element), memberTypes);
      // Not rawType's simple name, which is the whole name where it is spelled in full
      String simpleName = element.getSimpleName().toString();
      TypeMirror enclosingType = declared.getEnclosingType();
      // A static member has no enclosing instance type, so javac reports NONE for it and the kind
      // test alone settles both cases.
      TypeName enclosing =
          enclosingType.getKind() == TypeKind.NONE
              ? null
              : name(enclosingType, twin.getEnclosingType(), omitted);
      List<? extends TypeMirror> arguments = declared.getTypeArguments();
      List<? extends TypeMirror> twinArguments = twin.getTypeArguments();
      List<TypeName> argumentNames =
          IntStream.range(0, arguments.size())
              .mapToObj(index -> name(arguments.get(index), twinArguments.get(index)))
              .toList();
      if (enclosing instanceof ParameterizedTypeName parameterised) {
        return parameterised.nestedClass(simpleName, argumentNames);
      }
      // An annotation on the enclosing type is written before it - `@Marker Outer.Inner` annotates
      // Outer, not Inner - and ClassName.get(element) carries none of it. Rebuilding the name under
      // the enclosing keeps it; for an unannotated enclosing it reproduces the same name.
      if (enclosing instanceof ClassName enclosingName) {
        rawType = enclosingName.nestedClass(simpleName);
      }
      return argumentNames.isEmpty()
          ? rawType
          : ParameterizedTypeName.get(rawType, argumentNames.toArray(new TypeName[0]));
    }

    private TypeName wildcardNameOf(WildcardType wildcard, TypeMirror declared) {
      // A substituted wildcard keeps the declared one's kind, so an extends bound pairs with an
      // extends bound and a super bound with a super bound.
      WildcardType twin = (WildcardType) sameKindOr(declared, wildcard);
      TypeMirror extendsBound = wildcard.getExtendsBound();
      if (extendsBound != null) {
        return WildcardTypeName.subtypeOf(name(extendsBound, twin.getExtendsBound()));
      }
      TypeMirror superBound = wildcard.getSuperBound();
      return superBound == null
          ? WildcardTypeName.subtypeOf(ClassName.OBJECT)
          : WildcardTypeName.supertypeOf(name(superBound, twin.getSuperBound()));
    }
  }

  /**
   * The declaration of a type parameter, with the annotations on its bounds kept.
   *
   * <p>{@link TypeVariableName#get(TypeParameterElement)} names each bound through {@link
   * TypeName#get(TypeMirror)}, which drops the annotation, and then removes any bound that is bare
   * {@code Object}. Between them {@code <T extends @Nullable Object>} becomes {@code <T>}, and the
   * generated client no longer admits an instantiation the interface it fronts permits.
   *
   * <p>The bounds are all that is copied. An annotation written on the parameter itself, as in
   * {@code <@Marker T>}, is left behind: the same {@code TypeVariableName} declares the parameter
   * and is written wherever it is named, and an annotation legal on the declaration need not be
   * legal at a use - a {@code TYPE_PARAMETER} one is rejected outright as a type argument.
   *
   * @param parameter the type parameter to name, one of the client's own; must not be null
   * @param targetPackage the package the client is written into; must not be null
   * @param elements the round's element utilities, which read a deprecation; must not be null
   * @param types the round's type utilities, which read a class value against its member's bound;
   *     must not be null
   * @return its name, with its bounds annotated as the source annotated them wherever the client
   *     can say so (non-null)
   */
  static TypeVariableName typeVariableOf(
      TypeParameterElement parameter, String targetPackage, Elements elements, Types types) {
    TypeElement client = (TypeElement) parameter.getGenericElement();
    TypeName[] bounds =
        parameter.getBounds().stream()
            .map(bound -> typeNameOf(bound, client, targetPackage, elements, types))
            .toArray(TypeName[]::new);
    return TypeVariableName.get(parameter.getSimpleName().toString(), bounds);
  }

  /**
   * The declaration of a method's own type parameter as the method is read under an owner, with the
   * annotations its declaration wrote on its bounds kept.
   *
   * <p>{@link Types#asMemberOf} leaves the method's own variables unbound but substitutes inside
   * their bounds, so {@code <X extends T>} on a {@code Repo<T>} the client extends as {@code
   * Repo<UserDto>} is read as {@code <X extends UserDto>}. Named from the declaration instead, the
   * bound would still say {@code T}, which the client cannot name. Each bound is named as {@link
   * #typeNameOf(TypeMirror, TypeMirror, DeclaredType, String, Elements, Types)} names a member's
   * type, beside the bound the declaration wrote.
   *
   * @param variable the variable as the owner has it, one of {@code asMemberOf}'s type variables;
   *     must not be null
   * @param declared the same parameter as the method declares it; must not be null
   * @param owner the instantiation the method was read under; must not be null
   * @param targetPackage the package the client is written into; must not be null
   * @param elements the round's element utilities, which read a deprecation; must not be null
   * @param types the round's type utilities, which read a class value against its member's bound;
   *     must not be null
   * @return its name, with its bounds annotated as the source annotated them wherever the client
   *     can say so (non-null)
   */
  static TypeVariableName typeVariableOf(
      TypeVariable variable,
      TypeParameterElement declared,
      DeclaredType owner,
      String targetPackage,
      Elements elements,
      Types types) {
    TypeMirror upperBound = variable.getUpperBound();
    List<? extends TypeMirror> bounds =
        upperBound.getKind() == TypeKind.INTERSECTION
            ? ((IntersectionType) upperBound).getBounds()
            : List.of(upperBound);
    List<? extends TypeMirror> declaredBounds = declared.getBounds();
    // Substitution keeps the declaration's bounds in order, but javac rebuilds an intersection of
    // interfaces alone with Object in front, so the two are paired from the end. A bound with no
    // counterpart is that Object, named from itself, which javapoet leaves off the declaration.
    int offset = bounds.size() - declaredBounds.size();
    Naming naming = namingUnder(owner, targetPackage, elements, types);
    TypeName[] names =
        IntStream.range(0, bounds.size())
            .mapToObj(
                index ->
                    naming.name(
                        bounds.get(index),
                        index >= offset ? declaredBounds.get(index - offset) : bounds.get(index)))
            .toArray(TypeName[]::new);
    return TypeVariableName.get(declared.getSimpleName().toString(), names);
  }
}
