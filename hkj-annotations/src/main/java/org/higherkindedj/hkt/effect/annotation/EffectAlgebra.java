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
 * <p>An operation that gives a result carries a <em>continuation</em>, a {@code Function<X, A>}
 * from the operation's own result {@code X} to {@code A}, and the interface declares {@code mapK},
 * which composes a function onto it. An interpreter passes the operation's result to the
 * continuation. Without the two, a program that uses the operation compiles, and fails with a
 * {@link ClassCastException} when it is interpreted.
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
 *     <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f);
 *
 *     record ReadLine<A>(Function<String, A> k) implements ConsoleOp<A> {
 *         @Override
 *         public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
 *             return new ReadLine<>(k.andThen(f));
 *         }
 *     }
 *
 *     record PrintLine<A>(String message, Function<Unit, A> k) implements ConsoleOp<A> {
 *         @Override
 *         public <B> ConsoleOp<B> mapK(Function<? super A, ? extends B> f) {
 *             return new PrintLine<>(message, k.andThen(f));
 *         }
 *     }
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
