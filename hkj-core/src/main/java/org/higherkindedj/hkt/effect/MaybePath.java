// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Maybe} values.
 *
 * <p>{@code MaybePath} provides a chainable API for composing operations on optional values. It
 * implements {@link Recoverable} with {@link Unit} as the error type, since the only "error" state
 * is the absence of a value.
 *
 * <h2>Creating MaybePath instances</h2>
 *
 * <p>Use the {@link Path} factory class to create instances:
 *
 * <pre>{@code
 * MaybePath<String> path = Path.maybe(someValue);
 * MaybePath<User> userPath = Path.maybe(userRepo.findById(id));
 * MaybePath<String> empty = Path.nothing();
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * String name = Path.maybe(userId)
 *     .via(id -> Path.maybe(userRepo.findById(id)))
 *     .map(User::getName)
 *     .filter(name -> !name.isEmpty())
 *     .getOrElse("Anonymous");
 * }</pre>
 *
 * <h2>Converting to other path types</h2>
 *
 * <pre>{@code
 * EitherPath<Error, User> result = Path.maybe(userId)
 *     .via(id -> Path.maybe(userRepo.findById(id)))
 *     .toEitherPath(Error.notFound("User not found"));
 * }</pre>
 *
 * @param <A> the type of the contained value
 */
public final class MaybePath<A> implements Recoverable<MaybePath<?>, Unit, A> {

  private final Maybe<A> value;

  /**
   * Creates a new MaybePath wrapping the given Maybe.
   *
   * @param value the Maybe to wrap; must not be null
   */
  MaybePath(Maybe<A> value) {
    this.value = Objects.requireNonNull(value, "value must not be null");
  }

  /**
   * Returns the underlying Maybe value.
   *
   * @return the wrapped Maybe
   */
  public Maybe<A> run() {
    return value;
  }

  /**
   * Returns the contained value if present, otherwise returns the provided default.
   *
   * <p>A {@code null} is not a default: {@code getOrElse(null)} throws. To leave the path for code
   * that takes {@code null}, use {@link #fold(Supplier, Function)}, as in {@code path.<@Nullable
   * String>fold(() -> null, value -> value)}.
   *
   * @param defaultValue the non-null value to return if this path is empty. Checked even when the
   *     path holds a value.
   * @return the contained value or the default. Never null.
   * @throws NullPointerException if {@code defaultValue} is null.
   */
  public A getOrElse(A defaultValue) {
    Objects.requireNonNull(defaultValue, "defaultValue must not be null");
    return value.orElse(defaultValue);
  }

  /**
   * Returns the contained value if present, otherwise invokes the supplier.
   *
   * @param supplier provides the default value; must not be null
   * @return the contained value or the supplier's result
   * @throws NullPointerException if supplier is null, or if it is called and returns null
   */
  public A getOrElseGet(Supplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return value.orElseGet(
        () -> Objects.requireNonNull(supplier.get(), "supplier must not return null"));
  }

  /**
   * Turns either case of this path into one result, as {@link Maybe#fold(Supplier, Function)} does:
   * {@code nothingSupplier} gives it for {@code Nothing}, and {@code justMapper} gives it from a
   * {@code Just}'s value.
   *
   * @param nothingSupplier the supplier of the result if this path is empty; must not be null
   * @param justMapper the function to apply if this path contains a value; must not be null
   * @param <B> the result type, which may be {@code @Nullable}: name it as a type argument, as in
   *     {@code <@Nullable String>fold}.
   * @return the result of whichever of the two ran
   * @throws NullPointerException if either argument is null
   */
  public <B extends @Nullable Object> B fold(
      Supplier<? extends B> nothingSupplier, Function<? super A, ? extends B> justMapper) {
    Objects.requireNonNull(nothingSupplier, "nothingSupplier must not be null");
    Objects.requireNonNull(justMapper, "justMapper must not be null");
    return value.fold(nothingSupplier, justMapper);
  }

  /**
   * Filters the contained value by the predicate.
   *
   * <p>If this path contains a value and the predicate returns true, the value is kept. Otherwise,
   * the result is an empty path.
   *
   * @param predicate the condition to test; must not be null
   * @return this path if the predicate passes, otherwise an empty path
   * @throws NullPointerException if predicate is null
   */
  public MaybePath<A> filter(Predicate<? super A> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    if (value.isJust() && predicate.test(value.get())) {
      return this;
    }
    return new MaybePath<>(Maybe.nothing());
  }

  /**
   * Converts this MaybePath to an EitherPath.
   *
   * <p>If this path contains a value, returns an EitherPath with a Right value. If this path is
   * empty, returns an EitherPath with the provided error as the Left value.
   *
   * @param error the error to use if this path is empty; must not be null
   * @param <E> the error type
   * @return an EitherPath representing this path's value or the provided error
   * @throws NullPointerException if error is null
   */
  public <E> EitherPath<E, A> toEitherPath(E error) {
    Objects.requireNonNull(error, "error must not be null");
    return value.isJust()
        ? new EitherPath<>(Either.right(value.get()))
        : new EitherPath<>(Either.left(error));
  }

  /**
   * Converts this MaybePath to an EitherPath, deferring construction of the error.
   *
   * <p>If this path contains a value, returns an EitherPath with a Right value and the supplier is
   * never called. If this path is empty, the supplier is called once and its result becomes the
   * Left value. Prefer this over {@link #toEitherPath(Object)} when building the error is not free
   * - it formats a message, reads a resource bundle, or captures a stack trace.
   *
   * <p>A lambda, a method reference, or a variable whose type is a {@link Supplier} selects this
   * overload; every other argument selects {@link #toEitherPath(Object)}, an error whose own type
   * is a functional interface included. The one shape to watch is an error type that is a
   * functional interface written as a lambda, which reads as a supplier and fails to infer: name
   * the error type to select the eager overload, {@code path.<MyError>toEitherPath(() -> "boom")}.
   * {@link org.higherkindedj.hkt.maybe.Maybe#toEither(Supplier)} selects between its overloads the
   * same way, and like it, neither overload here takes a null error: a bare {@code null} selects
   * this one and is rejected as a null supplier.
   *
   * @param errorSupplier supplies the error if this path is empty; must not be null, and must not
   *     return null
   * @param <E> the error type
   * @return an EitherPath representing this path's value or the supplied error
   * @throws NullPointerException if errorSupplier is null, or returns null when this path is empty
   */
  public <E> EitherPath<E, A> toEitherPath(Supplier<? extends E> errorSupplier) {
    Objects.requireNonNull(errorSupplier, "errorSupplier must not be null");
    return value.isJust()
        ? new EitherPath<>(Either.right(value.get()))
        : new EitherPath<>(Either.left(suppliedError(errorSupplier)));
  }

  /** Holds a supplied error to the non-null contract the eager conversions enforce. */
  private static <E> E suppliedError(Supplier<? extends E> errorSupplier) {
    return Objects.requireNonNull(errorSupplier.get(), "errorSupplier must not return null");
  }

  /**
   * Converts this MaybePath to a TryPath.
   *
   * <p>If this path contains a value, returns a TryPath with a Success. If this path is empty,
   * returns a TryPath with the provided exception as a Failure.
   *
   * @param exceptionSupplier provides the exception if this path is empty; must not be null, and
   *     must not return null
   * @return a TryPath representing this path's value or the provided exception
   * @throws NullPointerException if exceptionSupplier is null
   */
  public TryPath<A> toTryPath(Supplier<? extends Throwable> exceptionSupplier) {
    Objects.requireNonNull(exceptionSupplier, "exceptionSupplier must not be null");
    return value.isJust()
        ? new TryPath<>(Try.success(value.get()))
        : new TryPath<>(
            Try.failure(
                Objects.requireNonNull(
                    exceptionSupplier.get(), "exceptionSupplier must not return null")));
  }

  /**
   * Converts this MaybePath to a ValidationPath.
   *
   * <p>If this path contains a value, returns a Valid. If this path is empty, returns an Invalid
   * with the provided error.
   *
   * <p>The error is built before this method runs, whichever way this path went. To build it only
   * when this path is empty, use {@link #toValidationPathGet(Supplier, Semigroup)}.
   *
   * @param errorIfEmpty the error to use if this path is empty; must not be null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @return a ValidationPath representing this path's value or the provided error
   * @throws NullPointerException if either argument is null
   */
  public <E> ValidationPath<E, A> toValidationPath(E errorIfEmpty, Semigroup<E> semigroup) {
    Objects.requireNonNull(errorIfEmpty, "errorIfEmpty must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return value.isJust()
        ? new ValidationPath<>(Validated.valid(value.get()), semigroup)
        : new ValidationPath<>(Validated.invalid(errorIfEmpty), semigroup);
  }

  /**
   * Converts this MaybePath to a ValidationPath, deferring construction of the error.
   *
   * <p>If this path contains a value, returns a Valid and the supplier is never called. If this
   * path is empty, the supplier is called once and its result becomes the Invalid error. Prefer
   * this over {@link #toValidationPath(Object, Semigroup)} when building the error is not free - it
   * formats a message, reads a resource bundle, or captures a stack trace.
   *
   * <p>The semigroup settles the error type, so a supplier that builds one subtype of a sealed
   * error needs no type witness: {@code path.toValidationPathGet(() -> new NotFound(id), errors)}
   * with a {@code Semigroup<DomainError>} gives a {@code ValidationPath<DomainError, A>}. The
   * method has its own name because, beside a semigroup, a lambda would match a supplier overload
   * of {@code toValidationPath} and the eager one alike.
   *
   * @param errorSupplier supplies the error if this path is empty; must not be null, and must not
   *     return null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @return a ValidationPath representing this path's value or the supplied error
   * @throws NullPointerException if errorSupplier or semigroup is null, or errorSupplier returns
   *     null when this path is empty
   */
  public <E> ValidationPath<E, A> toValidationPathGet(
      Supplier<? extends E> errorSupplier, Semigroup<E> semigroup) {
    Objects.requireNonNull(errorSupplier, "errorSupplier must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return value.isJust()
        ? new ValidationPath<>(Validated.valid(value.get()), semigroup)
        : new ValidationPath<>(Validated.invalid(suppliedError(errorSupplier)), semigroup);
  }

  /**
   * Converts this MaybePath to an OptionalPath.
   *
   * @return an OptionalPath containing the value if present, or empty otherwise
   */
  public OptionalPath<A> toOptionalPath() {
    return new OptionalPath<>(value.toOptional());
  }

  /**
   * Converts this MaybePath to an IdPath.
   *
   * <p>If this path contains a value, returns an IdPath wrapping it. If this path is empty, throws
   * the exception provided by the supplier.
   *
   * @param exceptionSupplier provides the exception if this path is empty; must not be null, and
   *     must not return null
   * @return an IdPath containing this path's value
   * @throws RuntimeException the exception from the supplier if this path is empty
   * @throws NullPointerException if exceptionSupplier is null
   */
  public IdPath<A> toIdPath(Supplier<? extends RuntimeException> exceptionSupplier) {
    Objects.requireNonNull(exceptionSupplier, "exceptionSupplier must not be null");
    if (value.isJust()) {
      return new IdPath<>(Id.of(value.get()));
    }
    throw Objects.requireNonNull(exceptionSupplier.get(), "exceptionSupplier must not return null");
  }

  // ===== Composable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>A mapper that returns {@code null} gives {@code Nothing}.
   */
  @Override
  public <B> MaybePath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new MaybePath<>(value.map(mapper));
  }

  @Override
  public MaybePath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    if (value.isJust()) {
      consumer.accept(value.get());
    }
    return this;
  }

  // ===== Combinable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>A combiner that returns {@code null} gives {@code Nothing}, as {@link #map(Function)} does.
   */
  @Override
  public <B, C> MaybePath<C> zipWith(
      Combinable<? extends MaybePath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof MaybePath<?> otherMaybe)) {
      throw PathTypeMismatch.ZIP_WITH.exception(MaybePath.class, other);
    }

    @SuppressWarnings("unchecked")
    MaybePath<B> typedOther = (MaybePath<B>) otherMaybe;

    if (this.value.isJust() && typedOther.value.isJust()) {
      return new MaybePath<>(
          Maybe.fromNullable(combiner.apply(this.value.get(), typedOther.value.get())));
    }
    return new MaybePath<>(Maybe.nothing());
  }

  /**
   * Combines this path with two others using a ternary function.
   *
   * <p>A combiner that returns {@code null} gives {@code Nothing}, as {@link #map(Function)} does.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine the values; must not be null
   * @param <B> the type of the second path's value
   * @param <C> the type of the third path's value
   * @param <D> the type of the combined result
   * @return a new path containing the combined result
   */
  public <B, C, D> MaybePath<D> zipWith3(
      MaybePath<B> second,
      MaybePath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (this.value.isJust() && second.value.isJust() && third.value.isJust()) {
      return new MaybePath<>(
          Maybe.fromNullable(
              combiner.apply(this.value.get(), second.value.get(), third.value.get())));
    }
    return new MaybePath<>(Maybe.nothing());
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code MaybePath}; a step of another kind does not compile, so
   * convert it first.
   */
  @Override
  public <B> MaybePath<B> via(
      Function<? super A, ? extends Chainable<? extends MaybePath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    if (value.isNothing()) {
      return new MaybePath<>(Maybe.nothing());
    }

    Chainable<? extends MaybePath<?>, B> result = mapper.apply(value.get());
    Objects.requireNonNull(result, "mapper must not return null");

    if (!(result instanceof MaybePath<?> maybePath)) {
      throw PathTypeMismatch.VIA.exception(MaybePath.class, result);
    }

    @SuppressWarnings("unchecked")
    MaybePath<B> typedResult = (MaybePath<B>) maybePath;
    return typedResult;
  }

  @Override
  public <B> MaybePath<B> then(Supplier<? extends Chainable<? extends MaybePath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    if (value.isNothing()) {
      return new MaybePath<>(Maybe.nothing());
    }

    Chainable<? extends MaybePath<?>, B> result = supplier.get();
    Objects.requireNonNull(result, "supplier must not return null");

    if (!(result instanceof MaybePath<?> maybePath)) {
      throw PathTypeMismatch.THEN.exception(MaybePath.class, result);
    }

    @SuppressWarnings("unchecked")
    MaybePath<B> typedResult = (MaybePath<B>) maybePath;
    return typedResult;
  }

  // ===== Recoverable implementation =====

  @Override
  public MaybePath<A> recover(Function<? super Unit, ? extends A> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    if (value.isJust()) {
      return this;
    }
    return new MaybePath<>(Maybe.just(recovery.apply(Unit.INSTANCE)));
  }

  @Override
  public MaybePath<A> recoverWith(
      Function<? super Unit, ? extends Recoverable<? extends MaybePath<?>, ? extends Unit, A>>
          recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    if (value.isJust()) {
      return this;
    }
    Recoverable<? extends MaybePath<?>, ? extends Unit, A> result = recovery.apply(Unit.INSTANCE);
    Objects.requireNonNull(result, "recovery must not return null");
    if (!(result instanceof MaybePath<?> maybePath)) {
      throw PathTypeMismatch.RECOVER_WITH.exception(MaybePath.class, result);
    }
    @SuppressWarnings("unchecked")
    MaybePath<A> typedResult = (MaybePath<A>) maybePath;
    return typedResult;
  }

  @Override
  public MaybePath<A> orElse(
      Supplier<? extends Recoverable<? extends MaybePath<?>, ? extends Unit, A>> alternative) {
    Objects.requireNonNull(alternative, "alternative must not be null");
    if (value.isJust()) {
      return this;
    }
    Recoverable<? extends MaybePath<?>, ? extends Unit, A> result = alternative.get();
    Objects.requireNonNull(result, "alternative must not return null");
    if (!(result instanceof MaybePath<?> maybePath)) {
      throw PathTypeMismatch.OR_ELSE.exception(MaybePath.class, result);
    }
    @SuppressWarnings("unchecked")
    MaybePath<A> typedResult = (MaybePath<A>) maybePath;
    return typedResult;
  }

  /**
   * Maps absence to a typed error, returning an {@link EitherPath}.
   *
   * <p>A {@code MaybePath} implements {@link Recoverable} with {@link Unit} as its error, and a
   * {@code Nothing} holds no error value, so the mapped error cannot stay on a {@code MaybePath}. A
   * {@code Just} becomes a {@code Right} and {@code mapper} is not called. A {@code Nothing}
   * becomes a {@code Left} of {@code mapper.apply(Unit.INSTANCE)}. This is {@link
   * #toEitherPath(Supplier)} with the supplier applying {@code mapper}, so a later {@link
   * Recoverable#recover(Function) recover} receives the mapped error.
   *
   * @param mapper builds the error for a {@code Nothing}; must not be null, and must not return
   *     null when this path is empty
   * @param <E2> the new error type
   * @return an {@code EitherPath} with this path's value, or the mapped error
   * @throws NullPointerException if {@code mapper} is null, or returns null when this path is empty
   */
  @Override
  public <E2> EitherPath<E2, A> mapError(Function<? super Unit, ? extends E2> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    if (value.isJust()) {
      return new EitherPath<>(Either.right(value.get()));
    }
    return new EitherPath<>(
        Either.left(
            Objects.requireNonNull(mapper.apply(Unit.INSTANCE), "mapper must not return null")));
  }

  // ===== FocusPath Bridge Methods =====

  /**
   * Applies a {@link FocusPath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain, allowing structural navigation
   * inside an effect context. Since FocusPath always focuses on exactly one element, the result is
   * always a successful navigation if the MaybePath contains a value.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * FocusPath<User, String> namePath = UserFocus.name();
   *
   * MaybePath<User> userPath = Path.just(user);
   * MaybePath<String> name = userPath.focus(namePath);
   * // Equivalent to: userPath.map(namePath::get)
   * }</pre>
   *
   * <p>A null focus gives Nothing, as {@link #map(Function)} reads a null result.
   *
   * @param path the FocusPath to apply
   * @param <B> the focused type
   * @return a new MaybePath containing the focused value
   */
  public <B extends @Nullable Object> MaybePath<@NonNull B> focus(FocusPath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return map(path::get);
  }

  /**
   * Applies an {@link AffinePath} to navigate within the contained value.
   *
   * <p>This bridges from the effect domain to the optics domain. The result flattens the two
   * optional layers: if either the MaybePath is empty or the AffinePath doesn't match, the result
   * is Nothing.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * AffinePath<User, String> emailPath = UserFocus.optionalEmail();
   *
   * MaybePath<User> userPath = Path.just(user);
   * MaybePath<String> email = userPath.focus(emailPath);
   * // Returns Nothing if user has no email
   * }</pre>
   *
   * <p>A null focus reads as absent, so it gives Nothing too.
   *
   * @param path the AffinePath to apply
   * @param <B> the focused type
   * @return a new MaybePath containing the focused value if both succeed
   */
  public <B extends @Nullable Object> MaybePath<@NonNull B> focus(AffinePath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return via(a -> path.getOptional(a).map(Path::just).orElseGet(Path::nothing));
  }

  // ===== Lifting Methods =====

  /**
   * Lifts this Maybe into a deferred IO context.
   *
   * <p>The Maybe value is captured immediately but wrapped in IO for composition with other
   * IO-based operations. This is useful when you need to combine synchronous Maybe results with
   * deferred IO computations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * MaybePath<User> found = findUser(userId);
   * IOPath<Maybe<User>> deferred = found.liftIO();
   *
   * // Now compose with other IO operations
   * IOPath<Maybe<Profile>> result = deferred.map(maybe ->
   *     maybe.map(user -> enrichUser(user)));
   * }</pre>
   *
   * @return an IOPath containing this Maybe
   */
  public IOPath<Maybe<A>> liftIO() {
    Maybe<A> captured = this.value;
    return new IOPath<>(IO.delay(() -> captured));
  }

  /**
   * Lifts this Maybe into an async CompletableFuture context.
   *
   * <p>Returns an already-completed future containing this Maybe. This is useful when you need to
   * combine synchronous Maybe results with async operations.
   *
   * @return a CompletableFuturePath containing this Maybe
   */
  public CompletableFuturePath<Maybe<A>> liftFuture() {
    return new CompletableFuturePath<>(CompletableFuture.completedFuture(this.value));
  }

  /**
   * Creates a deferred IO computation that produces a Maybe.
   *
   * <p>The supplier is not invoked until the IO is executed. This is useful for deferring optional
   * lookups or computations that may produce no value.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Maybe<User>> userIO = MaybePath.deferIO(() ->
   *     userRepository.findById(userId));
   *
   * // Computation is deferred until:
   * Maybe<User> result = userIO.unsafeRun();
   * }</pre>
   *
   * @param supplier the deferred computation; must not be null
   * @param <A> the value type
   * @return an IOPath that will produce the Maybe when run
   * @throws NullPointerException if supplier is null
   */
  public static <A> IOPath<Maybe<A>> deferIO(Supplier<Maybe<A>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new IOPath<>(IO.delay(supplier));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof MaybePath<?> other)) return false;
    return value.equals(other.value);
  }

  @Override
  public int hashCode() {
    return value.hashCode();
  }

  @Override
  public String toString() {
    return "MaybePath(" + value + ")";
  }
}
