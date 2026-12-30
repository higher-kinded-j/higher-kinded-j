// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.util.Cleanup;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;

/**
 * A run of {@code flatMap} calls part-way through, as one stage. It holds the functions in order,
 * and a stack of the streams it is reading: the source at the bottom, and on top of each stream the
 * sub-stream its last element gave. A step pulls only the top stream, so neither its cost nor its
 * call depth grows with the number of calls.
 *
 * <p>Each step is the one the same calls would take as a stage each. The stack is immutable, so a
 * tail can be read again.
 *
 * @param <B> the element type the last function's streams give
 */
final class FlatMapChain<B> extends SteppedStream<B> {

  // Shared by every tail of a run, and never written to once built
  private final Function<?, ?>[] functions;
  private final Frame top;
  // The function the top stream's elements go to. The stream below it feeds the function before
  private final int position;

  private FlatMapChain(Function<?, ?>[] functions, Frame top, int position) {
    this.functions = functions;
    this.top = top;
    this.position = position;
  }

  /**
   * A stream being read, over the one whose element gave it. The top one may not be reached yet:
   * until its first pull, closing the stage leaves it as it is.
   */
  private record Frame(VStream<?> stream, @Nullable Frame below, boolean reached) {}

  /** The first step of the run of calls that ends with {@code last}. */
  static <B> Step<B> firstStep(FlatMapStream<?, B> last) throws Throwable {
    int calls = 0;
    FlatMapStream<?, ?> first = last;
    for (FlatMapStream<?, ?> call = last; call != null; call = call.joined()) {
      first = call;
      calls++;
    }
    Step<?> step = Executing.pulled(first.upstream);
    if (step instanceof Step.Done<?>) {
      // Before the array of functions, so an empty source costs no more than a stage for each call
      return new Step.Done<>();
    }
    Function<?, ?>[] functions = new Function<?, ?>[calls];
    for (FlatMapStream<?, ?> call = last; call != null; call = call.joined()) {
      functions[--calls] = call.f;
    }
    return next(functions, null, 0, step);
  }

  @Override
  Step<B> step() throws Throwable {
    Step<?> step;
    try {
      step = Executing.pulled(top.stream());
    } catch (Throwable failure) {
      if (!top.reached()) {
        // Closing this stage would leave it as it is
        Closing.closeAfterFailure(top.stream(), failure);
      }
      throw failure;
    }
    return next(functions, top.below(), position, step);
  }

  /** The step after one of the top stream's, which this run has now reached. */
  private static <B> Step<B> next(
      Function<?, ?>[] functions, @Nullable Frame below, int position, Step<?> step) {
    return switch (step) {
      case Step.Emit<?> e ->
          new Step.Skip<>(
              substituted(functions, new Frame(e.tail(), below, true), position, e.value()));
      case Step.Skip<?> s ->
          new Step.Skip<>(
              new FlatMapChain<>(functions, new Frame(s.tail(), below, true), position));
      case Step.Fail<?> failed ->
          new Step.Fail<>(
              failed.error(),
              new FlatMapChain<>(functions, new Frame(failed.tail(), below, true), position));
      case Step.Done<?> _ ->
          below == null
              ? new Step.Done<>()
              : new Step.Skip<>(new FlatMapChain<>(functions, below, position - 1));
    };
  }

  /** The stream after an element, which starts with the sub-stream its function gives. */
  private static <B> VStream<B> substituted(
      Function<?, ?>[] functions, Frame rest, int position, Object element) {
    VStream<B> inner;
    try {
      inner =
          Objects.requireNonNull(
              FlatMapChain.<B>function(functions[position]).apply(element),
              "flatMap function returned null stream");
    } catch (Throwable failure) {
      Closing.runAfterFailure(() -> closing(rest).execute(), failure);
      throw failure;
    }
    // The last function's stream goes in front of this stage, not inside it, so a recursion through
    // that function builds a left-nested concat, which is read in a loop
    return position == functions.length - 1
        ? DerivedStream.concatContinuingUnreached(
            inner, new FlatMapChain<>(functions, rest, position))
        : new FlatMapChain<>(functions, new Frame(inner, rest, false), position + 1);
  }

  // The public flatMap signature ensures that each function receives its input type. Only the last
  // one's streams give this stage's own element type, and only they are read as giving it.
  @SuppressWarnings("unchecked")
  private static <B> Function<Object, VStream<B>> function(Function<?, ?> f) {
    return (Function<Object, VStream<B>>) f;
  }

  @Override
  public VTask<Unit> close() {
    // A stream not reached yet always has the one whose element gave it below it
    return closing(top.reached() ? top : Objects.requireNonNull(top.below()));
  }

  /**
   * Closes a stack from the top down. A failure is suppressed onto the one before it, as when each
   * call closes its sub-stream and then the call before, but in a loop.
   */
  private static VTask<Unit> closing(Frame top) {
    if (top.below() == null) {
      return top.stream().close();
    }
    return () -> {
      Deque<Throwable> failures = new ArrayDeque<>();
      for (Frame frame = top; frame != null; frame = frame.below()) {
        try {
          frame.stream().close().execute();
        } catch (Throwable t) {
          failures.push(t);
        }
      }
      Throwable failure = null;
      for (Throwable earlier : failures) {
        failure = failure == null ? earlier : Cleanup.keep(earlier, failure);
      }
      if (failure != null) {
        throw failure;
      }
      return Unit.INSTANCE;
    };
  }
}
