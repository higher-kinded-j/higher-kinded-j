// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.function.Function4;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.internal.Interrupts;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * Utility class providing parallel combinators for {@link VTask} computations.
 *
 * <p>{@code Par} provides operations for executing multiple VTasks concurrently in one structured
 * scope. All operations in this class leverage virtual threads for lightweight concurrent execution
 * with proper cancellation semantics.
 *
 * <p><b>Key operations:</b>
 *
 * <ul>
 *   <li>{@link #zip(VTask, VTask)} - Execute two tasks in parallel, combine results
 *   <li>{@link #zip3(VTask, VTask, VTask)} - Execute three tasks in parallel, combine results
 *   <li>{@link #map2(VTask, VTask, BiFunction)} - Execute two tasks in parallel, apply function
 *   <li>{@link #map3(VTask, VTask, VTask, Function3)} - The same for three tasks
 *   <li>{@link #map4(VTask, VTask, VTask, VTask, Function4)} - The same for four tasks
 *   <li>{@link #race(List)} - Return the first task to succeed
 *   <li>{@link #all(List)} - Wait for all tasks to complete
 *   <li>{@link #traverse(List, Function)} - Apply function to list, execute results in parallel
 * </ul>
 *
 * <p><b>Error handling:</b> Most operations use fail-fast semantics - if any task fails, the entire
 * operation fails and other tasks are cancelled. The {@link #race(List)} operation returns the
 * first successful result or fails if all tasks fail.
 *
 * <p>When a task is cancelled and its cleanup throws, that cleanup failure is carried as a
 * suppressed exception on the failure the run throws. A run that succeeds still returns its value;
 * a loser's cleanup failure is dropped when the run has a decided result (as in {@code race} or
 * {@code Scope.anySucceed()}).
 *
 * <p><b>Example:</b>
 *
 * <pre>{@code
 * VTask<String> fetchUser = VTask.of(() -> userService.getUser(id));
 * VTask<String> fetchProfile = VTask.of(() -> profileService.getProfile(id));
 *
 * // Execute both in parallel and combine results
 * VTask<UserProfile> combined = Par.map2(
 *     fetchUser,
 *     fetchProfile,
 *     (user, profile) -> new UserProfile(user, profile)
 * );
 *
 * UserProfile result = combined.run();
 * }</pre>
 *
 * <p>A forked task sees the forking thread's bindings of each {@link ScopedValue} key registered
 * with {@link org.higherkindedj.hkt.propagation.ContextPropagation#register}, and holds its value
 * of each thread-local registered with {@link
 * org.higherkindedj.hkt.propagation.ContextPropagation#registerThreadLocal}.
 *
 * @see VTask
 * @see Scope
 */
public final class Par {

  private static final String NULL_TASK_RESULT =
      "the task returned null, and a VTask always gives a value";
  private static final String NULL_TASK = "function returned null task for item: ";

  private Par() {
    // Utility class - prevent instantiation
  }

  /**
   * Executes two tasks in parallel and combines their results into a tuple-like record.
   *
   * <p>Both tasks are forked simultaneously in one scope. If either task fails, the entire
   * operation fails and the other task is cancelled. A cancelled task's cleanup failure is carried
   * as a suppressed exception on the failure the run throws.
   *
   * @param <A> The type of the first task's result.
   * @param <B> The type of the second task's result.
   * @param taskA The first task. Must not be null.
   * @param taskB The second task. Must not be null.
   * @return A {@code VTask} that produces a {@link Tuple2} containing both results. Never null.
   * @throws NullPointerException if either task is null.
   */
  public static <A, B> VTask<Tuple2<A, B>> zip(VTask<A> taskA, VTask<B> taskB) {
    Objects.requireNonNull(taskA, "taskA cannot be null");
    Objects.requireNonNull(taskB, "taskB cannot be null");

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        var subtaskA = scope.fork(checked(taskA, failures));
        var subtaskB = scope.fork(checked(taskB, failures));
        try {
          scope.join();
          return new Tuple2<>(subtaskA.get(), subtaskB.get());
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Executes three tasks in parallel and combines their results into a tuple-like record.
   *
   * <p>All tasks are forked simultaneously in one scope. If any task fails, the entire operation
   * fails and the other tasks are cancelled. A cancelled task's cleanup failure is carried as a
   * suppressed exception on the failure the run throws.
   *
   * @param <A> The type of the first task's result.
   * @param <B> The type of the second task's result.
   * @param <C> The type of the third task's result.
   * @param taskA The first task. Must not be null.
   * @param taskB The second task. Must not be null.
   * @param taskC The third task. Must not be null.
   * @return A {@code VTask} that produces a {@link Tuple3} containing all results. Never null.
   * @throws NullPointerException if any task is null.
   */
  public static <A, B, C> VTask<Tuple3<A, B, C>> zip3(
      VTask<A> taskA, VTask<B> taskB, VTask<C> taskC) {
    Objects.requireNonNull(taskA, "taskA cannot be null");
    Objects.requireNonNull(taskB, "taskB cannot be null");
    Objects.requireNonNull(taskC, "taskC cannot be null");

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        var subtaskA = scope.fork(checked(taskA, failures));
        var subtaskB = scope.fork(checked(taskB, failures));
        var subtaskC = scope.fork(checked(taskC, failures));
        try {
          scope.join();
          return new Tuple3<>(subtaskA.get(), subtaskB.get(), subtaskC.get());
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Executes two tasks in parallel and applies a combining function to their results.
   *
   * @param <A> The type of the first task's result.
   * @param <B> The type of the second task's result.
   * @param <R> The type of the combined result.
   * @param taskA The first task. Must not be null.
   * @param taskB The second task. Must not be null.
   * @param combiner The function to combine the results. Must not be null, and must not return
   *     null: a null result fails the task with a {@link NullPointerException}.
   * @return A {@code VTask} that produces the combined result. Never null.
   * @throws NullPointerException if any argument is null.
   */
  public static <A, B, R> VTask<R> map2(
      VTask<A> taskA, VTask<B> taskB, BiFunction<? super A, ? super B, ? extends R> combiner) {
    Objects.requireNonNull(taskA, "taskA cannot be null");
    Objects.requireNonNull(taskB, "taskB cannot be null");
    Objects.requireNonNull(combiner, "combiner cannot be null");

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        var subtaskA = scope.fork(checked(taskA, failures));
        var subtaskB = scope.fork(checked(taskB, failures));
        try {
          scope.join();
          return Objects.requireNonNull(
              combiner.apply(subtaskA.get(), subtaskB.get()), "combiner must not return null");
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Executes three tasks in parallel and applies a combining function to their results.
   *
   * @param <A> The type of the first task's result.
   * @param <B> The type of the second task's result.
   * @param <C> The type of the third task's result.
   * @param <R> The type of the combined result.
   * @param taskA The first task. Must not be null.
   * @param taskB The second task. Must not be null.
   * @param taskC The third task. Must not be null.
   * @param combiner The function to combine the results. Must not be null, and must not return
   *     null: a null result fails the task with a {@link NullPointerException}.
   * @return A {@code VTask} that produces the combined result. Never null.
   * @throws NullPointerException if any argument is null.
   */
  public static <A, B, C, R> VTask<R> map3(
      VTask<A> taskA,
      VTask<B> taskB,
      VTask<C> taskC,
      Function3<? super A, ? super B, ? super C, ? extends R> combiner) {
    Objects.requireNonNull(taskA, "taskA cannot be null");
    Objects.requireNonNull(taskB, "taskB cannot be null");
    Objects.requireNonNull(taskC, "taskC cannot be null");
    Objects.requireNonNull(combiner, "combiner cannot be null");

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        var subtaskA = scope.fork(checked(taskA, failures));
        var subtaskB = scope.fork(checked(taskB, failures));
        var subtaskC = scope.fork(checked(taskC, failures));
        try {
          scope.join();
          return Objects.requireNonNull(
              combiner.apply(subtaskA.get(), subtaskB.get(), subtaskC.get()),
              "combiner must not return null");
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Executes four tasks in parallel and applies a combining function to their results.
   *
   * <p>All four are forked in one scope, so the first failure cancels the other three at once. The
   * task ends, with that failure, once they have stopped. A cancelled task's cleanup failure is
   * carried as a suppressed exception on the failure the run throws.
   *
   * @param <A> The type of the first task's result.
   * @param <B> The type of the second task's result.
   * @param <C> The type of the third task's result.
   * @param <D> The type of the fourth task's result.
   * @param <R> The type of the combined result.
   * @param taskA The first task. Must not be null.
   * @param taskB The second task. Must not be null.
   * @param taskC The third task. Must not be null.
   * @param taskD The fourth task. Must not be null.
   * @param combiner The function to combine the results. Must not be null, and must not return
   *     null: a null result fails the task with a {@link NullPointerException}.
   * @return A {@code VTask} that produces the combined result. Never null.
   * @throws NullPointerException if any argument is null.
   */
  public static <A, B, C, D, R> VTask<R> map4(
      VTask<A> taskA,
      VTask<B> taskB,
      VTask<C> taskC,
      VTask<D> taskD,
      Function4<? super A, ? super B, ? super C, ? super D, ? extends R> combiner) {
    Objects.requireNonNull(taskA, "taskA cannot be null");
    Objects.requireNonNull(taskB, "taskB cannot be null");
    Objects.requireNonNull(taskC, "taskC cannot be null");
    Objects.requireNonNull(taskD, "taskD cannot be null");
    Objects.requireNonNull(combiner, "combiner cannot be null");

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        var subtaskA = scope.fork(checked(taskA, failures));
        var subtaskB = scope.fork(checked(taskB, failures));
        var subtaskC = scope.fork(checked(taskC, failures));
        var subtaskD = scope.fork(checked(taskD, failures));
        try {
          scope.join();
          return Objects.requireNonNull(
              combiner.apply(subtaskA.get(), subtaskB.get(), subtaskC.get(), subtaskD.get()),
              "combiner must not return null");
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Races multiple tasks, returning the result of the first one to complete successfully.
   *
   * <p>All tasks are started in parallel. As soon as one task completes successfully, its result is
   * returned and other tasks are cancelled. If all tasks fail, the first failure is thrown. A
   * cancelled task's cleanup failure is carried as a suppressed exception when the run throws a
   * failure. When the run succeeds, a loser's cleanup failure is dropped.
   *
   * @param <A> The type of the tasks' results.
   * @param tasks The list of tasks to race. Must not be null or empty, and must not contain nulls.
   * @return A {@code VTask} that produces the first successful result. Never null.
   * @throws NullPointerException if {@code tasks} is null or contains null.
   * @throws IllegalArgumentException if {@code tasks} is empty.
   */
  public static <A> VTask<A> race(List<VTask<A>> tasks) {
    List<VTask<A>> racing = copyOfTasks(tasks);
    if (racing.isEmpty()) {
      throw new IllegalArgumentException("tasks cannot be empty");
    }

    return () -> {
      List<Throwable> failures = new ArrayList<>();
      var scope = ScopeEngine.current().open(ScopeEngine.Joiner.<A>anySuccessfulResultOrThrow());
      Throwable primary = null;
      try {
        for (VTask<A> task : racing) {
          scope.fork(checked(task, failures));
        }
        try {
          return scope.join();
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Executes all tasks in parallel and collects their results into a list.
   *
   * <p>All tasks are forked simultaneously. If any task fails, the entire operation fails and other
   * tasks are cancelled. Results are collected in the same order as the input tasks. A cancelled
   * task's cleanup failure is carried as a suppressed exception on the failure the run throws.
   *
   * @param <A> The type of the tasks' results.
   * @param tasks The list of tasks to execute. Must not be null or contain nulls.
   * @return A {@code VTask} that produces an unmodifiable list of all results. Never null.
   * @throws NullPointerException if {@code tasks} is null or contains null.
   */
  public static <A> VTask<List<A>> all(List<VTask<A>> tasks) {
    List<VTask<A>> forking = copyOfTasks(tasks);

    if (forking.isEmpty()) {
      return VTask.succeed(List.of());
    }

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        List<ScopeEngine.Subtask<A>> subtasks = new ArrayList<>(forking.size());

        for (VTask<A> task : forking) {
          subtasks.add(scope.fork(checked(task, failures)));
        }

        try {
          scope.join();

          List<A> results = new ArrayList<>(subtasks.size());
          for (var subtask : subtasks) {
            results.add(subtask.get());
          }
          return Collections.unmodifiableList(results);
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * Applies a function to each element in a list and executes the resulting tasks in parallel.
   *
   * <p>This is equivalent to mapping a function over a list to produce tasks, then executing all
   * tasks in parallel with {@link #all(List)}. A cancelled task's cleanup failure is carried as a
   * suppressed exception on the failure the run throws.
   *
   * @param <A> The type of elements in the input list.
   * @param <B> The type of results from the tasks.
   * @param items The list of items to process. Must not be null.
   * @param f The function that creates a task for each item. Must not be null.
   * @return A {@code VTask} that produces an unmodifiable list of all results. Never null.
   * @throws NullPointerException if any argument is null.
   */
  public static <A extends @Nullable Object, B> VTask<List<B>> traverse(
      List<A> items, Function<A, VTask<B>> f) {
    Objects.requireNonNull(items, "items cannot be null");
    Objects.requireNonNull(f, "f cannot be null");
    List<A> processing = new ArrayList<>(items);

    if (processing.isEmpty()) {
      return VTask.succeed(List.of());
    }

    return () -> {
      List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
      var scope = ScopeEngine.current().open();
      Throwable primary = null;
      try {
        List<ScopeEngine.Subtask<B>> subtasks = new ArrayList<>(processing.size());

        for (A item : processing) {
          VTask<B> task = f.apply(item);
          Objects.requireNonNull(task, () -> NULL_TASK + item);
          subtasks.add(scope.fork(checked(task, failures)));
        }

        try {
          scope.join();

          List<B> results = new ArrayList<>(subtasks.size());
          for (var subtask : subtasks) {
            results.add(subtask.get());
          }
          return Collections.unmodifiableList(results);
        } catch (Throwable t) {
          primary = t;
          throw t;
        }
      } finally {
        scope.close();
        if (primary != null) {
          carryCancelledFailures(failures, primary);
        }
      }
    };
  }

  /**
   * The task as a callable for a scope, refusing the null a hand-written task may still return, so
   * the subtask fails as it would on any other failure.
   */
  private static <A> Callable<A> checked(VTask<A> task) {
    return checked(task, null);
  }

  /**
   * The task as a callable for a scope, refusing null and recording every failure in {@code
   * failures} so the run can carry cancelled subtasks' cleanup failures as suppressed exceptions.
   */
  private static <A> Callable<A> checked(VTask<A> task, @Nullable List<Throwable> failures) {
    VTask<A> refusingNull = () -> Objects.requireNonNull(task.execute(), NULL_TASK_RESULT);
    VTask<A> recording =
        failures == null
            ? refusingNull
            : () -> {
              try {
                return refusingNull.execute();
              } catch (Throwable t) {
                failures.add(t);
                throw t;
              }
            };
    return recording.asCallable();
  }

  /**
   * Adds each recorded failure that is not a cancellation echo as suppressed onto {@code primary}.
   * A cancellation echo is an {@link InterruptedException}, bare or wrapped in a {@link
   * VTaskExecutionException}.
   */
  private static void carryCancelledFailures(List<Throwable> failures, Throwable primary) {
    for (Throwable failure : failures) {
      if (!Interrupts.isInterrupt(failure)) {
        Cleanup.suppress(primary, failure);
      }
    }
  }

  private static <A> List<VTask<A>> copyOfTasks(List<VTask<A>> tasks) {
    Objects.requireNonNull(tasks, "tasks cannot be null");
    for (VTask<A> task : tasks) {
      Objects.requireNonNull(task, "tasks cannot contain null");
    }
    return List.copyOf(tasks);
  }

  /**
   * A simple tuple type for holding two values.
   *
   * @param <A> The type of the first value.
   * @param <B> The type of the second value.
   * @param first The first value.
   * @param second The second value.
   */
  public record Tuple2<A, B>(A first, B second) {}

  /**
   * A simple tuple type for holding three values.
   *
   * @param <A> The type of the first value.
   * @param <B> The type of the second value.
   * @param <C> The type of the third value.
   * @param first The first value.
   * @param second The second value.
   * @param third The third value.
   */
  public record Tuple3<A, B, C>(A first, B second, C third) {}
}
