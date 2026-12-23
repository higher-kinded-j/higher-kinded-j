// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.validated;

import static org.higherkindedj.hkt.util.validation.Operation.*;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.function.Function4;
import org.higherkindedj.hkt.function.Function5;
import org.higherkindedj.hkt.util.validation.*;

/**
 * Monad instance for {@link Validated}. The error type {@code E} is fixed for this Monad instance.
 * Implements {@link MonadError} which transitively includes {@link org.higherkindedj.hkt.Monad
 * Monad} and {@link org.higherkindedj.hkt.Applicative Applicative}.
 *
 * <p><b>Important Note on Monad Laws:</b> With this implementation, the {@link #ap(Kind, Kind) ap}
 * method (from the {@code Applicative} superclass) accumulates errors, while {@link
 * #flatMap(Function, Kind) flatMap} will still fail fast on the first {@code Invalid} result. This
 * means that the monad law stating that {@code ap} should be equivalent to a {@code flatMap}
 * implementation (i.e., {@code ap(fab, fa)} should equal {@code fab.flatMap(f -> fa.map(f))}) will
 * not hold. This is a common and accepted trade-off when using {@code Validated} to accumulate
 * errors.
 *
 * @param <E> The type of the error value. For ValidatedMonad, this error type E is expected to be
 *     non-null.
 */
public class ValidatedMonad<E> implements MonadError<ValidatedKind.Witness<E>, E> {

  private static final Class<ValidatedMonad> VALIDATED_MONAD_CLASS = ValidatedMonad.class;

  private final Semigroup<E> semigroup;

  protected ValidatedMonad(Semigroup<E> semigroup) {
    this.semigroup =
        Validation.coreType().requireValue(semigroup, VALIDATED_MONAD_CLASS, CONSTRUCTION);
  }

  /**
   * Provides an instance of {@code ValidatedMonad} for a given error type {@code E}, which requires
   * a {@link Semigroup} for error accumulation in {@code ap}.
   *
   * @param semigroup The semigroup for combining errors. Must not be null.
   * @param <E> The error type.
   * @return A new instance of {@code ValidatedMonad}.
   * @throws NullPointerException if {@code semigroup} is null.
   */
  public static <E> ValidatedMonad<E> instance(Semigroup<E> semigroup) {
    return new ValidatedMonad<>(semigroup);
  }

  @Override
  public <A, B> Kind<ValidatedKind.Witness<E>, B> map(
      Function<? super A, ? extends B> f, Kind<ValidatedKind.Witness<E>, A> fa) {

    Validation.function().validateMap(f, fa);

    Validated<E, A> validated = VALIDATED.narrow(fa);
    Validated<E, B> result = validated.map(f);
    return VALIDATED.widen(result);
  }

  /**
   * Lifts a pure value {@code A} into the {@code Validated} context, creating a {@code
   * Kind<ValidatedKind.Witness<E>, A>} that represents a {@code Valid(value)}. This method is part
   * of the {@link org.higherkindedj.hkt.Applicative Applicative} interface.
   *
   * @param value The value to lift. Must not be null.
   * @param <A> The type of the value.
   * @return A {@code Kind} instance representing {@code Validated.valid(value)}.
   * @throws NullPointerException if value is null.
   */
  @Override
  @SuppressWarnings("NullableProblems") // Validated.Valid forbids null
  public <A> Kind<ValidatedKind.Witness<E>, A> of(A value) {
    // Valid requires non-null value, so validate here
    Validation.coreType().requireValue(value, VALIDATED_MONAD_CLASS, OF);

    Validated<E, A> validInstance = Validated.valid(value);
    return VALIDATED.widen(validInstance);
  }

  @Override
  public <A, B> Kind<ValidatedKind.Witness<E>, B> ap(
      Kind<ValidatedKind.Witness<E>, ? extends Function<A, B>> ff,
      Kind<ValidatedKind.Witness<E>, A> fa) {

    Validation.kind().validateAp(ff, fa);

    Validated<E, ? extends Function<A, B>> fnValidated = VALIDATED.narrow(ff);
    Validated<E, A> valueValidated = VALIDATED.narrow(fa);

    // Ensure the function type matches what Validated.ap expects
    Validated<E, Function<? super A, ? extends B>> fnValidatedWithWildcards =
        fnValidated.map(f -> (Function<? super A, ? extends B>) f);

    Validated<E, B> result = valueValidated.ap(fnValidatedWithWildcards, semigroup);
    return VALIDATED.widen(result);
  }

  /**
   * Applies a function that returns a {@code Kind<ValidatedKind.Witness<E>, B>} to the value
   * contained in a {@code Kind<ValidatedKind.Witness<E>, A>}, effectively chaining operations.
   *
   * @param f The function to apply. Must not be null and must not return a null {@code Kind}.
   * @param ma The {@code Kind} instance containing the value to transform. Must not be null.
   * @param <A> The type of the value in the input {@code Kind}.
   * @param <B> The type of the value in the output {@code Kind}.
   * @return A {@code Kind} instance representing the result of the flatMap operation.
   * @throws NullPointerException if {@code f} is null or {@code ma} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} cannot be unwrapped
   *     to a valid {@code Validated} representation, or {@code f} returns a null {@code Kind}.
   */
  @Override
  public <A, B> Kind<ValidatedKind.Witness<E>, B> flatMap(
      Function<? super A, ? extends Kind<ValidatedKind.Witness<E>, B>> f,
      Kind<ValidatedKind.Witness<E>, A> ma) {

    Validation.function().validateFlatMap(f, ma);

    Validated<E, A> validatedValue = VALIDATED.narrow(ma);
    Validated<E, B> result =
        validatedValue.flatMap(
            a -> {
              Kind<ValidatedKind.Witness<E>, B> kindResult = f.apply(a);
              Validation.function().requireNonNullResult(kindResult, "f", FLAT_MAP);
              return VALIDATED.narrow(kindResult);
            });
    return VALIDATED.widen(result);
  }

  // --- MonadError Implementation ---

  /**
   * Lifts an error value {@code error} into the Validated context, creating an {@code
   * Invalid(error)}. For {@code Validated}, the error {@code E} must be non-null.
   *
   * @param error The non-null error value to lift.
   * @param <A> The phantom type parameter of the value (since this represents an error state).
   * @return The error wrapped as {@code Kind<ValidatedKind.Witness<E>, A>}.
   * @throws NullPointerException if error is null.
   */
  @Override
  public <A> Kind<ValidatedKind.Witness<E>, A> raiseError(E error) {
    // Validated.invalid already validates non-null, but be explicit
    Validation.coreType().requireError(error, VALIDATED_MONAD_CLASS, RAISE_ERROR);
    return VALIDATED.invalid(error);
  }

  /**
   * Handles an error within the Validated context. If {@code ma} represents a {@code Valid} value,
   * it's returned unchanged. If {@code ma} represents an {@code Invalid(e)}, the {@code handler}
   * function is applied to {@code e} to potentially recover with a new monadic value.
   *
   * @param ma The monadic value ({@code Kind<ValidatedKind.Witness<E>, A>}) potentially containing
   *     an error. Must not be null.
   * @param handler A function that takes an error {@code e} of type {@code E} and returns a new
   *     monadic value ({@code Kind<ValidatedKind.Witness<E>, A>}). Must not be null, and must not
   *     return null.
   * @param <A> The type of the value within the monad.
   * @return The original monadic value if it was {@code Valid}, or the result of the {@code
   *     handler} if it was {@code Invalid}. Guaranteed non-null.
   * @throws NullPointerException if {@code ma} or {@code handler} is null.
   * @throws org.higherkindedj.hkt.exception.KindUnwrapException if {@code ma} cannot be unwrapped
   *     to a valid {@code Validated} representation, or the handler returns a null {@code Kind}.
   */
  @Override
  public <A> Kind<ValidatedKind.Witness<E>, A> handleErrorWith(
      Kind<ValidatedKind.Witness<E>, A> ma,
      Function<? super E, ? extends Kind<ValidatedKind.Witness<E>, A>> handler) {

    Validation.function().validateHandleErrorWith(ma, handler);

    Validated<E, A> validated = VALIDATED.narrow(ma);

    if (validated.isInvalid()) {
      E errorValue = validated.getError();
      Kind<ValidatedKind.Witness<E>, A> resultFromHandler = handler.apply(errorValue);
      Validation.function().requireNonNullResult(resultFromHandler, "handler", HANDLE_ERROR_WITH);
      return resultFromHandler;
    } else {
      return ma;
    }
  }

  @Override
  public <A, B, C> Kind<ValidatedKind.Witness<E>, C> map2(
      Kind<ValidatedKind.Witness<E>, A> fa,
      Kind<ValidatedKind.Witness<E>, B> fb,
      BiFunction<? super A, ? super B, ? extends C> f) {

    Validation.kind().requireNonNull(fa, MAP_2, "first");
    Validation.kind().requireNonNull(fb, MAP_2, "second");
    Validation.function().require(f, "combining function", MAP_2);

    Validated<E, A> va = VALIDATED.narrow(fa);
    Validated<E, B> vb = VALIDATED.narrow(fb);

    // Collect all errors if any exist
    if (va.isInvalid() || vb.isInvalid()) {
      List<E> errors = new ArrayList<>();
      if (va.isInvalid()) errors.add(va.getError());
      if (vb.isInvalid()) errors.add(vb.getError());

      // Combine all errors using the semigroup
      E combinedError = errors.stream().reduce(semigroup::combine).orElseThrow();
      return VALIDATED.invalid(combinedError);
    }

    // Both valid - apply the function
    C result = f.apply(va.get(), vb.get());
    Objects.requireNonNull(result, "f must not return null");
    return VALIDATED.valid(result);
  }

  @Override
  public <A, B, C, D> Kind<ValidatedKind.Witness<E>, D> map3(
      Kind<ValidatedKind.Witness<E>, A> fa,
      Kind<ValidatedKind.Witness<E>, B> fb,
      Kind<ValidatedKind.Witness<E>, C> fc,
      Function3<? super A, ? super B, ? super C, ? extends D> f) {

    Validation.kind().requireNonNull(fa, MAP_3, "first");
    Validation.kind().requireNonNull(fb, MAP_3, "second");
    Validation.kind().requireNonNull(fc, MAP_3, "third");
    Validation.function().require(f, "f", MAP_3);

    Validated<E, A> va = VALIDATED.narrow(fa);
    Validated<E, B> vb = VALIDATED.narrow(fb);
    Validated<E, C> vc = VALIDATED.narrow(fc);

    // Collect all errors if any exist
    if (va.isInvalid() || vb.isInvalid() || vc.isInvalid()) {
      List<E> errors = new ArrayList<>();
      if (va.isInvalid()) errors.add(va.getError());
      if (vb.isInvalid()) errors.add(vb.getError());
      if (vc.isInvalid()) errors.add(vc.getError());

      // Combine all errors using the semigroup
      E combinedError = errors.stream().reduce(semigroup::combine).orElseThrow();
      return VALIDATED.invalid(combinedError);
    }

    // All valid - apply the function
    D result = f.apply(va.get(), vb.get(), vc.get());
    Objects.requireNonNull(result, "f must not return null");
    return VALIDATED.valid(result);
  }

  @Override
  public <A, B, C, D, R> Kind<ValidatedKind.Witness<E>, R> map4(
      Kind<ValidatedKind.Witness<E>, A> fa,
      Kind<ValidatedKind.Witness<E>, B> fb,
      Kind<ValidatedKind.Witness<E>, C> fc,
      Kind<ValidatedKind.Witness<E>, D> fd,
      Function4<? super A, ? super B, ? super C, ? super D, ? extends R> f) {

    Validation.kind().requireNonNull(fa, MAP_4, "first");
    Validation.kind().requireNonNull(fb, MAP_4, "second");
    Validation.kind().requireNonNull(fc, MAP_4, "third");
    Validation.kind().requireNonNull(fd, MAP_4, "fourth");
    Validation.function().require(f, "f", MAP_4);

    Validated<E, A> va = VALIDATED.narrow(fa);
    Validated<E, B> vb = VALIDATED.narrow(fb);
    Validated<E, C> vc = VALIDATED.narrow(fc);
    Validated<E, D> vd = VALIDATED.narrow(fd);

    // Collect all errors if any exist
    if (va.isInvalid() || vb.isInvalid() || vc.isInvalid() || vd.isInvalid()) {
      List<E> errors = new ArrayList<>();
      if (va.isInvalid()) errors.add(va.getError());
      if (vb.isInvalid()) errors.add(vb.getError());
      if (vc.isInvalid()) errors.add(vc.getError());
      if (vd.isInvalid()) errors.add(vd.getError());

      // Combine all errors using the semigroup
      E combinedError = errors.stream().reduce(semigroup::combine).orElseThrow();
      return VALIDATED.invalid(combinedError);
    }

    // All valid - apply the function
    R result = f.apply(va.get(), vb.get(), vc.get(), vd.get());
    Objects.requireNonNull(result, "f must not return null");
    return VALIDATED.valid(result);
  }

  @Override
  public <A, B, C, D, E1, R> Kind<ValidatedKind.Witness<E>, R> map5(
      Kind<ValidatedKind.Witness<E>, A> fa,
      Kind<ValidatedKind.Witness<E>, B> fb,
      Kind<ValidatedKind.Witness<E>, C> fc,
      Kind<ValidatedKind.Witness<E>, D> fd,
      Kind<ValidatedKind.Witness<E>, E1> fe,
      Function5<? super A, ? super B, ? super C, ? super D, ? super E1, ? extends R> f) {

    Validation.kind().requireNonNull(fa, MAP_5, "first");
    Validation.kind().requireNonNull(fb, MAP_5, "second");
    Validation.kind().requireNonNull(fc, MAP_5, "third");
    Validation.kind().requireNonNull(fd, MAP_5, "fourth");
    Validation.kind().requireNonNull(fe, MAP_5, "fifth");
    Validation.function().require(f, "f", MAP_5);

    Validated<E, A> va = VALIDATED.narrow(fa);
    Validated<E, B> vb = VALIDATED.narrow(fb);
    Validated<E, C> vc = VALIDATED.narrow(fc);
    Validated<E, D> vd = VALIDATED.narrow(fd);
    Validated<E, E1> ve = VALIDATED.narrow(fe);

    // Collect all errors if any exist
    if (va.isInvalid() || vb.isInvalid() || vc.isInvalid() || vd.isInvalid() || ve.isInvalid()) {
      List<E> errors = new ArrayList<>();
      if (va.isInvalid()) errors.add(va.getError());
      if (vb.isInvalid()) errors.add(vb.getError());
      if (vc.isInvalid()) errors.add(vc.getError());
      if (vd.isInvalid()) errors.add(vd.getError());
      if (ve.isInvalid()) errors.add(ve.getError());

      // Combine all errors using the semigroup
      E combinedError = errors.stream().reduce(semigroup::combine).orElseThrow();
      return VALIDATED.invalid(combinedError);
    }

    // All valid - apply the function
    R result = f.apply(va.get(), vb.get(), vc.get(), vd.get(), ve.get());
    Objects.requireNonNull(result, "f must not return null");
    return VALIDATED.valid(result);
  }

  /**
   * Recovers from an {@code Invalid} by substituting the pre-computed {@code fallback}; a {@code
   * Valid} is returned unchanged. Rejects a null {@code fallback} eagerly, regardless of whether
   * {@code ma} is {@code Valid} or {@code Invalid}.
   *
   * @param <A> the {@code Valid} value type.
   * @param ma the value that might be {@code Invalid}. Must not be null.
   * @param fallback the non-null {@code Validated} to use when {@code ma} is {@code Invalid}.
   * @return {@code ma} if {@code Valid}, otherwise {@code fallback}. Never null.
   * @throws NullPointerException if {@code ma} or {@code fallback} is null.
   */
  @Override
  public <A> Kind<ValidatedKind.Witness<E>, A> recoverWith(
      Kind<ValidatedKind.Witness<E>, A> ma, Kind<ValidatedKind.Witness<E>, A> fallback) {

    Validation.kind().requireNonNull(ma, RECOVER_WITH, "source");
    Validation.kind().requireNonNull(fallback, RECOVER_WITH, "fallback");

    return handleErrorWith(ma, _ -> fallback);
  }

  // recover is intentionally NOT overridden. Unlike the other MonadError instances, Validated.of
  // rejects null (a Valid cannot hold null), so an override could not honour the MonadError.recover
  // contract's @Nullable value. The inherited default is correct for non-null values; a null source
  // still fails fast through handleErrorWith. See the MonadError docs for the rationale.
}
