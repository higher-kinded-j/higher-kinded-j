// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vtask;

import static org.higherkindedj.hkt.util.validation.Operation.COMPLETE;

import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * A cell that is completed once and read many times, for handing a value from one task to others
 * that run at the same time. A task that reads it before it is completed waits until a value
 * arrives.
 *
 * <p>Like {@link Ref}, its operations are themselves {@link VTask}s: nothing happens when one is
 * called, only each time the task it returns is run.
 *
 * <pre>{@code
 * VTask<String> handedOver =
 *     Promise.<String>create().flatMap(p ->
 *         Par.zip(producer().flatMap(p::complete), p.get())
 *             .map(Par.Tuple2::second));
 * }</pre>
 *
 * <p>The first {@link #complete} to run sets the value, and every later one leaves it as it is and
 * gives {@code false}. So several tasks may race to complete one {@code Promise}, as the tasks in a
 * {@link Par#race} do, and the losers need no error handling. A {@code Promise} holds a value,
 * never {@code null}, and never a failure: to hand a failure over, complete it with a value that
 * says what went wrong, such as an {@code Either} or a {@code Try}. Every reader gets the same
 * object, so complete it with an immutable one.
 *
 * <p>{@link #get()} never spins. On a virtual thread, as {@link Par}, {@link Scope} and {@link
 * VTask#runAsync()} run a task, it waits by parking the thread, which frees the carrier thread for
 * other work and never pins it. Run with {@link VTask#run()} on a platform thread, it blocks that
 * thread until the value arrives. A wait that is interrupted, such as that of the loser in a {@link
 * Par#race} or of a task in a {@link Scope} that shuts down, stops, and the {@code Promise} keeps
 * nothing of it.
 *
 * <p>Create a {@code Promise} with {@link #create}, which makes the cell when its task runs, so
 * each run of a program has a cell of its own. For a cell that must exist before any program runs,
 * such as a {@code final} field that signals a service is ready, use {@link #unsafeCreate}.
 *
 * @param <A> the type of the value the cell holds once completed
 * @see Ref
 * @see VTask#memoize()
 */
public final class Promise<A> {

  // Only ever completed with a value: nothing outside this class can fail or cancel it
  private final CompletableFuture<A> cell = new CompletableFuture<>();

  private Promise() {}

  /**
   * Returns a task that creates a {@code Promise} that is not yet completed. Each run of the task
   * creates a new cell, so two runs of one program never share a cell by accident.
   *
   * @param <A> the type of the value the cell will hold
   * @return a task that gives a new {@code Promise}. Never null.
   */
  public static <A> VTask<Promise<A>> create() {
    return Promise::new;
  }

  /**
   * Creates, at once and outside any task, a {@code Promise} that is not yet completed. Use it
   * where the cell must exist before any program runs, such as a {@code final} field of a service;
   * inside a program, use {@link #create}, so that each run has a cell of its own. Like {@link
   * VTask#run()}, it crosses the boundary between describing work and doing it.
   *
   * @param <A> the type of the value the cell will hold
   * @return a new {@code Promise}. Never null.
   */
  public static <A> Promise<A> unsafeCreate() {
    return new Promise<>();
  }

  /**
   * Returns a task that completes this {@code Promise} with {@code value}, if nothing has completed
   * it yet, and wakes every task waiting in {@link #get()}.
   *
   * <p>The task gives {@code true} when it set the value, and {@code false} when another completion
   * got there first, which leaves the value as it was. It never fails: several tasks completing one
   * {@code Promise} is normal.
   *
   * @param value the value to complete with. Must not be null.
   * @return a task that gives whether this completion set the value. Never null.
   * @throws NullPointerException if {@code value} is null
   */
  public VTask<Boolean> complete(A value) {
    Validation.coreType().requireValue(value, Promise.class, COMPLETE);
    return () -> cell.complete(value);
  }

  /**
   * Returns a task that gives the value, waiting until one arrives if this {@code Promise} is not
   * yet completed.
   *
   * <p>The wait parks a virtual thread, and blocks a platform thread. If the thread is interrupted,
   * the wait stops and the task fails with an {@link InterruptedException}, as {@code Thread.sleep}
   * does, so a cancelled reader, such as the loser in a {@link Par#race}, is never left waiting.
   * The {@code Promise} keeps nothing of a reader that stopped.
   *
   * @return a task that gives the value. Never null.
   */
  public VTask<A> get() {
    // get() and not join(): join() ignores an interrupt and goes on waiting
    return cell::get;
  }

  /**
   * Returns a task that gives the value if this {@code Promise} is completed, without waiting.
   *
   * @return a task that gives {@link Maybe#just} the value, or {@link Maybe#nothing} if the {@code
   *     Promise} is not yet completed. Never null.
   */
  public VTask<Maybe<A>> tryGet() {
    return () -> cell.isDone() ? Maybe.just(cell.resultNow()) : Maybe.nothing();
  }
}
