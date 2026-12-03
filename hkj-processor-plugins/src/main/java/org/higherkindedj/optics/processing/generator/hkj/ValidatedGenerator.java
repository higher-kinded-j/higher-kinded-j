// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator.hkj;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import io.avaje.spi.ServiceProvider;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.processing.generator.BaseTraversableGenerator;
import org.higherkindedj.optics.processing.spi.Cardinality;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * A {@link TraversableGenerator} that adds support for traversing fields of type {@link Validated}.
 * This version uses a robust if/else block to avoid type inference issues.
 */
@ServiceProvider(TraversableGenerator.class)
public class ValidatedGenerator extends BaseTraversableGenerator {

  /** Creates a new generator for {@link Validated} fields. */
  public ValidatedGenerator() {}

  private static final String FQN_VALIDATED = "org.higherkindedj.hkt.validated.Validated";

  @Override
  public boolean supports(final TypeMirror type) {
    if (!(type instanceof DeclaredType declaredType)) {
      return false;
    }
    final Element element = declaredType.asElement();
    return element.toString().equals(FQN_VALIDATED);
  }

  @Override
  public Cardinality getCardinality() {
    return Cardinality.ZERO_OR_ONE;
  }

  @Override
  public int getFocusTypeArgumentIndex() {
    return 1; // Validated<E, A> focuses on A (the second type argument)
  }

  @Override
  public String generateOpticExpression() {
    return "Affines.validatedValid()";
  }

  @Override
  public Set<String> getRequiredImports() {
    return Set.of("org.higherkindedj.optics.util.Affines");
  }

  /**
   * The body for a file written into the record's own package, with each type named as the {@code
   * String} form names it. Final, as hkj's processors call the {@link GenerationContext} form.
   *
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Call {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}, which names
   *     each type for the package the file is written into.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // implements the deprecated method until its removal
  @Override
  public final CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents) {
    // A caller that names no package gets the record's own, which is where a companion lands
    // unless a targetPackage or an import sends it elsewhere.
    return generateModifyF(
        component, recordClassName, allComponents, recordClassName.packageName());
  }

  /**
   * {@inheritDoc} Final, as hkj's processors call the {@link GenerationContext} form; a type-use
   * annotation deprecated by a javadoc tag alone is kept here, as this form reads
   * {@code @Deprecated} alone.
   *
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Call {@link
   *     #generateModifyF(RecordComponentElement, ClassName, List, GenerationContext)}, which reads
   *     a javadoc {@code @deprecated} tag too.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // implements the deprecated method until its removal
  @Override
  public final CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents,
      final String targetPackage) {
    return modifyF(
        component,
        recordClassName,
        allComponents,
        type -> ProcessorUtils.typeNameOf(type, targetPackage));
  }

  @Override
  public CodeBlock generateModifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents,
      final GenerationContext context) {
    return modifyF(component, recordClassName, allComponents, context::typeNameOf);
  }

  /** The body each form writes, with every type it names named by {@code naming}. */
  private CodeBlock modifyF(
      final RecordComponentElement component,
      final ClassName recordClassName,
      final List<? extends RecordComponentElement> allComponents,
      final Function<TypeMirror, TypeName> naming) {

    final String componentName = component.getSimpleName().toString();

    // Use the inherited helper to generate the constructor arguments.
    // The new value is wrapped in Validated.valid().
    final String constructorArgs =
        generateConstructorArgs(componentName, "Validated.valid(newValue)", allComponents);

    return CodeBlock.builder()
        // Directly use the concrete Validated type from the source record.
        .addStatement(
            "final $T validated = source.$L()", naming.apply(component.asType()), componentName)
        .beginControlFlow("if (validated.isValid())")
        // If Valid, apply the effectful function.
        .addStatement("final var g_of_b = f.apply(validated.get())")
        // Map the result to reconstruct the parent record with the new Validated value.
        .addStatement(
            "return applicative.map(newValue -> new $T($L), g_of_b)",
            recordTypeName(component, recordClassName),
            constructorArgs)
        .nextControlFlow("else")
        // If Invalid, the traversal has no effect. Return the original source record lifted into
        // the applicative.
        .addStatement("return applicative.of(source)")
        .endControlFlow()
        .build();
  }

  /**
   * Gets the 'valid' type from a {@code Validated<E, A>} component. This overrides the base
   * implementation to get the second generic argument.
   *
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Call {@link
   *     #getTypeArgumentName(RecordComponentElement, int, GenerationContext)} with index 1 and the
   *     context {@code generateModifyF} is handed.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // implements the deprecated method until its removal
  @Override
  protected TypeName getGenericTypeName(final RecordComponentElement component) {
    // For Validated<E, A>, the 'valid' type A is the second argument.
    return getTypeArgumentName(component, 1);
  }
}
