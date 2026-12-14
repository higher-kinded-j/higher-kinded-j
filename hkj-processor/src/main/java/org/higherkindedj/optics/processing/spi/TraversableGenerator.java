// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.spi;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * A Service Provider Interface (SPI) for generating Traversal implementations. Implement this
 * interface to add support for new traversable container types to the TraversalProcessor: {@link
 * #supports} says which types the generator handles, and {@link
 * #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)} writes the body of
 * the traversal for one of them. Only {@code supports} has no default, but this is not a functional
 * interface: a lambda implements no form of {@code generateModifyF}, so it has no body to write.
 *
 * <p>Implementations may also override the default methods {@link #getCardinality()}, {@link
 * #generateOpticExpression()}, and {@link #getRequiredImports()} to participate in Focus DSL path
 * widening. When these methods are overridden, the FocusProcessor and NavigatorClassGenerator will
 * automatically select the correct path type ({@code AffinePath} or {@code TraversalPath}) and
 * generate the appropriate composition call ({@code .some(affine)} or {@code .each(each)}). A
 * generator that leaves {@link #generateOpticExpression()} at its default takes no part: a path
 * stops at its container, as if no generator supported it, and only {@code @GenerateTraversals} and
 * {@code @ImportOptics} use the generator. {@code @GenerateFocus} recognises {@code Optional},
 * {@code Maybe}, {@code List}, {@code Set} and {@code Collection} by name and widens them without
 * asking any generator, so these methods are not read for those types.
 *
 * <p>hkj's processors load each generator once per compilation, and that one instance serves every
 * record, every round and each processor that loads generators. Keep no state that changes between
 * calls, and hold no {@code Element}, {@code TypeMirror} or other compiler object beyond the call
 * that hands it over.
 *
 * @since 0.3.8
 */
public interface TraversableGenerator {

  /** Priority for catch-all/fallback generators. */
  int PRIORITY_FALLBACK = -100;

  /** Default priority for standard generators. */
  int PRIORITY_DEFAULT = 0;

  /** Priority for explicit overrides of built-in generators. */
  int PRIORITY_OVERRIDE = 100;

  /**
   * Returns the priority of this generator. Higher values indicate higher priority. When multiple
   * generators support the same type, the highest-priority one wins, wherever its {@code
   * META-INF/services} entry lands. Equal-priority conflicts emit a compile-time warning and the
   * first registered wins. Every route that chooses a generator ({@code @GenerateTraversals}, the
   * Focus DSL's widening and {@code @ImportOptics}) reads the same shared resolution.
   *
   * <p>Recommended constants:
   *
   * <ul>
   *   <li>{@link #PRIORITY_FALLBACK} ({@value #PRIORITY_FALLBACK}) — catch-all generators
   *   <li>{@link #PRIORITY_DEFAULT} ({@value #PRIORITY_DEFAULT}) — standard generators
   *   <li>{@link #PRIORITY_OVERRIDE} ({@value #PRIORITY_OVERRIDE}) — explicit overrides of built-in
   *       generators
   * </ul>
   *
   * @return the priority of this generator (default: {@value #PRIORITY_DEFAULT})
   * @since 0.4.0
   */
  default int priority() {
    return PRIORITY_DEFAULT;
  }

  /**
   * Checks if this generator can handle the given type.
   *
   * @param type The type of the record component (e.g., {@code java.util.List<String>}).
   * @return true if this generator supports the type.
   */
  boolean supports(TypeMirror type);

  /**
   * Returns the cardinality of elements within this container type.
   *
   * <p>For a generator that names an optic expression, this determines the appropriate path type in
   * the Focus DSL:
   *
   * <ul>
   *   <li>{@link Cardinality#ZERO_OR_ONE} → {@code AffinePath}, always (for types like Optional,
   *       Maybe, Either, Try, Validated)
   *   <li>{@link Cardinality#ZERO_OR_MORE} → {@code TraversalPath} when the container is widened,
   *       which it is under {@code widenCollections = true} or when {@code widenFields} names the
   *       field (for types like List, Set, Map, arrays, and third-party collections)
   * </ul>
   *
   * <p>The default implementation returns {@link Cardinality#ZERO_OR_MORE}, which is correct for
   * most collection types. Generators for optional/either-like types should override this to return
   * {@link Cardinality#ZERO_OR_ONE}.
   *
   * @return the cardinality of elements in this container type
   */
  default Cardinality getCardinality() {
    return Cardinality.ZERO_OR_MORE;
  }

  /**
   * Returns the index of the type argument that this generator focuses on for traversal.
   *
   * <p>For most container types like {@code List<T>} or {@code Optional<T>}, this is 0 (the first
   * type argument). For types like {@code Either<L, R>}, {@code Validated<E, A>}, or {@code Map<K,
   * V>} where the traversal focuses on the second type argument, this should return 1.
   *
   * @return the zero-based index of the focused type argument
   */
  default int getFocusTypeArgumentIndex() {
    return 0;
  }

  /**
   * Returns the index of the type argument the container orders its contents by, when it keeps them
   * in an order of its own: the element of a sorted set, the key of a sorted map.
   *
   * <p>A generator for a sorted container rebuilds it with the source's comparator, so that a
   * traversal keeps the order it found: in {@code generateModifyF}, and in its optic expression
   * through {@code EachInstances.fromIterableRebuilding} or {@code mapValuesEachRebuilding}. That
   * comparator is typed by the argument at this index, and a wildcard there leaves it typed for a
   * capture of the wildcard, an unknown type the generated rebuild cannot be written against:
   * {@code MutableSortedSet<? extends Leaf>} holds a {@code Comparator<? super CAP>}, which no
   * {@code Leaf} a traversal writes back can be proved to fit. A wildcard at this index is refused
   * by generated traversals unless {@link #supportsWildcardOrderedTypeArgument()} returns true.
   * Focus widening still refuses wildcard components. Its fix line offers
   * {@code @GenerateTraversals} when the generator can traverse the component.
   *
   * <p>The index may differ from {@link #getFocusTypeArgumentIndex()}: a sorted map focuses its
   * values and orders by its keys, so {@code @GenerateTraversals} still traverses one with a
   * wildcard in the value.
   *
   * <p>The default, empty, suits every container that keeps no order of its own.
   *
   * @return the zero-based index of the type argument the container is ordered by, or empty when it
   *     keeps no order of its own
   * @since 0.6.0
   */
  default OptionalInt getOrderedTypeArgumentIndex() {
    return OptionalInt.empty();
  }

  /**
   * Returns whether generated traversals can rebuild a container with a wildcard at the index
   * returned by {@link #getOrderedTypeArgumentIndex()}.
   *
   * <p>Return true only if the generated traversal reads the component once and captures its
   * ordering type for the whole rebuild. For example, a sorted map generator can pass the component
   * to {@code Traversals.traverseSortedMapValues} and rebuild from its result. This capability
   * applies to generated traversals and does not enable Focus widening.
   *
   * @return whether the generator has a capture-safe rebuild for a wildcard ordering argument
   * @since 0.7.0
   */
  default boolean supportsWildcardOrderedTypeArgument() {
    return false;
  }

  /**
   * Returns a Java source expression that creates the optic instance for composing into a Focus
   * path chain.
   *
   * <p>For ZERO_OR_ONE types, this should return an expression producing an {@code Affine}. For
   * ZERO_OR_MORE types, this should return an expression producing an {@code Each}.
   *
   * <p>The default, an empty string, keeps this generator out of Focus widening: a path stops at a
   * container of a type it supports, as if no generator supported it.
   *
   * @return a valid Java source expression, e.g. {@code "Affines.eitherRight()"}, or an empty
   *     string to take no part in Focus widening
   */
  default String generateOpticExpression() {
    return "";
  }

  /**
   * Returns the fully qualified class names that must be imported for the optic expression to
   * compile.
   *
   * @return set of fully qualified class names (defaults to empty)
   */
  default Set<String> getRequiredImports() {
    return Set.of();
  }

  /**
   * Resolves a type that may be a wildcard to its effective type for focus extraction. Delegates to
   * {@link ProcessorUtils#resolveWildcard(TypeMirror)}.
   *
   * <p>SPI implementors can use this to resolve wildcard bounds in type arguments:
   *
   * <ul>
   *   <li>{@code ? extends T} → {@code T}
   *   <li>{@code ? super T} → {@code null} (treat as Object)
   *   <li>{@code ?} → {@code null} (treat as Object)
   * </ul>
   *
   * @param type the type to resolve
   * @return the resolved type, or null if the wildcard should be treated as Object
   * @since 0.4.0
   */
  default TypeMirror resolveEffectiveType(TypeMirror type) {
    return ProcessorUtils.resolveWildcard(type);
  }

  /**
   * The record's type as it must be written where an instance of it is constructed: {@code
   * Holder<T>} for a generic record, and the class name itself for every other record.
   *
   * <p>A generated traversal method is declared with the record's own type variables, so naming the
   * record without them constructs a raw instance. That is an unchecked conversion, and it warns
   * wherever the generated source is compiled. Each variable is named without its bounds, which a
   * type argument never writes.
   *
   * @param component the record component the traversal is generated for
   * @param recordClassName the record's class name, as handed to {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}
   * @return the record's type name, carrying its type variables where it declares any
   * @since 0.4.10
   */
  default TypeName recordTypeName(
      final RecordComponentElement component, final ClassName recordClassName) {
    final List<? extends TypeParameterElement> typeParameters =
        ((TypeElement) component.getEnclosingElement()).getTypeParameters();
    if (typeParameters.isEmpty()) {
      return recordClassName;
    }
    return ParameterizedTypeName.get(
        recordClassName,
        typeParameters.stream()
            .map(parameter -> TypeVariableName.get(parameter.getSimpleName().toString()))
            .toArray(TypeName[]::new));
  }

  /**
   * The effect's type variable, as the generated {@code modifyF} declares it: {@code F}, unless the
   * record has claimed that name for a type parameter of its own.
   *
   * <p>Write uses of the effect through this rather than naming {@code F} directly. A traversal is
   * generated inside a method carrying the record's type variables, so a body that says {@code F}
   * where the record declares {@code F} is written in terms of the record's variable, not the
   * effect.
   *
   * @param component the record component the traversal is generated for
   * @return the type variable the generated method declares the effect under
   * @since 0.4.10
   */
  default TypeVariableName effectVariable(final RecordComponentElement component) {
    return TypeVariableName.get(
        ProcessorUtils.effectVariableName((TypeElement) component.getEnclosingElement()));
  }

  /**
   * The body of the {@code modifyF} method, written with nothing to say where the file lands.
   *
   * <p>This form cannot name a type well. It is handed neither the package the file is written into
   * nor the round's element utilities, so a type-use annotation the author wrote, {@code @Nullable}
   * included, is either lost or copied where the file cannot write it. hkj's processors call the
   * {@link GenerationContext} form, whose default reaches this one through {@link
   * #generateModifyF(RecordComponentElement, ClassName, List, String)}, so a generator written for
   * an earlier release that implements only this form runs as it did.
   *
   * <p>The default throws. A caller uses the {@link GenerationContext} form, which a generator
   * implements, and hkj's processors refuse to load a generator that implements no form, so they
   * never reach this default.
   *
   * @param component The record component being processed (e.g., the 'items' field).
   * @param recordClassName The ClassName of the record containing the component.
   * @param allComponents A list of all components in the record, for reconstruction.
   * @return A CodeBlock from Javapoet representing the implementation of the traversal.
   * @throws UnsupportedOperationException where the generator does not override this form
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Implement {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}, the form
   *     hkj's processors call, and name each type with {@link GenerationContext#typeNameOf}.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  default CodeBlock generateModifyF(
      RecordComponentElement component,
      ClassName recordClassName,
      List<? extends RecordComponentElement> allComponents) {
    throw new UnsupportedOperationException(
        getClass().getName()
            + " does not implement generateModifyF(RecordComponentElement, ClassName, List), which"
            + " is deprecated for removal in 0.7.0. Use generateModifyF(RecordComponentElement,"
            + " ClassName, List, GenerationContext), the form a generator implements and hkj's"
            + " processors call.");
  }

  /**
   * {@link #generateModifyF(RecordComponentElement, ClassName, List)} for a body written into
   * {@code targetPackage}, which is where the traversal's own file lands.
   *
   * <p>A body that names a component's type writes that type into a file the component's package
   * does not always contain: a companion generated under a {@code targetPackage}, or the optics
   * generated for an imported type, land elsewhere. A type-use annotation the author wrote there,
   * package-private to the component's own package, cannot be named from such a file, and copying
   * it breaks the build in generated source.
   *
   * <p>hkj's processors call the {@link GenerationContext} form, {@link
   * #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}, whose default
   * calls this one, so a generator written for an earlier release that overrides this form runs as
   * it did. The context carries this package and the round's element utilities, which read a
   * deprecation from a javadoc {@code @deprecated} tag as well as from {@code @Deprecated}.
   *
   * @param component The record component being processed.
   * @param recordClassName The ClassName of the record containing the component.
   * @param allComponents A list of all components in the record, for reconstruction.
   * @param targetPackage the package the generated file is written into
   * @return A CodeBlock from Javapoet representing the implementation of the traversal.
   * @since 0.4.11
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Implement {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}, the form
   *     hkj's processors call, and name each type with {@link GenerationContext#typeNameOf}. Its
   *     {@link GenerationContext#targetPackage} is the package this form is handed.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  default CodeBlock generateModifyF(
      RecordComponentElement component,
      ClassName recordClassName,
      List<? extends RecordComponentElement> allComponents,
      String targetPackage) {
    return generateModifyF(component, recordClassName, allComponents);
  }

  /**
   * The body of the {@code modifyF} method for a Traversal, for a file written where {@code
   * context} says: the form a generator implements, and the one hkj's processors call.
   *
   * <p>The body is written against the method's parameters: {@code source}, the record; {@code f},
   * a {@code Function<A, Kind<F, A>>} at the traversal's focus type {@code A}, with the effect
   * named as {@link #effectVariable} gives it; and {@code applicative}, an {@code Applicative<F>}.
   * It returns a {@code Kind<F, S>} holding the rebuilt record. {@code f} already answers at the
   * focus type, so its result is mapped over as it is: a cast to {@code Kind<F, A>} names the type
   * it already has, which javac reports under {@code -Xlint:cast} in every build that compiles the
   * generated source.
   *
   * <p>Name each type the body writes out with {@link GenerationContext#typeNameOf}. That keeps
   * each type-use annotation the author wrote where the file can write it cleanly, and leaves off
   * one the file cannot name or one that is deprecated, by {@code @Deprecated} or by a javadoc
   * {@code @deprecated} tag alone, since it would draw a warning in the generated file that no one
   * can suppress.
   *
   * <p>A component the record declares nullable reaches the body non-null. hkj's processors write a
   * null check before the body, which hands the record back as it is, so a null container has no
   * elements, as it has for the Focus path. That holds for the six {@code @Nullable} annotations
   * they recognise: JSpecify's, JSR-305's, Jakarta's, JetBrains', AndroidX's and SpotBugs'. A
   * component declared nullable any other way, such as with Spring's or the Checker Framework's
   * {@code @Nullable}, reaches the body as it is.
   *
   * <p>The default calls {@link #generateModifyF(RecordComponentElement, ClassName, List, String)}
   * with the context's package, so a generator written for an earlier release that implements one
   * of the older forms runs as it did. A generator extending a built-in one overrides this form, as
   * the built-in's other forms are final.
   *
   * @param component The record component being processed (e.g., the 'items' field).
   * @param recordClassName The ClassName of the record containing the component.
   * @param allComponents A list of all components in the record, for reconstruction.
   * @param context where the generated file is written, and the round's element utilities
   * @return A CodeBlock from Javapoet representing the implementation of the traversal.
   * @since 0.6.0
   */
  default CodeBlock generateModifyF(
      RecordComponentElement component,
      ClassName recordClassName,
      List<? extends RecordComponentElement> allComponents,
      GenerationContext context) {
    return generateModifyF(component, recordClassName, allComponents, context.targetPackage());
  }
}
