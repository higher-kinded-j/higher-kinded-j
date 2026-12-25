// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.optional;

import static org.higherkindedj.hkt.optional.OptionalKindHelper.*;
import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.Optional;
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
 * Implements the {@link MonadError} type class for {@link java.util.Optional}, using {@link
 * OptionalKind.Witness} as the higher-kinded type witness.
 *
 * <p>This class provides monadic operations for {@code Optional}, allowing it to be used in a
 * generic, functional, and composable manner within the Higher-Kinded-J framework. It treats {@link
 * Optional#empty()} as the error state, with {@link Unit} as the phantom error type, signifying
 * absence rather than a specific error value.
 *
 * <p>Key operations include:
 *
 * <ul>
 *   <li>{@link #of(Object)}: Lifts a potentially nullable value into an {@code OptionalKind}. A
 *       null value results in an empty {@code OptionalKind}.
 *   <li>{@link #map(Function, Kind)}: Applies a function to the value within an {@code
 *       OptionalKind} if it's present.
 *   <li>{@link #flatMap(Function, Kind)}: Applies a function that returns an {@code OptionalKind}
 *       to the value within an {@code OptionalKind} if present, and flattens the result.
 *   <li>{@link #ap(Kind, Kind)}: Applies an {@code OptionalKind} of a function to an {@code
 *       OptionalKind} of a value.
 *   <li>{@link #raiseError(Unit)}: Returns an empty {@code OptionalKind}.
 *   <li>{@link #handleErrorWith(Kind, Function)}: Allows recovery from an empty {@code
 *       OptionalKind}.
 *   <li>It treats {@link Optional#empty()} as both the error state and the "zero" element.
 * </ul>
 *
 * <p>This class extends {@link OptionalFunctor} and transitively implements {@link
 * org.higherkindedj.hkt.MonadZero}, {@link org.higherkindedj.hkt.Applicative}, and {@link
 * org.higherkindedj.hkt.Functor}.
 *
 * <p>This class is a final singleton, accessible via the static {@link #INSTANCE} field.
 *
 * @see Optional
 * @see OptionalKind
 * @see OptionalKindHelper
 * @see OptionalFunctor
 * @see MonadError
 * @see Kind
 * @see Unit
 */
public class OptionalMonad extends OptionalFunctor
    implements MonadError<OptionalKind.Witness, Unit>, MonadZero<OptionalKind.Witness> {

  /** Singleton instance of {@code OptionalMonad}. */
  public static final OptionalMonad INSTANCE = new OptionalMonad();

  /** Protected for {@link OptionalSelective}, which extends this class; use {@link #INSTANCE}. */
  protected OptionalMonad() {
    // Default constructor
  }

  /**
   * Lifts a value into the {@code OptionalKind} context. If the provided {@code value} is {@code
   * null}, this method returns an empty {@code OptionalKind}. Otherwise, it returns an {@code
   * OptionalKind} containing the value. This is equivalent to {@code Optional.ofNullable(value)}
   * wrapped in {@code OptionalKind}.
   *
   * @param <A> The type of the value.
   * @param value The value to lift. Can be {@code null}.
   * @return A non-null {@code Kind<OptionalKind.Witness, A>} representing {@code
   *     Optional.ofNullable(value)}.
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> of(@Nullable A value) {
    return OPTIONAL.widen(Optional.ofNullable(value));
  }

  /**
   * Applies a function to the value contained within an {@code OptionalKind} context, if a value is
   * present.
   *
   * <p>This method overrides the inherited {@link OptionalFunctor#map(Function, Kind)} to provide
   * validation messages that identify this operation as belonging to {@code OptionalMonad} rather
   * than {@code OptionalFunctor}.
   *
   * <p>If the input {@code OptionalKind} ({@code fa}) represents an {@code Optional.of(a)}, the
   * function {@code f} is applied to {@code a}. If {@code f} returns a non-null value {@code b},
   * the result is an {@code OptionalKind} representing {@code Optional.of(b)}. If {@code f} returns
   * {@code null}, the result is an empty {@code OptionalKind} (representing {@code
   * Optional.empty()}).
   *
   * <p>If {@code fa} represents {@code Optional.empty()}, an empty {@code OptionalKind} is
   * returned, and the function {@code f} is not applied.
   *
   * @param <A> The type of the value in the input {@code OptionalKind}.
   * @param <B> The type of the value in the output {@code OptionalKind} after applying the
   *     function.
   * @param f The non-null function to apply to the value inside the {@code OptionalKind} if
   *     present. This function can return {@code @Nullable B}.
   * @param fa The non-null {@code Kind<OptionalKind.Witness, A>} representing the {@code
   *     Optional<A>} whose value is to be transformed.
   * @return A non-null {@code Kind<OptionalKind.Witness, B>} representing a new {@code Optional<B>}
   *     that will contain the transformed value if the input was present and the function returned
   *     non-null, or will be empty otherwise.
   * @throws NullPointerException if {@code f} or {@code fa} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code fa} is not a valid {@code
   *     OptionalKind} representation.
   */
  @Override
  public <A, B> Kind<OptionalKind.Witness, B> map(
      Function<? super A, ? extends @Nullable B> f, Kind<OptionalKind.Witness, A> fa) {

    Validation.function().validateMap(f, fa);

    Optional<A> optionalA = OPTIONAL.narrow(fa);
    // Optional.map correctly handles f returning null by creating Optional.empty()
    Optional<B> resultOptional = optionalA.map(f);
    return OPTIONAL.widen(resultOptional);
  }

  /**
   * Applies a function to the value within an {@code OptionalKind} if it is present, and flattens
   * the {@code OptionalKind} result. If the input {@code OptionalKind} ({@code ma}) is empty, or if
   * the function {@code f} applied to the present value results in an empty {@code OptionalKind},
   * an empty {@code OptionalKind} is returned.
   *
   * @param <A> The type of the value in the input {@code OptionalKind}.
   * @param <B> The type of the value in the {@code OptionalKind} returned by the function {@code
   *     f}.
   * @param f The non-null function to apply to the value if present. This function must return a
   *     {@code Kind<OptionalKind.Witness, B>}.
   * @param ma The non-null {@code Kind<OptionalKind.Witness, A>} to transform.
   * @return A non-null {@code Kind<OptionalKind.Witness, B>} representing the result of the flatMap
   *     operation.
   * @throws NullPointerException if {@code f} or {@code ma} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} is not a valid {@code
   *     OptionalKind} representation.
   */
  @Override
  public <A, B> Kind<OptionalKind.Witness, B> flatMap(
      Function<? super A, ? extends Kind<OptionalKind.Witness, B>> f,
      Kind<OptionalKind.Witness, A> ma) {

    Validation.function().validateFlatMap(f, ma);

    Optional<A> optA = OPTIONAL.narrow(ma);
    Optional<B> resultOpt =
        optA.flatMap(
            a -> {
              Kind<OptionalKind.Witness, B> kindB = f.apply(a);
              Validation.function().requireNonNullResult(kindB, "f", FLAT_MAP);
              return OPTIONAL.narrow(kindB);
            });
    return OPTIONAL.widen(resultOpt);
  }

  /**
   * Applies an {@code OptionalKind} containing a function to an {@code OptionalKind} containing a
   * value. If both the function and the value are present, the function is applied to the value,
   * and the result is wrapped in an {@code OptionalKind}. If either is empty, an empty {@code
   * OptionalKind} is returned.
   *
   * @param <A> The input type of the function.
   * @param <B> The output type of the function.
   * @param ff The non-null {@code Kind<OptionalKind.Witness, Function<A, B>>} containing the
   *     function.
   * @param fa The non-null {@code Kind<OptionalKind.Witness, A>} containing the value.
   * @return A non-null {@code Kind<OptionalKind.Witness, B>} representing the result of the
   *     application.
   * @throws NullPointerException if {@code ff} or {@code fa} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ff} or {@code fa} is not
   *     a valid {@code OptionalKind} representation.
   */
  @Override
  public <A, B> Kind<OptionalKind.Witness, B> ap(
      Kind<OptionalKind.Witness, ? extends Function<A, B>> ff, Kind<OptionalKind.Witness, A> fa) {

    Validation.kind().validateAp(ff, fa);

    Optional<? extends Function<A, B>> optF = OPTIONAL.narrow(ff);
    Optional<A> optA = OPTIONAL.narrow(fa);
    Optional<B> resultOpt = optF.flatMap(optA::map);
    return OPTIONAL.widen(resultOpt);
  }

  /**
   * Combines two values as {@code map2} does, without calling {@code fb} when {@code fa} is empty,
   * which is then the result.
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
  public <A, B, C> Kind<OptionalKind.Witness, C> map2Lazy(
      Kind<OptionalKind.Witness, A> fa,
      Supplier<? extends Kind<OptionalKind.Witness, ? extends B>> fb,
      BiFunction<? super A, ? super B, ? extends C> f) {
    Validation.kind().requireNonNull(fa, MAP_2_LAZY, "first");
    Validation.function().require(fb, "fb", MAP_2_LAZY);
    Validation.function().require(f, "combining function", MAP_2_LAZY);

    if (OPTIONAL.narrow(fa).isEmpty()) {
      @SuppressWarnings("unchecked") // a failure holds no A
      Kind<OptionalKind.Witness, C> failure = (Kind<OptionalKind.Witness, C>) fa;
      return failure;
    }
    return MonadError.super.map2Lazy(fa, fb, f);
  }

  /**
   * Raises an error in the {@code OptionalKind} context, which corresponds to an empty {@code
   * Optional}. An empty Optional carries no detail, so the error is {@link Unit#INSTANCE}.
   *
   * @param <A> The phantom type of the value for the resulting empty {@code OptionalKind}.
   * @param error The error value, {@link Unit#INSTANCE}. Must not be null.
   * @return A non-null {@code Kind<OptionalKind.Witness, A>} representing {@code Optional.empty()}.
   * @throws NullPointerException if {@code error} is null.
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> raiseError(Unit error) {
    Validation.coreType().requireError(error, OptionalMonad.class, RAISE_ERROR);
    return OPTIONAL.widen(Optional.empty());
  }

  /**
   * Handles an error (an empty {@code OptionalKind}) by applying a recovery function. If the input
   * {@code OptionalKind} ({@code ma}) is empty, the {@code handler} function is invoked (with
   * {@link Unit#INSTANCE} as the argument) to produce a new {@code OptionalKind}. If {@code ma} is
   * present, it is returned unchanged.
   *
   * @param <A> The type of the value.
   * @param ma The non-null {@code Kind<OptionalKind.Witness, A>} to handle.
   * @param handler The non-null function to apply if {@code ma} is empty. It takes {@link
   *     Unit#INSTANCE} and returns a new {@code Kind<OptionalKind.Witness, A>}.
   * @return A non-null {@code Kind<OptionalKind.Witness, A>}, either the original if present, or
   *     the result of the handler if empty.
   * @throws NullPointerException if {@code ma} or {@code handler} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} is not a valid {@code
   *     OptionalKind} representation.
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> handleErrorWith(
      Kind<OptionalKind.Witness, A> ma,
      Function<? super Unit, ? extends Kind<OptionalKind.Witness, A>> handler) {

    Validation.function().validateHandleErrorWith(ma, handler);

    Optional<A> optional = OPTIONAL.narrow(ma);
    if (optional.isEmpty()) {
      Kind<OptionalKind.Witness, A> recoveryKind = handler.apply(Unit.INSTANCE);
      Validation.function().requireNonNullResult(recoveryKind, "handler", HANDLE_ERROR_WITH);
      return recoveryKind;
    } else {
      return ma;
    }
  }

  /**
   * Recovers from an empty {@code OptionalKind} by replacing it with a pre-computed {@code
   * fallback}. If {@code ma} is present, it is returned unchanged and {@code fallback} is ignored.
   *
   * <p>This override mirrors {@code EitherMonad} and {@code MaybeMonad}: it rejects a null {@code
   * fallback} eagerly and consistently, regardless of whether {@code ma} is present or empty. The
   * inherited {@link MonadError} default only reads {@code fallback} on the empty path, so a null
   * would be silently ignored for a present value and surface as a misleading {@code
   * handleErrorWith} failure for an empty one.
   *
   * @param <A> The type of the value.
   * @param ma The non-null {@code Kind<OptionalKind.Witness, A>} that might be empty.
   * @param fallback The non-null {@code OptionalKind} to use if {@code ma} is empty.
   * @return The original {@code ma} if present, otherwise {@code fallback}. Never null.
   * @throws NullPointerException if {@code ma} or {@code fallback} is null.
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> recoverWith(
      final Kind<OptionalKind.Witness, A> ma, final Kind<OptionalKind.Witness, A> fallback) {

    Validation.kind().requireNonNull(ma, RECOVER_WITH, "source");
    Validation.kind().requireNonNull(fallback, RECOVER_WITH, "fallback");

    return handleErrorWith(ma, _ -> fallback);
  }

  /**
   * Recovers from an empty {@code OptionalKind} with a pure fallback {@code value}, lifted via
   * {@link #of(Object)}. If {@code ma} is present, it is returned unchanged.
   *
   * <p>This override exists for message consistency only: it names {@code recover} (rather than the
   * delegated {@code handleErrorWith}) when {@code ma} is null. The behaviour is otherwise
   * identical to the inherited {@link MonadError} default — {@code value} stays {@link Nullable},
   * since {@code of(null)} (and hence {@code recover(empty, null)}) yields an empty {@code
   * OptionalKind}.
   *
   * @param <A> The type of the value.
   * @param ma The non-null {@code Kind<OptionalKind.Witness, A>} that might be empty.
   * @param value The fallback value to lift via {@link #of(Object)} if {@code ma} is empty.
   * @return The original {@code ma} if present, otherwise {@code of(value)}. Never null.
   * @throws NullPointerException if {@code ma} is null.
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> recover(
      final Kind<OptionalKind.Witness, A> ma, @Nullable A value) {

    Validation.kind().requireNonNull(ma, RECOVER, "source");

    return handleErrorWith(ma, _ -> of(value));
  }

  /**
   * Returns the "zero" or "empty" value for this Monad, which is {@code Optional.empty()}.
   *
   * @param <T> The type parameter of the Kind.
   * @return A non-null {@code Kind<OptionalKind.Witness, T>} representing {@code Optional.empty()}.
   */
  @Override
  public <T> Kind<OptionalKind.Witness, T> zero() {
    return OPTIONAL.widen(Optional.empty());
  }

  // --- Alternative Methods ---

  /**
   * Combines two Optional values, returning the first if it's present, otherwise evaluating and
   * returning the second.
   *
   * <p>This implements the Alternative pattern for Optional, providing a fallback mechanism. The
   * second argument is lazy (supplied via {@link java.util.function.Supplier}) to avoid unnecessary
   * computation when the first Optional is present.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Kind<OptionalKind.Witness, String> primary = OPTIONAL.widen(Optional.of("value"));
   * Kind<OptionalKind.Witness, String> fallback = () -> OPTIONAL.widen(Optional.of("default"));
   *
   * Kind<OptionalKind.Witness, String> result = orElse(primary, fallback);
   * // result is Optional.of("value")
   *
   * Kind<OptionalKind.Witness, String> result2 = orElse(OPTIONAL.widen(Optional.empty()), fallback);
   * // result2 is Optional.of("default")
   * }</pre>
   *
   * @param <A> The type of the value within the Optional
   * @param oa The first Optional to try. Must not be null.
   * @param ob A {@link java.util.function.Supplier} providing the fallback Optional. Must not be
   *     null.
   * @return The first Optional if it's present, otherwise the result of the supplier
   * @throws NullPointerException if oa or ob is null
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if oa cannot be unwrapped
   */
  @Override
  public <A> Kind<OptionalKind.Witness, A> orElse(
      Kind<OptionalKind.Witness, A> oa, Supplier<Kind<OptionalKind.Witness, A>> ob) {

    Validation.kind().requireNonNull(oa, OR_ELSE, "first alternative");
    Validation.function().require(ob, "ob", OR_ELSE);

    Optional<A> optionalA = OPTIONAL.narrow(oa);

    if (optionalA.isPresent()) {
      return oa;
    }

    Kind<OptionalKind.Witness, A> result = ob.get();
    Validation.function().requireNonNullResult(result, "ob", OR_ELSE);

    return result;
  }
}
