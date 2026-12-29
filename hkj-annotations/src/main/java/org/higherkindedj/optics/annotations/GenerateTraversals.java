// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Java record for which a Traversals utility class should be generated. The processor will
 * generate a Traversal for each field that is a known traversable type, such as java.util.List.
 *
 * <p>A non-null {@code List} of the record's own type also gets a traversal named after the
 * component with {@code Nested} appended. It visits the root and its descendants, parents first.
 * The processor skips that method with a note if the name is taken, if the list or its nodes are
 * nullable, or if {@code TreeTraversals} is missing from the compilation classpath.
 *
 * <p>By default, the generated class is placed in the same package as the annotated record. Use the
 * {@link #targetPackage()} element to specify a different package for the generated class.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface GenerateTraversals {

  /**
   * The package where the generated class should be placed. If empty (the default), the generated
   * class will be placed in the same package as the annotated record.
   *
   * @return the target package name, or empty string to use the source package
   */
  String targetPackage() default "";
}
