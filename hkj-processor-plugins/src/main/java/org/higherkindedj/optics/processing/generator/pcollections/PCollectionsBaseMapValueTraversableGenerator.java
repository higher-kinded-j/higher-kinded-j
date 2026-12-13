// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator.pcollections;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.generator.BaseTraversableGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.util.Traversals;

/**
 * Base class for {@link org.higherkindedj.optics.processing.spi.TraversableGenerator}s that target
 * PCollections persistent map types ({@code PMap}, {@code PSortedMap}). The traversal focuses on
 * the <em>values</em> of the map; keys are passed through unchanged.
 *
 * <p>Each PCollections map implements {@link java.util.Map}, so the source field is handed to
 * {@link Traversals#traverseMapValues} as it stands. A JDK {@link Map} comes back, which the
 * persistent type's {@code from(Map)} factory turns into an instance of the field's own type. A
 * sorted map's generator uses {@link Traversals#traverseSortedMapValues} and rebuilds from the
 * sorted result.
 */
public abstract class PCollectionsBaseMapValueTraversableGenerator
    extends BaseTraversableGenerator {

  /** Root package for the PCollections public API. */
  protected static final String PCOLLECTIONS_PACKAGE = "org.pcollections";

  /** {@code org.pcollections.PMap} interface. */
  public static final ClassName PMAP = ClassName.get(PCOLLECTIONS_PACKAGE, "PMap");

  /** {@code org.pcollections.PSortedMap} interface. */
  public static final ClassName PSORTED_MAP = ClassName.get(PCOLLECTIONS_PACKAGE, "PSortedMap");

  /** {@code org.pcollections.HashTreePMap} concrete factory. */
  public static final ClassName HASH_TREE_PMAP =
      ClassName.get(PCOLLECTIONS_PACKAGE, "HashTreePMap");

  /** {@code org.pcollections.TreePMap} concrete factory (sorted map). */
  public static final ClassName TREE_PMAP = ClassName.get(PCOLLECTIONS_PACKAGE, "TreePMap");

  /** The PCollections map interface this generator matches against. */
  protected final ClassName supportedType;

  /** The concrete factory class used to reconstruct instances. */
  protected final ClassName constructedType;

  /**
   * Creates a generator for one persistent type.
   *
   * @param supportedType the persistent map interface this generator recognises
   * @param constructedType the concrete factory whose {@code from(Map)} reconstructs instances of
   *     {@code supportedType}
   */
  protected PCollectionsBaseMapValueTraversableGenerator(
      final ClassName supportedType, final ClassName constructedType) {
    this.supportedType = supportedType;
    this.constructedType = constructedType;
  }

  @Override
  public final boolean supports(final TypeMirror type) {
    if (!(type instanceof DeclaredType declaredType)) {
      return false;
    }
    final Element element = declaredType.asElement();
    return element != null && element.toString().equals(supportedType.canonicalName());
  }

  @Override
  public int getFocusTypeArgumentIndex() {
    return 1; // PMap<K, V> focuses on V
  }

  @Override
  public String generateOpticExpression() {
    // Each PCollections map implements java.util.Map, so the single-argument
    // mapValuesEachCollecting overload (bound M extends Map) applies directly.
    return "EachInstances.mapValuesEachCollecting(map -> "
        + constructedType.simpleName()
        + ".from(map))";
  }

  @Override
  public Set<String> getRequiredImports() {
    return Set.of(
        "org.higherkindedj.optics.each.EachInstances",
        constructedType.packageName() + "." + constructedType.simpleName());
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

    return CodeBlock.builder()
        // 1. Traverse the persistent map's values through the helper, keys untouched. Each
        //    PCollections map implements java.util.Map, so it is handed over as it stands and a
        //    JDK Map comes back.
        .addStatement(
            "final var effectOfMap = $T.$L(source.$L(), f, applicative)",
            Traversals.class,
            traversalMethod(),
            componentName)
        // 2. Reconstruct the record, handing the rebuilt JDK Map to the persistent factory inline
        //    so that the call is in a position where javac infers the factory's type arguments
        //    from the constructor parameter it is passed to.
        .addStatement(
            "return applicative.map(\n    jdkMap -> new $T($L),\n    effectOfMap)",
            recordTypeName(component, recordClassName),
            buildConstructorArgsWithFromCall(componentName, allComponents))
        .build();
  }

  /**
   * Returns the name of the Traversals method that traverses the component's values.
   *
   * @return the traversal helper's method name
   */
  protected String traversalMethod() {
    return "traverseMapValues";
  }

  /**
   * The expression that rebuilds the component's map from the traversed entries, held in {@code
   * jdkMap}, with {@code source} the record being traversed.
   *
   * @param componentName the name of the record component being rebuilt
   * @return the expression, by default {@code <constructedType>.from(jdkMap)}
   */
  protected CodeBlock rebuild(final String componentName) {
    return CodeBlock.of("$T.from(jdkMap)", constructedType);
  }

  /**
   * Builds the record constructor argument list as a {@link CodeBlock} so that JavaPoet emits an
   * import for {@code constructedType} when the converted component refers to it through {@link
   * #rebuild(String)}. All other components are forwarded by accessor as literal text.
   */
  private CodeBlock buildConstructorArgsWithFromCall(
      final String changedComponent, final List<? extends RecordComponentElement> allComponents) {
    final CodeBlock.Builder builder = CodeBlock.builder();
    boolean first = true;
    for (final RecordComponentElement c : allComponents) {
      if (!first) {
        builder.add(", ");
      }
      first = false;
      final String name = c.getSimpleName().toString();
      if (name.equals(changedComponent)) {
        builder.add(rebuild(name));
      } else {
        builder.add("source.$L()", name);
      }
    }
    return builder.build();
  }
}
