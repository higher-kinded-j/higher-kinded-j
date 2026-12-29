// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Try} values.
 *
 * <p>{@code TryPath} provides a chainable API for composing operations that may throw exceptions.
 * It implements {@link Recoverable} with {@link Throwable} as the error type.
 *
 * <h2>Creating TryPath instances</h2>
 *
 * <p>Use the {@link Path} factory class to create instances:
 *
 * <pre>{@code
 * TryPath<Integer> path = Path.tryOf(() -> Integer.parseInt("42"));
 * TryPath<Integer> success = Path.success(42);
 * TryPath<Integer> failure = Path.failure(new IOException("File not found"));
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * TryPath<Config> config = Path.tryOf(() -> readConfigFile())
 *     .map(Config::parse)
 *     .via(c -> Path.tryOf(() -> validate(c)));
 * }</pre>
 *
 * <h2>Exception handling</h2>
 *
 * <pre>{@code
 * Try<String> content = Path.tryPath(Try.attempt(() -> Files.readString(path)))
 *     .recover(ex -> "default content")
 *     .run();
 * }</pre>
 *
 * @param <A> the type of the success value
 */
public final class TryPath<A> implements Recoverable<TryPath<?>, Throwable, A> {

  private final Try<A> value;

  /**
   * Creates a new TryPath wrapping the given Try.
   *
   * @param value the Try to wrap; must not be null
   */
  TryPath(Try<A> value) {
    this.value = Objects.requireNonNull(value, "value must not be null");
  }

  /**
   * Returns the underlying Try value.
   *
   * @return the wrapped Try
   */
  public Try<A> run() {
    return value;
  }

  /**
   * Returns the success value if present, otherwise returns the provided default.
   *
   * <p>A {@code null} is not a default: {@code getOrElse(null)} throws. To leave the path for code
   * that takes {@code null}, use {@link #fold(Function, Function)}, as in {@code path.<@Nullable
   * String>fold(_ -> null, value -> value)}. Unlike {@link Try#orElse(Object)}, which takes a
   * {@code null}, this method does not.
   *
   * @param defaultValue the non-null value to return if this path contains a failure. Checked even
   *     when the path holds a success value.
   * @return the success value or the default. Never null.
   * @throws NullPointerException if {@code defaultValue} is null.
   */
  public A getOrElse(A defaultValue) {
    Objects.requireNonNull(defaultValue, "defaultValue must not be null");
    return switch (value) {
      case Try.Success<A>(var success) -> success;
      case Try.Failure<A> _ -> defaultValue;
    };
  }

  /**
   * Returns the success value if present, otherwise invokes the supplier.
   *
   * @param supplier provides the default value; must not be null
   * @return the success value or the supplier's result
   * @throws NullPointerException if supplier is null
   */
  public A getOrElseGet(Supplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return value.orElseGet(supplier);
  }

  /**
   * Folds both cases of this path into a single value, applying the failure mapper first to match
   * the error-first ordering of {@code EitherPath.fold}, {@code ValidationPath.fold}, {@code
   * Either.fold}, and {@code Validated.fold}.
   *
   * <p>Releases before 0.5.0 had a success-first {@code fold(successMapper, failureMapper)}. A call
   * written for it may compile against this one and run its two functions swapped, as {@link
   * Try#fold(Function, Function)} explains.
   *
   * @param failureMapper the function to apply if this path contains an exception; must not be null
   * @param successMapper the function to apply if this path contains a value; must not be null
   * @param <B> the result type, which may be {@code @Nullable}: name it as a type argument, as in
   *     {@code <@Nullable String>fold}.
   * @return the result of applying the appropriate function
   * @throws NullPointerException if either mapper is null
   * @since 0.6.0
   */
  public <B extends @Nullable Object> B fold(
      Function<? super Throwable, ? extends B> failureMapper,
      Function<? super A, ? extends B> successMapper) {
    Objects.requireNonNull(failureMapper, "failureMapper must not be null");
    Objects.requireNonNull(successMapper, "successMapper must not be null");
    return value.fold(failureMapper, successMapper);
  }

  /**
   * Folds both cases of this path into a single value, failure first, as {@link #fold(Function,
   * Function)} does.
   *
   * @param failureMapper the function to apply if this path contains an exception; must not be null
   * @param successMapper the function to apply if this path contains a value; must not be null
   * @param <B> the result type, which may be {@code @Nullable}: name it as a type argument, as in
   *     {@code <@Nullable String>foldFailureFirst}.
   * @return the result of applying the appropriate function
   * @throws NullPointerException if either mapper is null
   * @since 0.4.6
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Use {@link #fold(Function, Function)},
   *     which takes the same two functions in the same order.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  public <B extends @Nullable Object> B foldFailureFirst(
      Function<? super Throwable, ? extends B> failureMapper,
      Function<? super A, ? extends B> successMapper) {
    return fold(failureMapper, successMapper);
  }

  /**
   * Converts this TryPath to a MaybePath, discarding the exception.
   *
   * @return a MaybePath containing the value, or empty if this contains an exception
   */
  public MaybePath<A> toMaybePath() {
    return value.fold(ex -> new MaybePath<>(Maybe.nothing()), a -> new MaybePath<>(Maybe.just(a)));
  }

  /**
   * Converts this TryPath to an EitherPath.
   *
   * <p>The exception is transformed using the provided function to create the error type. The
   * function must not return null: {@code Throwable::getMessage} returns null for an exception
   * built without a message, so prefer {@code Throwable::toString} or a message of your own.
   *
   * @param exceptionToError converts the exception to an error; must not be null, and must not
   *     return null
   * @param <E> the error type
   * @return an EitherPath representing this path's value or the transformed error
   * @throws NullPointerException if exceptionToError is null, or returns null for this path's
   *     exception
   */
  public <E> EitherPath<E, A> toEitherPath(
      Function<? super Throwable, ? extends E> exceptionToError) {
    Objects.requireNonNull(exceptionToError, "exceptionToError must not be null");
    return value.fold(
        ex ->
            new EitherPath<>(
                Either.left(ErrorResults.fromException(exceptionToError, ex, "exceptionToError"))),
        a -> new EitherPath<>(Either.right(a)));
  }

  /**
   * Converts this TryPath to a ValidationPath.
   *
   * <p>The exception is transformed using the provided function to create the error type. The
   * function must not return null, as {@link #toEitherPath(Function)} explains.
   *
   * @param exceptionToError converts the exception to an error; must not be null, and must not
   *     return null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @return a ValidationPath representing this path's value or the transformed error
   * @throws NullPointerException if either argument is null, or exceptionToError returns null for
   *     this path's exception
   */
  public <E> ValidationPath<E, A> toValidationPath(
      Function<? super Throwable, ? extends E> exceptionToError, Semigroup<E> semigroup) {
    Objects.requireNonNull(exceptionToError, "exceptionToError must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return value.fold(
        ex ->
            new ValidationPath<>(
                Validated.invalid(
                    ErrorResults.fromException(exceptionToError, ex, "exceptionToError")),
                semigroup),
        a -> new ValidationPath<>(Validated.valid(a), semigroup));
  }

  /**
   * Converts this TryPath to an OptionalPath, discarding the exception.
   *
   * @return an OptionalPath containing the value if Success, or empty if Failure
   */
  public OptionalPath<A> toOptionalPath() {
    return new OptionalPath<>(value.toOptional());
  }

  // ===== Composable implementation =====

  @Override
  public <B> TryPath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new TryPath<>(value.map(mapper));
  }

  @Override
  public TryPath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    if (value.isSuccess()) {
      try {
        consumer.accept(value.get());
      } catch (Throwable ignored) {
        // peek should not modify the path even if consumer throws
      }
    }
    return this;
  }

  /**
   * Observes the failure without modifying it (for debugging).
   *
   * @param consumer the action to perform on the exception; must not be null
   * @return this path unchanged
   * @throws NullPointerException if consumer is null
   */
  public TryPath<A> peekFailure(Consumer<? super Throwable> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    value.match(_ -> {}, consumer);
    return this;
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> TryPath<C> zipWith(
      Combinable<? extends TryPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof TryPath<?> otherTry)) {
      throw PathTypeMismatch.ZIP_WITH.exception(TryPath.class, other);
    }

    @SuppressWarnings("unchecked")
    TryPath<B> typedOther = (TryPath<B>) otherTry;

    return this.value.fold(
        ex -> new TryPath<>(Try.failure(ex)),
        a ->
            typedOther.value.fold(
                ex -> new TryPath<>(Try.failure(ex)),
                b ->
                    new TryPath<>(
                        Try.of(
                            () ->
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
   * @return a new path containing the combined result, or the first failure encountered
   */
  public <B, C, D> TryPath<D> zipWith3(
      TryPath<B> second,
      TryPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    return this.value.fold(
        ex -> new TryPath<>(Try.failure(ex)),
        a ->
            second.value.fold(
                ex -> new TryPath<>(Try.failure(ex)),
                b ->
                    third.value.fold(
                        ex -> new TryPath<>(Try.failure(ex)),
                        c ->
                            new TryPath<>(
                                Try.of(
                                    () ->
                                        Objects.requireNonNull(
                                            combiner.apply(a, b, c),
                                            "combiner must not return null"))))));
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code TryPath}; a step of another kind does not compile, so
   * convert it first.
   *
   * <p>An {@link Exception} the mapper throws becomes the failure. An {@link Error} is not caught.
   */
  @Override
  public <B> TryPath<B> via(
      Function<? super A, ? extends Chainable<? extends TryPath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new TryPath<>(
        value.flatMap(
            a -> {
              Chainable<? extends TryPath<?>, B> result = mapper.apply(a);
              Objects.requireNonNull(result, "mapper must not return null");

              if (!(result instanceof TryPath<?> tryPath)) {
                throw PathTypeMismatch.VIA.exception(TryPath.class, result);
              }

              @SuppressWarnings("unchecked")
              TryPath<B> typedResult = (TryPath<B>) tryPath;
              return typedResult.value;
            }));
  }

  /**
   * {@inheritDoc}
   *
   * <p>An {@link Exception} the supplier throws becomes the failure. An {@link Error} is not
   * caught.
   */
  @Override
  public <B> TryPath<B> then(Supplier<? extends Chainable<? extends TryPath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new TryPath<>(
        value.flatMap(
            _ -> {
              Chainable<? extends TryPath<?>, B> result = supplier.get();
              Objects.requireNonNull(result, "supplier must not return null");

              if (!(result instanceof TryPath<?> tryPath)) {
                throw PathTypeMismatch.THEN.exception(TryPath.class, result);
              }

              @SuppressWarnings("unchecked")
              TryPath<B> typedResult = (TryPath<B>) tryPath;
              return typedResult.value;
            }));
  }

  // ===== Recoverable implementation =====

  @Override
  public TryPath<A> recover(Function<? super Throwable, ? extends A> recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    return new TryPath<>(
        value.recover(
            e -> Objects.requireNonNull(recovery.apply(e), "recovery must not return null")));
  }

  @Override
  public TryPath<A> recoverWith(
      Function<
              ? super Throwable,
              ? extends Recoverable<? extends TryPath<?>, ? extends Throwable, A>>
          recovery) {
    Objects.requireNonNull(recovery, "recovery must not be null");
    return value.fold(
        ex -> {
          Recoverable<? extends TryPath<?>, ? extends Throwable, A> result = recovery.apply(ex);
          Objects.requireNonNull(result, "recovery must not return null");
          if (!(result instanceof TryPath<?> tryPath)) {
            throw PathTypeMismatch.RECOVER_WITH.exception(TryPath.class, result);
          }
          @SuppressWarnings("unchecked")
          TryPath<A> typedResult = (TryPath<A>) tryPath;
          return typedResult;
        },
        a -> this);
  }

  @Override
  public TryPath<A> orElse(
      Supplier<? extends Recoverable<? extends TryPath<?>, ? extends Throwable, A>> alternative) {
    Objects.requireNonNull(alternative, "alternative must not be null");
    if (value.isSuccess()) {
      return this;
    }
    Recoverable<? extends TryPath<?>, ? extends Throwable, A> result = alternative.get();
    Objects.requireNonNull(result, "alternative must not return null");
    if (!(result instanceof TryPath<?> tryPath)) {
      throw PathTypeMismatch.OR_ELSE.exception(TryPath.class, result);
    }
    @SuppressWarnings("unchecked")
    TryPath<A> typedResult = (TryPath<A>) tryPath;
    return typedResult;
  }

  /**
   * Maps a failure's exception to a typed error, returning an {@link EitherPath}.
   *
   * <p>A {@code TryPath}'s error is a {@link Throwable}, so a different error type cannot stay on a
   * {@code TryPath}. A success becomes a {@code Right} and {@code mapper} is not called. A failure
   * becomes a {@code Left} of {@code mapper.apply(exception)}. This is {@link
   * #toEitherPath(Function)}, so a later {@code recover} through {@link Recoverable} receives the
   * mapped error. To transform the exception and stay a {@code TryPath}, use {@link
   * #mapException(Function)}.
   *
   * @param mapper converts the exception to an error; must not be null, and must not return null
   * @param <E2> the new error type
   * @return an {@code EitherPath} with this path's value, or the mapped error
   * @throws NullPointerException if {@code mapper} is null, or returns null for this path's
   *     exception, with that exception as the cause
   */
  @Override
  public <E2> EitherPath<E2, A> mapError(Function<? super Throwable, ? extends E2> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return value.fold(
        ex -> new EitherPath<>(Either.left(ErrorResults.fromException(mapper, ex, "mapper"))),
        a -> new EitherPath<>(Either.right(a)));
  }

  /**
   * Transforms the exception in a failure.
   *
   * <p>If this path is a failure, applies the function to transform the exception into a new
   * exception. If this path is a success, returns unchanged. To map the exception onto an error
   * that is not a {@code Throwable}, use {@link #mapError(Function)}, which returns an {@link
   * EitherPath}.
   *
   * @param mapper the function to transform the exception; must not be null
   * @return a TryPath with the transformed exception
   * @throws NullPointerException if mapper is null
   */
  public TryPath<A> mapException(Function<? super Throwable, ? extends Throwable> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return value.fold(ex -> new TryPath<>(Try.failure(mapper.apply(ex))), a -> this);
  }

  // ===== FocusPath Bridge Methods =====

  /**
   * Applies a {@link FocusPath} to navigate within the Success value.
   *
   * <p>This bridges from the effect domain to the optics domain, allowing structural navigation
   * inside an effect context. Since FocusPath always focuses on exactly one element, the result is
   * always a successful navigation if this TryPath is a Success.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * FocusPath<Config, String> apiKeyPath = ConfigFocus.apiKey();
   *
   * TryPath<Config> configPath = Path.tryOf(() -> loadConfig());
   * TryPath<String> apiKey = configPath.focus(apiKeyPath);
   * // Equivalent to: configPath.map(apiKeyPath::get)
   * }</pre>
   *
   * <p>A Success always holds a value, so this form is for a focus that is never null: a null one
   * gives a Failure holding a {@link NullPointerException}. For a focus that may be null, pass
   * {@code path.nullable()} to {@link #focus(AffinePath, Supplier)}, which says what a null focus
   * becomes.
   *
   * @param path the FocusPath to apply
   * @param <B> the focused type
   * @return a new TryPath containing the focused value
   */
  public <B> TryPath<B> focus(FocusPath<A, B> path) {
    Objects.requireNonNull(path, "path must not be null");
    return map(
        a ->
            Objects.requireNonNull(
                path.get(a),
                "the focus is null: use focus(path.nullable(), exceptionIfAbsent) to give a"
                    + " Failure for it"));
  }

  /**
   * Applies an {@link AffinePath} to navigate within the Success value.
   *
   * <p>This bridges from the effect domain to the optics domain. If the AffinePath doesn't match, a
   * Failure is returned with the exception provided by the supplier. This allows converting partial
   * optics failures to exceptions.
   *
   * <h2>Example Usage</h2>
   *
   * <pre>{@code
   * AffinePath<Config, String> optionalKeyPath = ConfigFocus.optionalApiKey();
   *
   * TryPath<Config> configPath = Path.tryOf(() -> loadConfig());
   * TryPath<String> apiKey = configPath.focus(
   *     optionalKeyPath,
   *     () -> new IllegalStateException("API key not configured"));
   * // Returns Failure if config has no API key
   * }</pre>
   *
   * <p>A null focus reads as absent, as a non-matching one does.
   *
   * @param path the AffinePath to apply; must not be null
   * @param exceptionIfAbsent supplies the exception if the path doesn't match; must not be null,
   *     and must not return null, or the result is a Failure holding a NullPointerException
   * @param <B> the focused type
   * @return a new TryPath containing the focused value or a Failure
   * @throws NullPointerException if path or exceptionIfAbsent is null
   */
  public <B extends @Nullable Object> TryPath<@NonNull B> focus(
      AffinePath<A, B> path, Supplier<? extends Throwable> exceptionIfAbsent) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(exceptionIfAbsent, "exceptionIfAbsent must not be null");
    return via(
        a ->
            Maybe.fromOptional(path.getOptional(a))
                .fold(
                    () ->
                        Path.failure(
                            Objects.requireNonNull(
                                exceptionIfAbsent.get(), "exceptionIfAbsent must not return null")),
                    Path::success));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof TryPath<?> other)) return false;
    return value.equals(other.value);
  }

  @Override
  public int hashCode() {
    return value.hashCode();
  }

  @Override
  public String toString() {
    return "TryPath(" + value + ")";
  }
}
