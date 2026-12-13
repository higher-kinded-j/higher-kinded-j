// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator.pcollections;

import com.palantir.javapoet.CodeBlock;
import io.avaje.spi.ServiceProvider;
import java.util.OptionalInt;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;

/**
 * A {@link TraversableGenerator} that adds support for traversing the values of fields of type
 * {@code org.pcollections.PSortedMap}. Generated traversals capture the sorted map once and rebuild
 * with {@code TreePMap.fromSortedMap}. The source comparator and original keys are kept, including
 * where the component has a wildcard key type.
 */
@ServiceProvider(TraversableGenerator.class)
public final class PSortedMapValueGenerator extends PCollectionsBaseMapValueTraversableGenerator {

  /** Creates a new generator for {@code PSortedMap} fields. */
  public PSortedMapValueGenerator() {
    super(PSORTED_MAP, TREE_PMAP);
  }

  @Override
  public String generateOpticExpression() {
    final String factory = constructedType.simpleName();
    return "EachInstances.mapValuesEachRebuilding((source, map) -> "
        + factory
        + ".from("
        + factory
        + ".fromSortedMap(source).comparator(), map))";
  }

  /** A sorted map is ordered by its key, though it focuses its value. */
  @Override
  public OptionalInt getOrderedTypeArgumentIndex() {
    return OptionalInt.of(0);
  }

  @Override
  public boolean supportsWildcardOrderedTypeArgument() {
    return true;
  }

  @Override
  protected String traversalMethod() {
    return "traverseSortedMapValues";
  }

  @Override
  protected CodeBlock rebuild(final String componentName) {
    return CodeBlock.of("$T.fromSortedMap(jdkMap)", constructedType);
  }
}
