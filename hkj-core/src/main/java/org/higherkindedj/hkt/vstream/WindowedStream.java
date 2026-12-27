// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.time.Instant;
import java.util.Objects;
import java.util.function.Function;

/**
 * The stream {@link VStream#windowByTime} returns. Each step reads one element, and {@link
 * OpenWindows} says what it gives: a skip if it closes no window. The open windows are a value the
 * tail holds, so a tail pulled again gives the same step.
 *
 * @param <A> The element type of the source.
 */
final class WindowedStream<A> extends SteppedStream.Derived<A, Windowed<A>> {

  private final Function<? super A, Instant> timeOf;
  private final OpenWindows<A> open;

  WindowedStream(VStream<A> source, Function<? super A, Instant> timeOf, OpenWindows<A> open) {
    super(source);
    this.timeOf = timeOf;
    this.open = open;
  }

  @Override
  Step<Windowed<A>> step() throws Throwable {
    Step<A> step;
    try {
      step = Executing.pulled(upstream);
    } catch (Throwable t) {
      return ending(t, upstream);
    }
    return switch (step) {
      case Step.Emit<A> e -> placing(e.value(), e.tail());
      case Step.Skip<A> s -> new Step.Skip<>(holding(open, s.tail()));
      // A failed element has no time, so it is in no window, and does not move the watermark
      case Step.Fail<A> failed -> new Step.Fail<>(failed.error(), holding(open, failed.tail()));
      case Step.Done<A> _ -> Executing.pulled(VStream.fromList(open.all()));
    };
  }

  private Step<Windowed<A>> placing(A element, VStream<A> rest) throws Throwable {
    OpenWindows.Placed<A> placed;
    try {
      Instant time = Objects.requireNonNull(timeOf.apply(element), "timeOf must not return null");
      placed = open.place(element, time);
    } catch (Throwable t) {
      return ending(t, rest);
    }
    VStream<Windowed<A>> next = holding(placed.open(), rest);
    return placed.given().isEmpty()
        ? new Step.Skip<>(next)
        : Executing.pulled(DerivedStream.concatContinuing(VStream.fromList(placed.given()), next));
  }

  /** The windows still open, then the failure, so what was read before it is not lost. */
  private Step<Windowed<A>> ending(Throwable failure, VStream<A> current) throws Throwable {
    return Executing.pulled(DerivedStream.handingOnThenEnding(open.all(), failure, current));
  }

  private VStream<Windowed<A>> holding(OpenWindows<A> windows, VStream<A> rest) {
    return new WindowedStream<>(rest, timeOf, windows);
  }
}
