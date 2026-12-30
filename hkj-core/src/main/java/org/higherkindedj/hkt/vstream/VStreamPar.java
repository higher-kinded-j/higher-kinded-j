// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.util.*;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/**
 * Utility class providing parallel combinators for {@link VStream} computations.
 *
 * <p>{@code VStreamPar} provides operations for processing stream elements concurrently on virtual
 * threads in a structured scope. The operations with a concurrency or buffer limit bound the number
 * of elements in flight, so a slow consumer slows the reading without an explicit backpressure
 * protocol.
 *
 * <p><b>Key operations:</b>
 *
 * <ul>
 *   <li>{@link #parEvalMap(VStream, int, Function)} - Apply effectful function with bounded
 *       concurrency, preserving input order
 *   <li>{@link #parEvalMapUnordered(VStream, int, Function)} - Apply effectful function with
 *       bounded concurrency, emitting each result as its task completes
 *   <li>{@link #parEvalFlatMap(VStream, int, Function)} - Apply stream-producing function with
 *       bounded concurrency, reading the streams it gives one after another, in order
 *   <li>{@link #merge(List)} - Merge multiple streams concurrently
 *   <li>{@link #merge(List, int)} - Merge multiple streams concurrently with bounded read-ahead
 * </ul>
 *
 * <p><b>Backpressure model:</b> VStream is pull-based; the consumer drives evaluation by requesting
 * elements. The parallel operations in this class add bounded concurrency on top of this pull
 * model. {@link #parEvalMap}, and {@link #parEvalFlatMap}, which is built on it, read a batch of up
 * to {@code concurrency} elements when they are pulled, and {@link #parEvalMapUnordered} keeps no
 * more than {@code concurrency} tasks and results ahead of the consumer, so a slow consumer slows
 * the reading. {@link #merge(List, int)} gives each source its own read-ahead limit, including any
 * pull in progress. {@link #merge(List)} reads each source as fast as it gives elements and holds
 * those not yet pulled without a limit.
 *
 * <p><b>Error handling:</b> An element whose task fails is a failed element in its place, as one
 * whose {@link VStream#mapTask} task fails is, and the other tasks run on. A {@link
 * VStream#recover} after the operation therefore gives a value in its place and the stream goes on;
 * without one, a terminal operation fails with the task's error. A failed element from further up,
 * such as one whose {@code mapTask} task failed, is handed on in the same way. An interrupted task,
 * or a {@code parEvalMap} or {@code parEvalMapUnordered} function that fails, ends the stream, and
 * the other tasks in flight are cancelled by their scope. If reading the source fails, the elements
 * read before the failure are processed and handed on first, then the stream fails; an interrupt
 * stops the processing at once. A merge of several streams stops every source at a failed element,
 * as at any other failure.
 *
 * <p><b>Example:</b>
 *
 * <pre>{@code
 * VStream<String> userIds = VStream.fromList(List.of("u1", "u2", "u3", "u4"));
 *
 * // Fetch user profiles concurrently, at most 2 in flight at a time
 * VStream<UserProfile> profiles = VStreamPar.parEvalMap(
 *     userIds, 2,
 *     id -> VTask.of(() -> apiClient.fetchProfile(id))
 * );
 *
 * List<UserProfile> result = profiles.toList().run();
 * }</pre>
 *
 * <p><b>Concurrency guidance:</b>
 *
 * <ul>
 *   <li>For tasks that wait on I/O, such as calls to another service: the number of calls that
 *       service accepts at once, since virtual threads make the waiting cheap
 *   <li>For tasks that compute: no more than {@code Runtime.getRuntime().availableProcessors()},
 *       which is how many virtual threads run at once by default
 *   <li>A concurrency of 1 runs one task at a time, as {@code mapTask} does, but each on a virtual
 *       thread
 * </ul>
 *
 * @see VStream
 * @see VTask
 * @see org.higherkindedj.hkt.vtask.Scope
 */
public final class VStreamPar {

  /** A value of {@link #parEvalMap} holds no stream that the stream must close. */
  private static final Function<Object, VStream<?>> HOLDS_NOTHING = _ -> VStream.empty();

  private static final int UNBOUNDED_MERGE = 0;

  private VStreamPar() {
    // Utility class - prevent instantiation
  }

  // ===== Internal merge signal types =====

  /**
   * Signal type for the queue-based merge. Each source stream pushes its elements and its own
   * failure to a shared queue, the merge's joiner pushes each source's end, and closing the run
   * pushes {@link Closed}; the consumer VStream pulls from the queue to build the output.
   */
  private sealed interface MergeSignal<A> {
    /** An element produced by a source stream. */
    record Element<A>(A value) implements MergeSignal<A> {}

    /** An element occupying one slot of its source's read-ahead capacity. */
    record BufferedElement<A>(A value, Semaphore room) implements MergeSignal<A> {}

    /**
     * A source stream has ended, and its thread has put back the registered thread-locals. The
     * merge's joiner sends it.
     */
    record SourceDone<A>() implements MergeSignal<A> {}

    /** A source stream failed with an exception. */
    record SourceError<A>(Throwable cause) implements MergeSignal<A> {}

    /** The run was closed, which ends it. */
    record Closed<A>() implements MergeSignal<A> {}
  }

  /**
   * Applies an effectful function to each element with bounded concurrency, preserving input order.
   *
   * <p>Elements are pulled from the source stream in batches of up to {@code concurrency} elements.
   * Each element's {@link VTask} is forked onto a virtual thread in one scope. Results are
   * collected in the same order as the input elements, then emitted before the next batch is
   * pulled. If reading the source fails part-way through a batch, the elements read before the
   * failure are processed and emitted first, then the stream fails.
   *
   * <p>A task that fails, or gives null, makes its element a failed element in its place among the
   * batch's results, as a failed {@link VStream#mapTask} task does, and the rest of the batch runs
   * on. A {@link VStream#recover} after it gives a value in its place, and the stream goes on with
   * the next element. An interrupted task ends the stream at once, cancelling the rest of the batch
   * and handing on none of it. The function is applied to each element of a batch before its tasks
   * are forked, so one that fails or returns null ends the stream before any task of that batch
   * runs.
   *
   * <p>This is the primary parallel processing operation for VStream. Use this when the order of
   * output elements must match the order of input elements.
   *
   * <p>A concurrency at least as large as the stream processes every element, forking one task per
   * element. The batch list grows as elements arrive, so a concurrency such as {@link
   * Integer#MAX_VALUE} does not reserve a slot for every place in it before the first element is
   * read.
   *
   * @param <A> The type of elements in the input stream.
   * @param <B> The type of elements in the output stream.
   * @param stream The source stream. Must not be null.
   * @param concurrency The maximum number of elements to process concurrently. Must be positive.
   * @param f The effectful function to apply to each element. Must not be null.
   * @return A new {@code VStream} with parallel-processed elements in input order.
   * @throws NullPointerException if stream or f is null.
   * @throws IllegalArgumentException if concurrency is not positive.
   */
  public static <A, B> VStream<B> parEvalMap(
      VStream<A> stream, int concurrency, Function<? super A, VTask<B>> f) {
    Objects.requireNonNull(stream, "stream must not be null");
    Objects.requireNonNull(f, "f must not be null");
    if (concurrency <= 0) {
      throw new IllegalArgumentException("concurrency must be positive, got: " + concurrency);
    }

    return orderedMap(stream, concurrency, f, HOLDS_NOTHING);
  }

  /**
   * {@link #parEvalMap}, given the stream each value holds, which the stream closes if it never
   * hands the value on: nothing for {@code parEvalMap}, the sub-stream itself for {@link
   * #parEvalFlatMap}.
   */
  private static <A, B> VStream<B> orderedMap(
      VStream<A> stream,
      int concurrency,
      Function<? super A, VTask<B>> f,
      Function<? super B, ? extends VStream<?>> held) {
    return DeferredStream.deferring(
        () ->
            mapBatch(
                stream,
                concurrency,
                batch -> processBatchOrdered(batch, f, held),
                rest -> orderedMap(rest, concurrency, f, held),
                held),
        stream);
  }

  /**
   * Applies an effectful function to each element with bounded concurrency, emitting each result as
   * its task completes, so the output is in completion order rather than input order.
   *
   * <p>Up to {@code concurrency} tasks run at once, and each result is emitted as its task
   * completes, so a slow task holds back only its own result, where {@link #parEvalMap} waits for
   * the slowest task in each batch. When the consumer takes a result, the next element is read and
   * its task starts. The tasks running and the results not yet pulled are never more than {@code
   * concurrency} together, so a consumer that stops pulling stops the reading. The output contains
   * the same elements as {@code parEvalMap}'s.
   *
   * <p>Each run of the pulled {@code VTask} starts a virtual thread that reads the source and forks
   * each element's task. A tail the stream gives keeps its step, so pulling it again gives the same
   * step. A pull that need not wait gives its step on an interrupted thread too. An interrupt of
   * the pulling thread that stops a wait throws {@link InterruptedException}, with the interrupt
   * status set again, and keeps nothing, so pulling that tail again waits again. A failed element
   * of the source, such as one whose {@link VStream#mapTask} task failed, is handed on as it is
   * read. A task that fails, or gives null, hands on a failed element as it completes, in
   * completion order, as a result is handed on. The stream goes on after either, so a {@link
   * VStream#recover} after it gives a value in its place. If a task is interrupted, the function
   * fails, or a registered thread-local that the reading thread holds, such as an inherited one,
   * cannot be set or put back on a task's thread, the tasks still running are cancelled, the source
   * is closed where the reading got to, and the stream fails with that failure, so a {@code
   * recover} after it ends there. If a pull from the source fails, the tasks already running
   * finish, and their results come before the failure; an interrupt cancels them at once. A
   * function that closes a tail of its own run gets what closing the source throws. Closing the
   * tail a run holds part-way, as {@link VStream#take} does once it has its elements, cancels the
   * tasks still running and closes the source. A run that is neither read to its end nor closed
   * leaves its thread waiting, so close the tail you stop reading at. Closing the returned stream
   * itself stops no run. Closing a run, or an interrupted task, interrupts the thread reading the
   * source, so a source finaliser that runs inside a pull, as one does at the source's end, can be
   * cut short, as with {@link #merge}.
   *
   * <p>The source is read, and the tasks run, on threads this stream starts, which do not see the
   * caller's {@code ScopedValue} bindings, nor hold its registered thread-locals. Bind or set a
   * value the tasks need inside each task, or use {@link #parEvalMap}, whose tasks see the caller's
   * bindings of each key registered with {@link
   * org.higherkindedj.hkt.propagation.ContextPropagation#register}, and hold its value of each
   * thread-local registered with {@link
   * org.higherkindedj.hkt.propagation.ContextPropagation#registerThreadLocal}.
   *
   * @param <A> The type of elements in the input stream.
   * @param <B> The type of elements in the output stream.
   * @param stream The source stream. Must not be null.
   * @param concurrency The maximum number of elements to process concurrently. Must be positive.
   * @param f The effectful function to apply to each element. Must not be null.
   * @return A new {@code VStream} with parallel-processed elements in completion order.
   * @throws NullPointerException if stream or f is null.
   * @throws IllegalArgumentException if concurrency is not positive.
   */
  public static <A, B> VStream<B> parEvalMapUnordered(
      VStream<A> stream, int concurrency, Function<? super A, VTask<B>> f) {
    Objects.requireNonNull(stream, "stream must not be null");
    Objects.requireNonNull(f, "f must not be null");
    if (concurrency <= 0) {
      throw new IllegalArgumentException("concurrency must be positive, got: " + concurrency);
    }
    // Each run starts a window of its own, which only the run's own tails reach
    return DeferredStream.opening(
        VTask.delay(() -> CompletionOrderStream.started(stream, concurrency, f)), stream);
  }

  /**
   * Applies a stream-producing function to each element with bounded concurrency, concatenating the
   * results from each sub-stream.
   *
   * <p>For each element, the function produces a {@code VStream}. Up to {@code concurrency}
   * sub-stream <em>creation</em> calls are executed concurrently via {@link #parEvalMap}. The
   * resulting sub-streams are then concatenated lazily via {@link VStream#flatMap}; sub-stream
   * contents are never materialised into intermediate lists.
   *
   * <p>The function runs inside each element's task, so a call that fails, or returns null, makes
   * its element a failed element, as a failed task does in {@code parEvalMap}. A {@link
   * VStream#recover} after it gives one value in place of that element's sub-stream, and the stream
   * goes on with the next element's. A failed element inside a sub-stream is handed on as {@code
   * flatMap} hands it on.
   *
   * <p>A sub-stream the stream builds but never reaches is closed when the stream is closed, so its
   * finalisers run when the stream stops early, as after {@link VStream#take}, or ends at a failure
   * before it, or at an interrupt.
   *
   * @param <A> The type of elements in the input stream.
   * @param <B> The type of elements in the output stream.
   * @param stream The source stream. Must not be null.
   * @param concurrency The maximum number of sub-streams to create concurrently. Must be positive.
   * @param f The function producing a stream for each element. Must not be null.
   * @return A new {@code VStream} with concatenated results from parallel sub-stream creation.
   * @throws NullPointerException if stream or f is null.
   * @throws IllegalArgumentException if concurrency is not positive.
   */
  public static <A, B> VStream<B> parEvalFlatMap(
      VStream<A> stream, int concurrency, Function<A, VStream<B>> f) {
    Objects.requireNonNull(stream, "stream must not be null");
    Objects.requireNonNull(f, "f must not be null");
    if (concurrency <= 0) {
      throw new IllegalArgumentException("concurrency must be positive, got: " + concurrency);
    }

    // Create sub-streams concurrently, then concatenate lazily without materialising
    VStream<VStream<B>> subStreams =
        orderedMap(
            stream,
            concurrency,
            a -> VTask.of(() -> Objects.requireNonNull(f.apply(a), "f must not return null")),
            subStream -> subStream);
    // The batch built each sub-stream, so closing closes one it has not reached too
    return new FlatMapStream<>(subStreams, Function.identity(), true);
  }

  /**
   * Merges multiple streams concurrently into a single stream. Elements are emitted as they become
   * available from any source stream.
   *
   * <p>Each source stream is consumed concurrently on its own virtual thread within one scope.
   * Elements are pushed to a shared queue as they are produced and the output stream pulls from the
   * queue, so the first element is available as soon as any source produces one — without waiting
   * for all sources to finish.
   *
   * <p>If any source stream fails, at a pull or at a failed element, or a registered thread-local
   * that the merge's own thread holds, such as an inherited one, cannot be set or put back on a
   * source's thread, the error is propagated to the consumer and remaining sources are signalled to
   * stop. A {@link VStream#recover} after a merge of several streams therefore ends the stream
   * there, even after a failed {@link VStream#mapTask} task; a merge of one stream is that stream.
   *
   * <p>Each run of the pulled {@code VTask} starts its own producer, which only that run's tails
   * reach. Closing the tail a run holds, or a source failing, interrupts any source still being
   * pulled, then closes each source that did not finish, on a thread that nothing interrupts, so
   * their finalisers run in full. A source finaliser that fails while the run closes is dropped,
   * since the run has already stopped. Closing the merged stream itself stops no run's producer,
   * since several runs may read it at once; before any run, it closes the sources.
   *
   * <p>With more than one source, once a tail's pulled {@code VTask} has given a step, or a
   * source's failure, it gives the same one each time it runs. So a tail read twice gives the same
   * elements, as far as the first read went, and a tail you hold keeps every step read after it. A
   * pull that need not wait gives its step on an interrupted thread too. An interrupt of the
   * pulling thread that stops a wait throws {@link InterruptedException}, with the interrupt status
   * set again, and keeps nothing, so pulling that tail again waits again. Running the head's pulled
   * {@code VTask} again starts another run. A read that stops early, as {@code take} does, closes
   * the run. A tail first pulled after that gives {@code Done}, and so does a pull still waiting
   * when the run is closed, once the sources are closed, so a finaliser after the merge runs after
   * theirs.
   *
   * <p>With more than one source, the sources are read on threads the merge starts, which do not
   * see the caller's {@code ScopedValue} bindings, nor hold its values of registered thread-locals,
   * and each is read as fast as it gives elements, with the elements not yet pulled held without a
   * limit. A merge of one stream is that stream.
   *
   * @param <A> The type of elements in the streams.
   * @param sources The list of streams to merge, which is copied. Must not be null, nor contain
   *     null.
   * @return A new {@code VStream} containing all elements from all source streams.
   * @throws NullPointerException if sources is null or contains null.
   * @see #merge(List, int)
   */
  public static <A> VStream<A> merge(List<VStream<A>> sources) {
    return mergeWithLimit(sources, UNBOUNDED_MERGE);
  }

  /**
   * Merges multiple streams concurrently with a read-ahead limit for each source.
   *
   * <p>With more than one source, each source reserves one of its own slots before a pull. The slot
   * is released when the consumer takes the element or when the pull produces no element. Across
   * all sources, at most {@code maxBufferedPerSource * sources.size()} elements and in-progress
   * pulls can occupy slots. A source waiting for an element occupies only its own slots and leaves
   * other sources free to read. A merge of one stream returns that stream, with no read-ahead added
   * by the merge.
   *
   * <p>Small limits such as 1 or 2 can cost substantially more per element. The producer and
   * consumer may have to wake one another for each pull. The ordering, failure and closing
   * behaviour are as in {@link #merge(List)}.
   *
   * @param <A> The type of elements in the streams.
   * @param sources The list of streams to merge, which is copied. Must not be null, nor contain
   *     null.
   * @param maxBufferedPerSource The positive number of slots per source for elements read ahead,
   *     including a pull in progress.
   * @return A new {@code VStream} containing all elements from all source streams.
   * @throws IllegalArgumentException if {@code maxBufferedPerSource} is not positive.
   * @throws NullPointerException if sources is null or contains null.
   * @since 0.7.0
   */
  public static <A> VStream<A> merge(List<VStream<A>> sources, int maxBufferedPerSource) {
    if (maxBufferedPerSource <= 0) {
      throw new IllegalArgumentException(
          "maxBufferedPerSource must be positive, got: " + maxBufferedPerSource);
    }
    return mergeWithLimit(sources, maxBufferedPerSource);
  }

  private static <A> VStream<A> mergeWithLimit(List<VStream<A>> sources, int maxBufferedPerSource) {
    // A copy, so a list changed after this call cannot change what each run reads
    List<VStream<A>> streams =
        List.copyOf(Objects.requireNonNull(sources, "sources must not be null"));

    if (streams.isEmpty()) {
      return VStream.empty();
    }

    if (streams.size() == 1) {
      return streams.getFirst();
    }

    int sourceCount = streams.size();

    // Each run of the pulled VTask starts its own producer, so producer threads are not started
    // until the first pull runs. Only the run's own tails reach its producer.
    return DeferredStream.opening(
        VTask.delay(
            () -> new MergeTail<>(MergeRun.start(streams, maxBufferedPerSource), sourceCount)),
        streams.toArray(VStream<?>[]::new));
  }

  // Package-private for testing (allows direct invocation from same-package tests)
  static <A> void runMergeScope(
      ScopeEngine engine,
      List<VStream<A>> streams,
      LinkedBlockingQueue<MergeSignal<A>> queue,
      AtomicBoolean cancelled) {
    runMergeScope(engine, streams, queue, cancelled, UNBOUNDED_MERGE);
  }

  /**
   * Opens a scope, forks one subtask per source stream, and joins on the run's background virtual
   * thread.
   *
   * <p>If the background thread is interrupted during {@code scope.join()}, the interrupt flag is
   * restored and the scope is closed via try-with-resources, which stops every subtask. Only then
   * are the sources that did not finish closed, so no subtask is still reading one.
   */
  private static <A> void runMergeScope(
      ScopeEngine engine,
      List<VStream<A>> streams,
      LinkedBlockingQueue<MergeSignal<A>> queue,
      AtomicBoolean cancelled,
      int maxBufferedPerSource) {
    AtomicReferenceArray<@Nullable VStream<A>> positions =
        new AtomicReferenceArray<>(streams.size());
    // Every source is held from the start, so one the scope never forked is closed with the rest
    for (int i = 0; i < streams.size(); i++) {
      positions.set(i, streams.get(i));
    }
    // A source reports its elements and its own failure through the queue. Its end is reported
    // here, once its thread has put back the registered thread-locals, so the merge cannot end
    // before a failure to put one back. A subtask fails only when a registered thread-local cannot
    // be set or put back on its thread, and that stops the merge as a source's failure does,
    // reported before the scope interrupts the other sources. A source the cancel stops sends no
    // end, so the group is cancelled only once a signal that ends the merge is queued, a
    // SourceError here or Closed by MergeRun.close: a new way to cancel it must queue one first.
    ScopeEngine.Joiner<Boolean, @Nullable Void> reportingEachSource =
        new ScopeEngine.Joiner<>() {
          @Override
          public boolean onComplete(ScopeEngine.Subtask<? extends Boolean> subtask) {
            if (subtask.status() == ScopeEngine.Status.FAILED) {
              failMerge(subtask.exception(), queue, cancelled);
              return true;
            }
            if (subtask.get()) {
              // offer() cannot fail on an unbounded LinkedBlockingQueue
              queue.offer(new MergeSignal.SourceDone<>());
            }
            return false;
          }

          @Override
          public @Nullable Void result() {
            return null;
          }
        };
    try (var scope = engine.open(reportingEachSource)) {
      try {
        for (int i = 0; i < streams.size(); i++) {
          int index = i;
          if (maxBufferedPerSource == UNBOUNDED_MERGE) {
            scope.fork(() -> consumeSource(index, positions, queue, cancelled));
          } else {
            Semaphore room = new Semaphore(maxBufferedPerSource);
            scope.fork(() -> consumeBufferedSource(index, positions, queue, cancelled, room));
          }
        }
        scope.join();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } catch (Throwable t) {
        // Reported before the scope closes, which interrupts the sources already reading
        failMerge(t, queue, cancelled);
      }
    } catch (Throwable t) {
      failMerge(t, queue, cancelled);
    } finally {
      closeUnfinished(positions);
    }
  }

  /**
   * Consumes a single source stream, pushing elements to the merge queue. Called on a virtual
   * thread within the merge's scope.
   *
   * <p>On error, the first failure sets the {@code cancelled} flag and pushes a {@link
   * MergeSignal.SourceError} so that the consumer fails fast. Subsequent source errors are
   * discarded (only the first is reported). A failed element stops the merge in the same way, and
   * the source's position moves past it, so the stream after it is closed with the source.
   *
   * @return whether the source reached its end, which the merge's joiner reports once this thread
   *     has put back its registered thread-locals
   */
  private static <A> boolean consumeSource(
      int index,
      AtomicReferenceArray<@Nullable VStream<A>> positions,
      LinkedBlockingQueue<MergeSignal<A>> queue,
      AtomicBoolean cancelled) {
    try {
      while (!cancelled.get()) {
        VStream<A> current = Objects.requireNonNull(positions.get(index));
        VStream.Step<A> step = Executing.pulled(current);
        switch (step) {
          case VStream.Step.Emit<A> e -> {
            positions.set(index, e.tail());
            queue.put(new MergeSignal.Element<>(e.value()));
          }
          case VStream.Step.Skip<A> s -> positions.set(index, s.tail());
          case VStream.Step.Fail<A> failed -> {
            // A failed element stops the merge, which closes this source from after it
            positions.set(index, failed.tail());
            throw failed.error();
          }
          case VStream.Step.Done<A> _ -> {
            positions.set(index, null);
            return true;
          }
        }
      }
      return false;
    } catch (Throwable t) {
      // The merge sets cancelled before it interrupts a source, so the interrupt it causes goes
      // unreported below; one that stopped the source's own pull before then is its failure
      if (t instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      failMerge(t, queue, cancelled);
      return false;
    }
  }

  /** Reads a source only when it has a slot to hold the next result. */
  private static <A> boolean consumeBufferedSource(
      int index,
      AtomicReferenceArray<@Nullable VStream<A>> positions,
      LinkedBlockingQueue<MergeSignal<A>> queue,
      AtomicBoolean cancelled,
      Semaphore room) {
    try {
      while (true) {
        room.acquire();
        boolean published = false;
        try {
          if (cancelled.get()) {
            return false;
          }
          VStream<A> current = Objects.requireNonNull(positions.get(index));
          switch (Executing.pulled(current)) {
            case VStream.Step.Emit<A> e -> {
              positions.set(index, e.tail());
              queue.put(new MergeSignal.BufferedElement<>(e.value(), room));
              published = true;
            }
            case VStream.Step.Skip<A> s -> positions.set(index, s.tail());
            case VStream.Step.Fail<A> failed -> {
              positions.set(index, failed.tail());
              throw failed.error();
            }
            case VStream.Step.Done<A> _ -> {
              positions.set(index, null);
              return true;
            }
          }
        } finally {
          // Once enqueued, the element owns the slot until the consumer takes it.
          if (!published) {
            room.release();
          }
        }
      }
    } catch (Throwable t) {
      if (t instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      failMerge(t, queue, cancelled);
      return false;
    }
  }

  // Reports the first failure from a source, from setting or restoring a registered thread-local,
  // or from opening, forking or joining the scope. The queue accepts the signal even if the
  // reporting thread is interrupted or every source's buffer is full.
  private static <A> void failMerge(
      Throwable failure, LinkedBlockingQueue<MergeSignal<A>> queue, AtomicBoolean cancelled) {
    if (!cancelled.getAndSet(true)) {
      queue.offer(new MergeSignal.SourceError<>(failure));
    }
  }

  /**
   * Closes the sources this merge stopped reading before they finished, so their finalisers run.
   * They close on a thread of their own, which nothing interrupts, so a finaliser that waits is not
   * cut short when the merge is closed. A failure to close is dropped: the merge has already
   * stopped, or reported the failure that stopped it.
   */
  private static <A> void closeUnfinished(AtomicReferenceArray<@Nullable VStream<A>> positions) {
    List<VStream<?>> unfinished = new ArrayList<>(positions.length());
    for (int i = 0; i < positions.length(); i++) {
      VStream<A> position = positions.get(i);
      if (position != null) {
        unfinished.add(position);
      }
    }
    if (unfinished.isEmpty()) {
      return;
    }
    Thread closer =
        Thread.ofVirtual()
            .start(() -> Closing.closeAll(unfinished.toArray(VStream<?>[]::new)).runSafe());
    boolean interrupted = false;
    while (true) {
      try {
        closer.join();
        break;
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * One run of a {@link #merge}: the queue its sources fill, the flag that tells them to stop, the
   * producer thread that reads them and then closes those that did not finish, and whether a close
   * has begun.
   */
  private static final class MergeRun<A> {

    private final LinkedBlockingQueue<MergeSignal<A>> queue;
    // Tells the sources to stop, which a source's failure sets too
    private final AtomicBoolean cancelled;
    private final Thread producer;
    // Set only by close, so a source's failure is not taken for one
    private final AtomicBoolean closed = new AtomicBoolean();

    private MergeRun(
        LinkedBlockingQueue<MergeSignal<A>> queue, AtomicBoolean cancelled, Thread producer) {
      this.queue = queue;
      this.cancelled = cancelled;
      this.producer = producer;
    }

    /** Starts a run over the sources, whose producer begins reading them at once. */
    static <A> MergeRun<A> start(List<VStream<A>> streams, int maxBufferedPerSource) {
      LinkedBlockingQueue<MergeSignal<A>> queue = new LinkedBlockingQueue<>();
      AtomicBoolean cancelled = new AtomicBoolean();
      // Read on the caller's thread, so an engine that cannot load fails the pull that starts the
      // run, not a producer thread nobody is watching
      ScopeEngine engine = ScopeEngine.current();
      Thread producer =
          Thread.ofVirtual()
              .start(() -> runMergeScope(engine, streams, queue, cancelled, maxBufferedPerSource));
      return new MergeRun<>(queue, cancelled, producer);
    }

    /**
     * Gives the run's next signal, as {@link TakeOnceTail#pollOrTake} does. Once the run is closed,
     * any signal is {@link MergeSignal.Closed}, given once the producer has closed the sources, so
     * a pull that waited through the close ends after their finalisers, even if a source sent one
     * more element as it stopped, or an interrupt stopped the close's own wait. The run stays
     * closed for any position pulled after, an interrupted one included.
     */
    MergeSignal<A> take() throws InterruptedException {
      MergeSignal<A> signal = TakeOnceTail.pollOrTake(queue);
      if (!closed.get()) {
        return signal;
      }
      queue.add(new MergeSignal.Closed<>());
      // A run whose sources are closed needs no wait, so a pull then gives Done on an interrupted
      // thread too
      if (producer.isAlive()) {
        producer.join();
      }
      return new MergeSignal.Closed<>();
    }

    /**
     * Stops the run, so a consumer that stops early leaves no source being read. It interrupts the
     * producer, so a source blocked in a pull stops; the producer's scope stops the others, then
     * the producer closes the sources that did not finish. This waits for that with an interrupt
     * already pending held back, as cleanup runs, so the sources are closed when it returns; an
     * interrupt that arrives while it waits stops the wait. A position first pulled after this, or
     * one waiting for a signal, then gives {@code Done} once the sources are closed.
     */
    VTask<Unit> close() {
      return VTask.delay(
          () -> {
            // A later close leaves the Closed an earlier one added, so a pull meanwhile ends
            if (!closed.getAndSet(true)) {
              queue.clear();
            }
            cancelled.set(true);
            producer.interrupt();
            try {
              Cleanup.withInterruptCleared(producer::join);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            // Drop what the sources sent as they stopped, which nothing will read, and wake a
            // pull that waits
            queue.clear();
            queue.add(new MergeSignal.Closed<>());
            return Unit.INSTANCE;
          });
    }
  }

  /**
   * A position in one run of a {@link #merge}, a {@link TakeOnceTail} over the run's queue: its
   * first pull takes the next signal, and it keeps the step that gives, or the failure, so pulling
   * it again gives the same step. Closing it stops the run.
   */
  private static final class MergeTail<A> extends TakeOnceTail<MergeSignal<A>, A> {

    private final MergeRun<A> run;
    // The sources whose SourceDone has not yet come, at least one
    private final int remainingSources;

    MergeTail(MergeRun<A> run, int remainingSources) {
      this.run = run;
      this.remainingSources = remainingSources;
    }

    @Override
    MergeSignal<A> nextSignal() throws InterruptedException {
      return run.take();
    }

    @Override
    VStream.Step<A> stepFor(MergeSignal<A> signal) throws Throwable {
      return switch (signal) {
        case MergeSignal.Element<A> e ->
            new VStream.Step.Emit<>(e.value(), new MergeTail<>(run, remainingSources));
        case MergeSignal.SourceDone<A> _ ->
            remainingSources == 1
                ? new VStream.Step.Done<>()
                : new VStream.Step.Skip<>(new MergeTail<>(run, remainingSources - 1));
        case MergeSignal.SourceError<A> err -> {
          // Stop this run before failing, since a consumer reading through a stream that keeps
          // nothing it built has nothing that reaches it
          Throwable cause = err.cause();
          Closing.runAfterFailure(close(), cause);
          throw cause;
        }
        case MergeSignal.Closed<A> _ -> new VStream.Step.Done<>();
        case MergeSignal.BufferedElement<A> e -> {
          e.room().release();
          yield new VStream.Step.Emit<>(e.value(), new MergeTail<>(run, remainingSources));
        }
      };
    }

    @Override
    public VTask<Unit> close() {
      return run.close();
    }
  }

  /**
   * Merges two streams concurrently into a single stream.
   *
   * <p>This is a convenience method equivalent to {@code merge(List.of(first, second))}.
   *
   * @param <A> The type of elements in the streams.
   * @param first The first stream. Must not be null.
   * @param second The second stream. Must not be null.
   * @return A new {@code VStream} containing all elements from both streams.
   * @throws NullPointerException if either stream is null.
   */
  public static <A> VStream<A> merge(VStream<A> first, VStream<A> second) {
    Objects.requireNonNull(first, "first must not be null");
    Objects.requireNonNull(second, "second must not be null");
    return merge(List.of(first, second));
  }

  /**
   * Collects all elements from a stream, giving the list {@link VStream#toList()} gives. The
   * elements are read one at a time, in batches of {@code batchSize}.
   *
   * <p>This is a terminal operation that produces a {@link VTask} containing the collected list.
   * Elements in the result list are in the same order as in the source stream.
   *
   * <p><b>Warning:</b> For infinite streams, this does not end until its thread is interrupted, by
   * a timeout for example. Use {@link VStream#take(long)} to limit the stream first.
   *
   * @param <A> The type of elements in the stream.
   * @param stream The source stream. Must not be null.
   * @param batchSize The number of elements in each batch. Must be positive.
   * @return A {@link VTask} that produces a list of all elements.
   * @throws NullPointerException if stream is null.
   * @throws IllegalArgumentException if batchSize is not positive.
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. A stream is read one pull at a time,
   *     so the source's elements are produced one after another whatever the batch size, and this
   *     runs nothing in parallel. Use {@link VStream#toList()}, which gives the same list. To run
   *     each element's work in parallel, do the work inside the task that the function you give
   *     {@link #parEvalMap} or {@link #parEvalMapUnordered} returns, as in {@code n -> VTask.of(()
   *     -> work(n))}, and collect with {@code toList()}.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  public static <A> VTask<List<A>> parCollect(VStream<A> stream, int batchSize) {
    Objects.requireNonNull(stream, "stream must not be null");
    if (batchSize <= 0) {
      throw new IllegalArgumentException("batchSize must be positive, got: " + batchSize);
    }
    return parEvalMap(stream, batchSize, VTask::succeed).toList();
  }

  // ===== Internal helpers =====

  /**
   * One batch of a parallel map: reads up to {@code concurrency} elements, runs their tasks with
   * {@code process}, and gives their outcomes, then the rest of the stream, which {@code next} maps
   * in the same way.
   *
   * <p>A task that fails makes its element a failed element in its place among the batch's
   * outcomes, as a failed {@link VStream#mapTask} task does. If an element fails while the batch is
   * read, the outcomes for the elements read before it come first, then the failed element, with
   * {@code next} over the stream after it. Either way, a {@link VStream#recover} after it goes on
   * from the next element. If reading fails, the outcomes come first, then the failure, which ends
   * the stream. An interrupt, of the read or of a task, ends the stream at once, handing on none of
   * the batch, and so does a function that fails, before any task of the batch runs. Closing the
   * stream closes what {@code held} finds in the values it has not handed on.
   */
  private static <A, B> VStream<B> mapBatch(
      VStream<A> stream,
      int concurrency,
      Function<List<A>, VTask<List<Try<B>>>> process,
      Function<VStream<A>, VStream<B>> next,
      Function<? super B, ? extends VStream<?>> held)
      throws Throwable {
    List<A> batch = new ArrayList<>(batchInitialCapacity(concurrency));
    AtomicReference<VStream<A>> tailHolder = new AtomicReference<>(stream);
    VStream<B> after;
    try {
      after = pullBatch(tailHolder, batch, concurrency, next);
    } catch (Throwable readFailure) {
      // An interrupt stops the stream, so none of the batch runs
      List<Try<B>> outcomes =
          Executing.isInterrupt(readFailure) ? List.of() : outcomes(batch, process, tailHolder);
      return streamOf(
          outcomes,
          0,
          DerivedStream.handingOnThenEnding(List.of(), readFailure, tailHolder.get()),
          held);
    }
    return streamOf(outcomes(batch, process, tailHolder), 0, after, held);
  }

  /**
   * Runs the tasks of a batch with {@code process}. If that fails, as it does for an interrupt or a
   * function that fails, the stream is closed where the batch got to, which its start may not
   * reach, and the failure is rethrown.
   */
  private static <A, B> List<Try<B>> outcomes(
      List<A> batch,
      Function<List<A>, VTask<List<Try<B>>>> process,
      AtomicReference<VStream<A>> tailHolder)
      throws Throwable {
    if (batch.isEmpty()) {
      return List.of();
    }
    try {
      return Executing.executed(process.apply(batch));
    } catch (Throwable t) {
      Closing.closeAfterFailure(tailHolder.get(), t);
      throw t;
    }
  }

  /**
   * The outcomes of a batch's tasks from {@code index}, in the batch's order, then {@code then}. A
   * task's value is an element, and a task that failed makes its element a failed element, with the
   * outcomes after it as its tail. Closing it closes the streams its values from {@code index}
   * hold, which it has not handed on, then {@code then}.
   */
  private static <B> VStream<B> streamOf(
      List<Try<B>> outcomes,
      int index,
      VStream<B> then,
      Function<? super B, ? extends VStream<?>> held) {
    if (index == outcomes.size()) {
      return then;
    }
    return new VStream<>() {
      @Override
      public VTask<Step<B>> pull() {
        VStream<B> tail = streamOf(outcomes, index + 1, then, held);
        return VTask.succeed(
            switch (outcomes.get(index)) {
              case Try.Success<B>(B value) -> new Step.Emit<>(value, tail);
              case Try.Failure<B>(Throwable error) -> new Step.Fail<>(error, tail);
            });
      }

      @Override
      public VTask<Unit> close() {
        List<VStream<?>> unreached = heldBy(outcomes.subList(index, outcomes.size()), held);
        unreached.add(then);
        return Closing.closeAll(unreached.toArray(VStream<?>[]::new));
      }
    };
  }

  /** The streams that the values among {@code outcomes} hold, as {@code held} finds them. */
  private static <B> List<VStream<?>> heldBy(
      List<Try<B>> outcomes, Function<? super B, ? extends VStream<?>> held) {
    List<VStream<?>> streams = new ArrayList<>(outcomes.size() + 1);
    for (Try<B> outcome : outcomes) {
      if (outcome instanceof Try.Success<B>(B value)) {
        streams.add(held.apply(value));
      }
    }
    return streams;
  }

  /**
   * Initial capacity of a parallel batch. A larger concurrency still forks up to that many tasks;
   * the list grows as elements arrive, so a concurrency such as {@code Integer.MAX_VALUE} does not
   * allocate that many slots before the first element is read.
   *
   * <p>The same cap is private to {@link VStream#chunk(int)}, so this class keeps its own. {@code
   * pullBatch} still reads up to {@code concurrency} elements, and each of those still forks a
   * task.
   */
  private static int batchInitialCapacity(int concurrency) {
    return Math.min(concurrency, 1024);
  }

  /**
   * Pulls up to {@code count} elements from the stream, storing them in the batch list and moving
   * the tail holder past each step, so it holds the position reached if a pull fails.
   *
   * @return what follows the outcomes of the batch: nothing at the end of the stream, a failed
   *     element with {@code next} over the stream after it, or, once the batch is full, {@code
   *     next} over the stream from where it got to
   */
  private static <A, B> VStream<B> pullBatch(
      AtomicReference<VStream<A>> tailHolder,
      List<A> batch,
      int count,
      Function<VStream<A>, VStream<B>> next)
      throws Throwable {
    VStream.Step<A> step = Executing.pulled(tailHolder.get());
    while (true) {
      switch (step) {
        case VStream.Step.Emit<A> e -> {
          batch.add(e.value());
          tailHolder.set(e.tail());
          if (batch.size() == count) {
            return next.apply(e.tail());
          }
        }
        case VStream.Step.Skip<A> s -> tailHolder.set(s.tail());
        case VStream.Step.Fail<A> failed -> {
          tailHolder.set(failed.tail());
          return DerivedStream.failedElement(failed.error(), next.apply(failed.tail()));
        }
        case VStream.Step.Done<A> _ -> {
          return VStream.empty();
        }
      }
      // Between pulls, so a stop here closes only what this run has reached
      step = Executing.pulledUnlessInterrupted(tailHolder.get());
    }
  }

  /**
   * Processes a batch of elements in parallel in one scope, giving each task's outcome in the
   * batch's order. The function is applied to every element before any task is forked, so one that
   * fails, or returns null, runs none of the batch. A task that fails, or gives null, does not stop
   * the others. An interrupt stops the batch, cancelling the tasks still running, closes what
   * {@code held} finds in the values of the tasks that finished, and is thrown.
   */
  private static <A, B> VTask<List<Try<B>>> processBatchOrdered(
      List<A> batch,
      Function<? super A, VTask<B>> f,
      Function<? super B, ? extends VStream<?>> held) {
    return () -> {
      List<VTask<B>> tasks = new ArrayList<>(batch.size());
      for (A element : batch) {
        tasks.add(
            Objects.requireNonNull(
                f.apply(element), () -> "function returned null task for element: " + element));
      }

      // Each task records its own outcome: a subtask that finishes as the scope is cancelled has no
      // result to read, and what its value holds must still be closed
      AtomicReferenceArray<@Nullable Try<B>> finished = new AtomicReferenceArray<>(tasks.size());
      try (var scope = ScopeEngine.current().open()) {
        for (int i = 0; i < tasks.size(); i++) {
          int index = i;
          VTask<B> task = tasks.get(i);
          scope.fork(
              () -> {
                Try<B> outcome = Executing.attempted(task);
                finished.set(index, outcome);
                return outcome;
              });
        }
        scope.join();
      } catch (Throwable failure) {
        // An interrupt fails a subtask or the join, and so does a registered thread-local that
        // cannot be set or put back, since each subtask records its task's own failure
        Closing.runAfterFailure(
            Closing.closeAll(heldBy(finishedOf(finished), held).toArray(VStream<?>[]::new)),
            failure);
        throw failure;
      }
      return finishedOf(finished);
    };
  }

  /**
   * The outcomes the tasks of a batch recorded, in the batch's order, leaving out any that did not.
   */
  private static <B> List<Try<B>> finishedOf(AtomicReferenceArray<@Nullable Try<B>> finished) {
    List<Try<B>> outcomes = new ArrayList<>(finished.length());
    for (int i = 0; i < finished.length(); i++) {
      Try<B> outcome = finished.get(i);
      if (outcome != null) {
        outcomes.add(outcome);
      }
    }
    return outcomes;
  }
}
