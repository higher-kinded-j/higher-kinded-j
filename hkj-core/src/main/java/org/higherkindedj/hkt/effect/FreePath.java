// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Functor;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.free.Free;
import org.higherkindedj.hkt.free.FreeKind;
import org.higherkindedj.hkt.free.FreeKindHelper;
import org.higherkindedj.hkt.function.Function3;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Free} monad computations.
 *
 * <p>{@code FreePath} represents computations built from a functor {@code F} that can be
 * interpreted into any monad. This is the foundation for building domain-specific languages (DSLs)
 * with deferred interpretation.
 *
 * <h2>Use Cases</h2>
 *
 * <ul>
 *   <li>Building embedded DSLs
 *   <li>Separating program description from execution
 *   <li>Testing with mock interpreters
 *   <li>Multiple interpretation strategies
 * </ul>
 *
 * <h2>Example</h2>
 *
 * <pre>{@code
 * // Define a simple Console DSL
 * sealed interface ConsoleF<A> {
 *     record PrintLine<A>(String line, A next) implements ConsoleF<A> {}
 *     record ReadLine<A>(Function<String, A> cont) implements ConsoleF<A> {}
 * }
 *
 * // Build a program
 * FreePath<ConsoleF.Witness, String> program =
 *     FreePath.liftF(new PrintLine<>("Enter name:", ()), consoleFunctor)
 *         .then(() -> FreePath.liftF(new ReadLine<>(name -> name), consoleFunctor))
 *         .via(name -> FreePath.liftF(new PrintLine<>("Hello " + name, name), consoleFunctor));
 *
 * // Interpret to IO using a natural transformation
 * GenericPath<IO.Witness, String> result = program.foldMap(consoleInterpreter, IOMonad.INSTANCE);
 * }</pre>
 *
 * @param <F> the functor witness type for the DSL
 * @param <A> the result type
 */
public final class FreePath<F extends WitnessArity<TypeArity.Unary>, A>
    implements Chainable<FreePath<F, ?>, A>, Deferred<A> {

  private final Free<F, A> free;
  private final Functor<F> functor;

  private FreePath(Free<F, A> free, Functor<F> functor) {
    this.free = Objects.requireNonNull(free, "free must not be null");
    this.functor = Objects.requireNonNull(functor, "functor must not be null");
  }

  // ===== Factory Methods =====

  /**
   * Creates a FreePath containing a pure value.
   *
   * @param value the value to wrap; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the value type
   * @return a FreePath containing the value
   * @throws NullPointerException if value or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> pure(
      A value, Functor<F> functor) {
    Objects.requireNonNull(value, "value must not be null");
    Objects.requireNonNull(functor, "functor must not be null");
    return new FreePath<>(Free.pure(value), functor);
  }

  /**
   * Lifts a functor value into FreePath.
   *
   * <p>This is the primary way to create DSL instructions. The functor value represents a single
   * operation in your DSL.
   *
   * @param fa the functor value to lift; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the result type
   * @return a FreePath containing the lifted instruction
   * @throws NullPointerException if fa or functor is null
   */
  @SuppressWarnings("migration-nudge") // the ergonomic layer the nudge points at
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> liftF(
      Kind<F, A> fa, Functor<F> functor) {
    Objects.requireNonNull(fa, "fa must not be null");
    Objects.requireNonNull(functor, "functor must not be null");
    return new FreePath<>(Free.liftF(fa, functor), functor);
  }

  /**
   * Creates a FreePath from an existing Free monad.
   *
   * @param free the Free monad to wrap; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the value type
   * @return a FreePath wrapping the Free monad
   * @throws NullPointerException if free or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> of(
      Free<F, A> free, Functor<F> functor) {
    return new FreePath<>(free, functor);
  }

  // ===== Interpretation =====

  /**
   * Interprets this FreePath into a target monad using a natural transformation.
   *
   * <p>The natural transformation converts each instruction in F to the target monad G. It
   * interprets as {@link Free#foldMap(Natural, Monad)} does.
   *
   * @param interpreter natural transformation from F to G; must not be null
   * @param targetMonad the target monad instance; must not be null
   * @param <G> the target monad witness type
   * @return a GenericPath containing the interpreted result
   * @throws NullPointerException if interpreter or targetMonad is null
   */
  public <G extends WitnessArity<TypeArity.Unary>> GenericPath<G, A> foldMap(
      Natural<F, G> interpreter, Monad<G> targetMonad) {
    Objects.requireNonNull(interpreter, "interpreter must not be null");
    Objects.requireNonNull(targetMonad, "targetMonad must not be null");
    Kind<G, A> result = free.foldMap(interpreter, targetMonad);
    return GenericPath.of(result, targetMonad);
  }

  /**
   * Interprets this FreePath with a {@link NaturalTransformation}, as {@link #foldMap(Natural,
   * Monad)} does.
   *
   * @param interpreter natural transformation from F to G; must not be null
   * @param targetMonad the target monad instance; must not be null
   * @param <G> the target monad witness type
   * @return a GenericPath containing the interpreted result
   * @throws NullPointerException if interpreter or targetMonad is null
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. A {@code NaturalTransformation} is a
   *     {@link Natural}, so pass it to {@link #foldMap(Natural, Monad)}. The {@code
   *     MigrateDeprecationsTo0_7_0} recipe in {@code hkj-openrewrite} renames each call.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // takes the deprecated type until its removal
  public <G extends WitnessArity<TypeArity.Unary>> GenericPath<G, A> foldMapWith(
      NaturalTransformation<F, G> interpreter, Monad<G> targetMonad) {
    return foldMap(interpreter, targetMonad);
  }

  /**
   * Returns the underlying Free monad.
   *
   * @return the wrapped Free monad
   */
  public Free<F, A> toFree() {
    return free;
  }

  /**
   * Returns the underlying computation as a {@link Kind} at the {@code FreeKind.Witness<F>} level.
   *
   * <p>This is useful for integration with the HKT monad infrastructure, such as {@link
   * org.higherkindedj.hkt.free.FreeMonad FreeMonad} and {@link
   * org.higherkindedj.hkt.expression.ForPath ForPath} comprehensions.
   *
   * @return the widened Kind representation of the underlying Free monad
   */
  public Kind<FreeKind.Witness<F>, A> runKind() {
    return FreeKindHelper.FREE.widen(free);
  }

  /**
   * Returns the Functor instance for this FreePath.
   *
   * @return the Functor instance
   */
  public Functor<F> functor() {
    return functor;
  }

  // ===== Composable Implementation =====

  @Override
  public <B> FreePath<F, B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new FreePath<>(
        free.map(a -> Objects.requireNonNull(mapper.apply(a), "mapper must not return null")),
        functor);
  }

  @Override
  public FreePath<F, A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    return map(
        a -> {
          consumer.accept(a);
          return a;
        });
  }

  // ===== Combinable Implementation =====

  @Override
  @SuppressWarnings("unchecked")
  public <B, C> FreePath<F, C> zipWith(
      Combinable<? extends FreePath<F, ?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof FreePath<?, ?> otherFree)) {
      throw PathTypeMismatch.ZIP_WITH.exception(FreePath.class, other);
    }

    FreePath<F, B> typedOther = (FreePath<F, B>) otherFree;
    return via(
        a ->
            typedOther.map(
                b ->
                    Objects.requireNonNull(combiner.apply(a, b), "combiner must not return null")));
  }

  /**
   * Combines this FreePath with two others using a ternary function.
   *
   * <p>The three computations stay suspended until the program is interpreted, so the combine is
   * stack-safe.
   *
   * @param second the second FreePath; must not be null
   * @param third the third FreePath; must not be null
   * @param combiner the function to combine the three values; must not be null, and must not return
   *     null
   * @param <B> the type of the second value
   * @param <C> the type of the third value
   * @param <D> the type of the combined result
   * @return a FreePath containing the combined result
   * @throws NullPointerException if any argument is null
   */
  public <B, C, D> FreePath<F, D> zipWith3(
      FreePath<F, B> second,
      FreePath<F, C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    return via(
        a ->
            second.via(
                b ->
                    third.map(
                        c ->
                            Objects.requireNonNull(
                                combiner.apply(a, b, c), "combiner must not return null"))));
  }

  // ===== Chainable Implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code FreePath} over the same functor {@code F}; another kind of
   * Path or functor does not compile.
   */
  @Override
  @SuppressWarnings("unchecked")
  public <B> FreePath<F, B> via(
      Function<? super A, ? extends Chainable<? extends FreePath<F, ?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    Free<F, B> flatMapped =
        free.flatMap(
            a -> {
              Chainable<? extends FreePath<F, ?>, B> result = mapper.apply(a);
              Objects.requireNonNull(result, "mapper must not return null");

              if (!(result instanceof FreePath<?, ?> fp)) {
                throw PathTypeMismatch.VIA.exception(FreePath.class, result);
              }
              return ((FreePath<F, B>) fp).free;
            });
    return new FreePath<>(flatMapped, functor);
  }

  @Override
  public <B> FreePath<F, B> then(
      Supplier<? extends Chainable<? extends FreePath<F, ?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return via(
        _ -> {
          Chainable<? extends FreePath<F, ?>, B> result = supplier.get();
          Objects.requireNonNull(result, "supplier must not return null");
          if (!(result instanceof FreePath<?, ?>)) {
            throw PathTypeMismatch.THEN.exception(FreePath.class, result);
          }
          return result;
        });
  }

  // ===== Error Recovery =====

  /**
   * Wraps this FreePath with typed error recovery. During interpretation, if the target monad is a
   * {@link org.higherkindedj.hkt.MonadError MonadError}, the handler is invoked when an error of
   * the specified type occurs. If the target monad is not a {@code MonadError}, the handler is
   * silently ignored.
   *
   * @param errorType The class of errors to catch
   * @param handler The recovery function, returning a new FreePath
   * @param <E> The error type
   * @return A new FreePath with error recovery
   */
  public <E> FreePath<F, A> handleError(
      Class<E> errorType, Function<? super E, ? extends FreePath<F, A>> handler) {
    Objects.requireNonNull(errorType, "errorType must not be null");
    Objects.requireNonNull(handler, "handler must not be null");
    Free<F, A> recovered =
        free.handleError(
            errorType,
            e -> {
              FreePath<F, A> result = handler.apply(e);
              Objects.requireNonNull(result, "handler must not return null");
              return result.toFree();
            });
    return new FreePath<>(recovered, functor);
  }

  /**
   * Wraps this FreePath with catch-all error recovery using {@link Throwable}. During
   * interpretation, if the target monad is a {@link org.higherkindedj.hkt.MonadError MonadError}
   * with {@code Throwable} error type, the handler is invoked on any failure.
   *
   * @param handler The recovery function, mapping the error to a pure value; it must not return
   *     null
   * @return A new FreePath with error recovery
   */
  public FreePath<F, A> recover(Function<? super Throwable, ? extends A> handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    return handleError(
        Throwable.class,
        e ->
            FreePath.pure(
                Objects.requireNonNull(handler.apply(e), "handler must not return null"), functor));
  }

  /**
   * Wraps this FreePath with a fallback program that is used if this one fails.
   *
   * @param fallback Supplier of the fallback FreePath
   * @return A new FreePath that falls back on error
   */
  public FreePath<F, A> orElse(Supplier<? extends FreePath<F, A>> fallback) {
    Objects.requireNonNull(fallback, "fallback must not be null");
    return handleError(
        Throwable.class,
        _ -> {
          FreePath<F, A> fb = fallback.get();
          Objects.requireNonNull(fb, "fallback must not return null");
          return fb;
        });
  }

  /**
   * Captures the outcome of this FreePath as an {@link Either}, where a {@link Either.Left Left}
   * contains the error and a {@link Either.Right Right} contains the successful value.
   *
   * <p>During interpretation, if the target monad is a {@link org.higherkindedj.hkt.MonadError
   * MonadError}, any error is captured as a {@code Left}, except where that monad lets an error
   * through its {@code handleErrorWith}: a {@code VTask} target lets an interrupt through. If the
   * target monad is not a {@code MonadError}, the result is always a {@code Right} (the handler is
   * silently ignored). A {@code Right} always holds a value, so a program that returns null fails
   * with a {@link NullPointerException}, which a {@code VTask} target captures as a {@code Left}. A
   * {@code Try} or {@code Either} target cannot hold a null value at any step: an {@code Either}
   * target throws, and a {@code Try} target captures the exception its own {@code of} raises as a
   * {@code Left}.
   *
   * @return A new FreePath producing {@code Either<Throwable, A>}
   */
  public FreePath<F, Either<Throwable, A>> attempt() {
    // Map the success path to Right
    FreePath<F, Either<Throwable, A>> rightPath =
        this.map(
            a ->
                Either.right(
                    Objects.requireNonNull(
                        a, "the program returned null, and a Right always holds a value")));
    // Handle errors by wrapping them in Left
    return rightPath.handleError(Throwable.class, e -> FreePath.pure(Either.left(e), functor));
  }

  // ===== Object Methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof FreePath<?, ?> other)) return false;
    return free.equals(other.free);
  }

  @Override
  public int hashCode() {
    return free.hashCode();
  }

  @Override
  public String toString() {
    return "FreePath(" + free + ")";
  }
}
