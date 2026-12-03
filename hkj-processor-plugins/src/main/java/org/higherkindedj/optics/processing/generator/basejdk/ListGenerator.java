// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator.basejdk;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import io.avaje.spi.ServiceProvider;
import java.util.List;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.generator.BaseTraversableGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.util.Traversals;

/**
 * A {@link TraversableGenerator} that adds support for traversing fields of type {@link
 * java.util.List}.
 *
 * <p>The generated body delegates to the {@link Traversals#traverseList} helper.
 *
 * <p>{@code @GenerateFocus} recognises {@code List} by name and widens it through the expression
 * {@code WideningAnalysis} writes for it, so this generator supplies no optic expression of its
 * own.
 */
@ServiceProvider(TraversableGenerator.class)
public class ListGenerator extends BaseTraversableGenerator {

  /** Creates a new generator for {@link java.util.List} fields. */
  public ListGenerator() {}

  private static final String FQN_LIST = "java.util.List";

  @Override
  public boolean supports(final TypeMirror type) {
    if (!(type instanceof DeclaredType declaredType)) return false;
    final Element element = declaredType.asElement();
    return element.toString().equals(FQN_LIST);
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
    // Use the inherited helper to generate the constructor args. The new value
    // for the list is assumed to be in a variable named `newList`.
    final String constructorArgs = generateConstructorArgs(componentName, "newList", allComponents);

    // The generated code is now a clean, two-step process.
    return CodeBlock.builder()
        // 1. Call the static helper to traverse the list.
        .addStatement(
            "final var effectOfList = $T.traverseList(source.$L(), f, applicative)",
            Traversals.class,
            componentName)
        // 2. Map over the final effect to reconstruct the record with the new list.
        .addStatement(
            "return applicative.map(newList -> new $T($L), effectOfList)",
            recordTypeName(component, recordClassName),
            constructorArgs)
        .build();
  }
}
