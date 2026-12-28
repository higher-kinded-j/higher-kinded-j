// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.validated;

import static java.util.Objects.requireNonNull;
import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.util.validation.Validation;
import org.higherkindedj.optics.validated.ValidatedParse;
import org.jspecify.annotations.Nullable;

/**
 * Represents a value that is either Valid (correct) or Invalid (erroneous). This is a sealed
 * interface with two implementations: {@link Valid} and {@link Invalid}.
 *
 * <p>By convention, {@link Invalid} holds an error value of type {@code E}, and {@link Valid} holds
 * a success value of type {@code A}. Operations like {@link #map(Function)} and {@link
 * #flatMap(Function)} are right-biased, operating on the {@link Valid} value and passing {@link
 * Invalid} values through unchanged.
 *
 * <p>As part of the HKT simulation, {@code Validated} extends both {@link ValidatedKind} and {@link
 * ValidatedKind2}, so every {@code Validated} is already a {@code Kind<ValidatedKind.Witness<E>,
 * A>} and a {@code Kind2<ValidatedKind2.Witness, E, A>}. Widening via {@link ValidatedKindHelper}
 * is a cast-free upcast, and any future implementation that forgot the relationship would be a
 * compile error.
 *
 * @param <E> The type of the error in case of an Invalid value.
 * @param <A> The type of the value in case of a Valid value.
 */
public sealed interface Validated<E, A> extends ValidatedKind<E, A>, ValidatedKind2<E, A>
    permits Valid, Invalid {

  Class<Validated> VALIDATED_CLASS = Validated.class;

  /**
   * Checks if this is a {@code Valid} instance.
   *
   * @return true if this is {@code Valid}, false otherwise.
   */
  boolean isValid();

  /**
   * Checks if this is an {@code Invalid} instance.
   *
   * @return true if this is {@code Invalid}, false otherwise.
   */
  boolean isInvalid();

  /**
   * Gets the value if this is a {@code Valid} instance.
   *
   * @return The encapsulated value.
   * @throws NoSuchElementException if this is an {@code Invalid} instance.
   */
  A get() throws NoSuchElementException;

  /**
   * Gets the error if this is an {@code Invalid} instance.
   *
   * @return The encapsulated error.
   * @throws NoSuchElementException if this is a {@code Valid} instance.
   */
  E getError() throws NoSuchElementException;

  /**
   * Returns the value if {@code Valid}, otherwise returns {@code other}.
   *
   * @param other The value to return if this is {@code Invalid}.
   * @return The value if {@code Valid}, or {@code other}.
   */
  A orElse(A other);

  /**
   * Returns the value if {@code Valid}, otherwise returns the result of {@code
   * otherSupplier.get()}.
   *
   * @param otherSupplier Supplier for the value to return if this is {@code Invalid}. Must not be
   *     null and must produce a non-null value.
   * @return The value if {@code Valid}, or the result of the supplier.
   */
  A orElseGet(Supplier<? extends A> otherSupplier);

  /**
   * Returns the value if {@code Valid}, otherwise throws the exception supplied by {@code
   * exceptionSupplier}.
   *
   * @param exceptionSupplier Supplier for the exception to throw. Must not be null.
   * @param <X> Type of the exception.
   * @return The value if {@code Valid}.
   * @throws X if this is {@code Invalid}.
   */
  <X extends Throwable> A orElseThrow(Supplier<? extends X> exceptionSupplier) throws X;

  /**
   * Performs the given action with the value if it is {@code Valid}.
   *
   * @param consumer The action to perform. Must not be null.
   */
  void ifValid(Consumer<? super A> consumer);

  /**
   * Performs the given action with the error if it is {@code Invalid}.
   *
   * @param consumer The action to perform. Must not be null.
   */
  void ifInvalid(Consumer<? super E> consumer);

  /**
   * Maps the value {@code A} to {@code B} if this is {@code Valid}, otherwise returns the {@code
   * Invalid} instance.
   *
   * @param fn The mapping function. Must not be null, and must not return null when this is {@link
   *     Valid}.
   * @param <B> The new value type.
   * @return A {@code Validated<E, B>} instance.
   * @throws NullPointerException if {@code fn} is null, or returns null when this is {@link Valid}.
   */
  <B> Validated<E, B> map(Function<? super A, ? extends B> fn);

  /**
   * Transforms both the error and value of this {@code Validated} using the provided mapping
   * functions, producing a new {@code Validated} with potentially different types for both
   * parameters.
   *
   * <p>This is the fundamental bifunctor operation for {@code Validated}, allowing simultaneous
   * transformation of both the error channel (invalid) and success channel (valid). Exactly one of
   * the two functions will be applied, depending on whether this is {@link Invalid} or {@link
   * Valid}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Validated<String, Integer> success = Validated.valid(42);
   * Validated<Exception, String> result1 = success.bimap(
   *     Exception::new,           // Transform error - not applied
   *     n -> "Value: " + n        // Transform value - applied
   * );
   * // result1 = Valid("Value: 42")
   *
   * Validated<String, Integer> failure = Validated.invalid("not found");
   * Validated<Exception, String> result2 = failure.bimap(
   *     Exception::new,           // Transform error - applied
   *     n -> "Value: " + n        // Transform value - not applied
   * );
   * // result2 = Invalid(new Exception("not found"))
   * }</pre>
   *
   * @param errorMapper The non-null function to apply to the error if this is {@link Invalid}.
   * @param valueMapper The non-null function to apply to the value if this is {@link Valid}.
   * @param <E2> The type of the error in the resulting {@code Validated}.
   * @param <B> The type of the value in the resulting {@code Validated}.
   * @return A new {@code Validated<E2, B>} with one value transformed according to the appropriate
   *     mapper. The returned {@code Validated} will be non-null.
   * @throws NullPointerException if either {@code errorMapper} or {@code valueMapper} is null.
   */
  default <E2, B> Validated<E2, B> bimap(
      Function<? super E, ? extends E2> errorMapper, Function<? super A, ? extends B> valueMapper) {
    Validation.function().require(errorMapper, "errorMapper", BIMAP);
    Validation.function().require(valueMapper, "valueMapper", BIMAP);

    return switch (this) {
      case Invalid<E, A>(var error) -> Validated.invalid(errorMapper.apply(error));
      case Valid<E, A>(var value) -> Validated.valid(valueMapper.apply(value));
    };
  }

  /**
   * Transforms only the error of this {@code Validated}, leaving the value unchanged if present.
   *
   * <p>This operation allows you to transform the error channel whilst preserving the success
   * channel. It is useful for converting error types, enriching error messages, or mapping between
   * different error representations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Validated<String, Integer> failure = Validated.invalid("invalid input");
   * Validated<Exception, Integer> result1 = failure.mapError(Exception::new);
   * // result1 = Invalid(new Exception("invalid input"))
   *
   * Validated<String, Integer> success = Validated.valid(42);
   * Validated<Exception, Integer> result2 = success.mapError(Exception::new);
   * // result2 = Valid(42) - value unchanged
   * }</pre>
   *
   * <p><b>Note:</b> This is equivalent to calling {@code bimap(errorMapper, Function.identity())}.
   *
   * @param errorMapper The non-null function to apply to the error if this is {@link Invalid}.
   * @param <E2> The type of the error in the resulting {@code Validated}.
   * @return A new {@code Validated<E2, A>} with the error transformed if this was {@link Invalid},
   *     or the original value unchanged. The returned {@code Validated} will be non-null.
   * @throws NullPointerException if {@code errorMapper} is null.
   */
  @SuppressWarnings("unchecked")
  default <E2> Validated<E2, A> mapError(Function<? super E, ? extends E2> errorMapper) {
    Validation.function().require(errorMapper, "errorMapper", MAP_ERROR);

    return switch (this) {
      case Invalid<E, A>(var error) -> Validated.invalid(errorMapper.apply(error));
      case Valid<E, A> v -> (Validated<E2, A>) v; // Valid remains unchanged, cast is safe
    };
  }

  /**
   * Applies the function {@code fn} if this is {@code Valid}, otherwise returns the {@code Invalid}
   * instance. This is the monadic bind operation.
   *
   * @param fn The function to apply, which returns a {@code Validated<E, B>}. Must not be null and
   *     must not return a null Validated.
   * @param <B> The new value type of the resulting {@code Validated}.
   * @return A {@code Validated<E, B>} instance.
   */
  <B> Validated<E, B> flatMap(Function<? super A, ? extends Validated<E, ? extends B>> fn);

  /**
   * Applies a function contained within a {@code Validated} to this {@code Validated}'s value.
   *
   * <p>If this instance is {@code Valid} and {@code fnValidated} is {@code Valid}, the result is
   * {@code Valid(f.apply(a))}.
   *
   * <p>If either this instance or {@code fnValidated} is {@code Invalid}, an {@code Invalid} is
   * returned. If both are {@code Invalid}, the errors are combined using the provided {@link
   * Semigroup}.
   *
   * @param fnValidated A {@code Validated} containing a function from {@code A} to {@code B}. Must
   *     not be null.
   * @param semigroup A {@link Semigroup} to combine errors if both this and {@code fnValidated} are
   *     {@code Invalid}.
   * @param <B> The new value type.
   * @return A {@code Validated<E, B>} instance.
   */
  <B> Validated<E, B> ap(
      Validated<E, Function<? super A, ? extends B>> fnValidated, Semigroup<E> semigroup);

  /**
   * Applies one of two functions depending on whether this instance is {@link Invalid} or {@link
   * Valid}, using modern switch expression pattern matching.
   *
   * @param invalidMapper The non-null function to apply if this is an {@link Invalid}.
   * @param validMapper The non-null function to apply if this is a {@link Valid}.
   * @param <T> The target type to which both paths will be mapped. It may be {@code @Nullable}:
   *     name it as a type argument, as in {@code <@Nullable String>fold}.
   * @return The result of applying the appropriate mapping function.
   * @throws NullPointerException if either {@code invalidMapper} or {@code validMapper} is null.
   */
  default <T extends @Nullable Object> T fold(
      Function<? super E, ? extends T> invalidMapper,
      Function<? super A, ? extends T> validMapper) {
    Validation.function().require(invalidMapper, "invalidMapper", FOLD);
    Validation.function().require(validMapper, "validMapper", FOLD);

    return switch (this) {
      case Invalid<E, A>(var error) -> invalidMapper.apply(error);
      case Valid<E, A>(var value) -> validMapper.apply(value);
    };
  }

  /**
   * Converts this {@code Validated} to an {@link Either}.
   *
   * <p>A {@link Valid} instance becomes an {@link Either.Right}, and an {@link Invalid} instance
   * becomes an {@link Either.Left}.
   *
   * @return An {@code Either<E, A>} representing the state of this {@code Validated}.
   */
  default Either<E, A> toEither() {
    return fold(Either::left, Either::right);
  }

  /**
   * Converts this {@code Validated} to an {@link Optional}, keeping a {@link Valid}'s value and
   * dropping an {@link Invalid}'s error.
   *
   * <p>An {@link Invalid} gives {@link Optional#empty()}, so its error is lost; {@link
   * #fold(Function, Function)} keeps it. A {@link Valid} never holds {@code null}, so its value is
   * never lost.
   *
   * @return An {@code Optional} holding the {@link Valid} value, or {@link Optional#empty()} if
   *     this is an {@link Invalid}. Never {@code null}.
   */
  default Optional<A> toOptional() {
    return fold(_ -> Optional.empty(), Optional::of);
  }

  /**
   * Validates a condition, returning Valid(Unit) if true, Invalid(error) if false.
   *
   * <p>This is useful for validation logic that doesn't produce a value, only checks a condition.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * Validated<String, Unit> ageCheck =
   *     Validated.validateThat(age >= 18, "Must be 18 or older");
   *
   * Validated<String, Unit> nameCheck =
   *     Validated.validateThat(!name.isEmpty(), "Name required");
   *
   * // Combine both checks
   * ValidatedApplicative<String> app = ValidatedApplicative.instance(Semigroups.string(", "));
   * Kind<ValidatedKind.Witness<String>, Unit> allValid =
   *     app.map2(
   *         VALIDATED.widen(ageCheck),
   *         VALIDATED.widen(nameCheck),
   *         (u1, u2) -> Unit.INSTANCE
   *     );
   * }</pre>
   *
   * @param condition The condition to check
   * @param error The error to return if condition is false, must not be null
   * @param <E> The error type
   * @return Valid(Unit.INSTANCE) if condition is true, Invalid(error) otherwise
   * @throws NullPointerException if error is null
   */
  static <E> Validated<E, Unit> validateThat(boolean condition, E error) {
    requireNonNull(error, "error cannot be null");
    return condition ? Validated.valid(Unit.INSTANCE) : Validated.invalid(error);
  }

  /**
   * Validates a condition with a lazy error supplier. Only evaluates the error if the condition
   * fails.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * Validated<String, Unit> check = Validated.validateThat(
   *     expensiveCondition(),
   *     () -> expensiveErrorMessage()
   * );
   * }</pre>
   *
   * @param condition The condition to check
   * @param errorSupplier Supplies the error if needed, must not be null
   * @param <E> The error type
   * @return Valid(Unit.INSTANCE) if true, Invalid(errorSupplier.get()) if false
   * @throws NullPointerException if errorSupplier is null
   */
  static <E> Validated<E, Unit> validateThat(boolean condition, Supplier<E> errorSupplier) {

    requireNonNull(errorSupplier, "errorSupplier cannot be null");
    return condition ? Validated.valid(Unit.INSTANCE) : Validated.invalid(errorSupplier.get());
  }

  /**
   * Discards the value of a Valid, replacing it with Unit. If Invalid, returns the same Invalid.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * Validated<Error, User> userValidation = validateUser(data);
   * Validated<Error, Unit> justCheckValidity = userValidation.asUnit();
   * }</pre>
   *
   * @return A {@code Validated<E, Unit>} with the same validity but Unit as value
   */
  default Validated<E, Unit> asUnit() {
    return map(a -> Unit.INSTANCE);
  }

  /**
   * Creates a {@code Valid} instance containing the given value.
   *
   * @param value The value, must not be null.
   * @param <E> The error type (unused for Valid).
   * @param <A> The value type.
   * @return A {@code Valid<E, A>} instance.
   * @throws NullPointerException if value is null.
   */
  static <E, A> Validated<E, A> valid(A value) {
    Validation.coreType().requireValue(value, VALIDATED_CLASS, CONSTRUCTION);
    return new Valid<>(value);
  }

  /**
   * Creates an {@code Invalid} instance containing the given error.
   *
   * @param error The error, must not be null.
   * @param <E> The error type.
   * @param <A> The value type (unused for Invalid).
   * @return An {@code Invalid<E, A>} instance.
   * @throws NullPointerException if error is null.
   */
  static <E, A> Validated<E, A> invalid(E error) {
    Validation.coreType().requireError(error, VALIDATED_CLASS, INVALID);
    return new Invalid<>(error);
  }

  /**
   * Creates a {@code Valid} whose error channel is a {@link NonEmptyList}. A convenience for the
   * accumulating-validation idiom where the error type is {@code NonEmptyList<E>}; symmetric with
   * {@link #invalidNel(Object)} and useful for type inference.
   *
   * @param value the success value; must not be null
   * @param <E> the (singleton) error element type
   * @param <A> the value type
   * @return a {@code Validated<NonEmptyList<E>, A>} holding {@code value}
   * @throws NullPointerException if {@code value} is null
   */
  static <E, A> Validated<NonEmptyList<E>, A> validNel(A value) {
    return valid(value);
  }

  /**
   * Creates an {@code Invalid} whose error channel is a single-element {@link NonEmptyList}. This
   * is the "a leaf wraps a single error in a singleton" idiom for accumulating validation: the
   * result is non-empty by construction and composes with other {@code NonEmptyList} errors via
   * {@link NonEmptyList#semigroup()}.
   *
   * @param error the sole error; must not be null
   * @param <E> the error element type
   * @param <A> the value type (unused for Invalid)
   * @return a {@code Validated<NonEmptyList<E>, A>} holding {@code NonEmptyList.single(error)}
   * @throws NullPointerException if {@code error} is null
   */
  static <E, A> Validated<NonEmptyList<E>, A> invalidNel(E error) {
    return invalid(NonEmptyList.single(error));
  }

  /**
   * Opens an open-arity accumulating assembly: build a value from N independently validated fields,
   * collecting <b>all</b> errors in field-declaration order. Generic in the error payload {@code
   * X}, carried as {@code NonEmptyList<X>}; no {@code Semigroup} argument is needed.
   *
   * <pre>{@code
   * Validated<NonEmptyList<ConfigError>, Settings> settings =
   *     Validated.accumulate()
   *         .and(parseHost(raw.host()))
   *         .and(parsePort(raw.port()))
   *         .apply(Settings::new);
   * }</pre>
   *
   * <p>Inference note: the first {@code and(...)} fixes the error payload {@code X}, so an inline
   * factory literal there needs a type witness (for example {@code Validated.<String,
   * Integer>invalidNel(...)}); values with declared types need none.
   *
   * @return the stateless entry stage
   * @see #fields()
   */
  static ValidatedAccum0 accumulate() {
    return ValidatedAccum0.instance();
  }

  /**
   * Opens a labelled open-arity accumulating assembly over {@code NonEmptyList<}{@link
   * org.higherkindedj.hkt.validated.FieldError}{@code >}: every bad field is reported at once, each
   * error carrying its path, in field-declaration order.
   *
   * <pre>{@code
   * Validated<NonEmptyList<FieldError>, User> user =
   *     Validated.fields()
   *         .field("name", Name.parse(dto.name()))
   *         .field("email", Email.parse(dto.email()))
   *         .field("age", Age.parse(dto.age()))
   *         .apply(User::new);
   * }</pre>
   *
   * <p>Nesting composes: {@code .field("address", Address.parseFields(dto.address()))} prefixes
   * {@code "address."} onto the inner errors' paths.
   *
   * <p>Where the record's constructor may refuse the fields, end with {@code construct(User::new,
   * "not a valid User")} instead of {@code apply}: once every field is valid, a {@code
   * RuntimeException} the constructor throws becomes an unlabelled {@code FieldError} carrying its
   * message, so an enclosing {@code field(label, ...)} locates it rather than the exception
   * escaping.
   *
   * <p>Inference note: an inline factory literal needs a type witness, because a chained stage
   * receives no target typing (for example {@code Validated.<FieldError, String>invalidNel(...)});
   * values with declared types, such as the results of leaf validators, need none.
   *
   * @return the stateless entry stage
   * @see #accumulate()
   */
  static ValidatedFields0 fields() {
    return ValidatedFields0.instance();
  }

  /**
   * Prepends a name to every error path, so {@code zip} becomes {@code address.zip} under {@code
   * address}. A valid child keeps its value.
   *
   * @param segment the name to prepend
   * @param child the validation to locate
   * @param <A> the checked value type
   * @return the child with its errors located under the name
   * @throws NullPointerException if either argument is null
   */
  static <A> Validated<NonEmptyList<FieldError>, A> under(
      String segment, Validated<NonEmptyList<FieldError>, A> child) {
    requireNonNull(segment, "segment must not be null");
    requireNonNull(child, "child must not be null");
    return child.mapError(errors -> errors.map(error -> error.at(segment)));
  }

  /**
   * Prepends a zero-based position to every error path, so {@code key} at index 2 becomes {@code
   * 2.key}.
   *
   * @param index the position to prepend
   * @param child the validation to locate
   * @param <A> the checked value type
   * @return the child with its errors located under the position
   * @throws IllegalArgumentException if the index is negative
   * @throws NullPointerException if the child is null
   */
  static <A> Validated<NonEmptyList<FieldError>, A> under(
      int index, Validated<NonEmptyList<FieldError>, A> child) {
    if (index < 0) {
      throw new IllegalArgumentException("index must be non-negative: " + index);
    }
    return under(String.valueOf(index), child);
  }

  /**
   * Checks every list element in order. An error at {@code key} on the third element becomes {@code
   * 2.key}. A null element reports {@code must not be null} at its position without calling the
   * check.
   *
   * @param items the elements to check
   * @param check the validation for each non-null element
   * @param <S> the input element type
   * @param <A> the checked element type
   * @return the checked values in order or all errors in element order
   * @throws NullPointerException if the list or the check is null
   */
  static <S, A> Validated<NonEmptyList<FieldError>, List<A>> traverse(
      List<? extends @Nullable S> items,
      Function<? super S, Validated<NonEmptyList<FieldError>, A>> check) {
    requireNonNull(items, "items must not be null");
    requireNonNull(check, "check must not be null");
    return ValidatedParse.of(check).parseAll(items);
  }
}
