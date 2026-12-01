// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * A mutable cell, shared by tasks that run at the same time, whose operations are themselves {@link
 * VTask}s.
 *
 * <p>Nothing happens when an operation is called: it describes a read or a write, which takes place
 * each time the task it returns is run. So a {@code Ref} composes with {@link VTask#flatMap},
 * {@link Par} and {@link Scope} as any other task does, and its writes stay inside the program
 * rather than happen while it is being built.
 *
 * <pre>{@code
 * VTask<Integer> counted =
 *     Ref.of(0).flatMap(counter ->
 *         Par.traverse(items, item -> counter.update(n -> n + 1))
 *             .flatMap(_ -> counter.get()));
 * }</pre>
 *
 * <p>A {@code Ref} always holds a value, never {@code null}. Each write is atomic, and no update is
 * lost when many tasks update the cell at once. The cell guards which object it holds, not what is
 * inside that object, and {@link #get()} gives every task the same one. So hold an immutable value,
 * such as a record or a {@code List.copyOf}, and give each update a new one: a list changed in
 * place loses elements, however the cell is updated.
 *
 * <p><b>Functions run again under contention.</b> {@link #update}, {@link #updateAndGet}, {@link
 * #getAndUpdate} and {@link #modify} apply their function to the current value, then store the
 * result only if no other task has changed the cell meanwhile. If one has, the function is applied
 * again to the newer value. So the function may run more than once for one update, and must be
 * pure: anything else it does, such as logging or a call to another service, may happen more than
 * once. To update the cell with the result of a task, which cannot be undone and run again, keep
 * that task outside the update: run it first, then store what it gave.
 *
 * <p>Create a {@code Ref} with {@link #of}, which makes the cell when its task runs, so each run of
 * a program has a cell of its own. For a cell that must exist before any program runs, such as a
 * {@code final} field of a service, use {@link #unsafeCreate}.
 *
 * <p>Each operation returns a plain {@code VTask}, so {@code Path.vtaskPath(ref.get())} lifts it
 * into a {@code VTaskPath}.
 *
 * @param <A> the type of the value the cell holds
 * @see Promise
 * @see VTask#memoize()
 */
public final class Ref<A> {

  private final AtomicReference<A> cell;

  private Ref(A initial) {
    this.cell = new AtomicReference<>(initial);
  }

  /**
   * Returns a task that creates a {@code Ref} holding {@code initial}. Each run of the task creates
   * a new cell, so creating shared state is an effect like any other, and two runs of one program
   * never share a cell by accident.
   *
   * @param initial the value the new cell holds. Must not be null.
   * @param <A> the type of the value
   * @return a task that gives a new {@code Ref}. Never null.
   * @throws NullPointerException if {@code initial} is null
   */
  public static <A> VTask<Ref<A>> of(A initial) {
    Validation.coreType().requireValue(initial, Ref.class, OF);
    return () -> new Ref<>(initial);
  }

  /**
   * Creates a {@code Ref} holding {@code initial} at once, outside any task. Use it where the cell
   * must exist before any program runs, such as a {@code final} field of a service; inside a
   * program, use {@link #of}, so that each run has a cell of its own. Like {@link VTask#run()}, it
   * crosses the boundary between describing work and doing it.
   *
   * @param initial the value the new cell holds. Must not be null.
   * @param <A> the type of the value
   * @return a new {@code Ref}. Never null.
   * @throws NullPointerException if {@code initial} is null
   */
  public static <A> Ref<A> unsafeCreate(A initial) {
    Validation.coreType().requireValue(initial, Ref.class, UNSAFE_CREATE);
    return new Ref<>(initial);
  }

  /**
   * Returns a task that reads the value the cell holds when the task runs.
   *
   * @return a task that gives the current value. Never null.
   */
  public VTask<A> get() {
    return cell::get;
  }

  /**
   * Returns a task that stores {@code value} in the cell.
   *
   * @param value the value to store. Must not be null.
   * @return a task that stores the value and gives {@link Unit#INSTANCE}. Never null.
   * @throws NullPointerException if {@code value} is null
   */
  public VTask<Unit> set(A value) {
    Validation.coreType().requireValue(value, Ref.class, SET);
    return () -> {
      cell.set(value);
      return Unit.INSTANCE;
    };
  }

  /**
   * Returns a task that stores {@code value} in the cell and gives the value it replaced.
   *
   * @param value the value to store. Must not be null.
   * @return a task that gives the value the cell held before. Never null.
   * @throws NullPointerException if {@code value} is null
   */
  public VTask<A> getAndSet(A value) {
    Validation.coreType().requireValue(value, Ref.class, GET_AND_SET);
    return () -> cell.getAndSet(value);
  }

  /**
   * Returns a task that replaces the value in the cell with {@code f} applied to it.
   *
   * <p>Under contention {@code f} may run more than once, so it must be pure: see the class
   * description. If {@code f} throws or returns {@code null}, the task fails and the cell keeps its
   * value.
   *
   * @param f gives the new value from the current one. Must not be null, must be pure, and must not
   *     return null.
   * @return a task that updates the cell and gives {@link Unit#INSTANCE}. Never null.
   * @throws NullPointerException if {@code f} is null
   */
  public VTask<Unit> update(Function<? super A, ? extends A> f) {
    Validation.function().require(f, "f", UPDATE);
    return () -> {
      cell.updateAndGet(current -> next(f, current));
      return Unit.INSTANCE;
    };
  }

  /**
   * Returns a task that replaces the value in the cell with {@code f} applied to it, and gives the
   * new value.
   *
   * <p>Under contention {@code f} may run more than once, so it must be pure: see the class
   * description. If {@code f} throws or returns {@code null}, the task fails and the cell keeps its
   * value.
   *
   * @param f gives the new value from the current one. Must not be null, must be pure, and must not
   *     return null.
   * @return a task that gives the value stored. Never null.
   * @throws NullPointerException if {@code f} is null
   */
  public VTask<A> updateAndGet(Function<? super A, ? extends A> f) {
    Validation.function().require(f, "f", UPDATE_AND_GET);
    return () -> cell.updateAndGet(current -> next(f, current));
  }

  /**
   * Returns a task that replaces the value in the cell with {@code f} applied to it, and gives the
   * value it replaced.
   *
   * <p>Under contention {@code f} may run more than once, so it must be pure: see the class
   * description. If {@code f} throws or returns {@code null}, the task fails and the cell keeps its
   * value.
   *
   * @param f gives the new value from the current one. Must not be null, must be pure, and must not
   *     return null.
   * @return a task that gives the value the cell held before. Never null.
   * @throws NullPointerException if {@code f} is null
   */
  public VTask<A> getAndUpdate(Function<? super A, ? extends A> f) {
    Validation.function().require(f, "f", GET_AND_UPDATE);
    return () -> cell.getAndUpdate(current -> next(f, current));
  }

  /**
   * Returns a task that replaces the value in the cell and gives a result worked out from the same
   * value, in one atomic step. {@code f} gives both as a {@link Pair}: the new value first, the
   * result second.
   *
   * <pre>{@code
   * // Take the next ticket number, and leave the following one in the cell
   * VTask<Integer> ticket = counter.modify(n -> Pair.of(n + 1, n));
   * }</pre>
   *
   * <p>Under contention {@code f} may run more than once, so it must be pure: see the class
   * description. If {@code f} throws, or returns {@code null} or a pair holding {@code null}, the
   * task fails and the cell keeps its value.
   *
   * @param f gives the new value and the result from the current value. Must not be null, must be
   *     pure, and must not return null or a pair holding null.
   * @param <B> the type of the result
   * @return a task that updates the cell and gives the result. Never null.
   * @throws NullPointerException if {@code f} is null
   */
  public <B> VTask<B> modify(Function<? super A, ? extends Pair<? extends A, ? extends B>> f) {
    Validation.function().require(f, "f", MODIFY);
    return () -> {
      while (true) {
        A current = cell.get();
        Pair<? extends A, ? extends B> outcome =
            Objects.requireNonNull(f.apply(current), "f must not return null");
        A next = Objects.requireNonNull(outcome.first(), "f must not give a null new value");
        B result = Objects.requireNonNull(outcome.second(), "f must not give a null result");
        // Leaving the same value is a read, so it needs no write that readers would contend for
        if (next == current || cell.compareAndSet(current, next)) {
          return result;
        }
      }
    };
  }

  private static <A> A next(Function<? super A, ? extends A> f, A current) {
    return Objects.requireNonNull(f.apply(current), "f must not return null");
  }
}
