// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Predicate;

/**
 * A filter with the same step and tail at each stage. Consecutive filters are visited iteratively
 * so direct execution does not reduce the depth a chain can reach. Predicates, steps and tails are
 * not fused, and a map or a user-written stage ends this walk.
 */
final class FilteredStream<A> extends SteppedStream.Derived<A, A> {

  private final Predicate<? super A> predicate;

  FilteredStream(VStream<A> upstream, Predicate<? super A> predicate) {
    super(upstream);
    this.predicate = predicate;
  }

  @Override
  Step<A> step() throws Throwable {
    if (!(upstream instanceof FilteredStream<A>)) {
      return next(Executing.pulled(upstream));
    }
    Deque<FilteredStream<A>> pending = new ArrayDeque<>();
    pending.push(this);
    VStream<A> source = upstream;
    while (source instanceof FilteredStream<A> filter) {
      pending.push(filter);
      source = filter.upstream;
    }
    Step<A> step = Executing.pulled(source);
    while (!pending.isEmpty()) {
      step = pending.pop().next(step);
    }
    return step;
  }

  private Step<A> next(Step<A> step) {
    return switch (step) {
      case Step.Emit<A> e ->
          Closing.testOrClose(predicate, e.value(), e.tail())
              ? new Step.Emit<>(e.value(), e.tail().filter(predicate))
              : new Step.Skip<>(e.tail().filter(predicate));
      case Step.Skip<A> s -> new Step.Skip<>(s.tail().filter(predicate));
      case Step.Fail<A> failed -> new Step.Fail<>(failed.error(), failed.tail().filter(predicate));
      case Step.Done<A> _ -> new Step.Done<>();
    };
  }
}
