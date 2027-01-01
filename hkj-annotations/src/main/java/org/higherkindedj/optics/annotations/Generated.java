// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class, method or constructor an HKJ annotation processor generated, to tell generated
 * code from hand-written code. A generator writes over a class file of the name it writes that
 * carries it, as HKJ's own output, and refuses the name of a class that does not. The mark does not
 * free a name a source of the compilation declares: javac's Filer refuses that name, marked or not,
 * which a generator reports as a generated class of that name already existing, as where an earlier
 * build's generated sources are compiled again. A hand-written class must not carry it, or a
 * generator takes it for its own output. JaCoCo leaves out of its coverage report whatever carries
 * it.
 *
 * <p>A top-level generated class may name, in {@link #origin()}, the declaration it was generated
 * for. A generator refuses to write over a class file whose mark names another declaration: a build
 * recompiling only the changed file reads an earlier build's output for that declaration from its
 * class file, where a clean build refuses the second of two declarations whose generated classes
 * take one name.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface Generated {

  /**
   * The canonical name of the type, or the name of the package, a top-level generated class was
   * generated for, or empty where its generator records none, as on a nested class, a method or a
   * constructor, and on a class an earlier HKJ generated.
   *
   * @return the declaration the class was generated for, or empty
   */
  String origin() default "";
}
