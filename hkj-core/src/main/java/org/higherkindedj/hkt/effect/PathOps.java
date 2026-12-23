// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.function.Function4;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.higherkindedj.optics.Each;
import org.higherkindedj.optics.util.Traversals;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Utility operations for working with Path types.
 *
 * <p>Provides common functional programming patterns like sequence and traverse that operate across
 * collections of Path values. These operations allow you to transform and combine multiple paths
 * efficiently.
 *
 * <h2>Sequence Operations</h2>
 *
 * <p>Sequence transforms a list of paths into a path of list:
 *
 * <pre>{@code
 * List<MaybePath<Integer>> paths = List.of(Path.just(1), Path.just(2), Path.just(3));
 * MaybePath<List<Integer>> result = PathOps.sequenceMaybe(paths);
 * // result = Just([1, 2, 3])
 *
 * List<MaybePath<Integer>> withNothing = List.of(Path.just(1), Path.nothing(), Path.just(3));
 * MaybePath<List<Integer>> emptyResult = PathOps.sequenceMaybe(withNothing);
 * // emptyResult = Nothing
 * }</pre>
 *
 * <h2>Traverse Operations</h2>
 *
 * <p>Traverse combines map and sequence in one operation:
 *
 * <pre>{@code
 * List<Integer> ids = List.of(1, 2, 3);
 * MaybePath<List<User>> users = PathOps.traverseMaybe(ids, id -> userRepo.findById(id));
 * // returns Just([user1, user2, user3]) if all found, Nothing otherwise
 * }</pre>
 *
 * <h2>Error Handling</h2>
 *
 * <p>Different path types handle errors differently:
 *
 * <ul>
 *   <li>{@code MaybePath}: Returns Nothing if any element is Nothing
 *   <li>{@code EitherPath}: Returns first Left error
 *   <li>{@code ValidationPath}: Accumulates all errors using the provided Semigroup
 *   <li>{@code TryPath}: Returns first failure
 *   <li>{@code VTaskPath}: Executes sequentially by default; use {@code sequenceVTaskPar} for
 *       parallel
 * </ul>
 *
 * <p>Every list these methods hand back is unmodifiable: copy it into a new list to change it.
 *
 * @see MaybePath
 * @see EitherPath
 * @see ValidationPath
 * @see TryPath
 * @see VTaskPath
 */
public final class PathOps {

  private PathOps() {
    // Utility class - no instantiation
  }

  // ===== MaybePath Operations =====

  /**
   * Converts a list of MaybePaths into a MaybePath of list.
   *
   * <p>If all paths contain values, returns a path containing the list of values. If any path is
   * Nothing, returns Nothing.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return a MaybePath containing a list, or Nothing if any path is Nothing
   * @throws NullPointerException if paths is null
   */
  public static <A> MaybePath<List<A>> sequenceMaybe(List<MaybePath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    List<A> results = new ArrayList<>(paths.size());
    for (MaybePath<A> path : paths) {
      Maybe<A> maybe = path.run();
      if (maybe.isNothing()) {
        return new MaybePath<>(Maybe.nothing());
      }
      results.add(maybe.get());
    }
    return new MaybePath<>(Maybe.just(Collections.unmodifiableList(results)));
  }

  /**
   * Maps a function over a list and sequences the results.
   *
   * <p>This is equivalent to mapping the function over the list, then sequencing the results, but
   * potentially more efficient.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a MaybePath containing a list, or Nothing if any application fails
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <A extends @Nullable Object, B> MaybePath<List<B>> traverseMaybe(
      List<A> items, Function<A, MaybePath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<B> results = new ArrayList<>(items.size());
    for (A item : items) {
      MaybePath<B> path = f.apply(item);
      Maybe<B> maybe = path.run();
      if (maybe.isNothing()) {
        return new MaybePath<>(Maybe.nothing());
      }
      results.add(maybe.get());
    }
    return new MaybePath<>(Maybe.just(Collections.unmodifiableList(results)));
  }

  // ===== EitherPath Operations =====

  /**
   * Converts a list of EitherPaths into an EitherPath of list.
   *
   * <p>If all paths are Right, returns a path containing the list of values. If any path is Left,
   * returns the first Left error encountered.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <E> the error type
   * @param <A> the element type
   * @return an EitherPath containing a list, or the first error
   * @throws NullPointerException if paths is null
   */
  public static <E, A> EitherPath<E, List<A>> sequenceEither(List<EitherPath<E, A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    List<A> results = new ArrayList<>(paths.size());
    for (EitherPath<E, A> path : paths) {
      Either<E, A> either = path.run();
      if (either.isLeft()) {
        return new EitherPath<>(Either.left(either.getLeft()));
      }
      results.add(either.getRight());
    }
    return new EitherPath<>(Either.right(Collections.unmodifiableList(results)));
  }

  /**
   * Maps a function over a list and sequences the results.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <E> the error type
   * @param <A> the input element type
   * @param <B> the output element type
   * @return an EitherPath containing a list, or the first error
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <E, A extends @Nullable Object, B> EitherPath<E, List<B>> traverseEither(
      List<A> items, Function<A, EitherPath<E, B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<B> results = new ArrayList<>(items.size());
    for (A item : items) {
      EitherPath<E, B> path = f.apply(item);
      Either<E, B> either = path.run();
      if (either.isLeft()) {
        return new EitherPath<>(Either.left(either.getLeft()));
      }
      results.add(either.getRight());
    }
    return new EitherPath<>(Either.right(Collections.unmodifiableList(results)));
  }

  // ===== ValidationPath Operations =====

  /**
   * Converts a list of ValidationPaths into a ValidationPath of list.
   *
   * <p>If all paths are Valid, returns a path containing the list of values. If any paths are
   * Invalid, accumulates all errors using the provided Semigroup, in list order. The errors combine
   * in balanced pairs, which the Semigroup's associativity allows, so with a concatenating
   * Semigroup such as {@code NonEmptyList.semigroup()} the time grows as {@code n log n} in the
   * number of failures, where a left fold would grow quadratically.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @param <A> the element type
   * @return a ValidationPath containing a list, or all accumulated errors
   * @throws NullPointerException if paths or semigroup is null
   */
  public static <E, A> ValidationPath<E, List<A>> sequenceValidated(
      List<ValidationPath<E, A>> paths, Semigroup<E> semigroup) {
    Objects.requireNonNull(paths, "paths must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");

    List<A> results = new ArrayList<>(paths.size());
    List<E> errors = new ArrayList<>();

    for (ValidationPath<E, A> path : paths) {
      Validated<E, A> validated = path.run();
      if (validated.isValid()) {
        results.add(validated.get());
      } else {
        errors.add(validated.getError());
      }
    }

    if (!errors.isEmpty()) {
      return new ValidationPath<>(Validated.invalid(combinePairwise(errors, semigroup)), semigroup);
    }
    return new ValidationPath<>(Validated.valid(Collections.unmodifiableList(results)), semigroup);
  }

  /**
   * Maps a function over a list and sequences the results, accumulating errors in list order, as
   * {@link #sequenceValidated} does.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param semigroup the Semigroup for error accumulation; must not be null
   * @param <E> the error type
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a ValidationPath containing a list, or all accumulated errors
   * @throws NullPointerException if any argument is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <E, A extends @Nullable Object, B> ValidationPath<E, List<B>> traverseValidated(
      List<A> items, Function<A, ValidationPath<E, B>> f, Semigroup<E> semigroup) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");

    List<B> results = new ArrayList<>(items.size());
    List<E> errors = new ArrayList<>();

    for (A item : items) {
      ValidationPath<E, B> path = f.apply(item);
      Validated<E, B> validated = path.run();
      if (validated.isValid()) {
        results.add(validated.get());
      } else {
        errors.add(validated.getError());
      }
    }

    if (!errors.isEmpty()) {
      return new ValidationPath<>(Validated.invalid(combinePairwise(errors, semigroup)), semigroup);
    }
    return new ValidationPath<>(Validated.valid(Collections.unmodifiableList(results)), semigroup);
  }

  /**
   * Combines the errors in list order, pairing neighbours level by level. A left fold hands a
   * concatenating Semigroup everything accumulated so far at every step, so it copies each error
   * once per later failure; paired, each error is copied once per level, and there are {@code log
   * n} levels. Associativity makes the two groupings equal.
   */
  private static <E> E combinePairwise(List<E> errors, Semigroup<E> semigroup) {
    List<E> level = errors;
    while (level.size() > 1) {
      List<E> next = new ArrayList<>((level.size() + 1) / 2);
      for (int i = 0; i + 1 < level.size(); i += 2) {
        next.add(semigroup.combine(level.get(i), level.get(i + 1)));
      }
      if (level.size() % 2 == 1) {
        next.add(level.getLast());
      }
      level = next;
    }
    return level.getFirst();
  }

  // ===== TryPath Operations =====

  /**
   * Converts a list of TryPaths into a TryPath of list.
   *
   * <p>If all paths are Success, returns a path containing the list of values. If any path fails,
   * returns the first failure encountered.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return a TryPath containing a list, or the first failure
   * @throws NullPointerException if paths is null
   */
  public static <A> TryPath<List<A>> sequenceTry(List<TryPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    List<A> results = new ArrayList<>(paths.size());
    for (TryPath<A> path : paths) {
      switch (path.run()) {
        case Try.Success<A>(var a) -> results.add(a);
        case Try.Failure<A>(var cause) -> {
          return new TryPath<>(Try.failure(cause));
        }
      }
    }
    return new TryPath<>(Try.success(Collections.unmodifiableList(results)));
  }

  /**
   * Maps a function over a list and sequences the results.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a TryPath containing a list, or the first failure
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <A extends @Nullable Object, B> TryPath<List<B>> traverseTry(
      List<A> items, Function<A, TryPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<B> results = new ArrayList<>(items.size());
    for (A item : items) {
      TryPath<B> path = f.apply(item);
      switch (path.run()) {
        case Try.Success<B>(var b) -> results.add(b);
        case Try.Failure<B>(var cause) -> {
          return new TryPath<>(Try.failure(cause));
        }
      }
    }
    return new TryPath<>(Try.success(Collections.unmodifiableList(results)));
  }

  /**
   * Returns the first successful path, or the last failure if all fail.
   *
   * <p>This is useful for trying multiple fallback strategies until one succeeds.
   *
   * <p>When at least one path is statically known, prefer the {@link #firstSuccess(NonEmptyList)}
   * overload, which is total and never throws {@link IllegalArgumentException}. For a runtime-sized
   * list whose empty case should be a value rather than a throw, bridge through {@link
   * NonEmptyList#fromList(List)}:
   *
   * <pre>{@code
   * Maybe<TryPath<A>> winner = NonEmptyList.fromList(paths).map(PathOps::firstSuccess);
   * }</pre>
   *
   * @param paths the paths to try; must not be null or empty
   * @param <A> the element type
   * @return the first successful path, or the last failure
   * @throws NullPointerException if paths is null
   * @throws IllegalArgumentException if paths is empty
   */
  public static <A> TryPath<A> firstSuccess(List<TryPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    if (paths.isEmpty()) {
      throw new IllegalArgumentException("paths must not be empty");
    }
    return firstSuccessUnchecked(paths);
  }

  /**
   * Returns the first successful path, or the last failure if all fail.
   *
   * <p>The {@link NonEmptyList} guarantees at least one path, so this overload is total: there is
   * no empty case to guard and it never throws {@link IllegalArgumentException}.
   *
   * @param paths the non-empty paths to try; must not be null
   * @param <A> the element type
   * @return the first successful path, or the last failure
   * @throws NullPointerException if paths is null
   * @see #firstSuccess(List)
   */
  public static <A> TryPath<A> firstSuccess(NonEmptyList<TryPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    return firstSuccessUnchecked(paths.toJavaList());
  }

  private static <A> TryPath<A> firstSuccessUnchecked(List<TryPath<A>> paths) {
    TryPath<A> lastFailure = null;
    for (TryPath<A> path : paths) {
      if (path.run().isSuccess()) {
        return path;
      }
      lastFailure = path;
    }
    // Callers guarantee a non-empty list, so the loop always assigns lastFailure.
    return Objects.requireNonNull(lastFailure);
  }

  // ===== VTaskPath Operations =====

  /**
   * Converts a list of VTaskPaths into a VTaskPath of list (sequential execution).
   *
   * <p>If all paths succeed, returns a path containing the list of values. If any path fails,
   * returns the first failure encountered. Paths are executed sequentially in order.
   *
   * <p>For parallel execution, use {@link #sequenceVTaskPar(List)}.
   *
   * @param paths the list of paths to sequence; must not be null or contain nulls, and is copied
   *     when this method is called
   * @param <A> the element type
   * @return a VTaskPath containing a list, or the first failure
   * @throws NullPointerException if paths is null or contains null
   */
  public static <A> VTaskPath<List<A>> sequenceVTask(List<VTaskPath<A>> paths) {
    List<VTaskPath<A>> sequenced = copyOfPaths(paths);

    if (sequenced.isEmpty()) {
      return Path.vtaskPure(List.of());
    }

    return Path.vtaskPath(
        VTask.delay(
            () -> {
              List<A> results = new ArrayList<>(sequenced.size());
              for (VTaskPath<A> path : sequenced) {
                results.add(path.unsafeRun());
              }
              return Collections.unmodifiableList(results);
            }));
  }

  /**
   * Maps a function over a list and sequences the results (sequential execution).
   *
   * <p>This is equivalent to mapping the function over the list, then sequencing the results, but
   * potentially more efficient. Paths are executed sequentially in order.
   *
   * <p>For parallel execution, use {@link #traverseVTaskPar(List, Function)}.
   *
   * @param items the items to traverse; must not be null, and is copied when this method is called
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a VTaskPath containing a list, or the first failure
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <A extends @Nullable Object, B> VTaskPath<List<B>> traverseVTask(
      List<A> items, Function<A, VTaskPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");
    List<A> traversed = new ArrayList<>(items);

    if (traversed.isEmpty()) {
      return Path.vtaskPure(List.of());
    }

    return Path.vtaskPath(
        VTask.delay(
            () -> {
              List<B> results = new ArrayList<>(traversed.size());
              for (A item : traversed) {
                VTaskPath<B> path = f.apply(item);
                results.add(path.unsafeRun());
              }
              return Collections.unmodifiableList(results);
            }));
  }

  /**
   * Converts a list of VTaskPaths into a VTaskPath of list (parallel execution).
   *
   * <p>All paths are executed concurrently on virtual threads using {@link Par#all(List)}. If any
   * path fails, the result fails with that exception.
   *
   * <p>For sequential execution, use {@link #sequenceVTask(List)}.
   *
   * @param paths the list of paths to sequence in parallel; must not be null
   * @param <A> the element type
   * @return a VTaskPath containing a list, or the first failure
   * @throws NullPointerException if paths is null
   */
  public static <A> VTaskPath<List<A>> sequenceVTaskPar(List<VTaskPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    if (paths.isEmpty()) {
      return Path.vtaskPure(List.of());
    }

    List<VTask<A>> tasks = paths.stream().map(VTaskPath::run).toList();
    return Path.vtaskPath(Par.all(tasks));
  }

  /**
   * Maps a function over a list and sequences the results (parallel execution).
   *
   * <p>Applies the function to each element and executes the resulting VTasks in parallel using
   * virtual threads.
   *
   * <p>For sequential execution, use {@link #traverseVTask(List, Function)}.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a VTaskPath containing a list, or the first failure
   * @throws NullPointerException if items or f is null
   */
  public static <A extends @Nullable Object, B> VTaskPath<List<B>> traverseVTaskPar(
      List<A> items, Function<A, VTaskPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    if (items.isEmpty()) {
      return Path.vtaskPure(List.of());
    }

    List<VTask<B>> tasks = items.stream().map(item -> f.apply(item).run()).toList();
    return Path.vtaskPath(Par.all(tasks));
  }

  /**
   * Races multiple VTaskPaths, returning the first to complete successfully.
   *
   * <p>All VTaskPaths are executed concurrently on virtual threads. The first to complete
   * successfully wins. If all fail, the first failure is propagated.
   *
   * <p>When at least one path is statically known, prefer the {@link #raceVTask(NonEmptyList)}
   * overload, which is total and never throws {@link IllegalArgumentException}.
   *
   * @param paths the VTaskPaths to race; must not be null or empty
   * @param <A> the element type
   * @return a VTaskPath that completes with the first successful result
   * @throws NullPointerException if paths is null
   * @throws IllegalArgumentException if paths is empty
   * @see NonEmptyList#fromList(List)
   */
  public static <A> VTaskPath<A> raceVTask(List<VTaskPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    if (paths.isEmpty()) {
      throw new IllegalArgumentException("paths must not be empty");
    }
    return raceVTaskUnchecked(paths);
  }

  /**
   * Races multiple VTaskPaths, returning the first to complete successfully.
   *
   * <p>All VTaskPaths are executed concurrently on virtual threads. The first to complete
   * successfully wins. If all fail, the first failure is propagated.
   *
   * <p>The {@link NonEmptyList} guarantees at least one path, so this overload is total: there is
   * no empty case to guard and it never throws {@link IllegalArgumentException}.
   *
   * @param paths the non-empty VTaskPaths to race; must not be null
   * @param <A> the element type
   * @return a VTaskPath that completes with the first successful result
   * @throws NullPointerException if paths is null
   * @see #raceVTask(List)
   */
  public static <A> VTaskPath<A> raceVTask(NonEmptyList<VTaskPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    return raceVTaskUnchecked(paths.toJavaList());
  }

  private static <A> VTaskPath<A> raceVTaskUnchecked(List<VTaskPath<A>> paths) {
    if (paths.size() == 1) {
      return paths.getFirst();
    }

    List<VTask<A>> tasks = paths.stream().map(VTaskPath::run).toList();
    return Path.vtaskPath(Par.race(tasks));
  }

  /**
   * Returns the first successful VTaskPath, or the last failure if all fail.
   *
   * <p>This is useful for trying multiple fallback strategies until one succeeds. Unlike {@link
   * #raceVTask(List)}, paths are tried sequentially (not in parallel). The last failure is the
   * exception the last path threw, a checked one included. An interrupt stops the search: it is
   * thrown as it came, and no further path starts.
   *
   * <p>When at least one path is statically known, prefer the {@link
   * #firstVTaskSuccess(NonEmptyList)} overload, which is total and never throws {@link
   * IllegalArgumentException}.
   *
   * @param paths the paths to try; must not be null, empty or contain nulls, and is copied when
   *     this method is called
   * @param <A> the element type
   * @return the first successful path, or the last failure
   * @throws NullPointerException if paths is null or contains null
   * @throws IllegalArgumentException if paths is empty
   * @see NonEmptyList#fromList(List)
   */
  public static <A> VTaskPath<A> firstVTaskSuccess(List<VTaskPath<A>> paths) {
    List<VTaskPath<A>> candidates = copyOfPaths(paths);
    if (candidates.isEmpty()) {
      throw new IllegalArgumentException("paths must not be empty");
    }
    return firstVTaskSuccessUnchecked(candidates);
  }

  /**
   * Returns the first successful VTaskPath, or the last failure if all fail.
   *
   * <p>This is useful for trying multiple fallback strategies until one succeeds. Unlike {@link
   * #raceVTask(NonEmptyList)}, paths are tried sequentially (not in parallel).
   *
   * <p>The {@link NonEmptyList} guarantees at least one path, so this overload is total: there is
   * no empty case to guard and it never throws {@link IllegalArgumentException}.
   *
   * @param paths the non-empty paths to try; must not be null
   * @param <A> the element type
   * @return the first successful path, or the last failure
   * @throws NullPointerException if paths is null
   * @see #firstVTaskSuccess(List)
   */
  public static <A> VTaskPath<A> firstVTaskSuccess(NonEmptyList<VTaskPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    return firstVTaskSuccessUnchecked(paths.toJavaList());
  }

  private static <A> VTaskPath<A> firstVTaskSuccessUnchecked(List<VTaskPath<A>> paths) {
    VTask<A> first =
        () -> {
          Throwable lastError = null;
          for (VTaskPath<A> path : paths) {
            // Catch every Throwable, not only Exception. A null result, which only a hand-written
            // task can give, counts as a failure, as run() treats it.
            try {
              return Objects.requireNonNull(
                  path.run().execute(), "the task returned null, and a VTask always gives a value");
            } catch (Throwable t) {
              // An interrupt stops the search, rather than starting the next path
              Interrupts.throwIfInterrupt(t);
              lastError = t;
            }
          }
          // The callers refuse an empty list, so a path has run and failed
          throw Objects.requireNonNull(lastError);
        };
    return Path.vtaskPath(first);
  }

  // ===== OptionalPath Operations =====

  /**
   * Converts a list of OptionalPaths into an OptionalPath of list.
   *
   * <p>If all paths contain values, returns a path containing the list of values. If any path is
   * empty, returns empty.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return an OptionalPath containing a list, or empty if any path is empty
   * @throws NullPointerException if paths is null
   */
  public static <A> OptionalPath<List<A>> sequenceOptional(List<OptionalPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    List<A> results = new ArrayList<>(paths.size());
    for (OptionalPath<A> path : paths) {
      Optional<A> optional = path.run();
      if (optional.isEmpty()) {
        return new OptionalPath<>(Optional.empty());
      }
      results.add(optional.get());
    }
    return new OptionalPath<>(Optional.of(Collections.unmodifiableList(results)));
  }

  /**
   * Maps a function over a list and sequences the results.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return an OptionalPath containing a list, or empty if any application returns empty
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <A extends @Nullable Object, B> OptionalPath<List<B>> traverseOptional(
      List<A> items, Function<A, OptionalPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<B> results = new ArrayList<>(items.size());
    for (A item : items) {
      OptionalPath<B> path = f.apply(item);
      Optional<B> optional = path.run();
      if (optional.isEmpty()) {
        return new OptionalPath<>(Optional.empty());
      }
      results.add(optional.get());
    }
    return new OptionalPath<>(Optional.of(Collections.unmodifiableList(results)));
  }

  // ===== NonDetPath Operations =====

  /**
   * Converts a list of NonDetPaths into a NonDetPath of list (Cartesian product).
   *
   * <p>This operation produces all possible combinations of elements from each path. The result is
   * the Cartesian product of all inner lists.
   *
   * <pre>{@code
   * List<NonDetPath<Integer>> paths = List.of(
   *     NonDetPath.of(List.of(1, 2)),
   *     NonDetPath.of(List.of(3, 4))
   * );
   * NonDetPath<List<Integer>> result = PathOps.sequenceNonDet(paths);
   * // result.run() = [[1,3], [1,4], [2,3], [2,4]]
   * }</pre>
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return a NonDetPath containing all combinations
   * @throws NullPointerException if paths is null
   */
  public static <A> NonDetPath<List<A>> sequenceNonDet(List<NonDetPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    if (paths.isEmpty()) {
      return NonDetPath.of(List.of(List.of()));
    }

    // Start with a list containing a single empty list
    NonDetPath<List<A>> result = NonDetPath.pure(new ArrayList<>());

    for (NonDetPath<A> path : paths) {
      result =
          result.via(
              acc ->
                  path.map(
                      a -> {
                        List<A> newAcc = new ArrayList<>(acc);
                        newAcc.add(a);
                        return Collections.unmodifiableList(newAcc);
                      }));
    }

    return result;
  }

  /**
   * Maps a function over a list and sequences the results (Cartesian product).
   *
   * <p>Applies the function to each element and produces all possible combinations of results.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a NonDetPath containing all combinations
   * @throws NullPointerException if items or f is null
   */
  @SuppressWarnings("NullAway") // NullAway 0.14.2 misreads a for-each variable of a nullable A
  public static <A extends @Nullable Object, B> NonDetPath<List<B>> traverseNonDet(
      List<A> items, Function<A, NonDetPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    if (items.isEmpty()) {
      return NonDetPath.of(List.of(List.of()));
    }

    NonDetPath<List<B>> result = NonDetPath.pure(new ArrayList<>());

    for (A item : items) {
      NonDetPath<B> path = f.apply(item);
      result =
          result.via(
              acc ->
                  path.map(
                      b -> {
                        List<B> newAcc = new ArrayList<>(acc);
                        newAcc.add(b);
                        return Collections.unmodifiableList(newAcc);
                      }));
    }

    return result;
  }

  /**
   * Flattens a NonDetPath of NonDetPaths into a single NonDetPath.
   *
   * <p>Concatenates all inner lists.
   *
   * @param nested the nested NonDetPath to flatten; must not be null
   * @param <A> the element type
   * @return a flattened NonDetPath
   * @throws NullPointerException if nested is null
   */
  public static <A> NonDetPath<A> flatten(NonDetPath<NonDetPath<A>> nested) {
    Objects.requireNonNull(nested, "nested must not be null");

    List<A> flattened =
        nested.run().stream().flatMap(innerPath -> innerPath.run().stream()).toList();

    return NonDetPath.of(flattened);
  }

  // ===== ListPath Operations =====

  /**
   * Converts a list of ListPaths into a ListPath of lists using positional zipping.
   *
   * <p>Unlike {@link #sequenceNonDet}, which produces a Cartesian product, this method transposes
   * the list of lists, pairing elements at corresponding positions.
   *
   * <pre>{@code
   * List<ListPath<Integer>> paths = List.of(
   *     ListPath.of(1, 2, 3),
   *     ListPath.of(4, 5, 6)
   * );
   * ListPath<List<Integer>> result = PathOps.sequenceListPath(paths);
   * // result.run() = [[1, 4], [2, 5], [3, 6]]
   * }</pre>
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return a ListPath containing lists of corresponding elements
   * @throws NullPointerException if paths is null
   */
  public static <A> ListPath<List<A>> sequenceListPath(List<ListPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    if (paths.isEmpty()) {
      return ListPath.of(List.of(List.of()));
    }

    // Find the minimum size among all lists
    int minSize = paths.stream().mapToInt(ListPath::size).min().orElse(0);

    // Transpose: collect element at position i from each list
    List<List<A>> result = new ArrayList<>(minSize);
    for (int i = 0; i < minSize; i++) {
      final int index = i;
      List<A> row = paths.stream().map(path -> path.run().get(index)).toList();
      result.add(row);
    }

    return ListPath.of(result);
  }

  /**
   * Applies a function to each item and sequences the results positionally.
   *
   * <pre>{@code
   * List<String> items = List.of("a", "b");
   * ListPath<List<String>> result = PathOps.traverseListPath(
   *     items,
   *     s -> ListPath.of(s.toUpperCase(), s + s)
   * );
   * // result.run() = [["A", "aa"], ["B", "bb"]]
   * }</pre>
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply to each item; must not be null
   * @param <A> the input item type
   * @param <B> the element type of the resulting ListPaths
   * @return a ListPath of lists containing corresponding transformed elements
   * @throws NullPointerException if items or f is null
   */
  public static <A extends @Nullable Object, B> ListPath<List<B>> traverseListPath(
      List<A> items, Function<A, ListPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    if (items.isEmpty()) {
      return ListPath.of(List.of(List.of()));
    }

    List<ListPath<B>> mapped = items.stream().map(f).toList();
    return sequenceListPath(mapped);
  }

  /**
   * Flattens a ListPath of ListPaths by concatenating all inner lists.
   *
   * @param nested the nested ListPath to flatten; must not be null
   * @param <A> the element type
   * @return a flattened ListPath
   * @throws NullPointerException if nested is null
   */
  public static <A> ListPath<A> flattenListPath(ListPath<ListPath<A>> nested) {
    Objects.requireNonNull(nested, "nested must not be null");

    List<A> flattened =
        nested.run().stream().flatMap(innerPath -> innerPath.run().stream()).toList();

    return ListPath.of(flattened);
  }

  /**
   * Zips a list of ListPaths element-wise, producing a ListPath of tuples (as lists).
   *
   * <p>This is similar to Python's {@code zip(*lists)} - it transposes rows and columns.
   *
   * @param paths the list of paths to zip; must not be null
   * @param <A> the element type
   * @return a ListPath where each element is a list of corresponding elements
   * @throws NullPointerException if paths is null
   */
  public static <A> ListPath<List<A>> zipAll(List<ListPath<A>> paths) {
    return sequenceListPath(paths);
  }

  // ===== CompletableFuturePath Operations =====

  /**
   * Converts a list of CompletableFuturePaths into a CompletableFuturePath of list.
   *
   * <p>Runs all futures concurrently and collects all results. If any future fails, the result
   * fails with that exception.
   *
   * @param paths the list of paths to sequence; must not be null
   * @param <A> the element type
   * @return a CompletableFuturePath containing a list of all results
   * @throws NullPointerException if paths is null
   */
  public static <A> CompletableFuturePath<List<A>> sequenceFuture(
      List<CompletableFuturePath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    if (paths.isEmpty()) {
      return CompletableFuturePath.completed(List.of());
    }

    List<CompletableFuture<A>> futures =
        paths.stream().map(CompletableFuturePath::toCompletableFuture).collect(Collectors.toList());

    CompletableFuture<List<A>> combined =
        CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]))
            .thenApply(_ -> futures.stream().map(CompletableFuture::join).toList());

    return CompletableFuturePath.fromFuture(combined);
  }

  /**
   * Maps a function over a list and sequences the results concurrently.
   *
   * <p>Applies the function to each element concurrently and collects all results. If any
   * application fails, the result fails with that exception.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a CompletableFuturePath containing a list of all results
   * @throws NullPointerException if items or f is null
   */
  public static <A extends @Nullable Object, B> CompletableFuturePath<List<B>> traverseFuture(
      List<A> items, Function<A, CompletableFuturePath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    if (items.isEmpty()) {
      return CompletableFuturePath.completed(List.of());
    }

    List<CompletableFuture<B>> futures =
        items.stream().map(item -> f.apply(item).toCompletableFuture()).toList();

    CompletableFuture<List<B>> combined =
        CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]))
            .thenApply(_ -> futures.stream().map(CompletableFuture::join).toList());

    return CompletableFuturePath.fromFuture(combined);
  }

  /**
   * Returns the first successful future path, or the last failure if all fail.
   *
   * <p>Note: Unlike {@link #firstSuccess(List)} for TryPath, this races the futures concurrently
   * rather than trying them sequentially.
   *
   * <p>When at least one path is statically known, prefer the {@link
   * #firstCompletedSuccess(NonEmptyList)} overload, which is total and never throws {@link
   * IllegalArgumentException}.
   *
   * @param paths the paths to race; must not be null or empty
   * @param <A> the element type
   * @return the first completed successful path, or a path with the last exception
   * @throws NullPointerException if paths is null
   * @throws IllegalArgumentException if paths is empty
   * @see NonEmptyList#fromList(List)
   */
  public static <A> CompletableFuturePath<A> firstCompletedSuccess(
      List<CompletableFuturePath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    if (paths.isEmpty()) {
      throw new IllegalArgumentException("paths must not be empty");
    }
    return firstCompletedSuccessUnchecked(paths);
  }

  /**
   * Returns the first successful future path, or the last failure if all fail.
   *
   * <p>Note: Unlike {@link #firstSuccess(NonEmptyList)} for TryPath, this races the futures
   * concurrently rather than trying them sequentially.
   *
   * <p>The {@link NonEmptyList} guarantees at least one path, so this overload is total: there is
   * no empty case to guard and it never throws {@link IllegalArgumentException}.
   *
   * @param paths the non-empty paths to race; must not be null
   * @param <A> the element type
   * @return the first completed successful path, or a path with the last exception
   * @throws NullPointerException if paths is null
   * @see #firstCompletedSuccess(List)
   */
  public static <A> CompletableFuturePath<A> firstCompletedSuccess(
      NonEmptyList<CompletableFuturePath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    return firstCompletedSuccessUnchecked(paths.toJavaList());
  }

  private static <A> CompletableFuturePath<A> firstCompletedSuccessUnchecked(
      List<CompletableFuturePath<A>> paths) {
    if (paths.size() == 1) {
      return paths.getFirst();
    }

    // Use anyOf to race, but we need the first SUCCESS, not just first completion
    // This requires a more complex implementation
    CompletableFuture<A> result = new CompletableFuture<>();
    List<Throwable> failures = new ArrayList<>();

    for (CompletableFuturePath<A> path : paths) {
      path.toCompletableFuture()
          .whenComplete(
              (value, ex) -> {
                if (ex == null && !result.isDone()) {
                  result.complete(value);
                } else if (ex != null) {
                  synchronized (failures) {
                    failures.add(ex);
                    if (failures.size() == paths.size()) {
                      result.completeExceptionally(failures.getLast());
                    }
                  }
                }
              });
    }

    return CompletableFuturePath.fromFuture(result);
  }

  // ===== Parallel IOPath Operations =====

  /**
   * Executes a list of IOPaths at once and collects their results, in list order.
   *
   * <p>Each path runs on a virtual thread of its own, and no pool bounds how many run together;
   * {@code withBulkhead} on each does. A forked path sees the caller's bindings of registered
   * {@code ScopedValue} keys, holds its values of registered thread-locals, and inherits its {@code
   * InheritableThreadLocal} values, but no other plain {@code ThreadLocal}. The first failure
   * cancels the other paths, and those not yet started never start; the result fails with it once
   * they have stopped: an unchecked failure as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>If the calling thread is interrupted while it waits for the result, every path is cancelled,
   * and the path fails, once they have stopped, with a {@link VTaskExecutionException} whose cause
   * is the {@link InterruptedException}, with the interrupt status set. An interrupt that comes
   * later, while the other paths stop after a failure, leaves that failure as the result, and sets
   * the interrupt status. A path that ignores interrupts holds the result back until it ends;
   * {@link IOPath#detachOnCancel()} lets the caller go on without it, though the paths then see
   * none of the caller's bindings, nor hold its registered thread-locals.
   *
   * @param paths the IOPaths to execute in parallel; must not be null or contain nulls, and is
   *     copied when this method is called
   * @param <A> the element type
   * @return an IOPath containing a list of all results
   * @throws NullPointerException if paths is null or contains null
   */
  public static <A> IOPath<List<A>> parSequenceIO(List<IOPath<A>> paths) {
    List<IOPath<A>> sequenced = copyOfPaths(paths);

    if (sequenced.isEmpty()) {
      return Path.ioPure(List.of());
    }

    VTask<List<A>> all = Par.all(sequenced.stream().map(IOPath::asTask).toList());
    return new IOPath<>(IO.delay(all::run));
  }

  /**
   * Executes a list of CompletableFuturePaths in parallel and collects results.
   *
   * <p>All futures run concurrently. If any fails, the result fails.
   *
   * @param paths the paths to execute; must not be null
   * @param <A> the element type
   * @return a CompletableFuturePath containing a list of all results
   * @throws NullPointerException if paths is null
   */
  public static <A> CompletableFuturePath<List<A>> parSequenceFuture(
      List<CompletableFuturePath<A>> paths) {
    // This already exists as sequenceFuture, which is already parallel
    return sequenceFuture(paths);
  }

  /**
   * Combines three IOPaths, running them at once, through {@link Par#map3}.
   *
   * <p>Each path runs on a virtual thread of its own. A forked path sees the caller's bindings of
   * registered {@code ScopedValue} keys, holds its values of registered thread-locals, and inherits
   * its {@code InheritableThreadLocal} values, but no other plain {@code ThreadLocal}. The first
   * failure cancels the other paths, and those not yet started never start; the result fails with
   * it once they have stopped: an unchecked failure as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>If the calling thread is interrupted while it waits for the result, every path is cancelled,
   * and the path fails, once they have stopped, with a {@link VTaskExecutionException} whose cause
   * is the {@link InterruptedException}, with the interrupt status set. An interrupt that comes
   * later, while the other paths stop after a failure, leaves that failure as the result, and sets
   * the interrupt status. A path that ignores interrupts holds the result back until it ends;
   * {@link IOPath#detachOnCancel()} lets the caller go on without it, though the paths then see
   * none of the caller's bindings, nor hold its registered thread-locals.
   *
   * @param first the first IOPath; must not be null
   * @param second the second IOPath; must not be null
   * @param third the third IOPath; must not be null
   * @param combiner the function to combine results; must not be null, and must not return null
   * @param <A> the type of the first value
   * @param <B> the type of the second value
   * @param <C> the type of the third value
   * @param <D> the type of the combined result
   * @return an IOPath containing the combined result
   * @throws NullPointerException if any argument is null
   */
  public static <A, B, C, D> IOPath<D> parZip3(
      IOPath<A> first,
      IOPath<B> second,
      IOPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(first, "first must not be null");
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    VTask<D> all = Par.map3(first.asTask(), second.asTask(), third.asTask(), combiner);
    return new IOPath<>(IO.delay(all::run));
  }

  /**
   * Combines four IOPaths, running them at once, through {@link Par#map4}.
   *
   * <p>Each path runs on a virtual thread of its own. A forked path sees the caller's bindings of
   * registered {@code ScopedValue} keys, holds its values of registered thread-locals, and inherits
   * its {@code InheritableThreadLocal} values, but no other plain {@code ThreadLocal}. The first
   * failure cancels the other paths, and those not yet started never start; the result fails with
   * it once they have stopped: an unchecked failure as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>If the calling thread is interrupted while it waits for the result, every path is cancelled,
   * and the path fails, once they have stopped, with a {@link VTaskExecutionException} whose cause
   * is the {@link InterruptedException}, with the interrupt status set. An interrupt that comes
   * later, while the other paths stop after a failure, leaves that failure as the result, and sets
   * the interrupt status. A path that ignores interrupts holds the result back until it ends;
   * {@link IOPath#detachOnCancel()} lets the caller go on without it, though the paths then see
   * none of the caller's bindings, nor hold its registered thread-locals.
   *
   * @param first the first IOPath; must not be null
   * @param second the second IOPath; must not be null
   * @param third the third IOPath; must not be null
   * @param fourth the fourth IOPath; must not be null
   * @param combiner the function to combine results; must not be null, and must not return null
   * @param <A> the type of the first value
   * @param <B> the type of the second value
   * @param <C> the type of the third value
   * @param <D> the type of the fourth value
   * @param <E> the type of the combined result
   * @return an IOPath containing the combined result
   * @throws NullPointerException if any argument is null
   */
  public static <A, B, C, D, E> IOPath<E> parZip4(
      IOPath<A> first,
      IOPath<B> second,
      IOPath<C> third,
      IOPath<D> fourth,
      Function4<? super A, ? super B, ? super C, ? super D, ? extends E> combiner) {
    Objects.requireNonNull(first, "first must not be null");
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(fourth, "fourth must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    VTask<E> all =
        Par.map4(first.asTask(), second.asTask(), third.asTask(), fourth.asTask(), combiner);
    return new IOPath<>(IO.delay(all::run));
  }

  /**
   * Races multiple IOPaths, returning the first to complete successfully.
   *
   * <p>The paths run at once, through {@link Par#race}. The first to complete successfully wins,
   * and the others are cancelled; the race returns once they have stopped. If all fail, the first
   * failure is thrown: an unchecked one as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>Each path runs on a virtual thread of its own. A forked path sees the caller's bindings of
   * registered {@code ScopedValue} keys, holds its values of registered thread-locals, and inherits
   * its {@code InheritableThreadLocal} values, but no other plain {@code ThreadLocal}. Given one
   * path, the race returns it as it is, so it runs on the thread that runs the race.
   *
   * <p>When at least one path is statically known, prefer the {@link #raceIO(NonEmptyList)}
   * overload, which is total and never throws {@link IllegalArgumentException}.
   *
   * <p>If the calling thread is interrupted while it waits for the result, every path is cancelled,
   * and the path fails, once they have stopped, with a {@link VTaskExecutionException} whose cause
   * is the {@link InterruptedException}, with the interrupt status set. An interrupt that comes
   * later, while the losing paths stop, leaves the winner's result, and sets the interrupt status.
   * A path that ignores interrupts holds the result back until it ends; {@link
   * IOPath#detachOnCancel()} lets the caller go on without it, though the paths then see none of
   * the caller's bindings, nor hold its registered thread-locals.
   *
   * @param paths the IOPaths to race; must not be null, empty or contain nulls, and is copied when
   *     this method is called
   * @param <A> the element type
   * @return an IOPath that completes with the first successful result
   * @throws NullPointerException if paths is null or contains null
   * @throws IllegalArgumentException if paths is empty
   * @see NonEmptyList#fromList(List)
   */
  public static <A> IOPath<A> raceIO(List<IOPath<A>> paths) {
    List<IOPath<A>> racing = copyOfPaths(paths);
    if (racing.isEmpty()) {
      throw new IllegalArgumentException("paths must not be empty");
    }
    return raceIOUnchecked(racing);
  }

  /**
   * Races multiple IOPaths, returning the first to complete successfully.
   *
   * <p>The paths run at once, through {@link Par#race}. The first to complete successfully wins,
   * and the others are cancelled; the race returns once they have stopped. If all fail, the first
   * failure is thrown: an unchecked one as it is, and a checked one wrapped in a {@link
   * VTaskExecutionException}.
   *
   * <p>Each path runs on a virtual thread of its own. A forked path sees the caller's bindings of
   * registered {@code ScopedValue} keys, holds its values of registered thread-locals, and inherits
   * its {@code InheritableThreadLocal} values, but no other plain {@code ThreadLocal}. Given one
   * path, the race returns it as it is, so it runs on the thread that runs the race.
   *
   * <p>The {@link NonEmptyList} guarantees at least one path, so this overload is total: there is
   * no empty case to guard and it never throws {@link IllegalArgumentException}.
   *
   * <p>If the calling thread is interrupted while it waits for the result, every path is cancelled,
   * and the path fails, once they have stopped, with a {@link VTaskExecutionException} whose cause
   * is the {@link InterruptedException}, with the interrupt status set. An interrupt that comes
   * later, while the losing paths stop, leaves the winner's result, and sets the interrupt status.
   * A path that ignores interrupts holds the result back until it ends; {@link
   * IOPath#detachOnCancel()} lets the caller go on without it, though the paths then see none of
   * the caller's bindings, nor hold its registered thread-locals.
   *
   * @param paths the non-empty IOPaths to race; must not be null
   * @param <A> the element type
   * @return an IOPath that completes with the first successful result
   * @throws NullPointerException if paths is null
   * @see #raceIO(List)
   */
  public static <A> IOPath<A> raceIO(NonEmptyList<IOPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    return raceIOUnchecked(paths.toJavaList());
  }

  private static <A> IOPath<A> raceIOUnchecked(List<IOPath<A>> paths) {
    if (paths.size() == 1) {
      return paths.getFirst();
    }

    VTask<A> first = Par.race(paths.stream().map(IOPath::asTask).toList());
    return new IOPath<>(IO.delay(first::run));
  }

  // ===== Each-based Traversal Operations =====
  //
  // Performance Note: These methods use a two-pass approach:
  // 1. First pass: Collect all elements from the structure into an intermediate List
  // 2. Second pass: Apply the effectful function to each element with fail-fast semantics
  //
  // This approach was chosen to provide fail-fast behaviour for Maybe/Either/Try - once a
  // failure is encountered, processing stops immediately without evaluating remaining elements.
  // However, the intermediate List allocation may be inefficient for very large structures.

  /**
   * Traverses a structure using an {@link org.higherkindedj.optics.Each} instance, applying a
   * MaybePath-returning function to each element.
   *
   * <p>This method extracts all elements from the structure using the Each instance, applies the
   * effectful function to each element, and collects the results. If any element produces Nothing,
   * the entire result is Nothing (fail-fast semantics).
   *
   * <p><strong>Performance:</strong> This method first collects all elements into an intermediate
   * list, then processes them. The fail-fast behaviour means processing stops at the first Nothing,
   * but the initial element collection traverses the entire structure. For very large structures
   * where early failure is likely, consider streaming approaches or lazy evaluation patterns.
   *
   * <pre>{@code
   * // Validate all orders in a user's order list
   * Each<List<Order>, Order> listEach = EachInstances.listEach();
   * MaybePath<List<Order>> validated = PathOps.traverseEachMaybe(
   *     user.orders(),
   *     listEach,
   *     order -> validateOrder(order)  // Returns MaybePath<Order>
   * );
   * }</pre>
   *
   * <p>The function sees each element as it is, a null one included, and must give back a non-null
   * result.
   *
   * @param structure the structure to traverse; must not be null
   * @param each the Each instance for extracting elements; must not be null
   * @param f the function to apply to each element; must not be null
   * @param <S> the structure type
   * @param <A> the element type
   * @return a MaybePath containing a list of results, or Nothing if any element fails
   * @throws NullPointerException if any argument is null
   */
  public static <S, A extends @Nullable Object> MaybePath<List<@NonNull A>> traverseEachMaybe(
      S structure, Each<S, A> each, Function<A, MaybePath<@NonNull A>> f) {
    Objects.requireNonNull(structure, "structure must not be null");
    Objects.requireNonNull(each, "each must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<A> elements = Traversals.getAll(each.each(), structure);
    return traverseMaybe(elements, f);
  }

  /**
   * Traverses a structure using an {@link org.higherkindedj.optics.Each} instance, applying an
   * EitherPath-returning function to each element.
   *
   * <p>If any element produces a Left error, the entire result is that Left error (fail-fast
   * semantics).
   *
   * <p><strong>Performance:</strong> This method first collects all elements into an intermediate
   * list, then processes them. The fail-fast behaviour means processing stops at the first Left,
   * but the initial element collection traverses the entire structure. For very large structures
   * where early failure is likely, consider streaming approaches or lazy evaluation patterns.
   *
   * <pre>{@code
   * Each<List<Order>, Order> listEach = EachInstances.listEach();
   * EitherPath<String, List<Order>> result = PathOps.traverseEachEither(
   *     user.orders(),
   *     listEach,
   *     order -> processOrder(order)  // Returns EitherPath<String, Order>
   * );
   * }</pre>
   *
   * <p>The function sees each element as it is, a null one included, and must give back a non-null
   * result.
   *
   * @param structure the structure to traverse; must not be null
   * @param each the Each instance for extracting elements; must not be null
   * @param f the function to apply to each element; must not be null
   * @param <E> the error type
   * @param <S> the structure type
   * @param <A> the element type
   * @return an EitherPath containing a list of results, or the first error
   * @throws NullPointerException if any argument is null
   */
  public static <E, S, A extends @Nullable Object>
      EitherPath<E, List<@NonNull A>> traverseEachEither(
          S structure, Each<S, A> each, Function<A, EitherPath<E, @NonNull A>> f) {
    Objects.requireNonNull(structure, "structure must not be null");
    Objects.requireNonNull(each, "each must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<A> elements = Traversals.getAll(each.each(), structure);
    return traverseEither(elements, f);
  }

  /**
   * Traverses a structure using an {@link org.higherkindedj.optics.Each} instance, applying a
   * ValidationPath-returning function to each element with error accumulation.
   *
   * <p>Unlike {@link #traverseEachEither}, this method accumulates all errors using the provided
   * Semigroup instead of failing on the first error. All elements are processed regardless of
   * earlier failures.
   *
   * <p><strong>Performance:</strong> This method first collects all elements into an intermediate
   * list, then processes them as {@link #traverseValidated} does, so the errors combine in element
   * order, in balanced pairs.
   *
   * <pre>{@code
   * Each<List<Order>, Order> listEach = EachInstances.listEach();
   * Semigroup<List<String>> errorSemigroup = Semigroups.list();
   *
   * ValidationPath<List<String>, List<Order>> result = PathOps.traverseEachValidated(
   *     user.orders(),
   *     listEach,
   *     order -> validateOrder(order),  // Returns ValidationPath<List<String>, Order>
   *     errorSemigroup
   * );
   * // Result contains all validation errors if any, or all valid orders
   * }</pre>
   *
   * <p>The function sees each element as it is, a null one included, and must give back a non-null
   * result.
   *
   * @param structure the structure to traverse; must not be null
   * @param each the Each instance for extracting elements; must not be null
   * @param f the function to apply to each element; must not be null
   * @param semigroup the Semigroup for accumulating errors; must not be null
   * @param <E> the error type
   * @param <S> the structure type
   * @param <A> the element type
   * @return a ValidationPath containing a list of results, or all accumulated errors
   * @throws NullPointerException if any argument is null
   */
  public static <E, S, A extends @Nullable Object>
      ValidationPath<E, List<@NonNull A>> traverseEachValidated(
          S structure,
          Each<S, A> each,
          Function<A, ValidationPath<E, @NonNull A>> f,
          Semigroup<E> semigroup) {
    Objects.requireNonNull(structure, "structure must not be null");
    Objects.requireNonNull(each, "each must not be null");
    Objects.requireNonNull(f, "f must not be null");
    Objects.requireNonNull(semigroup, "semigroup must not be null");

    List<A> elements = Traversals.getAll(each.each(), structure);
    return traverseValidated(elements, f, semigroup);
  }

  /**
   * Traverses a structure using an {@link org.higherkindedj.optics.Each} instance, applying a
   * TryPath-returning function to each element.
   *
   * <p>If any element throws an exception, the entire result is that failure (fail-fast semantics).
   *
   * <p><strong>Performance:</strong> This method first collects all elements into an intermediate
   * list, then processes them. The fail-fast behaviour means processing stops at the first failure,
   * but the initial element collection traverses the entire structure. For very large structures
   * where early failure is likely, consider streaming approaches or lazy evaluation patterns.
   *
   * <pre>{@code
   * Each<List<Order>, Order> listEach = EachInstances.listEach();
   * TryPath<List<Order>> result = PathOps.traverseEachTry(
   *     user.orders(),
   *     listEach,
   *     order -> processOrderUnsafe(order)  // Returns TryPath<Order>
   * );
   * }</pre>
   *
   * <p>The function sees each element as it is, a null one included, and must give back a non-null
   * result.
   *
   * @param structure the structure to traverse; must not be null
   * @param each the Each instance for extracting elements; must not be null
   * @param f the function to apply to each element; must not be null
   * @param <S> the structure type
   * @param <A> the element type
   * @return a TryPath containing a list of results, or the first failure
   * @throws NullPointerException if any argument is null
   */
  public static <S, A extends @Nullable Object> TryPath<List<@NonNull A>> traverseEachTry(
      S structure, Each<S, A> each, Function<A, TryPath<@NonNull A>> f) {
    Objects.requireNonNull(structure, "structure must not be null");
    Objects.requireNonNull(each, "each must not be null");
    Objects.requireNonNull(f, "f must not be null");

    List<A> elements = Traversals.getAll(each.each(), structure);
    return traverseTry(elements, f);
  }

  // ===== VStreamPath Operations =====

  /**
   * Concatenates a list of VStreamPaths into a single VStreamPath.
   *
   * <p>All elements from the first path are emitted before elements from the second, and so on.
   *
   * @param paths the list of VStreamPaths to concatenate; must not be null
   * @param <A> the element type
   * @return a VStreamPath containing all elements in order
   * @throws NullPointerException if paths is null
   */
  public static <A> VStreamPath<A> concatVStream(List<VStreamPath<A>> paths) {
    Objects.requireNonNull(paths, "paths must not be null");

    if (paths.isEmpty()) {
      return Path.vstreamEmpty();
    }

    return flattenVStream(Path.vstreamFromList(paths));
  }

  /**
   * Maps a function over a list and concatenates the resulting VStreamPaths.
   *
   * <p>Applies the function to each element and concatenates all resulting streams in order.
   *
   * @param items the items to traverse; must not be null
   * @param f the function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a VStreamPath containing all elements from all mapped streams
   * @throws NullPointerException if items or f is null
   */
  public static <A extends @Nullable Object, B> VStreamPath<B> traverseVStream(
      List<A> items, Function<A, VStreamPath<B>> f) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(f, "f must not be null");

    if (items.isEmpty()) {
      return Path.vstreamEmpty();
    }

    // A stream cannot hold a null item, so this streams the positions and hands f each item
    List<A> snapshot = new ArrayList<>(items);
    return Path.vstreamRange(0, snapshot.size()).via(i -> f.apply(snapshot.get(i)));
  }

  /**
   * Flattens a VStreamPath of VStreamPaths by concatenating all inner streams.
   *
   * <p>Elements from each inner stream are emitted in order.
   *
   * @param nested the nested VStreamPath to flatten; must not be null
   * @param <A> the element type
   * @return a flattened VStreamPath
   * @throws NullPointerException if nested is null
   */
  public static <A> VStreamPath<A> flattenVStream(VStreamPath<VStreamPath<A>> nested) {
    Objects.requireNonNull(nested, "nested must not be null");
    return nested.via(inner -> inner);
  }

  /**
   * Traverses a VStreamPath with parallel evaluation of the mapping function.
   *
   * <p>Applies the effectful function to each element with bounded concurrency, preserving input
   * order. This is the parallel equivalent of sequential {@code mapTask} operations.
   *
   * @param stream the VStreamPath to traverse; must not be null
   * @param concurrency the maximum number of elements to process concurrently; must be positive
   * @param f the effectful function to apply; must not be null
   * @param <A> the input element type
   * @param <B> the output element type
   * @return a VStreamPath with parallel-processed elements
   * @throws NullPointerException if stream or f is null
   * @throws IllegalArgumentException if concurrency is not positive
   */
  public static <A, B> VStreamPath<B> parTraverseVStream(
      VStreamPath<A> stream, int concurrency, Function<A, VTask<B>> f) {
    Objects.requireNonNull(stream, "stream must not be null");
    Objects.requireNonNull(f, "f must not be null");
    return stream.parEvalMap(concurrency, f);
  }

  /**
   * Collects all elements from a VStreamPath, giving the list {@link VStreamPath#toList()} gives.
   *
   * <p>This is a terminal operation that produces a VTaskPath containing the collected list.
   * Elements in the result are in the same order as the source stream.
   *
   * <p><b>Warning:</b> For infinite streams, this does not end until its thread is interrupted, by
   * a timeout for example. Use {@link VStreamPath#take(long)} first.
   *
   * @param stream the VStreamPath to collect; must not be null
   * @param batchSize the number of elements in each batch; must be positive
   * @param <A> the element type
   * @return a VTaskPath that produces the list of all elements
   * @throws NullPointerException if stream is null
   * @throws IllegalArgumentException if batchSize is not positive
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. A stream is read one pull at a time,
   *     so this runs nothing in parallel. Use {@link VStreamPath#toList()}, which gives the same
   *     list. To run each element's work in parallel, do the work inside the task that the function
   *     you give {@link VStreamPath#parEvalMap} or {@link VStreamPath#parEvalMapUnordered} returns,
   *     as in {@code n -> VTask.of(() -> work(n))}, and collect with {@code toList()}.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  @SuppressWarnings("removal") // delegates to the deprecated method until its removal
  public static <A> VTaskPath<List<A>> parCollectVStream(VStreamPath<A> stream, int batchSize) {
    Objects.requireNonNull(stream, "stream must not be null");
    return stream.parCollect(batchSize);
  }

  private static <P> List<P> copyOfPaths(List<P> paths) {
    Objects.requireNonNull(paths, "paths must not be null");
    for (P path : paths) {
      Objects.requireNonNull(path, "paths must not contain null");
    }
    return List.copyOf(paths);
  }
}
