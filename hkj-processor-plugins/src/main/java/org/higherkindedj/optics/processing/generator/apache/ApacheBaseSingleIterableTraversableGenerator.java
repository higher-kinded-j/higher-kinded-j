// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator.apache;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.generator.BaseTraversableGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.util.Traversals;

/// Base of Traversable Generators for Apache Collections that are both:
/// * A collection of 0...n, not 1
/// * Of a single type/column
///
/// The traversal copies the component into a JDK list, traverses it, and rebuilds the collection
/// with the constructor that takes a collection. A sorted collection's generator overrides
/// [#rebuild(String)] to rebuild it with the source's comparator too.
public abstract class ApacheBaseSingleIterableTraversableGenerator
    extends BaseTraversableGenerator {
  /** Base package name for Apache Commons Collections 4. */
  protected static final String PACKAGE = "org.apache.commons.collections4";

  /** Package name for Apache Commons Collections bag implementations. */
  protected static final String BAG_PACKAGE = PACKAGE + ".bag";

  /** Package name for Apache Commons Collections list implementations. */
  protected static final String LIST_PACKAGE = PACKAGE + ".list";

  /** Package name for Apache Commons Collections multiset implementations. */
  protected static final String MULTISET_PACKAGE = PACKAGE + ".multiset";

  /** Class name for Apache Commons Collections {@code HashBag}. */
  public static final ClassName HASH_BAG = ClassName.get(BAG_PACKAGE, "HashBag");

  /** Class name for Apache Commons Collections {@code HashMultiSet}. */
  public static final ClassName HASH_MULTI_SET = ClassName.get(MULTISET_PACKAGE, "HashMultiSet");

  /** Class name for Apache Commons Collections {@code TreeMultiSet}. */
  public static final ClassName TREE_MULTI_SET = ClassName.get(MULTISET_PACKAGE, "TreeMultiSet");

  /** Class name for Apache Commons Collections {@code UnmodifiableList}. */
  public static final ClassName UNMODIFIABLE_LIST = ClassName.get(LIST_PACKAGE, "UnmodifiableList");

  // Unfortunately, the return type of making both `UnmodifiableBag` and `UnmodifiableSet` is
  //   `Bag` and `Set` respectively, which means we would probably need to do an unsafe cast to
  //   properly convert them.

  /** The concrete Apache collection type this generator supports. */
  protected final ClassName supportedType;

  ApacheBaseSingleIterableTraversableGenerator(final ClassName supportedType) {
    this.supportedType = supportedType;
  }

  @Override
  public String generateOpticExpression() {
    return "EachInstances.fromIterableCollecting(" + supportedType.simpleName() + "::new)";
  }

  @Override
  public Set<String> getRequiredImports() {
    return Set.of(
        "org.higherkindedj.optics.each.EachInstances",
        supportedType.packageName() + "." + supportedType.simpleName());
  }

  @Override
  public boolean supports(final TypeMirror type) {
    if (!(type instanceof DeclaredType declaredType)) {
      return false;
    }
    final Element element = declaredType.asElement();
    return element.toString().equals(supportedType.canonicalName());
  }

  /**
   * The body the {@link GenerationContext} form writes, which names no type the package it is
   * written into changes. Final, as hkj's processors call that form.
   *
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Call {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // implements the deprecated method until its removal
  @Override
  public final CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents) {
    return modifyF(component, recordClassName, allComponents);
  }

  /**
   * The body the {@link GenerationContext} form writes, which names no type the package it is
   * written into changes. Final, as hkj's processors call that form.
   *
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Call {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // implements the deprecated method until its removal
  @Override
  public final CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents,
      final String targetPackage) {
    return modifyF(component, recordClassName, allComponents);
  }

  @Override
  public CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents,
      final GenerationContext context) {
    return modifyF(component, recordClassName, allComponents);
  }

  /** The body each form writes. */
  private CodeBlock modifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents) {

    final String componentName = component.getSimpleName().toString();
    final String constructorArgs =
        generateConstructorArgs(componentName, "converted", allComponents);

    return CodeBlock.builder()
        // 1. Convert to Java ArrayList
        .addStatement(
            "final var sourceList = new $T<>(source.$L())", ArrayList.class, componentName)

        // 2. Call the static helper to traverse the list, yielding Kind<F, List<B>>.
        .addStatement(
            "final var effectOfList = $T.traverseList(sourceList, f, applicative)",
            Traversals.class)

        // 3. Map over the effect to convert the inner List back to our type.
        .addStatement(
            "final var effectOfConvertBack = applicative.map(newList -> $L, effectOfList)",
            rebuild(componentName))

        // 4. Map over the final effect to reconstruct the record with the original type.
        .addStatement(
            "return applicative.map(converted -> new $T($L), effectOfConvertBack)",
            recordTypeName(component, recordClassName),
            constructorArgs)
        .build();
  }

  /**
   * The expression that rebuilds the component's collection from the traversed elements, held in
   * {@code newList}, with {@code source} the record being traversed. A sorted multiset's generator
   * overrides it to collect the elements into a multiset made with the source's comparator.
   *
   * @param componentName the name of the record component being rebuilt
   * @return the expression, by default {@code new <supportedType><>(newList)}
   */
  protected CodeBlock rebuild(final String componentName) {
    return CodeBlock.of("new $T<>(newList)", supportedType);
  }
}
