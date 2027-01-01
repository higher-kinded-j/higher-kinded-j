// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.NoType;
import javax.lang.model.type.NullType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * The compiler's type utilities, answering for a class an importer generates as they will once it
 * is written. Until then javac gives an error type in its place, which passes for any type, so a
 * check of a spec would let through a mismatch that then fails in the generated class.
 *
 * <p>A generated class is final and extends only {@code Object}, so its name settles whether
 * another type takes it. Any other error type is left to the compiler, since a class another
 * processor writes may extend anything, and so is a type that only names a generated class, such as
 * a list of one.
 *
 * @param types the compiler's type utilities
 * @param generated whether a type is a class an importer generates and has not written yet
 * @param comparison a declaration answer common to both relations, or empty to ask javac
 */
record CompanionAwareTypes(
    Types types,
    Predicate<TypeMirror> generated,
    BiFunction<TypeMirror, TypeMirror, Optional<Boolean>> comparison)
    implements Types {
  CompanionAwareTypes(Types types, Predicate<TypeMirror> generated) {
    this(types, generated, (from, to) -> Optional.empty());
  }

  @Override
  public boolean isSubtype(TypeMirror type, TypeMirror supertype) {
    return settles(type, supertype)
        ? takes(supertype, type)
        : comparison.apply(type, supertype).orElseGet(() -> types.isSubtype(type, supertype));
  }

  @Override
  public boolean isAssignable(TypeMirror type, TypeMirror target) {
    return settles(type, target)
        ? takes(target, type)
        : comparison.apply(type, target).orElseGet(() -> types.isAssignable(type, target));
  }

  /** Whether one type is a generated class, and the other a type its name can be held against. */
  private boolean settles(TypeMirror first, TypeMirror second) {
    return (generated.test(first) && known(second)) || (generated.test(second) && known(first));
  }

  /** Whether a type is a class, an array or a primitive javac knows, or a generated class. */
  private boolean known(TypeMirror type) {
    TypeKind kind = type.getKind();
    return kind == TypeKind.DECLARED
        || kind == TypeKind.ARRAY
        || kind.isPrimitive()
        || generated.test(type);
  }

  /**
   * Whether a target takes a type, one of them a generated class: the same class, or {@code
   * Object}. javac keeps an unwritten class's name as the source wrote it, so {@code AddressLenses}
   * and {@code com.example.AddressLenses} are taken to be one class.
   */
  private static boolean takes(TypeMirror target, TypeMirror type) {
    String wanted = ProcessorUtils.qualifiedTypeName(target);
    String given = ProcessorUtils.qualifiedTypeName(type);
    return wanted.equals(Object.class.getCanonicalName())
        || wanted.equals(given)
        || wanted.endsWith("." + given)
        || given.endsWith("." + wanted);
  }

  @Override
  public Element asElement(TypeMirror type) {
    return types.asElement(type);
  }

  @Override
  public boolean isSameType(TypeMirror first, TypeMirror second) {
    return types.isSameType(first, second);
  }

  @Override
  public boolean contains(TypeMirror container, TypeMirror contained) {
    return types.contains(container, contained);
  }

  @Override
  public boolean isSubsignature(ExecutableType first, ExecutableType second) {
    return types.isSubsignature(first, second);
  }

  @Override
  public List<? extends TypeMirror> directSupertypes(TypeMirror type) {
    return types.directSupertypes(type);
  }

  @Override
  public TypeMirror erasure(TypeMirror type) {
    return types.erasure(type);
  }

  @Override
  public TypeElement boxedClass(PrimitiveType type) {
    return types.boxedClass(type);
  }

  @Override
  public PrimitiveType unboxedType(TypeMirror type) {
    return types.unboxedType(type);
  }

  @Override
  public TypeMirror capture(TypeMirror type) {
    return types.capture(type);
  }

  @Override
  public PrimitiveType getPrimitiveType(TypeKind kind) {
    return types.getPrimitiveType(kind);
  }

  @Override
  public NullType getNullType() {
    return types.getNullType();
  }

  @Override
  public NoType getNoType(TypeKind kind) {
    return types.getNoType(kind);
  }

  @Override
  public ArrayType getArrayType(TypeMirror component) {
    return types.getArrayType(component);
  }

  @Override
  public WildcardType getWildcardType(TypeMirror extendsBound, TypeMirror superBound) {
    return types.getWildcardType(extendsBound, superBound);
  }

  @Override
  public DeclaredType getDeclaredType(TypeElement element, TypeMirror... arguments) {
    return types.getDeclaredType(element, arguments);
  }

  @Override
  public DeclaredType getDeclaredType(
      DeclaredType containing, TypeElement element, TypeMirror... arguments) {
    return types.getDeclaredType(containing, element, arguments);
  }

  @Override
  public TypeMirror asMemberOf(DeclaredType containing, Element element) {
    return types.asMemberOf(containing, element);
  }

  @Override
  public <T extends TypeMirror> T stripAnnotations(T type) {
    return types.stripAnnotations(type);
  }
}
