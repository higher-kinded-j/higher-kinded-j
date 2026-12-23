// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.resilience.Bulkhead;
import org.higherkindedj.hkt.resilience.BulkheadFullException;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitOpenException;
import org.higherkindedj.hkt.resilience.Retry;
import org.higherkindedj.hkt.resilience.RetryAfterHint;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Either} values.
 *
 * <p>{@code EitherPath} provides a chainable API for composing operations on values that may fail
 * with a typed error. It implements {@link Recoverable} with the left type {@code E} as the error
 * type.
 *
 * <h2>Creating EitherPath instances</h2>
 *
 * <p>Use the {@link Path} factory class to create instances:
 *
 * <pre>{@code
 * EitherPath<Error, User> path = Path.right(user);
 * EitherPath<Error, User> error = Path.left(Error.notFound("User not found"));
 * EitherPath<Error, User> fromEither = Path.either(someEither);
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * EitherPath<Error, String> result = Path.right(userId)
 *     .via(id -> userService.findById(id))  // Returns EitherPath<Error, User>
 *     .map(User::getName)
 *     .via(name -> validateName(name));     // Returns EitherPath<Error, String>
 * }</pre>
 *
 * <h2>Error handling</h2>
 *
 * <pre>{@code
 * String name = Path.right(userId)
 *     .via(id -> userService.findById(id))
 *     .map(User::getName)
 *     .recover(error -> "Anonymous")
 *     .run()
 *     .getRight();
 * }</pre>
 *
 * <h2>Resilience</h2>
 *
 * <p>{@code EitherPath} is an <em>eager</em> carrier - by the time an instance exists, the
 * computation already ran, so there are no instance-chained {@code withRetry}/{@code withTimeout}
 * methods (there would be nothing left to protect). Instead the same {@code with*} vocabulary is
 * available as <em>static step combinators</em> that take the computation as a {@link Supplier}:
 * {@link #withRetry(Supplier, RetryPolicy)}, {@link #withRetry(Supplier, Predicate, RetryPolicy)},
 * {@link #withTimeout(Supplier, Duration, Supplier)}, {@link #withCircuitBreaker(Supplier,
 * CircuitBreaker)} and {@link #withBulkhead(Supplier, Bulkhead)}:
 *
 * <pre>{@code
 * .via(order -> EitherPath.withRetry(() -> reserveInventory(order), SystemError::isTransient, policy))
 * }</pre>
 *
 * @param <E> the type of the error (left value)
 * @param <A> the type of the success value (right value)
 */
public final class EitherPath<E, A> implements Recoverable<EitherPath<? extends E, ?>, E, A> {

  private final Either<E, A> value;

  /**
   * Creates a new EitherPath wrapping the given Either.
   *
   * @param value the Either to wrap; must not be null
   */
  EitherPath(Either<E, A> value) {
    this.value = Objects.requireNonNull(value, "value must not be null");
  }

  /**
   * Returns the underlying Either value.
   *
   * @return the wrapped Either
   */
  public Either<E, A> run() {
    return value;
  }

  /**
   * Returns the success value if present, otherwise returns the provided default.
   *
   * <p>A {@code null} is not a default: {@code getOrElse(null)} throws. To leave the path for code
   * that takes {@code null}, use {@link #fold(Function, Function)}, as in {@code path.<@Nullable
   * String>fold(_ -> null, value -> value)}.
   *
   * @param defaultValue the non-null value to return if this path contains an error. Checked even
   *     when the path holds a success value.
   * @return the success value or the default. Never null.
   * @throws NullPointerException if {@code defaultValue} is null.
   */
  public A getOrElse(A defaultValue) {
    Objects.requireNonNull(defaultValue, "defaultValue must not be null");
    return value.fold(e -> defaultValue, a -> a);
  }

  /**
   * Returns the success value if present, otherwise invokes the supplier.
   *
   * @param supplier provides the default value; must not be null
   * @return the success value or the supplier's result
   * @throws NullPointerException if supplier is null, or if it is called and returns null
   */
  public A getOrElseGet(Supplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return value.fold(
        e -> Objects.requireNonNull(supplier.get(), "supplier must not return null"), a -> a);
  }

  /**
   * Folds both sides of this path into a single value.
   *
   * @param leftMapper the function to apply if this path contains an error; must not be null
   * @param rightMapper the function to apply if this path contains a value; must not be null
   * @param <B> the result type, which may be {@code @Nullable}: name it as a type argument, as in
   *     {@code <@Nullable String>fold}.
   * @return the result of applying the appropriate function
   * @throws NullPointerException if either mapper is null
   */
  public <B extends @Nullable Object> B fold(
      Function<? super E, ? extends B> leftMapper, Function<? super A, ? extends B> rightMapper) {
    Objects.requireNonNull(leftMapper, "leftMapper must not be null");
    Objects.requireNonNull(rightMapper, "rightMapper must not be null");
    return value.fold(leftMapper, rightMapper);
  }

  /**
   * Converts this EitherPath to a MaybePath, discarding the error.
   *
   * @return a MaybePath containing the value, or empty if this contains an error
   */
  public MaybePath<A> toMaybePath() {
    return value.fold(e -> new MaybePath<>(Maybe.nothing()), a -> new MaybePath<>(Maybe.just(a)));
  }

  /**
   * Converts this EitherPath to a TryPath.
   *
   * <p>If this path contains an error, the error mapper is used to create an exception.
   *
   * @param errorToException converts the error to an exception; must not be null, and must not
   *     return null
   * @return a TryPath representing this path's value or the exception
   * @throws NullPointerException if errorToException is null
   */
  public TryPath<A> toTryPath(Function<? super E, ? extends Throwable> errorToException) {
    Objects.requireNonNull(errorToException, "errorToException must not be null");
    return value.fold(
        e ->
            new TryPath<>(
                Try.failure(
                    Objects.requireNonNull(
                        errorToException.apply(e), "errorToException must not return null"))),
        a -> new TryPath<>(Try.success(a)));
  }

  /**
   * Swaps the left and right values.
   *
   * @return an EitherPath with left and right swapped
   */
  public EitherPath<A, E> swap() {
    return value.fold(
        e -> new EitherPath<>(Either.right(e)), a -> new EitherPath<>(Either.left(a)));
  }

  /**
   * Converts this EitherPath to a ValidationPath.
   *
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @return a ValidationPath with the same state
   * @throws NullPointerException if semigroup is null
   */
  public ValidationPath<E, A> toValidationPath(Semigroup<E> semigroup) {
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return value.fold(
        e -> new ValidationPath<>(Validated.invalid(e), semigroup),
        a -> new ValidationPath<>(Validated.valid(a), semigroup));
  }

  /**
   * Converts this EitherPath to an OptionalPath, discarding the error.
   *
   * @return an OptionalPath containing the value if Right, or empty if Left
   */
  public OptionalPath<A> toOptionalPath() {
    return value.fold(
        _ -> new OptionalPath<>(Optional.empty()), a -> new OptionalPath<>(Optional.of(a)));
  }

  // ===== Composable implementation =====

  @Override
  public <B> EitherPath<E, B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new EitherPath<>(value.map(mapper));
  }

  @Override
  public EitherPath<E, A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    value.ifRight(consumer);
    return this;
  }

  /**
   * Observes the error value without modifying it (for debugging).
   *
   * @param consumer the action to perform on the error; must not be null
   * @return this path unchanged
   * @throws NullPointerException if consumer is null
   */
  public EitherPath<E, A> peekLeft(Consumer<? super E> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    value.ifLeft(consumer);
    return this;
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> EitherPath<E, C> zipWith(
      Combinable<? extends EitherPath<? extends E, ?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof EitherPath<?, ?> otherEither)) {
      throw PathTypeMismatch.ZIP_WITH.exception(EitherPath.class, other);
    }

    @SuppressWarnings("unchecked") // the family bounds its error by E
    EitherPath<E, B> typedOther = (EitherPath<E, B>) otherEither;

    return this.value.fold(
        e -> new EitherPath<>(Either.left(e)),
        a ->
            typedOther.value.fold(
                e -> new EitherPath<>(Either.left(e)),
                b ->
                    new EitherPath<>(
                        Either.right(
                            Objects.requireNonNull(
                                combiner.apply(a, b), "combiner must not return null")))));
  }

  /**
   * Combines this path with two others using a ternary function.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine the values; must not be null, and must not return null
   * @param <B> the type of the second path's value
   * @param <C> the type of the third path's value
   * @param <D> the type of the combined result
   * @return a new path containing the combined result, or the first error encountered
   */
  public <B, C, D> EitherPath<E, D> zipWith3(
      EitherPath<? extends E, B> second,
      EitherPath<? extends E, C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    return this.value.fold(
        e -> new EitherPath<>(Either.left(e)),
        a ->
            second.value.fold(
                e -> new EitherPath<>(Either.left(e)),
                b ->
                    third.value.fold(
                        e -> new EitherPath<>(Either.left(e)),
                        c ->
                            new EitherPath<>(
                                Either.right(
                                    Objects.requireNonNull(
                                        combiner.apply(a, b, c),
                                        "combiner must not return null"))))));
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return an {@code EitherPath} whose error type is {@code E} or a subtype of
   * it, such as one variant of a sealed error; another kind of Path or an unrelated error type does
   * not compile.
   */
  @Override
  public <B> EitherPath<E, B> via(
      Function<? super A, ? extends Chainable<? extends EitherPath<? extends E, ?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    if (value.isLeft()) {
      @SuppressWarnings("unchecked") // a failed path holds no value of either type
      EitherPath<E, B> result = (EitherPath<E, B>) this;
      return result;
    }

    Chainable<? extends EitherPath<? extends E, ?>, B> result = mapper.apply(value.getRight());
    Objects.requireNonNull(result, "mapper must not return null");

    if (!(result instanceof EitherPath<?, ?> eitherPath)) {
      throw PathTypeMismatch.VIA.exception(EitherPath.class, result);
    }

    @SuppressWarnings("unchecked") // the family bounds its error by E
    EitherPath<E, B> typedResult = (EitherPath<E, B>) eitherPath;
    return typedResult;
  }

  @Override
  public <B> EitherPath<E, B> then(
      Supplier<? extends Chainable<? extends EitherPath<? extends E, ?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    if (value.isLeft()) {
      @SuppressWarnings("unchecked") // a failed path holds no value of either type
      EitherPath<E, B> result = (EitherPath<E, B>) this;
      return result;
    }

    Chainable<? extends EitherPath<? extends E, ?>, B> result = supplier.get();
    Objects.requireNonNull(result, "supplier must not return null");

    if (!(result instanceof EitherPath<?, ?> eitherPath)) {
      throw PathTypeMismatch.THEN.exception(EitherPath.class, result);
    }

    @SuppressWarnings("unchecked") // the family bounds its error by E
    EitherPath<E, B> typedResult = (EitherPath<E, B>) eitherPath;
    return typedResult;
  }

  // ===== Recoverable implementation =====

  @Override
  public EitherPath<E, A> recover(Function<? super E, ? extends A> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    if (value.isRight()) {
      return this;
    }
    return new EitherPath<>(
        Either.right(
            Objects.requireNonNull(
                recovery.apply(value.getLeft()), "recovery must not return null")));
  }

  @Override
  public EitherPath<E, A> recoverWith(
      Function<
              ? super E,
              ? extends Recoverable<? extends EitherPath<? extends E, ?>, ? extends E, A>>
          recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    if (value.isRight()) {
      return this;
    }
    Recoverable<? extends EitherPath<? extends E, ?>, ? extends E, A> result =
        recovery.apply(value.getLeft());
    Objects.requireNonNull(result, "recovery must not return null");
    if (!(result instanceof EitherPath<?, ?> eitherPath)) {
      throw PathTypeMismatch.RECOVER_WITH.exception(EitherPath.class, result);
    }
    @SuppressWarnings("unchecked") // the family bounds its error by E
    EitherPath<E, A> typedResult = (EitherPath<E, A>) eitherPath;
    return typedResult;
  }

  @Override
  public EitherPath<E, A> orElse(
      Supplier<? extends Recoverable<? extends EitherPath<? extends E, ?>, ? extends E, A>>
          alternative) {
    Objects.requireNonNull(alternative, "alternative must not be null");
    if (value.isRight()) {
      return this;
    }
    Recoverable<? extends EitherPath<? extends E, ?>, ? extends E, A> result = alternative.get();
    Objects.requireNonNull(result, "alternative must not return null");
    if (!(result instanceof EitherPath<?, ?> eitherPath)) {
      throw PathTypeMismatch.OR_ELSE.exception(EitherPath.class, result);
    }
    @SuppressWarnings("unchecked") // the family bounds its error by E
    EitherPath<E, A> typedResult = (EitherPath<E, A>) eitherPath;
    return typedResult;
  }

  @Override
  public <E2> EitherPath<E2, A> mapError(Function<? super E, ? extends E2> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new EitherPath<>(
        value.mapLeft(e -> Objects.requireNonNull(mapper.apply(e), "mapper must not return null")));
  }

  /**
   * Transforms both the error and the success values simultaneously, returning a new {@code
   * EitherPath} whose error type and success type are both rebased.
   *
   * <p>A {@code Left(e)} becomes {@code Left(errorMapper.apply(e))} and a {@code Right(a)} becomes
   * {@code Right(successMapper.apply(a))}. Equivalent to {@code
   * mapError(errorMapper).map(successMapper)} but expressed in a single call.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * EitherPath<String, Integer> original = Path.right(42);
   *
   * EitherPath<Integer, String> transformed = original.bimap(
   *     String::length,       // Transform error
   *     n -> "Value: " + n);  // Transform success
   * }</pre>
   *
   * @param errorMapper the function applied to a {@code Left} value; must not be null, and must not
   *     return null
   * @param successMapper the function applied to a {@code Right} value
   * @param <E2> the new error type
   * @param <A2> the new success type
   * @return a new {@code EitherPath<E2, A2>}
   * @throws NullPointerException if either mapper is {@code null}, or errorMapper returns null
   */
  public <E2, A2> EitherPath<E2, A2> bimap(
      Function<? super E, ? extends E2> errorMapper,
      Function<? super A, ? extends A2> successMapper) {
    Objects.requireNonNull(errorMapper, "errorMapper must not be null");
    Objects.requireNonNull(successMapper, "successMapper must not be null");
    return new EitherPath<>(
        value.bimap(
            e -> Objects.requireNonNull(errorMapper.apply(e), "errorMapper must not return null"),
            a ->
                Objects.requireNonNull(
                    successMapper.apply(a), "successMapper must not return null")));
  }

  /**
   * Keeps a success only if its value passes a check, and otherwise turns it into an error built
   * from that value.
   *
   * <p>A {@code Right(a)} whose value passes {@code test} is returned unchanged. A {@code Right(a)}
   * whose value fails it becomes {@code Left(onFail.apply(a))}. A {@code Left} is returned
   * unchanged, and neither function is called.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * EitherPath<String, Integer> quantity =
   *     Path.<String, Integer>right(order.quantity())
   *         .ensure(n -> n > 0, n -> "quantity must be positive, was " + n);
   * }</pre>
   *
   * @param test the check a success value must pass; must not be null
   * @param onFail builds the error from a value that fails {@code test}; must not be null, and must
   *     not return null
   * @return this path if it is a {@code Left} or its value passes {@code test}, otherwise a new
   *     {@code EitherPath} holding the error
   * @throws NullPointerException if {@code test} or {@code onFail} is {@code null}, or onFail
   *     returns null
   */
  public EitherPath<E, A> ensure(
      Predicate<? super A> test, Function<? super A, ? extends E> onFail) {
    Objects.requireNonNull(test, "test must not be null");
    Objects.requireNonNull(onFail, "onFail must not be null");
    if (value.isLeft() || test.test(value.getRight())) {
      return this;
    }
    return new EitherPath<>(
        Either.left(
            Objects.requireNonNull(onFail.apply(value.getRight()), "onFail must not return null")));
  }

  // ===== FocusPath Bridge Methods =====

  /**
   * Applies a {@link FocusPath} to navigate within the Right value.
   *
   * <p>This bridges from the effect domain to the optics domain, allowing structural navigation
   * inside an effect context. Since FocusPath always focuses on exactly one element, the result is
   * always a successful navigation if this EitherPath contains a Right value.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * FocusPath<User, String> namePath = UserFocus.name();
   *
   * EitherPath<Error, User> userPath = Path.right(user);
   * EitherPath<Error, String> name = userPath.focus(namePath);
   * // Equivalent to: userPath.map(namePath::get)
   * }</pre>
   *
   * <p>A Right always holds a value, so this form takes a focus that is never null and throws on a
   * null one. For a focus that may be null, pass {@code path.nullable()} to {@link
   * #focus(AffinePath, Object)}, which says what a null focus becomes.
   *
   * @param path the FocusPath to apply
   * @param <B> the focused type
   * @return a new EitherPath containing the focused value
   */
  public <B> EitherPath<E, B> focus(FocusPath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return map(
        a ->
            Objects.requireNonNull(
                path.get(a),
                "the focus is null: use focus(path.nullable(), errorIfAbsent) to give a Left for"
                    + " it"));
  }

  /**
   * Applies an {@link AffinePath} to navigate within the Right value.
   *
   * <p>This bridges from the effect domain to the optics domain. If the AffinePath doesn't match, a
   * Left is returned with the provided error value. This allows converting partial optics failures
   * to typed errors.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * AffinePath<User, String> emailPath = UserFocus.optionalEmail();
   *
   * EitherPath<Error, User> userPath = Path.right(user);
   * EitherPath<Error, String> email = userPath.focus(emailPath, Error.of("Email not found"));
   * // Returns Left(Error.of("Email not found")) if user has no email
   * }</pre>
   *
   * <p>A null focus reads as absent, as a non-matching one does.
   *
   * @param path the AffinePath to apply; must not be null
   * @param errorIfAbsent the error to use if the path doesn't match; must not be null
   * @param <B> the focused type
   * @return a new EitherPath containing the focused value or the error
   * @throws NullPointerException if path or errorIfAbsent is null
   */
  public <B extends @Nullable Object> EitherPath<E, @NonNull B> focus(
      AffinePath<A, B> path, E errorIfAbsent) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(errorIfAbsent, "errorIfAbsent must not be null");
    return via(
        a ->
            path.getOptional(a)
                .<EitherPath<E, @NonNull B>>map(Path::right)
                .orElseGet(() -> Path.left(errorIfAbsent)));
  }

  // ===== Lifting Methods =====

  /**
   * Lifts this Either into a deferred IO context.
   *
   * <p>The Either value is captured immediately but wrapped in IO for composition with other
   * IO-based operations. This is useful when you need to combine synchronous Either results with
   * deferred IO computations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * EitherPath<Error, User> validated = validateUser(input);
   * IOPath<Either<Error, User>> deferred = validated.liftIO();
   *
   * // Now compose with other IO operations
   * IOPath<Either<Error, Profile>> result = deferred.map(either ->
   *     either.map(user -> enrichUser(user)));
   * }</pre>
   *
   * @return an IOPath containing this Either
   */
  public IOPath<Either<E, A>> liftIO() {
    Either<E, A> captured = this.value;
    return new IOPath<>(IO.delay(() -> captured));
  }

  /**
   * Lifts this Either into an async CompletableFuture context.
   *
   * <p>Returns an already-completed future containing this Either. This is useful when you need to
   * combine synchronous Either results with async operations.
   *
   * @return a CompletableFuturePath containing this Either
   */
  public CompletableFuturePath<Either<E, A>> liftFuture() {
    return new CompletableFuturePath<>(CompletableFuture.completedFuture(this.value));
  }

  /**
   * Creates a deferred IO computation that produces an Either.
   *
   * <p>The supplier is not invoked until the IO is executed. This is useful for deferring
   * computations that may fail with typed errors.
   *
   * <p>Example:
   *
   * <pre>{@code
   * IOPath<Either<ApiError, User>> userIO = EitherPath.deferIO(() ->
   *     userService.fetch(userId)
   *         .mapError(ApiError::fromException));
   *
   * // Computation is deferred until:
   * Either<ApiError, User> result = userIO.unsafeRun();
   * }</pre>
   *
   * @param supplier the deferred computation; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return an IOPath that will produce the Either when run
   * @throws NullPointerException if supplier is null
   */
  public static <E, A> IOPath<Either<E, A>> deferIO(Supplier<Either<E, A>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new IOPath<>(IO.delay(supplier));
  }

  // ===== Resilience (step combinators) =====
  //
  // EitherPath is an EAGER carrier - by the time an instance exists, the computation already ran,
  // so instance-chained retry/timeout would have nothing left to protect. Resilience wraps a
  // COMPUTATION, so these combinators are static and take the step as a Supplier: the same with*
  // vocabulary the lazy paths chain, applied at the point the computation still exists.
  //
  //   .via(order -> EitherPath.withRetry(() -> reserveInventory(order), isTransient, policy))

  /**
   * Executes the step with retry on <em>thrown exceptions only</em>, per the policy's predicate. A
   * {@code Left} is a business decision, not a fault: it is returned as-is and never retried. This
   * overload is the pure railway default. To also retry selected typed errors, use {@link
   * #withRetry(Supplier, Predicate, RetryPolicy)}.
   *
   * <p>Do not wrap a non-idempotent step (e.g. a payment): retry re-invokes the whole supplier.
   * Open circuit: a {@link CircuitOpenException} that a breaker inside this retry throws, as in a
   * step that calls {@link #withCircuitBreaker(Supplier, CircuitBreaker)}, stops the retry at once
   * and is rethrown, as every retry does, unless the policy's predicate selects it and the policy
   * reads a wait from it, as {@code delayFrom(RetryAfterHint::read)} does: the retry then waits as
   * long as the rejection says, up to the policy's {@code maxDelay}. Chaining the breaker after the
   * retry instead costs the breaker its count: it sees a whole retry loop as one call, a loop that
   * runs out may count as a success, and its call timeout bounds the loop, backoff waits included.
   *
   * @param step produces a fresh attempt each invocation; must not be null
   * @param policy the retry policy; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return the final outcome as a path; never null
   * @throws RetryExhaustedException if attempts are exhausted on a thrown exception other than an
   *     open circuit's rejection, which is rethrown as is
   * @throws NullPointerException if any argument is null
   */
  public static <E, A> EitherPath<E, A> withRetry(
      Supplier<? extends EitherPath<E, A>> step, RetryPolicy policy) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    return Path.either(Retry.execute(policy, () -> runStep(step)));
  }

  /**
   * Executes the step with railway-aware retry: thrown exceptions retry per the policy's predicate,
   * and a {@code Left} retries only when {@code retryOn} selects it (e.g. {@code
   * SystemError::isTransient}). A {@code Left} the predicate does not select, a business error such
   * as "card declined", is returned immediately, never retried. On exhaustion while retrying a
   * selected {@code Left}, the last {@code Left} is returned, keeping errors on the typed channel.
   *
   * <p>Do not wrap a non-idempotent step (e.g. a payment): retry re-invokes the whole supplier.
   * Open circuit: a {@link CircuitOpenException} that a breaker inside this retry throws, as in a
   * step that calls {@link #withCircuitBreaker(Supplier, CircuitBreaker)}, stops the retry at once
   * and is rethrown, as every retry does, unless the policy's predicate selects it and the policy
   * reads a wait from it, as {@code delayFrom(RetryAfterHint::read)} does: the retry then waits as
   * long as the rejection says, up to the policy's {@code maxDelay}. With an {@code onOpen}
   * function the rejection is a typed {@code Left}, which this stop does not reach: {@code retryOn}
   * retries it whenever it selects it, so leave it out of {@code retryOn} unless the policy reads
   * its wait. Chaining the breaker after the retry instead costs the breaker its count: it sees a
   * whole retry loop as one call, a loop that runs out may count as a success, and its call timeout
   * bounds the loop, backoff waits included.
   *
   * <p>A policy given {@code delayFrom(RetryAfterHint::read)} reads a selected {@code Left} that
   * implements {@link RetryAfterHint} as it reads a failure; a hint of its own that answers every
   * failure answers for a selected {@code Left} too, as {@link RetryPolicy#delayFrom} describes. To
   * read the wait from any typed error with a function of your own, use {@link #withRetry(Supplier,
   * Predicate, Function, RetryPolicy)}.
   *
   * @param step produces a fresh attempt each invocation; must not be null
   * @param retryOn selects which typed errors are transient enough to retry; must not be null
   * @param policy the retry policy; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return the final outcome as a path; never null
   * @throws RetryExhaustedException if attempts are exhausted on a thrown exception other than an
   *     open circuit's rejection, which is rethrown as is
   * @throws NullPointerException if any argument is null
   */
  public static <E, A> EitherPath<E, A> withRetry(
      Supplier<? extends EitherPath<E, A>> step, Predicate<? super E> retryOn, RetryPolicy policy) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(retryOn, "retryOn must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    return Path.either(RailwayRetry.executeEither(policy, retryOn, () -> runStep(step)));
  }

  /**
   * Executes the step with railway-aware retry, as {@link #withRetry(Supplier, Predicate,
   * RetryPolicy)} describes, where a selected {@code Left} may say how long to wait before the next
   * attempt: a typed {@code Unavailable(retryAfter)}, say, decoded from a server's {@code
   * Retry-After}.
   *
   * <p>Before retrying a selected {@code Left}, the step's retry asks {@code delayHint}. A present
   * duration is the wait, capped at the policy's {@link RetryPolicy#maxDelay() maximum delay}; an
   * empty one leaves the wait to the policy's backoff schedule. A {@code Left}'s wait is read by
   * {@code delayHint} alone, and a thrown exception's by the policy's own {@link
   * RetryPolicy#delayFrom hint}, if it has one. A hint that throws ends the retry with its
   * exception. Any function from the error to its wait will do, such as one that reads a field the
   * server sent:
   *
   * <pre>{@code
   * EitherPath<ApiError, Items> items = EitherPath.withRetry(
   *     () -> searchItems(query),
   *     e -> e instanceof RateLimited,
   *     e -> e instanceof RateLimited r ? Optional.of(r.retryAfter()) : Optional.empty(),
   *     policy);
   * }</pre>
   *
   * <p>{@link RetryAfterHint#read} reads an error type that implements {@link RetryAfterHint}.
   *
   * <p>Do not wrap a non-idempotent step (e.g. a payment): retry re-invokes the whole supplier.
   *
   * @param step produces a fresh attempt each invocation; must not be null
   * @param retryOn selects which typed errors are transient enough to retry; must not be null
   * @param delayHint reads the wait from a selected typed error, or gives empty to follow the
   *     schedule; must not be null, and must not return null: a null result throws a {@link
   *     NullPointerException}
   * @param policy the retry policy; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return the final outcome as a path; never null
   * @throws RetryExhaustedException if attempts are exhausted on a thrown exception other than an
   *     open circuit's rejection, which is rethrown as is
   * @throws NullPointerException if any argument is null
   */
  public static <E, A> EitherPath<E, A> withRetry(
      Supplier<? extends EitherPath<E, A>> step,
      Predicate<? super E> retryOn,
      Function<? super E, Optional<Duration>> delayHint,
      RetryPolicy policy) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(retryOn, "retryOn must not be null");
    Objects.requireNonNull(delayHint, "delayHint must not be null");
    Objects.requireNonNull(policy, "policy must not be null");
    return Path.either(RailwayRetry.executeEither(policy, retryOn, delayHint, () -> runStep(step)));
  }

  /**
   * Executes the step under a time budget: if it does not complete within {@code duration}, the
   * result is {@code Left} of the designated typed error - a timeout stays on the railway instead
   * of becoming a thrown {@code TimeoutException}.
   *
   * <p>As {@link VTask#timeout} describes, the step is interrupted when the budget runs out, and
   * the typed timeout is returned once it has stopped, so a step that ignores interruption holds
   * the {@code Left} back until it finishes. An interrupted step may still have had an effect, such
   * as a payment that reached the gateway, so the {@code Left} means its outcome is unknown, not
   * that it did not happen, and it does not carry a failure the step threw while it stopped, such
   * as a failed rollback. A {@code TimeoutException} thrown by code <em>inside</em> the step is
   * indistinguishable from the budget running out, so it is also mapped to {@code onTimeout}. The
   * step runs on the caller's thread, so the caller's {@code ThreadLocal}s and {@code ScopedValue}
   * bindings are visible inside it. An interrupt of the caller reaches the step: once the step
   * stops, this method throws a {@code VTaskExecutionException} wrapping the {@code
   * InterruptedException} that {@link VTask#timeout} reports, with the interrupt status set. For a
   * step that cannot stop at once, use a {@link VResultPath} and {@code
   * detachOnCancel().withTimeout(duration, onTimeout)}, which gives the typed timeout when the
   * budget runs out.
   *
   * @param step the computation to bound; must not be null
   * @param duration the time budget; must not be null
   * @param onTimeout supplies the typed error for the timeout case; must not be null, and must not
   *     return null
   * @param <E> the error type
   * @param <A> the success type
   * @return the outcome, or {@code Left(onTimeout.get())} on timeout; never null
   * @throws NullPointerException if any argument is null, or onTimeout returns null
   */
  public static <E, A> EitherPath<E, A> withTimeout(
      Supplier<? extends EitherPath<E, A>> step,
      Duration duration,
      Supplier<? extends E> onTimeout) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(duration, "duration must not be null");
    Objects.requireNonNull(onTimeout, "onTimeout must not be null");
    return Path.either(
        VTask.of(() -> runStep(step))
            .timeout(duration)
            .recoverWith(
                failure ->
                    failure instanceof TimeoutException
                        ? VTask.succeed(
                            Either.<E, A>left(
                                Objects.requireNonNull(
                                    onTimeout.get(), "onTimeout must not return null")))
                        : VTask.fail(failure))
            .run());
  }

  /**
   * Executes the step through the circuit breaker. A {@code Left} is a successfully computed value
   * - it does <em>not</em> count as a breaker failure; thrown exceptions trip the circuit. When the
   * breaker rejects the step, because it is open or half-open with every probe place taken, the
   * {@link CircuitOpenException} propagates as-is; use {@link #withCircuitBreaker(Supplier,
   * CircuitBreaker, Function)} to keep the rejection on the typed channel.
   *
   * <p>The breaker also applies its configured per-call budget ({@code
   * CircuitBreakerConfig.callTimeout()}, 10 seconds by default): a step slower than that - even one
   * that would have produced a {@code Left} - counts as a breaker failure and surfaces as a {@code
   * VTaskExecutionException} wrapping the checked {@code TimeoutException}. The step runs on the
   * caller's thread (see the {@link #withTimeout(Supplier, Duration, Supplier)} caveats).
   *
   * @param step the computation to protect; must not be null
   * @param circuitBreaker the (shareable) breaker; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return the outcome as a path; never null
   * @throws CircuitOpenException if the breaker rejects the step: it is open, or half-open with
   *     every probe place taken
   * @throws NullPointerException if any argument is null
   */
  public static <E, A> EitherPath<E, A> withCircuitBreaker(
      Supplier<? extends EitherPath<E, A>> step, CircuitBreaker circuitBreaker) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    return Path.either(circuitBreaker.protect(VTask.of(() -> runStep(step))).run());
  }

  /**
   * Executes the step through the circuit breaker, keeping the breaker's rejection on the typed
   * channel: {@link CircuitOpenException} becomes {@code Left(onOpen.apply(e))}. A {@code Left} is
   * a successfully computed value and does not count as a breaker failure. The per-call budget
   * caveat on {@link #withCircuitBreaker(Supplier, CircuitBreaker)} applies here too.
   *
   * <p>A {@code CircuitOpenException} thrown by the step <em>itself</em> (e.g. a nested breaker
   * inside it) is indistinguishable from this breaker's rejection and is likewise mapped through
   * {@code onOpen}.
   *
   * @param step the computation to protect; must not be null
   * @param circuitBreaker the (shareable) breaker; must not be null
   * @param onOpen types the breaker's rejection, open or half-open; must not be null, and must not
   *     return null
   * @param <E> the error type
   * @param <A> the success type
   * @return the outcome as a path; never null
   * @throws NullPointerException if any argument is null, or onOpen returns null
   */
  public static <E, A> EitherPath<E, A> withCircuitBreaker(
      Supplier<? extends EitherPath<E, A>> step,
      CircuitBreaker circuitBreaker,
      Function<? super CircuitOpenException, ? extends E> onOpen) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
    Objects.requireNonNull(onOpen, "onOpen must not be null");
    return Path.either(
        circuitBreaker
            .protect(VTask.of(() -> runStep(step)))
            .recoverWith(
                failure ->
                    failure instanceof CircuitOpenException open
                        ? VTask.succeed(
                            Either.<E, A>left(ErrorResults.fromException(onOpen, open, "onOpen")))
                        : VTask.fail(failure))
            .run());
  }

  /**
   * Executes the step through the bulkhead, bounding how many callers run it concurrently. A caller
   * that finds no permit free <em>waits</em> up to the bulkhead's configured {@code waitTimeout} (5
   * seconds by default) before {@link BulkheadFullException} propagates; use {@link
   * #withBulkhead(Supplier, Bulkhead, Function)} to keep the rejection on the typed channel. The
   * step runs on the caller's thread.
   *
   * @param step the computation to protect; must not be null
   * @param bulkhead the (shareable) bulkhead; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return the outcome as a path; never null
   * @throws BulkheadFullException if no permit is available
   * @throws NullPointerException if any argument is null
   */
  public static <E, A> EitherPath<E, A> withBulkhead(
      Supplier<? extends EitherPath<E, A>> step, Bulkhead bulkhead) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    return Path.either(bulkhead.protect(VTask.of(() -> runStep(step))).run());
  }

  /**
   * Executes the step through the bulkhead, keeping a rejected execution on the typed channel:
   * {@link BulkheadFullException} becomes {@code Left(onFull.apply(e))} - including when the permit
   * wait is interrupted (the interrupt flag stays set). A {@code BulkheadFullException} thrown by
   * the step <em>itself</em> is indistinguishable from this bulkhead's rejection and is likewise
   * mapped through {@code onFull}.
   *
   * @param step the computation to protect; must not be null
   * @param bulkhead the (shareable) bulkhead; must not be null
   * @param onFull types the bulkhead rejection; must not be null, and must not return null
   * @param <E> the error type
   * @param <A> the success type
   * @return the outcome as a path; never null
   * @throws NullPointerException if any argument is null, or onFull returns null
   */
  public static <E, A> EitherPath<E, A> withBulkhead(
      Supplier<? extends EitherPath<E, A>> step,
      Bulkhead bulkhead,
      Function<? super BulkheadFullException, ? extends E> onFull) {
    Objects.requireNonNull(step, "step must not be null");
    Objects.requireNonNull(bulkhead, "bulkhead must not be null");
    Objects.requireNonNull(onFull, "onFull must not be null");
    return Path.either(
        bulkhead
            .protect(VTask.of(() -> runStep(step)))
            .recoverWith(
                failure ->
                    failure instanceof BulkheadFullException full
                        ? VTask.succeed(
                            Either.<E, A>left(ErrorResults.fromException(onFull, full, "onFull")))
                        : VTask.fail(failure))
            .run());
  }

  private static <E, A> Either<E, A> runStep(Supplier<? extends EitherPath<E, A>> step) {
    return Objects.requireNonNull(step.get(), "step returned null").run();
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof EitherPath<?, ?> other)) return false;
    return value.equals(other.value);
  }

  @Override
  public int hashCode() {
    return value.hashCode();
  }

  @Override
  public String toString() {
    return "EitherPath(" + value + ")";
  }
}
