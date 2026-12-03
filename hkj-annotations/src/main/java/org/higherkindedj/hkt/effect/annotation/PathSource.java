// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a custom Path wrapper for an effect type.
 *
 * <p>Apply this annotation to an effect type (a class, an interface or a record, typically a sealed
 * interface) to generate a corresponding Path class with fluent composition methods. An enum or an
 * annotation interface is refused.
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * @PathSource(
 *     witness = ApiResultKind.Witness.class,
 *     errorType = ApiError.class,
 *     capability = PathSource.Capability.RECOVERABLE
 * )
 * public sealed interface ApiResult<A> permits ApiSuccess, ApiFailure {
 *     <B> ApiResult<B> map(Function<? super A, ? extends B> f);
 *     <B> ApiResult<B> flatMap(Function<? super A, ? extends ApiResult<B>> f);
 * }
 * }</pre>
 *
 * <p>This generates {@code ApiResultPath<A>}, whose {@code of} and {@code pure} factories take a
 * {@code MonadError<ApiResultKind.Witness, ApiError>} in place of the {@code Monad}, since a {@code
 * MonadError} is a {@code Monad}, and which has {@code recover}, {@code recoverWith} and {@code
 * mapError} beside the chaining methods. The forms that take a {@code Monad} and a {@code
 * MonadError} are deprecated for removal in 0.7.0.
 *
 * <p>The annotated type gives the Path its name, and the generated Javadoc links to it. The
 * processor reads none of its methods, such as the {@code map} and {@code flatMap} in the example,
 * and does not check that the {@link #witness()} is its own: the Path composes through the {@code
 * Monad} passed to {@code of} and {@code pure}.
 *
 * <h2>Generated Path Class</h2>
 *
 * <p>The generated class includes:
 *
 * <ul>
 *   <li>Factory methods ({@code of}, {@code pure}) and the terminals {@code run} and {@code
 *       runKind}
 *   <li>The methods of its {@link #capability()}, and those of each level below it
 *   <li>{@code equals}, {@code hashCode} and a {@code toString} naming the generated class
 * </ul>
 *
 * <p>The capability interfaces above {@code Combinable} are sealed to the library's own Path types,
 * so a generated Path implements {@code Composable<A>} for {@link Capability#COMPOSABLE} and {@code
 * Combinable<ApiResultPath<?>, A>}, naming its own class as the family, for every other level, and
 * declares the further methods itself. Its {@code via}, {@code then} and {@code recoverWith} take
 * its own class, so a step of another kind does not compile.
 *
 * <p>Retained in the class file for an incremental build: Gradle hands the processor each unchanged
 * annotated type by name, and the processor reads it from its class file.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface PathSource {

  /**
   * The HKT witness for this type: the marker class its {@code Kind} is indexed by, such as {@code
   * ApiResultKind.Witness.class} in the higher-kinded-j convention of a {@code Witness} nested in
   * the type's {@code Kind} interface. The generated Path wraps a {@code Kind} of it and takes a
   * {@code Monad} over it, so it must implement {@code WitnessArity<TypeArity.Unary>} and have no
   * type parameters of its own: a class literal can name only a generic witness's raw type. For a
   * witness that takes type arguments, such as {@code EitherKind.Witness<L>}, use {@code
   * GenericPath}.
   *
   * <p>A witness that {@code @EffectAlgebra} generates draws a note: the algebra comes with a
   * {@code Functor} and no {@code Monad} to pass to {@code of} and {@code pure}, so its programs
   * compose as a {@code FreePath} instead.
   *
   * @return the witness class
   */
  Class<?> witness();

  /**
   * The error type for this effect, if it supports error handling.
   *
   * <p>Recovery methods are generated only when this is given and {@link #capability()} is {@link
   * Capability#RECOVERABLE}: the generated {@code of} and {@code pure} then take a {@code
   * MonadError} over it in place of the {@code Monad}, so it must be a reference type, and one a
   * class literal names fully: a class literal can name only a generic type's raw type, and no
   * {@code MonadError} over a parameterised type could be passed for the raw one. With any other
   * capability it is not used, and the processor reports a note saying so.
   *
   * <p>Use {@link Void} to indicate no error type (the default).
   *
   * @return the error type class, or Void if no error handling
   */
  Class<?> errorType() default Void.class;

  /**
   * The capability level for the generated Path.
   *
   * <p>Each level generates the methods of the levels before it:
   *
   * <ul>
   *   <li>{@link Capability#COMPOSABLE} - {@code map} and {@code peek}
   *   <li>{@link Capability#COMBINABLE} - adds {@code zipWith}, which combines with another Path of
   *       the same class
   *   <li>{@link Capability#CHAINABLE} - adds {@code via}, {@code then} and {@code flatMap}
   *   <li>{@link Capability#RECOVERABLE} - adds {@code recover}, {@code recoverWith} and {@code
   *       mapError}, given an {@link #errorType()}
   * </ul>
   *
   * @return the capability level
   */
  Capability capability() default Capability.CHAINABLE;

  /**
   * The suffix to append to the type name for the generated Path class.
   *
   * <p>Defaults to "Path". For example, {@code ApiResult} generates {@code ApiResultPath}. The
   * resulting name must be one Java allows for a class, and must not be taken by a type compiled
   * beside it: an empty suffix is refused where the Path would land on the annotated type itself,
   * and accepted where a {@link #targetPackage()} or an enclosing type keeps the two apart.
   *
   * @return the class name suffix
   */
  String suffix() default "Path";

  /**
   * The package where the generated class should be placed.
   *
   * <p>If empty (the default), the generated class is placed in the same package as the annotated
   * type. Otherwise it must be a package name, such as {@code com.example.paths}.
   *
   * @return the target package name, or empty string to use the source package
   */
  String targetPackage() default "";

  /** Capability levels for generated Path types. */
  enum Capability {
    /** Functor-level: {@code map}, {@code peek}. */
    COMPOSABLE,

    /** Applicative-level: adds {@code zipWith}, with another Path of the same class. */
    COMBINABLE,

    /** Monad-level: adds {@code via}, {@code then}, {@code flatMap}. */
    CHAINABLE,

    /**
     * MonadError-level: adds {@code recover}, {@code recoverWith}, {@code mapError}, given an
     * {@link PathSource#errorType()}.
     */
    RECOVERABLE
  }
}
