// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a sealed interface as an effect algebra, triggering code generation of HKT boilerplate.
 *
 * <p>The annotated interface must be:
 *
 * <ul>
 *   <li>A {@code sealed interface} with exactly one type parameter, the result type. It must be
 *       unbounded: the generated {@code Kind} and {@code Functor} range over every type, so a bound
 *       has nowhere to live
 *   <li>All permitted subtypes must be record types
 *   <li>Permitted records must declare the algebra's result type parameter, pass it to the algebra
 *       ({@code record Only<T>(…) implements ConsoleOp<T>}), and declare no other. The name is free
 *       — generated code rewrites it to {@code A}, the name those methods declare for themselves
 * </ul>
 *
 * <p>When the interface declares {@code mapK}, the generated {@code Functor} delegates to it.
 * Otherwise, the processor derives {@code map} from each record's components:
 *
 * <ul>
 *   <li>Components that do not reference the result type parameter are copied unchanged.
 *   <li>A component that is the result type parameter itself is mapped with {@code f.apply(...)}.
 *   <li>A {@code Function<X, A>} continuation, where {@code X} does not reference {@code A}, is
 *       mapped by composing {@code .andThen(f)} (for example {@code Function<String, A>}).
 * </ul>
 *
 * <p>Any other component that references the result type parameter — such as {@code List<A>},
 * {@code Function<A, String>}, an array ({@code A[]}), or a custom {@code Function} subtype — is
 * refused at compile time. Declare {@code mapK} on the interface and implement it in each operation
 * when an algebra uses those shapes or needs custom mapping logic.
 *
 * <h2>Generated Classes</h2>
 *
 * <p>For an annotated interface {@code FooOp<A>}, the processor generates:
 *
 * <ol>
 *   <li>{@code FooOpKind} — Kind marker interface with inner {@code Witness} class
 *   <li>{@code FooOpKindHelper} — Enum singleton with {@code widen()}/{@code narrow()} methods
 *   <li>{@code FooOpFunctor} — {@code Functor<Witness>} implementation
 *   <li>{@code FooOpOps} — Smart constructors lifting operations into {@code Free}, plus inner
 *       {@code Bound} class for composed effects
 *   <li>{@code FooOpInterpreter} — Abstract interpreter skeleton implementing {@code
 *       Natural<Witness, M>}
 * </ol>
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * @EffectAlgebra
 * public sealed interface ConsoleOp<A> {
 *     record ReadLine<A>(Function<String, A> k) implements ConsoleOp<A> {}
 *
 *     record PrintLine<A>(String message, Function<Unit, A> k) implements ConsoleOp<A> {}
 * }
 * }</pre>
 *
 * @see "org.higherkindedj.hkt.Kind"
 * @see "org.higherkindedj.hkt.Functor"
 * @see "org.higherkindedj.hkt.free.Free"
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface EffectAlgebra {

  /**
   * Target package for generated classes. Defaults to the same package as the annotated interface.
   *
   * @return the target package name, or empty string for same package
   */
  String targetPackage() default "";
}
