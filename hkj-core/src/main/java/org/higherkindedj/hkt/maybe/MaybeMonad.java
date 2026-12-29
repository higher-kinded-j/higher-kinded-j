// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.maybe;

import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;
import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.MonadZero;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * Monad and MonadError implementation for MaybeKind. The error type E is {@link Unit}, representing
 * the Nothing state. Provides Functor and Monad operations for the Maybe type within the HKT
 * Higher-Kinded-J.
 */
public class MaybeMonad extends MaybeFunctor
    implements MonadError<MaybeKind.Witness, Unit>, MonadZero<MaybeKind.Witness> {

  /** Singleton instance of {@code MaybeMonad}. */
  public static final MaybeMonad INSTANCE = new MaybeMonad();

  /** Protected for {@link MaybeSelective}, which extends this class; use {@link #INSTANCE}. */
  protected MaybeMonad() {
    super();
  }

  /**
   * Lifts a potentially null value into the Maybe context. If the value is null, creates Nothing;
   * otherwise creates Just(value).
   *
   * @param <A> The type of the value
   * @param value The value to lift, can be null
   * @return A Kind representing Just(value) if value is non-null, or Nothing if value is null
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> of(@Nullable A value) {
    return MAYBE.widen(Maybe.fromNullable(value));
  }

  /**
   * Sequentially composes two Maybe computations. If the first computation succeeds (Just), applies
   * the function to the value. If the first computation fails (Nothing), propagates the Nothing.
   *
   * @param <A> The type of the value in the input Maybe
   * @param <B> The type of the value in the resulting Maybe
   * @param f The function to apply to the value if present. Must not be null.
   * @param ma The Maybe to transform. Must not be null.
   * @return The result of the computation chain
   * @throws NullPointerException if f or ma is null
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if ma cannot be unwrapped
   */
  @Override
  public <A, B> Kind<MaybeKind.Witness, B> flatMap(
      Function<? super A, ? extends Kind<MaybeKind.Witness, B>> f, Kind<MaybeKind.Witness, A> ma) {

    Validation.function().validateFlatMap(f, ma);

    Maybe<A> maybeA = MAYBE.narrow(ma);

    Maybe<B> resultMaybe =
        maybeA.flatMap(
            a -> {
              Kind<MaybeKind.Witness, B> kindB = f.apply(a);
              Validation.function().requireNonNullResult(kindB, "f", FLAT_MAP);
              return MAYBE.narrow(kindB);
            });

    return MAYBE.widen(resultMaybe);
  }

  /**
   * Applies a function wrapped in a Maybe to a value wrapped in a Maybe. If both are Just, applies
   * the function to the value. If either is Nothing, the result is Nothing.
   *
   * @param <A> The input type of the function
   * @param <B> The output type of the function
   * @param ff The Maybe containing the function. Must not be null.
   * @param fa The Maybe containing the value. Must not be null.
   * @return The result of applying the function if both are Just, otherwise Nothing
   * @throws NullPointerException if ff or fa is null
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if ff or fa cannot be unwrapped
   */
  @Override
  public <A, B> Kind<MaybeKind.Witness, B> ap(
      Kind<MaybeKind.Witness, ? extends Function<A, B>> ff, Kind<MaybeKind.Witness, A> fa) {

    Validation.kind().validateAp(ff, fa);

    Maybe<? extends Function<A, B>> maybeF = MAYBE.narrow(ff);
    Maybe<A> maybeA = MAYBE.narrow(fa);

    Maybe<B> resultMaybe = maybeF.flatMap(maybeA::map);
    return MAYBE.widen(resultMaybe);
  }

  /**
   * Combines two values as {@code map2} does, without calling {@code fb} when {@code fa} is {@code
   * Nothing}, which is then the result.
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
  public <A, B, C> Kind<MaybeKind.Witness, C> map2Lazy(
      Kind<MaybeKind.Witness, A> fa,
      Supplier<? extends Kind<MaybeKind.Witness, ? extends B>> fb,
      BiFunction<? super A, ? super B, ? extends C> f) {
    Validation.kind().requireNonNull(fa, MAP_2_LAZY, "first");
    Validation.function().require(fb, "fb", MAP_2_LAZY);
    Validation.function().require(f, "combining function", MAP_2_LAZY);

    if (MAYBE.narrow(fa).isNothing()) {
      @SuppressWarnings("unchecked") // a failure holds no A
      Kind<MaybeKind.Witness, C> failure = (Kind<MaybeKind.Witness, C>) fa;
      return failure;
    }
    return MonadError.super.map2Lazy(fa, fb, f);
  }

  // --- MonadError Methods ---

  /**
   * Lifts the error state (Nothing) into the Maybe context. A Nothing carries no detail, so the
   * error is {@link Unit#INSTANCE}.
   *
   * @param <A> The phantom type parameter of the value
   * @param error The error value, {@link Unit#INSTANCE}. Must not be null.
   * @return A Kind representing Nothing
   * @throws NullPointerException if {@code error} is null.
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> raiseError(Unit error) {
    Validation.coreType().requireError(error, MaybeMonad.class, RAISE_ERROR);
    return MAYBE.nothing();
  }

  /**
   * Handles the error state (Nothing) within the Maybe context. If 'ma' is Just, it's returned
   * unchanged. If 'ma' is Nothing, the 'handler' function is applied with {@link Unit#INSTANCE}.
   *
   * @param <A> The type of the value within the Maybe
   * @param ma The Maybe to potentially recover from. Must not be null.
   * @param handler Function to handle the Nothing state. Must not be null.
   * @return Original Kind if Just, or result of handler if Nothing
   * @throws NullPointerException if ma or handler is null
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if ma cannot be unwrapped
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> handleErrorWith(
      Kind<MaybeKind.Witness, A> ma,
      Function<? super Unit, ? extends Kind<MaybeKind.Witness, A>> handler) {

    Validation.function().validateHandleErrorWith(ma, handler);

    Maybe<A> maybe = MAYBE.narrow(ma);

    if (maybe.isNothing()) {
      Kind<MaybeKind.Witness, A> result = handler.apply(Unit.INSTANCE);
      Validation.function().requireNonNullResult(result, "handler", HANDLE_ERROR_WITH);
      return result;
    }

    return ma;
  }

  /**
   * Recovers from {@code Nothing} by substituting the pre-computed {@code fallback}; a {@code Just}
   * is returned unchanged. Rejects a null {@code fallback} eagerly, regardless of whether {@code
   * ma} is a {@code Just} or {@code Nothing}.
   *
   * @param <A> the value type.
   * @param ma the value that might be {@code Nothing}. Must not be null.
   * @param fallback the non-null {@code Maybe} to use when {@code ma} is {@code Nothing}.
   * @return {@code ma} if a {@code Just}, otherwise {@code fallback}. Never null.
   * @throws NullPointerException if {@code ma} or {@code fallback} is null.
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> recoverWith(
      final Kind<MaybeKind.Witness, A> ma, final Kind<MaybeKind.Witness, A> fallback) {

    Validation.kind().requireNonNull(ma, RECOVER_WITH, "source");
    Validation.kind().requireNonNull(fallback, RECOVER_WITH, "fallback");

    return handleErrorWith(ma, _ -> fallback);
  }

  /**
   * Recovers from {@code Nothing} with a pure fallback {@code value}, lifted via {@link
   * #of(Object)}. If {@code ma} is {@code Just}, it is returned unchanged.
   *
   * <p>This override exists for message consistency only: it names {@code recover} (rather than the
   * delegated {@code handleErrorWith}) when {@code ma} is null. The behaviour is otherwise
   * identical to the inherited {@link MonadError} default — {@code value} stays {@link Nullable},
   * since {@code Maybe.fromNullable(null)} (and hence {@code recover(nothing, null)}) yields {@code
   * Nothing}.
   *
   * @param <A> The type of the value.
   * @param ma The non-null {@code Kind<MaybeKind.Witness, A>} that might be {@code Nothing}.
   * @param value The fallback value to lift via {@link #of(Object)} if {@code ma} is {@code
   *     Nothing}.
   * @return The original {@code ma} if {@code Just}, otherwise {@code of(value)}. Never null.
   * @throws NullPointerException if {@code ma} is null.
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> recover(
      final Kind<MaybeKind.Witness, A> ma, @Nullable A value) {

    Validation.kind().requireNonNull(ma, RECOVER, "source");

    return handleErrorWith(ma, _ -> of(value));
  }

  /**
   * Returns the zero element for the Maybe monad, which is {@code Nothing}. The result is
   * polymorphic and can be safely cast to any {@code Kind<MaybeKind.Witness, T>}.
   *
   * @param <T> The desired inner type of the zero value
   * @return The {@code Nothing} instance as a {@code Kind<MaybeKind.Witness, T>}
   */
  @Override
  public <T> Kind<MaybeKind.Witness, T> zero() {
    return MAYBE.nothing();
  }

  // --- Alternative Methods ---

  /**
   * Combines two Maybe values, returning the first if it's Just, otherwise evaluating and returning
   * the second.
   *
   * <p>This implements the Alternative pattern for Maybe, providing a fallback mechanism. The
   * second argument is lazy (supplied via {@link java.util.function.Supplier}) to avoid unnecessary
   * computation when the first Maybe is Just.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Kind<MaybeKind.Witness, String> primary = MAYBE.just("value");
   * Kind<MaybeKind.Witness, String> fallback = () -> MAYBE.just("default");
   *
   * Kind<MaybeKind.Witness, String> result = orElse(primary, fallback);
   * // result is Just("value")
   *
   * Kind<MaybeKind.Witness, String> result2 = orElse(MAYBE.nothing(), fallback);
   * // result2 is Just("default")
   * }</pre>
   *
   * @param <A> The type of the value within the Maybe
   * @param ma The first Maybe to try. Must not be null.
   * @param mb A {@link java.util.function.Supplier} providing the fallback Maybe. Must not be null.
   * @return The first Maybe if it's Just, otherwise the result of the supplier
   * @throws NullPointerException if ma or mb is null
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if ma cannot be unwrapped
   */
  @Override
  public <A> Kind<MaybeKind.Witness, A> orElse(
      Kind<MaybeKind.Witness, A> ma, Supplier<Kind<MaybeKind.Witness, A>> mb) {

    Validation.kind().requireNonNull(ma, OR_ELSE, "first alternative");
    Validation.function().require(mb, "mb", OR_ELSE);

    Maybe<A> maybeA = MAYBE.narrow(ma);

    if (maybeA.isJust()) {
      return ma;
    }

    Kind<MaybeKind.Witness, A> result = mb.get();
    Validation.function().requireNonNullResult(result, "mb", OR_ELSE);

    return result;
  }
}
