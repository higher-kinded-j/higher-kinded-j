// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.trymonad;

import static org.higherkindedj.hkt.trymonad.TryKindHelper.TRY;
import static org.higherkindedj.hkt.util.validation.Operation.MAP_2_LAZY;
import static org.higherkindedj.hkt.util.validation.Operation.OF;

import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * Implements the {@link Applicative} interface for {@link Try}, using {@link TryKind.Witness}. It
 * extends {@link TryFunctor}.
 *
 * @see Try
 * @see TryKind.Witness
 * @see TryFunctor
 */
public class TryApplicative extends TryFunctor implements Applicative<TryKind.Witness> {

  /**
   * Lifts a value into a successful {@code Try} context, represented as {@code
   * Kind<TryKind.Witness, A>}.
   *
   * @param <A> The type of the value.
   * @param value The non-null value to lift, since a {@link Try.Success} always holds one.
   * @return A {@code Kind<TryKind.Witness, A>} representing {@code Try.success(value)}. Never null.
   * @throws NullPointerException if {@code value} is null.
   */
  @Override
  @SuppressWarnings("NullableProblems") // Try.Success forbids null
  public <A> Kind<TryKind.Witness, A> of(A value) {
    Validation.coreType().requireValue(value, TryApplicative.class, OF);
    return TRY.widen(Try.success(value));
  }

  /**
   * Applies a function wrapped in a {@code Kind<TryKind.Witness, Function<A, B>>} to a value
   * wrapped in a {@code Kind<TryKind.Witness, A>}.
   *
   * @param <A> The input type of the function.
   * @param <B> The output type of the function.
   * @param ff The {@code Kind<TryKind.Witness, Function<A, B>>} containing the function. Must not
   *     be null.
   * @param fa The {@code Kind<TryKind.Witness, A>} containing the value. Must not be null.
   * @return A new {@code Kind<TryKind.Witness, B>} resulting from the application. If {@code ff} or
   *     {@code fa} is a {@link Try.Failure}, or if applying the function in {@code ff} to the value
   *     in {@code fa} (if both are {@link Try.Success}) results in an exception, then a {@link
   *     Try.Failure} is returned. Never null.
   * @throws NullPointerException if {@code ff} or {@code fa} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ff} or {@code fa} cannot
   *     be unwrapped to valid {@code Try} representations.
   */
  @Override
  public <A, B> Kind<TryKind.Witness, B> ap(
      Kind<TryKind.Witness, ? extends Function<A, B>> ff, Kind<TryKind.Witness, A> fa) {

    Validation.kind().validateAp(ff, fa);

    Try<? extends Function<A, B>> tryF = TRY.narrow(ff);
    Try<A> tryA = TRY.narrow(fa);

    Try<B> resultTry = tryF.fold(Try::failure, tryA::map);
    return TRY.widen(resultTry);
  }

  /**
   * Combines two values as {@code map2} does, without calling {@code fb} when {@code fa} is a
   * {@code Failure}, which is then the result.
   *
   * @param fa The first value. Must not be null.
   * @param fb Supplies the second value. Must not be null, even when it is not called.
   * @param f Combines the two values. Must not be null, even when it is not called.
   * @param <A> The type of the first value.
   * @param <B> The type of the second value.
   * @param <C> The type of the result.
   * @return The combined value, or {@code fa}'s own failure. Never null.
   * @throws NullPointerException if {@code fa}, {@code fb} or {@code f} is null, or if {@code fb}
   *     is called and supplies null.
   */
  @Override
  public <A, B, C> Kind<TryKind.Witness, C> map2Lazy(
      Kind<TryKind.Witness, A> fa,
      Supplier<? extends Kind<TryKind.Witness, ? extends B>> fb,
      BiFunction<? super A, ? super B, ? extends C> f) {
    Validation.kind().requireNonNull(fa, MAP_2_LAZY, "first");
    Validation.function().require(fb, "fb", MAP_2_LAZY);
    Validation.function().require(f, "combining function", MAP_2_LAZY);

    if (TRY.narrow(fa).isFailure()) {
      @SuppressWarnings("unchecked") // a failure holds no A
      Kind<TryKind.Witness, C> failure = (Kind<TryKind.Witness, C>) fa;
      return failure;
    }
    return Applicative.super.map2Lazy(fa, fb, f);
  }
}
