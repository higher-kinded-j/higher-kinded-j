// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

/**
 * Result of analysing a spec interface extending {@code OpticsSpec<S>}.
 *
 * <p>The analysis captures information needed to generate optics from the spec interface:
 *
 * <ul>
 *   <li>The source type {@code S} from {@code OpticsSpec<S>}
 *   <li>Abstract methods requiring generation (annotated with copy strategies)
 *   <li>The target package for generated code
 * </ul>
 *
 * <p>The analyser only produces this for a source type that is a class, record or interface, so
 * {@code sourceType} is always a declared type and {@code sourceTypeElement} is always its element.
 * A type variable or array is rejected at the declaration instead.
 *
 * @param specInterface the analysed spec interface element
 * @param sourceType the source type {@code S} from {@code OpticsSpec<S>}, always a declared type
 * @param sourceTypeElement the element of {@code sourceType} (for generating code)
 * @param opticMethods abstract methods that define optics to generate
 */
public record SpecAnalysis(
    TypeElement specInterface,
    TypeMirror sourceType,
    TypeElement sourceTypeElement,
    List<OpticMethodInfo> opticMethods) {

  /** The kind of optic defined by a method. */
  public enum OpticKind {
    /** A Lens optic. */
    LENS,
    /** A Prism optic. */
    PRISM,
    /** A Traversal optic. */
    TRAVERSAL,
    /** An Affine optic. */
    AFFINE,
    /** An Iso optic. */
    ISO,
    /** A Getter optic. */
    GETTER,
    /** A Fold optic. */
    FOLD
  }

  /** The copy strategy specified by an annotation. */
  public enum CopyStrategyKind {
    /** Uses the builder pattern. */
    VIA_BUILDER,
    /** Uses wither methods. */
    WITHER,
    /** Uses an all-args constructor. */
    VIA_CONSTRUCTOR,
    /** Uses a copy constructor and setter. */
    VIA_COPY_AND_SET,
    /** No copy strategy needed (for prisms and traversals). */
    NONE
  }

  /** The prism matching strategy specified by an annotation. */
  public enum PrismHintKind {
    /** Uses instanceof pattern matching. */
    INSTANCE_OF,
    /** Uses predicate and getter methods. */
    MATCH_WHEN,
    /** No prism hint specified. */
    NONE
  }

  /** The traversal strategy specified by an annotation. */
  public enum TraversalHintKind {
    /** Uses an explicit traversal reference. */
    TRAVERSE_WITH,
    /** Composes a lens to a field with a traversal. */
    THROUGH_FIELD,
    /** No traversal hint specified. */
    NONE
  }

  /**
   * Information about an abstract method defining an optic.
   *
   * @param method the abstract method element
   * @param opticKind the kind of optic (Lens, Prism, Traversal, etc.)
   * @param focusType the focus type {@code A} in {@code Lens<S, A>}
   * @param copyStrategy the copy strategy for lenses
   * @param copyStrategyInfo parsed annotation values for the copy strategy
   * @param prismHint the prism hint for prisms
   * @param prismHintInfo parsed annotation values for the prism hint
   * @param traversalHint the traversal hint for traversals
   * @param traversalHintInfo parsed annotation values for the traversal hint
   */
  public record OpticMethodInfo(
      ExecutableElement method,
      OpticKind opticKind,
      TypeMirror focusType,
      CopyStrategyKind copyStrategy,
      CopyStrategyInfo copyStrategyInfo,
      PrismHintKind prismHint,
      PrismHintInfo prismHintInfo,
      TraversalHintKind traversalHint,
      TraversalHintInfo traversalHintInfo) {

    /**
     * Returns the method name.
     *
     * @return the simple name of the method
     */
    public String methodName() {
      return method.getSimpleName().toString();
    }

    /**
     * Returns whether this optic requires a copy strategy annotation.
     *
     * @return true if this is a lens that needs a copy strategy
     */
    public boolean requiresCopyStrategy() {
      return opticKind == OpticKind.LENS;
    }

    /**
     * Returns whether this optic requires a prism hint annotation.
     *
     * @return true if this is a prism that needs a hint
     */
    public boolean requiresPrismHint() {
      return opticKind == OpticKind.PRISM;
    }

    /**
     * Returns whether this optic requires a traversal hint annotation.
     *
     * @return true if this is a traversal that needs a hint
     */
    public boolean requiresTraversalHint() {
      return opticKind == OpticKind.TRAVERSAL;
    }
  }

  /**
   * Parsed values from a copy strategy annotation.
   *
   * @param getter the getter method name on source (for @ViaBuilder)
   * @param toBuilder the toBuilder method name (for @ViaBuilder)
   * @param setter the setter method name (for @ViaBuilder, @ViaCopyAndSet)
   * @param build the build method name (for @ViaBuilder)
   * @param clear the builder method called before the setter (for @ViaBuilder), which empties the
   *     collection a Lombok {@code @Singular} or protobuf-java setter adds to, {@code clearTags};
   *     empty for none
   * @param witherMethod the wither method name (for @Wither)
   * @param parameterOrder the constructor parameter order (for @ViaConstructor)
   * @param copyConstructorParameterType the resolved type the copy constructor takes (for
   *     &#64;ViaCopyAndSet), or null to pass the source type unchanged
   * @param unboxedFocusType the primitive type the constructor or method the strategy writes
   *     through takes the focus as, or null to pass the focus unchanged
   * @param keepsSetterResult whether the setter is a wither that returns the source type whichever
   *     method the call binds (for &#64;ViaCopyAndSet), so that the lens hands back what it returns
   *     rather than the copy it calls it on
   * @param wholeArrayType the variable-arity array type the constructor call casts its last
   *     argument to, or null for no cast
   */
  public record CopyStrategyInfo(
      String getter,
      String toBuilder,
      String setter,
      String build,
      String clear,
      String witherMethod,
      String[] parameterOrder,
      TypeMirror copyConstructorParameterType,
      TypeMirror unboxedFocusType,
      boolean keepsSetterResult,
      TypeMirror wholeArrayType) {

    /**
     * Creates an empty copy strategy info.
     *
     * @return an empty CopyStrategyInfo
     */
    public static CopyStrategyInfo empty() {
      return new CopyStrategyInfo("", "", "", "", "", "", new String[0], null, null, false, null);
    }

    /**
     * Creates info for {@code @ViaBuilder} annotation.
     *
     * @param getter the getter method name
     * @param toBuilder the toBuilder method name
     * @param setter the setter method name on the builder
     * @param build the build method name
     * @param clear the builder method called before the setter, which empties the collection a
     *     Lombok {@code @Singular} or protobuf-java setter adds to, {@code clearTags}; empty for
     *     none
     * @param unboxedFocusType the primitive type the builder's setter takes the focus as, or null
     *     to pass the focus unchanged
     * @return a CopyStrategyInfo for builder pattern
     */
    public static CopyStrategyInfo forBuilder(
        String getter,
        String toBuilder,
        String setter,
        String build,
        String clear,
        TypeMirror unboxedFocusType) {
      return new CopyStrategyInfo(
          getter,
          toBuilder,
          setter,
          build,
          clear,
          "",
          new String[0],
          null,
          unboxedFocusType,
          false,
          null);
    }

    /**
     * Creates info for {@code @Wither} annotation.
     *
     * @param getter the getter method name
     * @param witherMethod the wither method name
     * @param unboxedFocusType the primitive type the wither takes the focus as, or null to pass the
     *     focus unchanged
     * @return a CopyStrategyInfo for wither pattern
     */
    public static CopyStrategyInfo forWither(
        String getter, String witherMethod, TypeMirror unboxedFocusType) {
      return new CopyStrategyInfo(
          getter, "", "", "", "", witherMethod, new String[0], null, unboxedFocusType, false, null);
    }

    /**
     * Creates info for {@code @ViaConstructor} annotation.
     *
     * @param parameterOrder the constructor parameter order
     * @param unboxedFocusType the primitive type the constructor takes the focus as, or null to
     *     pass the focus unchanged
     * @param wholeArrayType the array type the call casts its last argument to, or null for no cast
     * @return a CopyStrategyInfo for constructor pattern
     */
    public static CopyStrategyInfo forConstructor(
        String[] parameterOrder, TypeMirror unboxedFocusType, TypeMirror wholeArrayType) {
      return new CopyStrategyInfo(
          "", "", "", "", "", "", parameterOrder, null, unboxedFocusType, false, wholeArrayType);
    }

    /**
     * Creates info for {@code @ViaCopyAndSet} annotation.
     *
     * @param copyConstructorParameterType the resolved type the copy constructor takes, or null to
     *     pass the source type unchanged
     * @param setter the setter method name
     * @param unboxedFocusType the primitive type the setter takes the focus as, or null to pass the
     *     focus unchanged
     * @param keepsSetterResult whether the setter is a wither that returns the source type
     *     whichever method the call binds
     * @return a CopyStrategyInfo for copy-and-set pattern
     */
    public static CopyStrategyInfo forCopyAndSet(
        TypeMirror copyConstructorParameterType,
        String setter,
        TypeMirror unboxedFocusType,
        boolean keepsSetterResult) {
      return new CopyStrategyInfo(
          "",
          "",
          setter,
          "",
          "",
          "",
          new String[0],
          copyConstructorParameterType,
          unboxedFocusType,
          keepsSetterResult,
          null);
    }
  }

  /**
   * Parsed values from a prism hint annotation.
   *
   * @param targetType the type the generated {@code instanceof} names (for @InstanceOf)
   * @param predicate the predicate method name (for @MatchWhen)
   * @param getter the getter method name (for @MatchWhen)
   */
  public record PrismHintInfo(TypeMirror targetType, String predicate, String getter) {

    /**
     * Creates an empty prism hint info.
     *
     * @return an empty PrismHintInfo
     */
    public static PrismHintInfo empty() {
      return new PrismHintInfo(null, "", "");
    }

    /**
     * Creates info for {@code @InstanceOf} annotation.
     *
     * @param targetType the type the generated {@code instanceof} names: the annotation's class
     *     under the type arguments the source type pins down
     * @return a PrismHintInfo for instanceof matching
     */
    public static PrismHintInfo forInstanceOf(TypeMirror targetType) {
      return new PrismHintInfo(targetType, "", "");
    }

    /**
     * Creates info for {@code @MatchWhen} annotation.
     *
     * @param predicate the predicate method name
     * @param getter the getter method name
     * @return a PrismHintInfo for predicate matching
     */
    public static PrismHintInfo forMatchWhen(String predicate, String getter) {
      return new PrismHintInfo(null, predicate, getter);
    }
  }

  /**
   * Parsed values from a traversal hint annotation.
   *
   * @param traversalReference the traversal reference (for @TraverseWith)
   * @param fieldName the field name (for @ThroughField)
   * @param fieldTraversal the explicit traversal for the field (for @ThroughField)
   * @param checkedComposition whether the composition can be emitted without the raw cast, so javac
   *     checks it: true only for an auto-detected traversal over a denotable lens focus
   * @param lens the spec's lens for the field as the spec has it, which the checked composition
   *     names in a local so the generic lens call is target-typed; null on the cast path
   * @param lensDeclared the same lens as its method declares it, so the local keeps what the
   *     declaration wrote on a type variable's use; null on the cast path
   * @param nullableField whether the field may hold null, as the spec's lens for it or the getter
   *     that lens calls declares, so the composition steps past a null before the container's
   *     traversal (for @ThroughField)
   */
  public record TraversalHintInfo(
      String traversalReference,
      String fieldName,
      String fieldTraversal,
      boolean checkedComposition,
      DeclaredType lens,
      TypeMirror lensDeclared,
      boolean nullableField) {

    /**
     * The focus the spec's lens for the field declares, which is what the container traversal
     * composes onto. The analyser accepts a lens only with both its type arguments, so the focus is
     * read off the lens itself rather than carried beside it.
     *
     * @return the lens focus, or null on the cast path, where there is no lens
     */
    public TypeMirror lensFocus() {
      return lens == null ? null : lens.getTypeArguments().get(1);
    }

    /**
     * This info with whether the field may hold null. A nullable field's composition steps past a
     * null before the container's traversal, so a null container has no elements.
     *
     * @param nullable whether the field may hold null
     * @return the same info, saying whether the field may hold null
     */
    public TraversalHintInfo withNullableField(boolean nullable) {
      return new TraversalHintInfo(
          traversalReference,
          fieldName,
          fieldTraversal,
          checkedComposition,
          lens,
          lensDeclared,
          nullable);
    }

    /**
     * Creates an empty traversal hint info.
     *
     * @return an empty TraversalHintInfo
     */
    public static TraversalHintInfo empty() {
      return new TraversalHintInfo("", "", "", false, null, null, false);
    }

    /**
     * Creates info for {@code @TraverseWith} annotation.
     *
     * @param traversalReference the traversal reference expression
     * @return a TraversalHintInfo for explicit traversal
     */
    public static TraversalHintInfo forTraverseWith(String traversalReference) {
      return new TraversalHintInfo(traversalReference, "", "", false, null, null, false);
    }

    /**
     * Creates info for {@code @ThroughField} with a traversal the processor cannot type-check: an
     * explicit {@code traversal} string, or an auto-detected one over a lens focus whose own type
     * arguments carry a wildcard (a nested {@code List<List<?>>} is denotable and stays checked).
     * The composition keeps the raw cast and the {@code @SuppressWarnings}.
     *
     * @param fieldName the field name to traverse through
     * @param traversal the traversal expression for the field
     * @return a TraversalHintInfo for field-based traversal
     */
    public static TraversalHintInfo forThroughField(String fieldName, String traversal) {
      return new TraversalHintInfo("", fieldName, traversal, false, null, null, false);
    }

    /**
     * Creates info for {@code @ThroughField} with an auto-detected traversal over a denotable lens
     * focus. The composition is emitted without the cast, so javac checks the lens focus against
     * the traversal's source and the container's element against the declared focus.
     *
     * @param fieldName the field name to traverse through
     * @param traversal the standard traversal for the field's container interface
     * @param lens the spec's lens for the field as the spec has it
     * @param lensDeclared the same lens as its method declares it
     * @return a TraversalHintInfo whose composition javac checks
     */
    public static TraversalHintInfo forCheckedThroughField(
        String fieldName, String traversal, DeclaredType lens, TypeMirror lensDeclared) {
      return new TraversalHintInfo("", fieldName, traversal, true, lens, lensDeclared, false);
    }
  }
}
