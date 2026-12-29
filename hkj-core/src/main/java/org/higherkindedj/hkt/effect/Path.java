// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Functor;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.spi.PathRegistry;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.free.Free;
import org.higherkindedj.hkt.free_ap.FreeAp;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.lazy.Lazy;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.reader.Reader;
import org.higherkindedj.hkt.state.State;
import org.higherkindedj.hkt.trampoline.Trampoline;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamReactive;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.writer.Writer;
import org.jspecify.annotations.Nullable;

/**
 * Factory class for creating Effect Path instances.
 *
 * <p>This is the primary entry point for the Effect Path API. It provides static factory methods
 * for creating path instances from raw values, existing effect types, or deferred computations.
 *
 * <h2>Creating MaybePath instances</h2>
 *
 * <pre>{@code
 * MaybePath<String> fromValue = Path.just("hello");
 * MaybePath<String> empty = Path.nothing();
 * MaybePath<String> fromNullable = Path.maybe(nullableValue);
 * MaybePath<User> fromMaybe = Path.maybe(userRepo.findById(id));
 * MaybePath<User> fromOptional = Path.maybe(jpaUsers.findById(id));
 * }</pre>
 *
 * <h2>Creating EitherPath instances</h2>
 *
 * <pre>{@code
 * EitherPath<Error, User> success = Path.right(user);
 * EitherPath<Error, User> failure = Path.left(Error.notFound());
 * EitherPath<Error, User> fromEither = Path.either(someEither);
 * }</pre>
 *
 * <h2>Creating TryPath instances</h2>
 *
 * <pre>{@code
 * TryPath<Integer> fromSupplier = Path.tryOf(() -> Integer.parseInt("42"));
 * TryPath<Integer> success = Path.success(42);
 * TryPath<Integer> failure = Path.failure(new IOException("Not found"));
 * TryPath<Config> fromTry = Path.tryPath(someTry);
 * }</pre>
 *
 * <h2>Creating IOPath instances</h2>
 *
 * <pre>{@code
 * IOPath<String> deferred = Path.ioCallable(() -> Files.readString(path));
 * IOPath<Unit> action = Path.ioRunnable(() -> System.out.println("Hello"));
 * IOPath<Integer> pure = Path.ioPure(42);
 * IOPath<Config> fromIO = Path.ioPath(someIO);
 * }</pre>
 *
 * <h2>Creating VTaskPath instances</h2>
 *
 * <pre>{@code
 * VTaskPath<String> deferred = Path.vtask(() -> Files.readString(path));
 * VTaskPath<Unit> action = Path.vtaskExec(() -> System.out.println("Hello"));
 * VTaskPath<Integer> pure = Path.vtaskPure(42);
 * VTaskPath<Config> failed = Path.vtaskFail(new IOException("Not found"));
 * VTaskPath<Config> fromVTask = Path.vtaskPath(someVTask);
 * }</pre>
 *
 * <h2>Creating VResultPath instances</h2>
 *
 * <pre>{@code
 * VResultPath<Error, Order> deferred = Path.vresultDefer(() -> orderService.load(orderId));
 * VResultPath<Error, Order> success = Path.vresultRight(order);
 * VResultPath<Error, Order> failure = Path.vresultLeft(Error.notFound(orderId));
 * VResultPath<Error, Order> fromEither = Path.vresultEither(someEither);
 * VResultPath<Error, Order> fromVTask = Path.vresult(someVTask);
 * }</pre>
 *
 * <h2>Creating ValidationPath instances</h2>
 *
 * <pre>{@code
 * ValidationPath<List<Error>, User> success = Path.valid(user, Semigroups.list());
 * ValidationPath<List<Error>, User> failure = Path.invalid(errors, Semigroups.list());
 * ValidationPath<List<Error>, User> fromValidated = Path.validated(v, Semigroups.list());
 * }</pre>
 *
 * <h2>Creating IdPath instances</h2>
 *
 * <pre>{@code
 * IdPath<User> path = Path.id(user);
 * IdPath<User> fromId = Path.idPath(Id.of(user));
 * }</pre>
 *
 * <h2>Creating OptionalPath instances</h2>
 *
 * <pre>{@code
 * OptionalPath<User> path = Path.optional(Optional.of(user));
 * OptionalPath<User> present = Path.present(user);
 * OptionalPath<User> absent = Path.absent();
 * }</pre>
 *
 * <h2>Creating GenericPath instances</h2>
 *
 * <pre>{@code
 * GenericPath<CustomKind.Witness, User> path = Path.generic(kindValue, customMonad);
 * GenericPath<CustomKind.Witness, User> pure = Path.genericPure(user, customMonad);
 * }</pre>
 *
 * @see MaybePath
 * @see EitherPath
 * @see TryPath
 * @see IOPath
 * @see VTaskPath
 * @see VResultPath
 * @see ValidationPath
 * @see IdPath
 * @see OptionalPath
 * @see GenericPath
 * @see ReaderPath
 * @see WithStatePath
 * @see WriterPath
 * @see LazyPath
 * @see CompletableFuturePath
 * @see NonDetPath
 * @see StreamPath
 * @see VStreamPath
 * @see TrampolinePath
 * @see FreePath
 * @see FreeApPath
 */
public final class Path {

  private Path() {
    // Utility class - no instantiation
  }

  // ===== MaybePath factory methods =====

  /**
   * Creates a MaybePath containing the given non-null value.
   *
   * @param value the value to wrap; must not be null
   * @param <A> the type of the value
   * @return a MaybePath containing the value
   * @throws NullPointerException if value is null
   */
  public static <A> MaybePath<A> just(A value) {
    return new MaybePath<>(Maybe.just(value));
  }

  /**
   * Creates an empty MaybePath.
   *
   * @param <A> the phantom type of the absent value
   * @return an empty MaybePath
   */
  public static <A> MaybePath<A> nothing() {
    return new MaybePath<>(Maybe.nothing());
  }

  /**
   * Creates a MaybePath from a nullable value.
   *
   * <p>If the value is non-null, returns a MaybePath containing it. If the value is null, returns
   * an empty MaybePath. A value whose static type is {@link Optional} or {@link Maybe} goes to the
   * overload for that type, which unwraps it, and so does one whose type variable is bounded by
   * either. One typed as {@code Object} or an unbounded type variable is held as it is.
   *
   * @param value the possibly-null value
   * @param <A> the type of the value
   * @return a MaybePath that is Just if value is non-null, Nothing otherwise
   */
  public static <A> MaybePath<A> maybe(@Nullable A value) {
    return new MaybePath<>(Maybe.fromNullable(value));
  }

  /**
   * Creates a MaybePath from an existing Maybe.
   *
   * @param maybe the Maybe to wrap; must not be null
   * @param <A> the type of the value
   * @return a MaybePath wrapping the Maybe
   * @throws NullPointerException if maybe is null
   */
  public static <A> MaybePath<A> maybe(Maybe<A> maybe) {
    Objects.requireNonNull(maybe, "maybe must not be null");
    return new MaybePath<>(maybe);
  }

  /**
   * Creates a MaybePath from an {@link Optional}, such as a repository's {@code findById} gives.
   *
   * <p>A present value becomes a Just, and an empty Optional becomes Nothing, so the path holds the
   * value and not the Optional. {@link #optional(Optional)} gives an {@link OptionalPath} instead,
   * and {@link #just(Object)} holds the Optional itself as the value.
   *
   * @param optional the Optional to convert; must not be null
   * @param <A> the type of the value
   * @return a MaybePath that is Just if the Optional is present, Nothing otherwise
   * @throws NullPointerException if optional is null
   */
  public static <A> MaybePath<A> maybe(Optional<A> optional) {
    Objects.requireNonNull(optional, "optional must not be null");
    return new MaybePath<>(Maybe.fromOptional(optional));
  }

  // ===== EitherPath factory methods =====

  /**
   * Creates an EitherPath containing a Right (success) value.
   *
   * <p>A Right always holds a value. For a step that succeeds with nothing to return, pass {@link
   * Unit#INSTANCE}.
   *
   * @param value the success value; must not be null
   * @param <E> the error type (phantom)
   * @param <A> the success type
   * @return an EitherPath containing Right
   * @throws NullPointerException if value is null
   */
  public static <E, A> EitherPath<E, A> right(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new EitherPath<>(Either.right(value));
  }

  /**
   * Creates an EitherPath containing a Left (error) value.
   *
   * @param error the error value; must not be null
   * @param <E> the error type
   * @param <A> the success type (phantom)
   * @return an EitherPath containing Left
   * @throws NullPointerException if error is null
   */
  public static <E, A> EitherPath<E, A> left(E error) {
    Objects.requireNonNull(error, "error must not be null");
    return new EitherPath<>(Either.left(error));
  }

  /**
   * Creates an EitherPath from an existing Either.
   *
   * <p>EitherPath is eager, so its resilience combinators are <em>static step combinators</em> on
   * {@link EitherPath} (e.g. {@code EitherPath.withRetry(() -> step(), retryOn, policy)}) rather
   * than instance methods - see the {@link EitherPath} class documentation.
   *
   * @param either the Either to wrap; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return an EitherPath wrapping the Either
   * @throws NullPointerException if either is null
   */
  public static <E, A> EitherPath<E, A> either(Either<E, A> either) {
    return new EitherPath<>(Objects.requireNonNull(either, "either must not be null"));
  }

  // ===== EitherOrBothPath factory methods =====

  /**
   * Creates an {@link EitherOrBothPath} containing a {@code Right} (clean success) value.
   *
   * @param value the success value; must not be null
   * @param semigroup the semigroup for combining warnings; must not be null
   * @param <L> the warning type (phantom for a {@code Right})
   * @param <A> the success type
   * @return an EitherOrBothPath containing {@code Right}
   * @throws NullPointerException if value or semigroup is null
   */
  public static <L, A> EitherOrBothPath<L, A> right(A value, Semigroup<L> semigroup) {
    return new EitherOrBothPath<>(EitherOrBoth.right(value), semigroup);
  }

  /**
   * Creates an {@link EitherOrBothPath} containing a {@code Left} (fatal failure) value.
   *
   * @param error the warning/error value; must not be null
   * @param semigroup the semigroup for combining warnings; must not be null
   * @param <L> the warning type
   * @param <A> the success type (phantom for a {@code Left})
   * @return an EitherOrBothPath containing {@code Left}
   * @throws NullPointerException if error or semigroup is null
   */
  public static <L, A> EitherOrBothPath<L, A> left(L error, Semigroup<L> semigroup) {
    return new EitherOrBothPath<>(EitherOrBoth.left(error), semigroup);
  }

  /**
   * Creates an {@link EitherOrBothPath} containing a {@code Both} (success with warnings).
   *
   * @param warnings the warning value; must not be null
   * @param value the success value; must not be null
   * @param semigroup the semigroup for combining warnings; must not be null
   * @param <L> the warning type
   * @param <A> the success type
   * @return an EitherOrBothPath containing {@code Both}
   * @throws NullPointerException if any argument is null
   */
  public static <L, A> EitherOrBothPath<L, A> both(L warnings, A value, Semigroup<L> semigroup) {
    return new EitherOrBothPath<>(EitherOrBoth.both(warnings, value), semigroup);
  }

  /**
   * Creates an {@link EitherOrBothPath} from an existing {@link EitherOrBoth}.
   *
   * @param value the value to wrap; must not be null
   * @param semigroup the semigroup for combining warnings; must not be null
   * @param <L> the warning type
   * @param <A> the success type
   * @return an EitherOrBothPath wrapping the value
   * @throws NullPointerException if value or semigroup is null
   */
  public static <L, A> EitherOrBothPath<L, A> eitherOrBoth(
      EitherOrBoth<L, A> value, Semigroup<L> semigroup) {
    Objects.requireNonNull(value, "value must not be null");
    return new EitherOrBothPath<>(value, semigroup);
  }

  // These bake in NonEmptyList.semigroup() so the common warning-accumulating case needs no
  // explicit Semigroup argument and no manual List.of(...) wrapping.

  /**
   * Creates a {@code Right} {@link EitherOrBothPath} whose warning channel is a {@link
   * NonEmptyList}, using {@code NonEmptyList.semigroup()} for accumulation.
   *
   * @param value the success value; must not be null
   * @param <E> the element type of the warning {@code NonEmptyList}
   * @param <A> the success type
   * @return a {@code Right} {@code EitherOrBothPath<NonEmptyList<E>, A>}
   */
  public static <E, A> EitherOrBothPath<NonEmptyList<E>, A> rightNel(A value) {
    return new EitherOrBothPath<>(EitherOrBoth.right(value), NonEmptyList.semigroup());
  }

  /**
   * Creates a {@code Left} {@link EitherOrBothPath} from a single error wrapped in a singleton
   * {@link NonEmptyList}, using {@code NonEmptyList.semigroup()} for accumulation.
   *
   * @param error the error; must not be null
   * @param <E> the element type of the warning {@code NonEmptyList}
   * @param <A> the success type (phantom)
   * @return a {@code Left} {@code EitherOrBothPath<NonEmptyList<E>, A>}, non-empty by construction
   */
  public static <E, A> EitherOrBothPath<NonEmptyList<E>, A> leftNel(E error) {
    return new EitherOrBothPath<>(
        EitherOrBoth.left(NonEmptyList.single(error)), NonEmptyList.semigroup());
  }

  /**
   * Creates a {@code Both} {@link EitherOrBothPath} from a single warning wrapped in a singleton
   * {@link NonEmptyList} plus a success value, using {@code NonEmptyList.semigroup()} for
   * accumulation.
   *
   * @param warning the warning; must not be null
   * @param value the success value; must not be null
   * @param <E> the element type of the warning {@code NonEmptyList}
   * @param <A> the success type
   * @return a {@code Both} {@code EitherOrBothPath<NonEmptyList<E>, A>}, non-empty by construction
   */
  public static <E, A> EitherOrBothPath<NonEmptyList<E>, A> bothNel(E warning, A value) {
    return new EitherOrBothPath<>(
        EitherOrBoth.both(NonEmptyList.single(warning), value), NonEmptyList.semigroup());
  }

  // ===== TryPath factory methods =====

  /**
   * Creates a TryPath by executing the given supplier.
   *
   * <p>If the supplier completes normally, returns a success TryPath. If the supplier throws, the
   * exception is captured in a failure TryPath, and a supplier that returns null gives a failure
   * holding a {@link NullPointerException}, since a success always holds a value.
   *
   * @param supplier the computation to execute; must not be null
   * @param <A> the type of the result
   * @return a TryPath containing the result or exception
   * @throws NullPointerException if supplier is null
   */
  public static <A> TryPath<A> tryOf(Supplier<? extends A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new TryPath<>(Try.of(supplier));
  }

  /**
   * Creates a successful TryPath containing the given value.
   *
   * <p>A Success always holds a value. For a step that succeeds with nothing to return, pass {@link
   * Unit#INSTANCE}.
   *
   * @param value the success value; must not be null
   * @param <A> the type of the value
   * @return a success TryPath
   * @throws NullPointerException if value is null
   */
  public static <A> TryPath<A> success(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new TryPath<>(Try.success(value));
  }

  /**
   * Creates a failure TryPath containing the given exception.
   *
   * @param exception the exception; must not be null
   * @param <A> the phantom type of the success value
   * @return a failure TryPath
   * @throws NullPointerException if exception is null
   */
  public static <A> TryPath<A> failure(Throwable exception) {
    Objects.requireNonNull(exception, "exception must not be null");
    return new TryPath<>(Try.failure(exception));
  }

  /**
   * Creates a TryPath from an existing Try.
   *
   * @param tryValue the Try to wrap; must not be null
   * @param <A> the type of the value
   * @return a TryPath wrapping the Try
   * @throws NullPointerException if tryValue is null
   */
  public static <A> TryPath<A> tryPath(Try<A> tryValue) {
    Objects.requireNonNull(tryValue, "tryValue must not be null");
    return new TryPath<>(tryValue);
  }

  // ===== IOPath factory methods =====

  /**
   * Creates an IOPath with a deferred computation.
   *
   * <p>The supplier is not executed until {@link IOPath#unsafeRun()} or {@link IOPath#runSafe()} is
   * called. An IO always gives a value, so a supplier that returns null fails the path with a
   * {@link NullPointerException} when it runs; for a step with nothing to return, use {@link
   * #ioRunnable(Runnable)}.
   *
   * @param supplier the computation to defer; must not be null, and must not return null
   * @param <A> the type of the result
   * @return an IOPath representing the deferred computation
   * @throws NullPointerException if supplier is null
   */
  public static <A> IOPath<A> io(Supplier<A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new IOPath<>(
        IO.delay(() -> Objects.requireNonNull(supplier.get(), "supplier must not return null")));
  }

  /**
   * Defers a call that may throw a checked exception. Use {@link IOPath#runSafe()} to capture the
   * original exception or {@link IOPath#handleError} to recover from it.
   *
   * @param callable the call to defer
   * @param <A> the result type
   * @return the deferred path
   * @throws NullPointerException if the callable is null
   * @since 0.7.0
   */
  public static <A> IOPath<A> ioCallable(Callable<A> callable) {
    return new IOPath<>(IO.fromCallable(callable));
  }

  /**
   * Creates an IOPath that executes a side-effecting runnable.
   *
   * <p>The runnable is not executed until {@link IOPath#unsafeRun()} or {@link IOPath#runSafe()} is
   * called.
   *
   * @param runnable the side effect to defer; must not be null
   * @return an IOPath that produces Unit when run
   * @throws NullPointerException if runnable is null
   */
  public static IOPath<Unit> ioRunnable(Runnable runnable) {
    Objects.requireNonNull(runnable, "runnable must not be null");
    return new IOPath<>(IO.fromRunnable(runnable));
  }

  /**
   * Creates an IOPath containing a pure value.
   *
   * <p>The value is already computed; no side effects occur when this IOPath is run. For a step
   * with nothing to return, pass {@link Unit#INSTANCE}.
   *
   * @param value the value to wrap; must not be null
   * @param <A> the type of the value
   * @return an IOPath that immediately produces the value when run
   * @throws NullPointerException if value is null
   */
  public static <A> IOPath<A> ioPure(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new IOPath<>(IO.delay(() -> value));
  }

  /**
   * Creates an IOPath from an existing IO.
   *
   * @param io the IO to wrap; must not be null
   * @param <A> the type of the value
   * @return an IOPath wrapping the IO
   * @throws NullPointerException if io is null
   */
  public static <A> IOPath<A> ioPath(IO<A> io) {
    Objects.requireNonNull(io, "io must not be null");
    return new IOPath<>(io);
  }

  // ===== VTaskPath factory methods =====

  /**
   * Creates a VTaskPath with a deferred computation, which may block or throw a checked exception.
   *
   * <p>The callable is not executed until {@link VTaskPath#unsafeRun()} or {@link
   * VTaskPath#runSafe()} is called. A VTask always gives a value, so a callable that returns null
   * fails the path with a {@link NullPointerException} when it runs; for a step with nothing to
   * return, use {@link #vtaskExec(Runnable)}.
   *
   * @param callable the computation to defer; must not be null, and must not return null
   * @param <A> the type of the result
   * @return a VTaskPath representing the deferred computation
   * @throws NullPointerException if callable is null
   */
  public static <A> VTaskPath<A> vtask(Callable<A> callable) {
    Objects.requireNonNull(callable, "callable must not be null");
    return new DefaultVTaskPath<>(VTask.of(callable));
  }

  /**
   * Creates a VTaskPath that executes a side-effecting runnable.
   *
   * <p>The runnable is not executed until {@link VTaskPath#unsafeRun()} or {@link
   * VTaskPath#runSafe()} is called.
   *
   * @param runnable the side effect to defer; must not be null
   * @return a VTaskPath that produces Unit when run
   * @throws NullPointerException if runnable is null
   */
  public static VTaskPath<Unit> vtaskExec(Runnable runnable) {
    Objects.requireNonNull(runnable, "runnable must not be null");
    return new DefaultVTaskPath<>(VTask.exec(runnable));
  }

  /**
   * Creates a VTaskPath containing a pure value.
   *
   * <p>The value is already computed; no side effects occur when this VTaskPath is run. For a step
   * with nothing to return, pass {@link Unit#INSTANCE}.
   *
   * @param value the value to wrap; must not be null
   * @param <A> the type of the value
   * @return a VTaskPath that immediately produces the value when run
   * @throws NullPointerException if value is null
   */
  public static <A> VTaskPath<A> vtaskPure(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new DefaultVTaskPath<>(VTask.succeed(value));
  }

  /**
   * Creates a failed VTaskPath containing the given exception.
   *
   * @param exception the exception; must not be null
   * @param <A> the phantom type of the success value
   * @return a failed VTaskPath
   * @throws NullPointerException if exception is null
   */
  public static <A> VTaskPath<A> vtaskFail(Throwable exception) {
    Objects.requireNonNull(exception, "exception must not be null");
    return new DefaultVTaskPath<>(VTask.fail(exception));
  }

  /**
   * Creates a VTaskPath from an existing VTask.
   *
   * @param vtask the VTask to wrap; must not be null
   * @param <A> the type of the value
   * @return a VTaskPath wrapping the VTask
   * @throws NullPointerException if vtask is null
   */
  public static <A> VTaskPath<A> vtaskPath(VTask<A> vtask) {
    Objects.requireNonNull(vtask, "vtask must not be null");
    return new DefaultVTaskPath<>(vtask);
  }

  // ===== VResultPath factory methods =====

  /**
   * Creates a VResultPath from an existing {@code VTask<Either<E, A>>} carrier.
   *
   * @param task the carrier to wrap; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return a VResultPath wrapping the carrier
   * @throws NullPointerException if task is null
   */
  public static <E, A> VResultPath<E, A> vresult(VTask<Either<E, A>> task) {
    return VResultPath.fromVTask(task);
  }

  /**
   * Creates a VResultPath from an already-computed Either.
   *
   * @param either the Either to lift; must not be null
   * @param <E> the error type
   * @param <A> the success type
   * @return a VResultPath that immediately produces the Either when run
   * @throws NullPointerException if either is null
   */
  public static <E, A> VResultPath<E, A> vresultEither(Either<E, A> either) {
    return VResultPath.fromEither(either);
  }

  /**
   * Creates a successful VResultPath containing the given value.
   *
   * <p>A Right always holds a value. For a step that succeeds with nothing to return, pass {@link
   * Unit#INSTANCE}.
   *
   * @param value the success value; must not be null
   * @param <E> the phantom error type
   * @param <A> the success type
   * @return a VResultPath that immediately produces {@code Right(value)} when run
   * @throws NullPointerException if value is null
   */
  public static <E, A> VResultPath<E, A> vresultRight(A value) {
    return VResultPath.pure(value);
  }

  /**
   * Creates a failed VResultPath containing the given typed error.
   *
   * @param error the error value; must not be null
   * @param <E> the error type
   * @param <A> the phantom success type
   * @return a VResultPath that immediately produces {@code Left(error)} when run
   * @throws NullPointerException if error is null
   */
  public static <E, A> VResultPath<E, A> vresultLeft(E error) {
    return VResultPath.raiseError(error);
  }

  /**
   * Creates a VResultPath from a deferred computation that produces an Either.
   *
   * <p>The supplier is not invoked until the path is run.
   *
   * @param supplier the deferred computation; must not be null and must not return null
   * @param <E> the error type
   * @param <A> the success type
   * @return a VResultPath representing the deferred computation
   * @throws NullPointerException if supplier is null
   */
  public static <E, A> VResultPath<E, A> vresultDefer(Supplier<Either<E, A>> supplier) {
    return VResultPath.defer(supplier);
  }

  // ===== ValidationPath factory methods =====

  /**
   * Creates a valid ValidationPath containing the given value.
   *
   * @param value the success value
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @param <A> the value type
   * @return a valid ValidationPath
   * @throws NullPointerException if semigroup is null
   */
  public static <E, A> ValidationPath<E, A> valid(A value, Semigroup<E> semigroup) {
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return new ValidationPath<>(Validated.valid(value), semigroup);
  }

  /**
   * Creates an invalid ValidationPath containing the given error.
   *
   * @param error the error value; must not be null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @param <A> the phantom type of the success value
   * @return an invalid ValidationPath
   * @throws NullPointerException if error or semigroup is null
   */
  public static <E, A> ValidationPath<E, A> invalid(E error, Semigroup<E> semigroup) {
    Objects.requireNonNull(error, "error must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return new ValidationPath<>(Validated.invalid(error), semigroup);
  }

  /**
   * Creates a ValidationPath from an existing Validated.
   *
   * @param validated the Validated to wrap; must not be null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @param <A> the value type
   * @return a ValidationPath wrapping the Validated
   * @throws NullPointerException if validated or semigroup is null
   */
  public static <E, A> ValidationPath<E, A> validated(
      Validated<E, A> validated, Semigroup<E> semigroup) {
    Objects.requireNonNull(validated, "validated must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");
    return new ValidationPath<>(validated, semigroup);
  }

  // ===== NonEmptyList-channel ValidationPath factory methods =====
  // These bake in NonEmptyList.semigroup() so the common accumulating-validation case needs no
  // explicit Semigroup argument and no manual single-error wrapping.

  /**
   * Creates a valid {@link ValidationPath} whose error channel is a {@link NonEmptyList}, using
   * {@link NonEmptyList#semigroup()} for accumulation.
   *
   * @param value the success value
   * @param <E> the error element type
   * @param <A> the value type
   * @return a valid {@code ValidationPath<NonEmptyList<E>, A>}
   */
  public static <E, A> ValidationPath<NonEmptyList<E>, A> validNel(A value) {
    return new ValidationPath<>(Validated.validNel(value), NonEmptyList.semigroup());
  }

  /**
   * Creates an invalid {@link ValidationPath} from a single error, wrapped in a singleton {@link
   * NonEmptyList} and using {@link NonEmptyList#semigroup()} for accumulation. No explicit {@code
   * Semigroup} and no manual {@code List.of(error)} wrapping required.
   *
   * @param error the sole error; must not be null
   * @param <E> the error element type
   * @param <A> the phantom type of the success value
   * @return an invalid {@code ValidationPath<NonEmptyList<E>, A>} whose error is non-empty by
   *     construction
   * @throws NullPointerException if error is null
   */
  public static <E, A> ValidationPath<NonEmptyList<E>, A> invalidNel(E error) {
    Objects.requireNonNull(error, "error must not be null");
    return new ValidationPath<>(Validated.invalidNel(error), NonEmptyList.semigroup());
  }

  /**
   * Creates a {@link ValidationPath} from an existing {@code Validated} whose error channel is a
   * {@link NonEmptyList}, using {@link NonEmptyList#semigroup()} for accumulation.
   *
   * @param validated the {@code Validated} to wrap; must not be null
   * @param <E> the error element type
   * @param <A> the value type
   * @return a {@code ValidationPath<NonEmptyList<E>, A>} wrapping {@code validated}
   * @throws NullPointerException if validated is null
   */
  public static <E, A> ValidationPath<NonEmptyList<E>, A> validatedNel(
      Validated<NonEmptyList<E>, A> validated) {
    Objects.requireNonNull(validated, "validated must not be null");
    return new ValidationPath<>(validated, NonEmptyList.semigroup());
  }

  /**
   * Opens an open-arity accumulating {@link ValidationPath} assembly: build a value from N
   * independently validated fields, collecting <b>all</b> errors in field-declaration order.
   * Generic in the error payload {@code X}, carried as {@code NonEmptyList<X>} with {@link
   * NonEmptyList#semigroup()} fixed for accumulation.
   *
   * <pre>{@code
   * ValidationPath<NonEmptyList<ConfigError>, Settings> settings =
   *     Path.accumulate()
   *         .and(parseHost(raw.host()))
   *         .and(parsePort(raw.port()))
   *         .apply(Settings::new);
   * }</pre>
   *
   * @return the stateless entry stage
   * @see #fields()
   */
  public static ValidationPathAccum0 accumulate() {
    return ValidationPathAccum0.instance();
  }

  /**
   * Opens a labelled open-arity accumulating {@link ValidationPath} assembly over {@code
   * NonEmptyList<}{@link org.higherkindedj.hkt.validated.FieldError}{@code >}: every bad field is
   * reported at once, each error carrying its path, in field-declaration order.
   *
   * <pre>{@code
   * ValidationPath<NonEmptyList<FieldError>, User> user =
   *     Path.fields()
   *         .field("name", validateName(dto.name()))
   *         .field("email", validateEmail(dto.email()))
   *         .apply(User::new);
   * }</pre>
   *
   * <p>Where the record's constructor may refuse the fields, end with {@code construct(User::new,
   * "not a valid User")} instead of {@code apply}: a {@code RuntimeException} it throws becomes an
   * unlabelled {@code FieldError} on the path rather than escaping.
   *
   * @return the stateless entry stage
   * @see #accumulate()
   */
  public static ValidationPathFields0 fields() {
    return ValidationPathFields0.instance();
  }

  // ===== IdPath factory methods =====

  /**
   * Creates an IdPath containing the given value.
   *
   * <p>An IdPath always holds a value. For a value that may be missing, use {@link #maybe(Object)}.
   *
   * @param value the value to wrap; must not be null
   * @param <A> the type of the value
   * @return an IdPath containing the value
   * @throws NullPointerException if value is null
   */
  public static <A> IdPath<A> id(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new IdPath<>(Id.of(value));
  }

  /**
   * Creates an IdPath from an existing Id.
   *
   * @param id the Id to wrap; must not be null, and must not hold null
   * @param <A> the type of the value
   * @return an IdPath wrapping the Id
   * @throws NullPointerException if id is null, or holds null
   */
  public static <A> IdPath<A> idPath(Id<A> id) {
    Objects.requireNonNull(id, "id must not be null");
    return new IdPath<>(id);
  }

  // ===== OptionalPath factory methods =====

  /**
   * Creates an OptionalPath from a java.util.Optional.
   *
   * @param optional the Optional to wrap; must not be null
   * @param <A> the type of the value
   * @return an OptionalPath wrapping the Optional
   * @throws NullPointerException if optional is null
   */
  public static <A> OptionalPath<A> optional(Optional<A> optional) {
    Objects.requireNonNull(optional, "optional must not be null");
    return new OptionalPath<>(optional);
  }

  /**
   * Creates an OptionalPath containing the given non-null value.
   *
   * @param value the value to wrap; must not be null
   * @param <A> the type of the value
   * @return an OptionalPath containing the value
   * @throws NullPointerException if value is null
   */
  public static <A> OptionalPath<A> present(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new OptionalPath<>(Optional.of(value));
  }

  /**
   * Creates an empty OptionalPath.
   *
   * @param <A> the phantom type of the absent value
   * @return an empty OptionalPath
   */
  public static <A> OptionalPath<A> absent() {
    return new OptionalPath<>(Optional.empty());
  }

  // ===== GenericPath factory methods =====

  /**
   * Creates a GenericPath from a Kind and Monad instance.
   *
   * <p>This is the escape hatch for using custom monads in Path composition.
   *
   * @param value the Kind to wrap; must not be null
   * @param monad the Monad instance; must not be null
   * @param <F> the witness type
   * @param <A> the value type
   * @return a GenericPath wrapping the Kind
   * @throws NullPointerException if value or monad is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> GenericPath<F, A> generic(
      Kind<F, A> value, Monad<F> monad) {
    return GenericPath.of(value, monad);
  }

  /**
   * Creates a GenericPath by lifting a pure value using the Monad's {@code of} method.
   *
   * @param value the value to lift
   * @param monad the Monad instance; must not be null
   * @param <F> the witness type
   * @param <A> the value type
   * @return a GenericPath containing the lifted value
   * @throws NullPointerException if monad is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> GenericPath<F, A> genericPure(
      A value, Monad<F> monad) {
    return GenericPath.pure(value, monad);
  }

  // ===== ReaderPath factory methods =====

  /**
   * Creates a ReaderPath from an existing Reader.
   *
   * @param reader the Reader to wrap; must not be null
   * @param <R> the environment type
   * @param <A> the value type
   * @return a ReaderPath wrapping the Reader
   * @throws NullPointerException if reader is null
   */
  public static <R, A> ReaderPath<R, A> reader(Reader<R, A> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    return new ReaderPath<>(reader);
  }

  /**
   * Creates a ReaderPath that returns a pure value, ignoring the environment.
   *
   * @param value the value to return; must not be null
   * @param <R> the environment type (phantom)
   * @param <A> the value type
   * @return a ReaderPath that always returns the given value
   * @throws NullPointerException if value is null
   */
  public static <R, A> ReaderPath<R, A> readerPure(A value) {
    return ReaderPath.pure(value);
  }

  /**
   * Creates a ReaderPath that returns the entire environment.
   *
   * @param <R> the environment type
   * @return a ReaderPath that returns the environment
   */
  public static <R> ReaderPath<R, R> ask() {
    return ReaderPath.ask();
  }

  /**
   * Creates a ReaderPath that extracts a value from the environment.
   *
   * @param f the function to extract from the environment; must not be null
   * @param <R> the environment type
   * @param <A> the extracted value type
   * @return a ReaderPath that extracts from the environment
   * @throws NullPointerException if f is null
   */
  public static <R, A> ReaderPath<R, A> asks(Function<? super R, ? extends A> f) {
    return ReaderPath.asks(f);
  }

  // ===== WithStatePath factory methods =====

  /**
   * Creates a WithStatePath from an existing State.
   *
   * @param state the State to wrap; must not be null
   * @param <S> the state type
   * @param <A> the value type
   * @return a WithStatePath wrapping the State
   * @throws NullPointerException if state is null
   */
  public static <S, A> WithStatePath<S, A> state(State<S, A> state) {
    Objects.requireNonNull(state, "state must not be null");
    return new WithStatePath<>(state);
  }

  /**
   * Creates a WithStatePath that returns a pure value without modifying state.
   *
   * @param value the value to return; must not be null
   * @param <S> the state type
   * @param <A> the value type
   * @return a WithStatePath that always returns the given value
   * @throws NullPointerException if value is null
   */
  public static <S, A> WithStatePath<S, A> statePure(A value) {
    return WithStatePath.pure(value);
  }

  /**
   * Creates a WithStatePath that returns the current state.
   *
   * @param <S> the state type
   * @return a WithStatePath that returns the state
   */
  public static <S> WithStatePath<S, S> getState() {
    return WithStatePath.get();
  }

  /**
   * Creates a WithStatePath that sets the state.
   *
   * @param newState the new state; must not be null
   * @param <S> the state type
   * @return a WithStatePath that sets the state and returns Unit
   * @throws NullPointerException if newState is null
   */
  public static <S> WithStatePath<S, Unit> setState(S newState) {
    return WithStatePath.set(newState);
  }

  /**
   * Creates a WithStatePath that modifies the state.
   *
   * @param f the function to modify state; must not be null
   * @param <S> the state type
   * @return a WithStatePath that modifies state and returns Unit
   * @throws NullPointerException if f is null
   */
  public static <S> WithStatePath<S, Unit> modifyState(UnaryOperator<S> f) {
    return WithStatePath.modify(f);
  }

  // ===== WriterPath factory methods =====

  /**
   * Creates a WriterPath from an existing Writer.
   *
   * @param writer the Writer to wrap; must not be null
   * @param monoid the Monoid for log accumulation; must not be null
   * @param <W> the log type
   * @param <A> the value type
   * @return a WriterPath wrapping the Writer
   * @throws NullPointerException if writer or monoid is null
   */
  public static <W, A> WriterPath<W, A> writer(Writer<W, A> writer, Monoid<W> monoid) {
    Objects.requireNonNull(writer, "writer must not be null");
    Objects.requireNonNull(monoid, "monoid must not be null");
    return WriterPath.writer(writer.value(), writer.log(), monoid);
  }

  /**
   * Creates a WriterPath with a pure value and empty log.
   *
   * @param value the value to return; must not be null
   * @param monoid the Monoid for log accumulation; must not be null
   * @param <W> the log type
   * @param <A> the value type
   * @return a WriterPath with empty log
   * @throws NullPointerException if value or monoid is null
   */
  public static <W, A> WriterPath<W, A> writerPure(A value, Monoid<W> monoid) {
    return WriterPath.pure(value, monoid);
  }

  /**
   * Creates a WriterPath that only produces log output.
   *
   * @param log the log to produce; must not be null
   * @param monoid the Monoid for log accumulation; must not be null
   * @param <W> the log type
   * @return a WriterPath that produces log and returns Unit
   * @throws NullPointerException if log or monoid is null
   */
  public static <W> WriterPath<W, Unit> tell(W log, Monoid<W> monoid) {
    return WriterPath.tell(log, monoid);
  }

  // ===== LazyPath factory methods =====

  /**
   * Creates a LazyPath from an existing Lazy.
   *
   * @param lazy the Lazy to wrap; must not be null
   * @param <A> the value type
   * @return a LazyPath wrapping the Lazy
   * @throws NullPointerException if lazy is null
   */
  public static <A> LazyPath<A> lazy(Lazy<A> lazy) {
    Objects.requireNonNull(lazy, "lazy must not be null");
    return new LazyPath<>(lazy);
  }

  /**
   * Creates an already-evaluated LazyPath.
   *
   * @param value the value; must not be null
   * @param <A> the value type
   * @return a LazyPath holding the value
   * @throws NullPointerException if value is null
   */
  public static <A> LazyPath<A> lazyNow(A value) {
    return LazyPath.now(value);
  }

  /**
   * Creates a LazyPath that defers computation.
   *
   * @param supplier the computation to defer; must not be null, and must not return null
   * @param <A> the value type
   * @return a LazyPath that defers computation
   * @throws NullPointerException if supplier is null
   */
  public static <A> LazyPath<A> lazyDefer(Supplier<? extends A> supplier) {
    return LazyPath.defer(supplier);
  }

  // ===== CompletableFuturePath factory methods =====

  /**
   * Creates a CompletableFuturePath from an existing CompletableFuture.
   *
   * <p>A CompletableFuturePath always gives a value, so a future that completes with null fails the
   * path with a {@link NullPointerException}. For a future with nothing to return, such as one from
   * {@link CompletableFuture#runAsync(Runnable)}, map its result to {@link Unit#INSTANCE} first.
   * The path holds a future that mirrors the one given: it completes, fails or is cancelled as the
   * given one does, and cancelling it cancels the given one too.
   *
   * @param future the CompletableFuture to wrap; must not be null
   * @param <A> the value type
   * @return a CompletableFuturePath wrapping the future
   * @throws NullPointerException if future is null
   */
  public static <A> CompletableFuturePath<A> future(CompletableFuture<A> future) {
    return CompletableFuturePath.fromFuture(future);
  }

  /**
   * Creates an already-completed CompletableFuturePath.
   *
   * @param value the completed value; must not be null
   * @param <A> the value type
   * @return a completed CompletableFuturePath
   * @throws NullPointerException if value is null
   */
  public static <A> CompletableFuturePath<A> futureCompleted(A value) {
    return CompletableFuturePath.completed(value);
  }

  /**
   * Creates a failed CompletableFuturePath.
   *
   * @param exception the exception; must not be null
   * @param <A> the value type
   * @return a failed CompletableFuturePath
   * @throws NullPointerException if exception is null
   */
  public static <A> CompletableFuturePath<A> futureFailed(Exception exception) {
    return CompletableFuturePath.failed(exception);
  }

  /**
   * Creates a CompletableFuturePath from an async computation.
   *
   * @param supplier the async computation; must not be null, and must not return null
   * @param <A> the value type
   * @return a CompletableFuturePath running asynchronously
   * @throws NullPointerException if supplier is null
   */
  public static <A> CompletableFuturePath<A> futureAsync(Supplier<A> supplier) {
    return CompletableFuturePath.supplyAsync(supplier);
  }

  // ===== NonDetPath factory methods =====

  /**
   * Creates a NonDetPath from an existing List.
   *
   * @param list the list to wrap; must not be null, and must not contain null
   * @param <A> the element type
   * @return a NonDetPath wrapping the list
   * @throws NullPointerException if list is null, or contains null
   */
  public static <A> NonDetPath<A> list(List<A> list) {
    return NonDetPath.of(list);
  }

  /**
   * Creates a NonDetPath from varargs.
   *
   * @param elements the elements; must not be null, and must not contain null
   * @param <A> the element type
   * @return a NonDetPath containing the elements
   * @throws NullPointerException if elements is null, or contains null
   */
  @SafeVarargs
  public static <A> NonDetPath<A> list(A... elements) {
    return NonDetPath.of(elements);
  }

  /**
   * Creates a NonDetPath with a single element.
   *
   * @param value the single element; must not be null
   * @param <A> the element type
   * @return a NonDetPath containing one element
   * @throws NullPointerException if value is null
   */
  public static <A> NonDetPath<A> listPure(A value) {
    return NonDetPath.pure(value);
  }

  /**
   * Creates an empty NonDetPath.
   *
   * @param <A> the element type
   * @return an empty NonDetPath
   */
  public static <A> NonDetPath<A> listEmpty() {
    return NonDetPath.empty();
  }

  // ===== ListPath factory methods =====

  /**
   * Creates a ListPath from a List.
   *
   * <p>ListPath uses positional zipWith semantics (pairs corresponding elements), unlike NonDetPath
   * which uses Cartesian product semantics.
   *
   * @param list the list to wrap; must not be null, and must not contain null
   * @param <A> the element type
   * @return a ListPath wrapping the list
   * @throws NullPointerException if list is null, or contains null
   */
  public static <A> ListPath<A> listPath(List<A> list) {
    return ListPath.of(list);
  }

  /**
   * Creates a ListPath from varargs.
   *
   * @param elements the elements; must not be null, and must not contain null
   * @param <A> the element type
   * @return a ListPath containing the elements
   * @throws NullPointerException if elements is null, or contains null
   */
  @SafeVarargs
  public static <A> ListPath<A> listPath(A... elements) {
    return ListPath.of(elements);
  }

  /**
   * Creates a ListPath with a single element.
   *
   * @param value the single element; must not be null
   * @param <A> the element type
   * @return a ListPath containing one element
   * @throws NullPointerException if value is null
   */
  public static <A> ListPath<A> listPathPure(A value) {
    return ListPath.pure(value);
  }

  /**
   * Creates an empty ListPath.
   *
   * @param <A> the element type
   * @return an empty ListPath
   */
  public static <A> ListPath<A> listPathEmpty() {
    return ListPath.empty();
  }

  /**
   * Creates a ListPath from a range of integers.
   *
   * @param startInclusive the start value (inclusive)
   * @param endExclusive the end value (exclusive)
   * @return a ListPath containing integers in the range
   */
  public static ListPath<Integer> listPathRange(int startInclusive, int endExclusive) {
    return ListPath.range(startInclusive, endExclusive);
  }

  // ===== StreamPath factory methods =====

  /**
   * Creates a StreamPath from an existing Stream.
   *
   * <p>The stream is read completely when this method is called, before any terminal operation. The
   * source must be finite. For very large or infinite sources, use {@link
   * Path#streamIterate(Object, UnaryOperator)}, {@link StreamPath#generate(Supplier)} or {@link
   * StreamPath#fromSupplier(Supplier)} and limit the result with {@link StreamPath#take(long)} or
   * {@link StreamPath#takeWhile(java.util.function.Predicate)}.
   *
   * @param stream the stream to wrap; must not be null, and must not contain null
   * @param <A> the element type
   * @return a StreamPath wrapping the stream
   * @throws NullPointerException if stream is null, or contains null
   */
  public static <A> StreamPath<A> stream(Stream<A> stream) {
    return StreamPath.of(stream);
  }

  /**
   * Creates a StreamPath from a List.
   *
   * @param list the list to stream; must not be null, and must not contain null, which fails the
   *     stream when it is consumed
   * @param <A> the element type
   * @return a StreamPath streaming the list
   * @throws NullPointerException if list is null
   */
  public static <A> StreamPath<A> streamFromList(List<A> list) {
    return StreamPath.fromList(list);
  }

  /**
   * Creates a StreamPath with a single element.
   *
   * @param value the single element; must not be null
   * @param <A> the element type
   * @return a StreamPath containing one element
   * @throws NullPointerException if value is null
   */
  public static <A> StreamPath<A> streamPure(A value) {
    return StreamPath.pure(value);
  }

  /**
   * Creates an empty StreamPath.
   *
   * @param <A> the element type
   * @return an empty StreamPath
   */
  public static <A> StreamPath<A> streamEmpty() {
    return StreamPath.empty();
  }

  /**
   * Creates an infinite StreamPath by iteration.
   *
   * <p><b>Warning:</b> Use {@code take()} to limit infinite streams.
   *
   * @param seed the initial value; must not be null
   * @param f the iteration function; must not be null, and must not return null
   * @param <A> the element type
   * @return an infinite StreamPath
   * @throws NullPointerException if seed or f is null
   */
  public static <A> StreamPath<A> streamIterate(A seed, UnaryOperator<A> f) {
    return StreamPath.iterate(seed, f);
  }

  // ===== VStreamPath factory methods =====

  /**
   * Creates a VStreamPath from an existing VStream.
   *
   * <p>The VStream is wrapped directly; no materialisation occurs.
   *
   * @param stream the VStream to wrap; must not be null
   * @param <A> the element type
   * @return a VStreamPath wrapping the VStream
   * @throws NullPointerException if stream is null
   */
  public static <A> VStreamPath<A> vstream(VStream<A> stream) {
    Objects.requireNonNull(stream, "stream must not be null");
    return new DefaultVStreamPath<>(stream);
  }

  /**
   * Creates a VStreamPath from the given elements.
   *
   * @param elements the elements to include; must not be null, and must not contain null
   * @param <A> the element type
   * @return a VStreamPath containing the elements
   * @throws NullPointerException if elements is null, or contains null
   */
  @SafeVarargs
  public static <A> VStreamPath<A> vstreamOf(A... elements) {
    Objects.requireNonNull(elements, "elements must not be null");
    return new DefaultVStreamPath<>(VStream.of(elements));
  }

  /**
   * Creates a VStreamPath from a list.
   *
   * <p>The list is iterated lazily; it is not copied.
   *
   * @param list the list to stream; must not be null, and must not contain null, which fails the
   *     stream when it is pulled
   * @param <A> the element type
   * @return a VStreamPath streaming the list
   * @throws NullPointerException if list is null
   */
  public static <A> VStreamPath<A> vstreamFromList(List<A> list) {
    Objects.requireNonNull(list, "list must not be null");
    return new DefaultVStreamPath<>(VStream.fromList(list));
  }

  /**
   * Creates a VStreamPath with a single element.
   *
   * @param value the single element; must not be null
   * @param <A> the element type
   * @return a VStreamPath containing one element
   * @throws NullPointerException if value is null
   */
  public static <A> VStreamPath<A> vstreamPure(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new DefaultVStreamPath<>(VStream.of(value));
  }

  /**
   * Creates an empty VStreamPath.
   *
   * @param <A> the element type
   * @return an empty VStreamPath
   */
  public static <A> VStreamPath<A> vstreamEmpty() {
    return new DefaultVStreamPath<>(VStream.empty());
  }

  /**
   * Creates an infinite VStreamPath by iteration.
   *
   * <p><b>Warning:</b> Use {@code take()} to limit infinite streams.
   *
   * @param seed the initial value; must not be null
   * @param f the iteration function; must not be null, and must not return null
   * @param <A> the element type
   * @return an infinite VStreamPath
   * @throws NullPointerException if seed or f is null
   */
  public static <A> VStreamPath<A> vstreamIterate(A seed, UnaryOperator<A> f) {
    Objects.requireNonNull(seed, "seed must not be null");
    Objects.requireNonNull(f, "f must not be null");
    return new DefaultVStreamPath<>(VStream.iterate(seed, f));
  }

  /**
   * Creates an infinite VStreamPath from a supplier.
   *
   * <p><b>Warning:</b> Use {@code take()} to limit infinite streams.
   *
   * @param supplier the element supplier; must not be null, and must not return null
   * @param <A> the element type
   * @return an infinite VStreamPath
   * @throws NullPointerException if supplier is null
   */
  public static <A> VStreamPath<A> vstreamGenerate(Supplier<A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new DefaultVStreamPath<>(VStream.generate(supplier));
  }

  /**
   * Creates a VStreamPath of integers in the range {@code [start, end)}.
   *
   * @param startInclusive the inclusive start of the range
   * @param endExclusive the exclusive end of the range
   * @return a VStreamPath of integers
   */
  public static VStreamPath<Integer> vstreamRange(int startInclusive, int endExclusive) {
    return new DefaultVStreamPath<>(VStream.range(startInclusive, endExclusive));
  }

  /**
   * Creates a VStreamPath by effectful unfolding from an initial state.
   *
   * @param seed the initial state
   * @param f a function producing the next value and state, or empty to complete; must not be null
   * @param <S> the state type
   * @param <A> the element type
   * @return a VStreamPath produced by unfolding
   * @throws NullPointerException if f is null
   */
  public static <S, A> VStreamPath<A> vstreamUnfold(
      S seed, Function<S, VTask<Optional<VStream.Seed<A, S>>>> f) {
    Objects.requireNonNull(f, "f must not be null");
    return new DefaultVStreamPath<>(VStream.unfold(seed, f));
  }

  /**
   * Creates a resource-safe VStreamPath using bracket semantics.
   *
   * <p>The resource is acquired lazily, when the pulled {@code VTask} runs. The release function is
   * guaranteed to run exactly once on completion, error, or partial consumption. Delegates to
   * {@link VStream#bracket(VTask, Function, Function)}.
   *
   * @param acquire a VTask that acquires the resource; must not be null
   * @param use a function that takes the resource and produces a stream; must not be null
   * @param release a function that takes the resource and produces a cleanup VTask; must not be
   *     null
   * @param <R> the resource type
   * @param <A> the element type
   * @return a resource-safe VStreamPath; never null
   * @throws NullPointerException if any argument is null
   */
  public static <R, A> VStreamPath<A> vstreamBracket(
      VTask<R> acquire, Function<R, VStream<A>> use, Function<R, VTask<Unit>> release) {
    return new DefaultVStreamPath<>(VStream.bracket(acquire, use, release));
  }

  /**
   * Creates a VStreamPath from a {@link java.util.concurrent.Flow.Publisher} with the specified
   * buffer size.
   *
   * <p>Each run subscribes to the publisher afresh, at its first pull, and buffers the incoming
   * elements; the VStreamPath pulls from this buffer. Delegates to {@link
   * org.higherkindedj.hkt.vstream.VStreamReactive#fromPublisher(java.util.concurrent.Flow.Publisher,
   * int)}.
   *
   * @param publisher the Flow.Publisher to convert; must not be null
   * @param bufferSize the maximum number of elements to buffer; must be positive
   * @param <A> the element type
   * @return a VStreamPath pulling from the publisher; never null
   * @throws NullPointerException if publisher is null
   * @throws IllegalArgumentException if bufferSize is not positive
   */
  public static <A> VStreamPath<A> vstreamFromPublisher(
      Flow.Publisher<A> publisher, int bufferSize) {
    return new DefaultVStreamPath<>(VStreamReactive.fromPublisher(publisher, bufferSize));
  }

  /**
   * Creates a VStreamPath from a {@link java.util.concurrent.Flow.Publisher} with the default
   * buffer size of 256.
   *
   * @param publisher the Flow.Publisher to convert; must not be null
   * @param <A> the element type
   * @return a VStreamPath pulling from the publisher; never null
   * @throws NullPointerException if publisher is null
   */
  public static <A> VStreamPath<A> vstreamFromPublisher(Flow.Publisher<A> publisher) {
    return new DefaultVStreamPath<>(VStreamReactive.fromPublisher(publisher));
  }

  // ===== PathRegistry integration =====

  /**
   * Creates a Path from any registered Kind type using the PathRegistry.
   *
   * <p>This method looks up a {@link org.higherkindedj.hkt.effect.spi.PathProvider} for the given
   * witness type and uses it to create an appropriate Path wrapper.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // With a registered custom effect type
   * Kind<ApiResultKind.Witness, User> kind = apiService.getUser(id);
   * Optional<Chainable<?, User>> path = Path.from(kind, ApiResultKind.Witness.class);
   * }</pre>
   *
   * <p>The registry knows only that a provider returns a {@link Chainable}, so the result's family
   * is open: it can be mapped, but not chained or combined. Where the effect type is known, build
   * its Path directly, as in {@code GenericPath.of(kind, monad)}, to keep the family and chain.
   *
   * @param kind the Kind value to wrap; must not be null
   * @param witnessType the witness type class
   * @param <F> the witness type
   * @param <A> the value type
   * @return an Optional containing the path if a provider is registered
   * @throws NullPointerException if kind or witnessType is null
   * @see org.higherkindedj.hkt.effect.spi.PathRegistry
   * @see org.higherkindedj.hkt.effect.spi.PathProvider
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> Optional<Chainable<?, A>> from(
      Kind<F, A> kind, Class<?> witnessType) {
    Objects.requireNonNull(kind, "kind must not be null");
    Objects.requireNonNull(witnessType, "witnessType must not be null");
    return PathRegistry.createPath(kind, witnessType);
  }

  // ===== TrampolinePath factory methods =====

  /**
   * Creates a TrampolinePath with an immediate value.
   *
   * @param value the completed value; must not be null
   * @param <A> the value type
   * @return a TrampolinePath containing the value
   * @throws NullPointerException if value is null
   */
  public static <A> TrampolinePath<A> trampolineDone(A value) {
    return TrampolinePath.done(value);
  }

  /**
   * Creates a TrampolinePath with a deferred computation.
   *
   * <p>This is the key method for achieving stack safety. Instead of making a recursive call
   * directly, wrap the call in {@code trampolineDefer}.
   *
   * <p>A supplier that returns null fails the path with a {@link NullPointerException} when the
   * deferred step is run.
   *
   * @param supplier supplies the next TrampolinePath step; must not be null, and must not return
   *     null
   * @param <A> the value type
   * @return a TrampolinePath representing the deferred computation
   * @throws NullPointerException if supplier is null
   */
  public static <A> TrampolinePath<A> trampolineDefer(Supplier<TrampolinePath<A>> supplier) {
    return TrampolinePath.defer(supplier);
  }

  /**
   * Creates a TrampolinePath from an existing Trampoline.
   *
   * @param trampoline the Trampoline to wrap; must not be null
   * @param <A> the value type
   * @return a TrampolinePath wrapping the Trampoline
   * @throws NullPointerException if trampoline is null
   */
  public static <A> TrampolinePath<A> trampoline(Trampoline<A> trampoline) {
    return TrampolinePath.of(trampoline);
  }

  // ===== FreePath factory methods =====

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
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> freePure(
      A value, Functor<F> functor) {
    return FreePath.pure(value, functor);
  }

  /**
   * Lifts a functor value into FreePath.
   *
   * @param fa the functor value to lift; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the result type
   * @return a FreePath containing the lifted instruction
   * @throws NullPointerException if fa or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> freeLift(
      Kind<F, A> fa, Functor<F> functor) {
    return FreePath.liftF(fa, functor);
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
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreePath<F, A> free(
      Free<F, A> free, Functor<F> functor) {
    return FreePath.of(free, functor);
  }

  // ===== FreeApPath factory methods =====

  /**
   * Creates a FreeApPath containing a pure value.
   *
   * @param value the value to wrap; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the value type
   * @return a FreeApPath containing the value
   * @throws NullPointerException if value or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreeApPath<F, A> freeApPure(
      A value, Functor<F> functor) {
    return FreeApPath.pure(value, functor);
  }

  /**
   * Lifts a functor value into FreeApPath.
   *
   * @param fa the functor value to lift; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the result type
   * @return a FreeApPath containing the lifted instruction
   * @throws NullPointerException if fa or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreeApPath<F, A> freeApLift(
      Kind<F, A> fa, Functor<F> functor) {
    return FreeApPath.liftF(fa, functor);
  }

  /**
   * Creates a FreeApPath from an existing FreeAp.
   *
   * @param freeAp the FreeAp to wrap; must not be null
   * @param functor the Functor instance for F; must not be null
   * @param <F> the functor witness type
   * @param <A> the value type
   * @return a FreeApPath wrapping the FreeAp
   * @throws NullPointerException if freeAp or functor is null
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> FreeApPath<F, A> freeAp(
      FreeAp<F, A> freeAp, Functor<F> functor) {
    return FreeApPath.of(freeAp, functor);
  }
}
