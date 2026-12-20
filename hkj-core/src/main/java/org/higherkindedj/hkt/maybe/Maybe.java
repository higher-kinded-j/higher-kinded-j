// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.maybe;

import static org.higherkindedj.hkt.util.validation.Operation.FOLD;
import static org.higherkindedj.hkt.util.validation.Operation.FROM_EITHER;
import static org.higherkindedj.hkt.util.validation.Operation.JUST;
import static org.higherkindedj.hkt.util.validation.Operation.TO_EITHER;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * A container object which may or may not contain a non-null value. If a value is present, {@link
 * #isJust()} returns {@code true} and {@link #isNothing()} returns {@code false}. If no value is
 * present, {@link #isNothing()} returns {@code true} and {@link #isJust()} returns {@code false}.
 * This state is referred to as {@code Nothing}.
 *
 * <p>This type is conceptually similar to {@link java.util.Optional}, but it is implemented
 * independently and is a {@code sealed interface} with specific implementing classes {@link Just}
 * and {@link Nothing}. Crucially, {@code Maybe} does not permit {@code null} values to be held
 * within a {@link Just} instance; the {@code Nothing} state should be used to represent the absence
 * of a value.
 *
 * <p>As part of the Higher-Kinded-J HKT simulation, {@code Maybe} itself extends {@link MaybeKind},
 * so every {@code Maybe} is already a {@code Kind<MaybeKind.Witness, T>} and can participate in the
 * HKT framework without requiring wrapper types. This means that widen/narrow operations via {@link
 * MaybeKindHelper} have zero runtime overhead (the widen is a cast-free upcast rather than object
 * allocation). Because the relationship is declared on the sealed interface, any future
 * implementation that forgot to be a {@code MaybeKind} would be a compile error rather than a
 * latent failure.
 *
 * @param <T> the type of the value held by this {@code Maybe} instance. This type parameter itself
 *     can be nullable if {@code T} represents a type that can be null, but a {@link Just} instance
 *     will always wrap a non-null value.
 */
public sealed interface Maybe<T> extends MaybeKind<T> permits Just, Nothing {

  Class<Maybe> MAYBE_CLASS = Maybe.class;

  /**
   * Returns a {@code Maybe} describing the given non-null value.
   *
   * @param value the value to describe, which must be non-null.
   * @param <T> the type of the value.
   * @return a {@code Maybe} instance with the specified non-null value present. Will not be {@code
   *     null}.
   * @throws NullPointerException if {@code value} is {@code null}.
   */
  static <T> Maybe<T> just(T value) {
    Validation.coreType().requireValue(value, MAYBE_CLASS, JUST);
    return new Just<>(value);
  }

  /**
   * Returns an empty {@code Maybe} instance, representing the absence of a value (Nothing).
   *
   * @param <T> The type of the non-existent value. This is a phantom type parameter.
   * @return an empty {@code Maybe} instance. Will not be {@code null}.
   */
  static <T> Maybe<T> nothing() {
    return Nothing.instance();
  }

  /**
   * Returns a {@code Maybe} describing the given value if it is non-null, otherwise returns an
   * empty {@code Maybe} (Nothing).
   *
   * @param value the possibly-null value to describe.
   * @param <T> the type of the value.
   * @return a {@code Maybe} with the value present if the specified {@code value} is non-null,
   *     otherwise an empty {@code Maybe} (Nothing). Will not be {@code null}.
   */
  static <T> Maybe<T> fromNullable(@Nullable T value) {
    return value == null ? nothing() : just(value);
  }

  /**
   * Converts a {@link java.util.Optional} to a {@code Maybe}.
   *
   * <p>If the {@code Optional} is present, returns a {@code Maybe} with the value. If the {@code
   * Optional} is empty, returns {@code Nothing}.
   *
   * @param optional the {@code Optional} to convert, which must be non-null.
   * @param <T> the type of the value.
   * @return a {@code Maybe} with the value present if the {@code Optional} is present, otherwise
   *     {@code Nothing}. Will not be {@code null}.
   * @throws NullPointerException if {@code optional} is {@code null}.
   */
  static <T> Maybe<T> fromOptional(Optional<T> optional) {
    return optional.isPresent() ? just(optional.get()) : nothing();
  }

  /**
   * Converts an {@link Either} to a {@code Maybe}, keeping the {@link Either.Right Right} value and
   * discarding the {@link Either.Left Left} value.
   *
   * <p>If the {@code Either} is {@link Either.Right Right}, returns a {@link Just} containing its
   * value. If it is {@link Either.Left Left}, returns {@link Nothing}.
   *
   * @param either the {@code Either} to convert, which must be non-null.
   * @param <T> the type of the right value.
   * @return a {@code Maybe} containing the right value if present, otherwise {@code Nothing}.
   * @throws NullPointerException if {@code either} is {@code null}.
   */
  static <T> Maybe<T> fromEither(Either<?, ? extends T> either) {
    Validation.function().require(either, "either", FROM_EITHER);

    return either.isRight() ? just(either.getRight()) : nothing();
  }

  /**
   * Returns {@code true} if a value is present in this {@code Maybe}, {@code false} otherwise. If
   * this method returns {@code true}, {@link #isNothing()} will return {@code false}.
   *
   * @return {@code true} if a value is present, otherwise {@code false}.
   */
  boolean isJust();

  /**
   * Returns {@code true} if no value is present in this {@code Maybe} (i.e., it is Nothing), {@code
   * false} otherwise. If this method returns {@code true}, {@link #isJust()} will return {@code
   * false}.
   *
   * @return {@code true} if no value is present, otherwise {@code false}.
   */
  boolean isNothing();

  /**
   * If a value is present (i.e., this is a {@link Just}), returns the value. The returned value is
   * guaranteed to be non-null.
   *
   * @return the non-null value held by this {@code Maybe}.
   * @throws NoSuchElementException if there is no value present (i.e., this is {@link Nothing}).
   */
  T get() throws NoSuchElementException;

  /**
   * Returns the value if present (i.e., this is a {@link Just}), otherwise returns {@code other}.
   *
   * <p>A {@code null} is not a fallback: {@code orElse(null)} throws. To leave the {@code Maybe}
   * for code that takes {@code null}, use {@link #fold(Supplier, Function)}, as in {@code
   * maybe.<@Nullable String>fold(() -> null, value -> value)}.
   *
   * @param other the non-null value to be returned if there is no value present. Checked even when
   *     this is a {@link Just}, so a null fails in both cases.
   * @return the value, if present, otherwise {@code other}. Never null.
   * @throws NullPointerException if {@code other} is null.
   */
  T orElse(T other);

  /**
   * Returns the value if present (i.e., this is a {@link Just}), otherwise invokes {@code
   * otherSupplier} and returns the result of that invocation. The supplier must not be {@code null}
   * and must produce a non-null value.
   *
   * @param otherSupplier a {@link Supplier} whose result is returned if no value is present. Must
   *     not be {@code null}, and must not return {@code null}.
   * @return the value if present, otherwise the non-null result of {@code otherSupplier.get()}.
   * @throws NullPointerException if no value is present and {@code otherSupplier} is {@code null},
   *     or returns {@code null}.
   */
  T orElseGet(Supplier<? extends T> otherSupplier);

  /**
   * Turns either case into one result: {@code nothingSupplier} gives it for {@link Nothing}, and
   * {@code justMapper} gives it from a {@link Just}'s value. Only one of the two runs.
   *
   * <p>The empty case comes first, as the failure case does in {@link Either#fold(Function,
   * Function)}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Maybe.just(42).fold(() -> "none", n -> "got " + n);              // "got 42"
   * Maybe.<Integer>nothing().fold(() -> "none", n -> "got " + n);    // "none"
   * }</pre>
   *
   * @param nothingSupplier The non-null supplier of the result if this is {@link Nothing}.
   * @param justMapper The non-null function from a {@link Just}'s value to the result.
   * @param <B> The type of the result. It may be {@code @Nullable}: name it as a type argument, as
   *     in {@code <@Nullable String>fold}.
   * @return The result of whichever of the two ran.
   * @throws NullPointerException if {@code nothingSupplier} or {@code justMapper} is null.
   */
  default <B extends @Nullable Object> B fold(
      Supplier<? extends B> nothingSupplier, Function<? super T, ? extends B> justMapper) {
    Validation.function().require(nothingSupplier, "nothingSupplier", FOLD);
    Validation.function().require(justMapper, "justMapper", FOLD);
    return switch (this) {
      case Just<T>(var value) -> justMapper.apply(value);
      case Nothing<T> _ -> nothingSupplier.get();
    };
  }

  /**
   * If a value is present (i.e., this is a {@link Just}), returns a {@code Maybe} describing the
   * result of applying the given mapping function to the value. Otherwise, returns an empty {@code
   * Maybe} (Nothing).
   *
   * <p>If the mapping function produces a {@code null} result, this method returns {@code Nothing},
   * effectively behaving like {@code Maybe.fromNullable(mapper.apply(value))}.
   *
   * @param <U> The type of the result of the mapping function.
   * @param mapper the mapping function to apply to a value, if present. Must not be {@code null}.
   *     The function takes the non-null value of type {@code T} and can return a {@code @Nullable
   *     U}.
   * @return a {@code Maybe} describing the result of applying a mapping function to the value of
   *     this {@code Maybe}, if a value is present; otherwise, an empty {@code Maybe} (Nothing). The
   *     returned {@code Maybe} itself will not be {@code null}.
   */
  <U> Maybe<U> map(Function<? super T, ? extends @Nullable U> mapper);

  /**
   * If a value is present (i.e., this is a {@link Just}), returns the result of applying the given
   * {@code Maybe}-bearing mapping function to the value. Otherwise, returns an empty {@code Maybe}
   * (Nothing).
   *
   * <p>This method is similar to {@link #map(Function)}, but the mapping function is one whose
   * result is already a {@code Maybe}. If invoked, {@code flatMap} does not wrap this result in an
   * additional {@code Maybe}. The mapper function must not be {@code null} and must not return a
   * {@code null} {@code Maybe}.
   *
   * @param <U> The type parameter of the {@code Maybe} returned by the mapping function.
   * @param mapper the mapping function to apply to a value, if present. Must not be {@code null}.
   *     The function takes the non-null value of type {@code T} and must return a {@code Maybe<?
   *     extends U>}.
   * @return the result of applying a {@code Maybe}-bearing mapping function to the value of this
   *     {@code Maybe}, if a value is present; otherwise, an empty {@code Maybe} (Nothing). The
   *     returned {@code Maybe} itself will not be {@code null}.
   * @throws NullPointerException if {@code mapper} is {@code null}, or if a value is present and
   *     {@code mapper} returns a {@code null} {@code Maybe} instance.
   */
  <U> Maybe<U> flatMap(Function<? super T, ? extends Maybe<? extends U>> mapper);

  /**
   * Converts this {@code Maybe} to an {@code Either}, using the provided value for the {@link
   * Either.Left Left} case if this is {@link Nothing}.
   *
   * <p>This method bridges between the {@code Maybe} and {@code Either} types, which both represent
   * computations that may not produce a value. The key difference is that {@code Either} can carry
   * information about why no value was produced (in its {@code Left} case), while {@code Nothing}
   * carries no such information.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Maybe<Integer> justValue = Maybe.just(42);
   * Either<String, Integer> right = justValue.toEither("No value");
   * // right = Right(42)
   *
   * Maybe<Integer> nothing = Maybe.nothing();
   * Either<String, Integer> left = nothing.toEither("No value");
   * // left = Left("No value")
   * }</pre>
   *
   * @param <L> The type of the {@link Either.Left Left} value.
   * @param leftValue The non-null value to use for the {@link Either.Left Left} case if this is
   *     {@link Nothing}. It is checked even when this is {@link Just}.
   * @return An {@code Either} that is {@link Either.Right Right} containing this {@code Maybe}'s
   *     value if this is {@link Just}, or {@link Either.Left Left} containing {@code leftValue} if
   *     this is {@link Nothing}. The returned {@code Either} will not be {@code null}.
   * @throws NullPointerException if {@code leftValue} is null.
   */
  default <L> Either<L, T> toEither(L leftValue) {
    Validation.coreType().requireError(leftValue, MAYBE_CLASS, TO_EITHER);
    return switch (this) {
      case Just<T>(var value) -> Either.right(value);
      case Nothing<T> _ -> Either.left(leftValue);
    };
  }

  /**
   * Converts this {@code Maybe} to an {@code Either}, using the provided supplier to generate the
   * {@link Either.Left Left} value if this is {@link Nothing}.
   *
   * <p>This variant is useful when computing the left value is expensive and should only be
   * performed when necessary (i.e., when this is {@link Nothing}).
   *
   * <p>Example:
   *
   * <pre>{@code
   * Maybe<Integer> justValue = Maybe.just(42);
   * Either<String, Integer> right = justValue.toEither(() -> "No value found");
   * // right = Right(42), supplier never called
   *
   * Maybe<Integer> nothing = Maybe.nothing();
   * Either<String, Integer> left = nothing.toEither(() -> "No value found");
   * // left = Left("No value found")
   * }</pre>
   *
   * @param <L> The type of the {@link Either.Left Left} value.
   * @param leftSupplier The non-null supplier to generate the {@link Either.Left Left} value if
   *     this is {@link Nothing}. It is checked even when this is {@link Just}, and must not return
   *     null.
   * @return An {@code Either} that is {@link Either.Right Right} containing this {@code Maybe}'s
   *     value if this is {@link Just}, or {@link Either.Left Left} containing the supplied value if
   *     this is {@link Nothing}. The returned {@code Either} will not be {@code null}.
   * @throws NullPointerException if {@code leftSupplier} is null, or returns null when this is
   *     {@link Nothing}.
   */
  default <L> Either<L, T> toEither(Supplier<? extends L> leftSupplier) {
    Validation.function().require(leftSupplier, "leftSupplier", TO_EITHER);
    return switch (this) {
      case Just<T>(var value) -> Either.right(value);
      case Nothing<T> _ ->
          Either.left(
              Objects.requireNonNull(leftSupplier.get(), "leftSupplier must not return null"));
    };
  }

  /**
   * Converts this {@code Maybe} to an {@link Optional}, the inverse of {@link
   * #fromOptional(Optional)}.
   *
   * <p>This is the general bridge to APIs that speak {@code Optional}. The conversion is total in
   * both directions: a {@link Just} can never hold {@code null}, so nothing is lost on the way
   * over, and {@code Maybe.fromOptional(maybe.toOptional())} gives back an equal {@code Maybe}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Maybe.just(42).toOptional();           // Optional[42]
   * Maybe.<Integer>nothing().toOptional(); // Optional.empty
   * }</pre>
   *
   * @return An {@code Optional} containing this {@code Maybe}'s value if this is {@link Just}, or
   *     {@link Optional#empty()} if this is {@link Nothing}. Never {@code null}.
   */
  default Optional<T> toOptional() {
    return switch (this) {
      case Just<T>(var value) -> Optional.of(value);
      case Nothing<T> _ -> Optional.empty();
    };
  }

  /**
   * Renders this {@code Maybe} as a {@link Stream} of zero or one element, with the same contract
   * as {@link Optional#stream()}.
   *
   * <p>This is the bridge into {@code java.util.stream} pipelines, where a stream of {@code Maybe}s
   * flattens to its present values:
   *
   * <pre>{@code
   * List<Order> found = ids.stream()
   *     .map(repository::findOrder)   // Stream<Maybe<Order>>
   *     .flatMap(Maybe::stream)
   *     .toList();
   * }</pre>
   *
   * <p>{@code Maybe} carries this method deliberately alone among the optional-shaped types: an
   * empty stream renders absence faithfully, while the same conversion on an error-carrying type
   * such as {@code Either} or {@code Try} would silently discard the error it holds. Those types
   * fold both cases instead ({@code Either.fold}, {@code Try.fold}), and where a discarding
   * conversion exists it is named for what it drops, the way {@code EitherPath.toOptionalPath()}
   * is.
   *
   * @return A one-element {@code Stream} of the value if this is {@link Just}, or an empty {@code
   *     Stream} if this is {@link Nothing}. Never {@code null}.
   */
  default Stream<T> stream() {
    return switch (this) {
      case Just<T>(var value) -> Stream.of(value);
      case Nothing<T> _ -> Stream.empty();
    };
  }
}
