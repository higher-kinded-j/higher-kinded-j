// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.either;

import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.function.Function4;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * Implements {@link MonadError} for {@link Either}, with a fixed "Left" type {@code L} serving as
 * the error type {@code E}. All operations are right-biased, meaning they operate on the {@link
 * Either.Right} value and pass {@link Either.Left} values through.
 *
 * @param <L> The fixed type for the "Left" value, representing the error type for {@link
 *     MonadError}.
 * @see Either
 * @see EitherKind
 * @see EitherKind.Witness
 * @see MonadError
 * @see EitherFunctor
 * @see EitherKindHelper
 */
public class EitherMonad<L> extends EitherFunctor<L>
    implements MonadError<EitherKind.Witness<L>, L> {

  private static final EitherMonad<?> INSTANCE = new EitherMonad<>();

  protected EitherMonad() {
    super();
  }

  @SuppressWarnings("unchecked")
  public static <L> EitherMonad<L> instance() {
    return (EitherMonad<L>) INSTANCE;
  }

  /**
   * Lifts a value into the "Right" side of an {@link Either}. This is equivalent to {@code
   * Either.right(value)}.
   *
   * @param value The non-null value to lift into the {@link Either.Right}, which always holds one.
   * @param <R> The type of the "Right" value.
   * @return A {@code Kind<EitherKind.Witness<L>, R>} representing {@code Right(value)}. Never null.
   * @throws NullPointerException if {@code value} is null.
   */
  @Override
  @SuppressWarnings("NullableProblems") // Either.Right forbids null
  public <R> Kind<EitherKind.Witness<L>, R> of(R value) {
    Validation.coreType().requireValue(value, EitherMonad.class, OF);
    return EITHER.widen(Either.right(value));
  }

  /**
   * Sequentially composes two {@link Either} actions, operating on the "Right" value. If {@code ma}
   * is {@code Right(a)}, applies {@code f} to {@code a} to get a new {@link Kind}. If {@code ma} is
   * {@code Left(l)}, propagates the {@code Left(l)} unchanged.
   *
   * @param f The function to apply to the "Right" value, returning a new {@code
   *     Kind<EitherKind.Witness<L>, B>}. Must not be null.
   * @param ma The input {@code Kind<EitherKind.Witness<L>, A>}. Must not be null.
   * @param <A> The type of the "Right" value in the input {@code Kind}.
   * @param <B> The type of the "Right" value in the resulting {@code Kind}.
   * @return The resulting {@code Kind<EitherKind.Witness<L>, B>} after applying {@code f}, or the
   *     original "Left" propagated. Never null.
   * @throws NullPointerException if {@code f} or {@code ma} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} cannot be unwrapped
   *     to a valid {@code Either} representation.
   */
  @Override
  public <A, B> Kind<EitherKind.Witness<L>, B> flatMap(
      Function<? super A, ? extends Kind<EitherKind.Witness<L>, B>> f,
      Kind<EitherKind.Witness<L>, A> ma) {
    Validation.function().validateFlatMap(f, ma);

    Either<L, A> eitherA = EITHER.narrow(ma);
    Either<L, B> resultEither =
        eitherA.flatMap(
            a -> {
              Kind<EitherKind.Witness<L>, B> kindB = f.apply(a);
              Validation.function().requireNonNullResult(kindB, "f", FLAT_MAP);
              return EITHER.narrow(kindB);
            });
    return EITHER.widen(resultEither);
  }

  /**
   * Applies a function wrapped in an {@code Either} to a value wrapped in an {@code Either}. If
   * both {@code ffKind} (the function container) and {@code faKind} (the argument container) are
   * {@link Either.Right}, the function is applied to the value. If either is {@link Either.Left},
   * the first encountered "Left" is propagated.
   *
   * @param ffKind The {@code Kind<EitherKind.Witness<L>, Function<A, B>>} containing the function.
   *     Must not be null.
   * @param faKind The {@code Kind<EitherKind.Witness<L>, A>} containing the argument. Must not be
   *     null.
   * @param <A> The input type of the function.
   * @param <B> The output type of the function.
   * @return A {@code Kind<EitherKind.Witness<L>, B>} representing the result. Never null.
   * @throws NullPointerException if {@code ffKind} or {@code faKind} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ffKind} or {@code faKind}
   *     cannot be unwrapped to valid {@code Either} representations.
   */
  @Override
  public <A, B> Kind<EitherKind.Witness<L>, B> ap(
      Kind<EitherKind.Witness<L>, ? extends Function<A, B>> ffKind,
      Kind<EitherKind.Witness<L>, A> faKind) {

    Validation.kind().validateAp(ffKind, faKind);

    Either<L, ? extends Function<A, B>> eitherF = EITHER.narrow(ffKind);
    Either<L, A> eitherA = EITHER.narrow(faKind);

    Either<L, B> resultEither = eitherF.flatMap(eitherA::map);
    return EITHER.widen(resultEither);
  }

  /**
   * Combines two values as {@code map2} does, without calling {@code fb} when {@code fa} is a
   * {@code Left}, which is then the result.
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
  public <A, B, C> Kind<EitherKind.Witness<L>, C> map2Lazy(
      Kind<EitherKind.Witness<L>, A> fa,
      Supplier<? extends Kind<EitherKind.Witness<L>, ? extends B>> fb,
      BiFunction<? super A, ? super B, ? extends C> f) {
    Validation.kind().requireNonNull(fa, MAP_2_LAZY, "first");
    Validation.function().require(fb, "fb", MAP_2_LAZY);
    Validation.function().require(f, "combining function", MAP_2_LAZY);

    if (EITHER.narrow(fa).isLeft()) {
      @SuppressWarnings("unchecked") // a failure holds no A
      Kind<EitherKind.Witness<L>, C> failure = (Kind<EitherKind.Witness<L>, C>) fa;
      return failure;
    }
    return MonadError.super.map2Lazy(fa, fb, f);
  }

  // map is inherited from EitherFunctor and is correct.

  @Override
  public <A, B, C, R_TYPE> Kind<EitherKind.Witness<L>, R_TYPE> map3(
      Kind<EitherKind.Witness<L>, A> faKind,
      Kind<EitherKind.Witness<L>, B> fbKind,
      Kind<EitherKind.Witness<L>, C> fcKind,
      Function3<? super A, ? super B, ? super C, ? extends R_TYPE> f) {
    Kind<EitherKind.Witness<L>, A> validatedFaKind =
        Validation.kind().requireNonNull(faKind, MAP_3, "first");
    Kind<EitherKind.Witness<L>, B> validatedFbKind =
        Validation.kind().requireNonNull(fbKind, MAP_3, "second");
    Kind<EitherKind.Witness<L>, C> validatedFcKind =
        Validation.kind().requireNonNull(fcKind, MAP_3, "third");
    Function3<? super A, ? super B, ? super C, ? extends R_TYPE> validatedF =
        Validation.function().require(f, "combining function", MAP_3);

    return this.flatMap(
        a ->
            this.flatMap(
                b -> this.map(c -> validatedF.apply(a, b, c), validatedFcKind), validatedFbKind),
        validatedFaKind);
  }

  @Override
  public <A, B, C, D, R_TYPE> Kind<EitherKind.Witness<L>, R_TYPE> map4(
      Kind<EitherKind.Witness<L>, A> faKind,
      Kind<EitherKind.Witness<L>, B> fbKind,
      Kind<EitherKind.Witness<L>, C> fcKind,
      Kind<EitherKind.Witness<L>, D> fdKind,
      Function4<? super A, ? super B, ? super C, ? super D, ? extends R_TYPE> f) {

    Kind<EitherKind.Witness<L>, A> validatedFaKind =
        Validation.kind().requireNonNull(faKind, MAP_4, "first");
    Kind<EitherKind.Witness<L>, B> validatedFbKind =
        Validation.kind().requireNonNull(fbKind, MAP_4, "second");
    Kind<EitherKind.Witness<L>, C> validatedFcKind =
        Validation.kind().requireNonNull(fcKind, MAP_4, "third");
    Kind<EitherKind.Witness<L>, D> validatedFdKind =
        Validation.kind().requireNonNull(fdKind, MAP_4, "fourth");
    Function4<? super A, ? super B, ? super C, ? super D, ? extends R_TYPE> validatedF =
        Validation.function().require(f, "combining function", MAP_4);

    return this.flatMap(
        a ->
            this.flatMap(
                b ->
                    this.flatMap(
                        c -> this.map(d -> validatedF.apply(a, b, c, d), validatedFdKind),
                        validatedFcKind),
                validatedFbKind),
        validatedFaKind);
  }

  /**
   * Raises an error in the {@code Kind<EitherKind.Witness<L>, R>} context by creating a "Left"
   * value.
   *
   * @param error The non-null error value of type {@code L}.
   * @return A {@code Kind<EitherKind.Witness<L>, R>} representing {@code Left(error)}.
   * @throws NullPointerException if {@code error} is null.
   */
  @Override
  public <A> Kind<EitherKind.Witness<L>, A> raiseError(L error) {
    Validation.coreType().requireError(error, EitherMonad.class, RAISE_ERROR);
    return EITHER.widen(Either.left(error));
  }

  /**
   * Handles an error (a "Left" value) using the provided handler function.
   *
   * @param ma The {@code Kind<EitherKind.Witness<L>, A>} to handle. Must not be null.
   * @param handler The function to apply if {@code ma} represents a "Left" value. Must not be null.
   * @param <A> The type of the "Right" value.
   * @return A {@code Kind<EitherKind.Witness<L>, A>}, either the original or the result of the
   *     handler.
   * @throws NullPointerException if {@code ma} or {@code handler} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} cannot be unwrapped.
   */
  @Override
  public <A> Kind<EitherKind.Witness<L>, A> handleErrorWith(
      Kind<EitherKind.Witness<L>, A> ma,
      Function<? super L, ? extends Kind<EitherKind.Witness<L>, A>> handler) {

    Validation.function().validateHandleErrorWith(ma, handler);

    Either<L, A> either = EITHER.narrow(ma);
    return either.fold(handler, _ -> ma);
  }

  /**
   * Recovers from a {@code Left} by substituting the pre-computed {@code fallback}; a {@code Right}
   * is returned unchanged. Rejects a null {@code fallback} eagerly, regardless of whether {@code
   * ma} is a {@code Left} or a {@code Right}.
   *
   * @param <A> the {@code Right} value type.
   * @param ma the value that might be a {@code Left}. Must not be null.
   * @param fallback the non-null {@code Either} to use when {@code ma} is a {@code Left}.
   * @return {@code ma} if a {@code Right}, otherwise {@code fallback}. Never null.
   * @throws NullPointerException if {@code ma} or {@code fallback} is null.
   */
  @Override
  public <A> Kind<EitherKind.Witness<L>, A> recoverWith(
      final Kind<EitherKind.Witness<L>, A> ma, final Kind<EitherKind.Witness<L>, A> fallback) {

    Validation.kind().requireNonNull(ma, RECOVER_WITH, "source");
    Validation.kind().requireNonNull(fallback, RECOVER_WITH, "fallback");

    return handleErrorWith(ma, _ -> fallback);
  }

  /**
   * Recovers from a {@code Left} with a pure {@code value}, lifted via {@link #of(Object)}; a
   * {@code Right} is returned unchanged. A {@code Right} always holds a value, so a null {@code
   * value} is refused at the call, whether or not {@code ma} is a {@code Left}.
   *
   * @param <A> the {@code Right} value type.
   * @param ma the value that might be a {@code Left}. Must not be null.
   * @param value the non-null fallback value to lift via {@link #of(Object)} when {@code ma} is a
   *     {@code Left}.
   * @return {@code ma} if a {@code Right}, otherwise {@code of(value)}. Never null.
   * @throws NullPointerException if {@code ma} or {@code value} is null.
   */
  @Override
  @SuppressWarnings("NullableProblems") // Either.Right forbids null
  public <A> Kind<EitherKind.Witness<L>, A> recover(
      final Kind<EitherKind.Witness<L>, A> ma, A value) {

    Validation.kind().requireNonNull(ma, RECOVER, "source");
    Validation.coreType().requireValue(value, EitherMonad.class, RECOVER);

    return handleErrorWith(ma, _ -> of(value));
  }
}
