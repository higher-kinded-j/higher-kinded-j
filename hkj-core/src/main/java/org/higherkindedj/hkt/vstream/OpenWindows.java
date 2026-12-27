// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.util.FList;
import org.higherkindedj.hkt.util.FList.Cons;
import org.higherkindedj.hkt.util.FList.Nil;

/**
 * The windows {@link WindowedStream} holds open between two steps, with the latest time it has
 * seen. It is a value: placing an element gives the windows open after it and leaves these as they
 * were, so a tail pulled again places its element in the same windows.
 *
 * <p>The windows are linked newest first, and each links its elements last first, so the windows
 * after an element share what it did not change. An element of the newest window costs the same
 * however much is held, where a copy for each element would cost more the more a window held. An
 * element of an older window links again only the windows after its own, and one that closes a
 * window links again the windows left open, though not their elements.
 *
 * @param <A> the element type
 */
final class OpenWindows<A> {

  private static final BigInteger NANOS_PER_SECOND = BigInteger.valueOf(1_000_000_000);

  private final Duration size;
  private final BoundedLateness watermark;
  private final Instant latest;
  private final FList<Open<A>> newestFirst;
  // The end of the oldest open window, so that an element that closes none need not look for it
  private final Instant firstEnd;

  private OpenWindows(
      Duration size,
      BoundedLateness watermark,
      Instant latest,
      FList<Open<A>> newestFirst,
      Instant firstEnd) {
    this.size = size;
    this.watermark = watermark;
    this.latest = latest;
    this.newestFirst = newestFirst;
    this.firstEnd = firstEnd;
  }

  /** No windows, before any element. */
  static <A> OpenWindows<A> none(Duration size, Watermark watermark) {
    return switch (watermark) {
      case BoundedLateness bounded ->
          new OpenWindows<>(size, bounded, Instant.MIN, new Nil<>(), Instant.MAX);
    };
  }

  /**
   * What placing an element gives.
   *
   * @param open the windows open after it
   * @param given what it gives the consumer: the windows it closed, oldest first, or the element
   *     itself, if it is late
   */
  record Placed<A>(OpenWindows<A> open, List<Windowed<A>> given) {}

  /**
   * Puts an element in the window its time falls in, and closes the windows that time completes.
   */
  Placed<A> place(A element, Instant time) {
    FList<Open<A>> newer = new Nil<>();
    FList<Open<A>> rest = newestFirst;
    while (rest instanceof Cons<Open<A>>(Open<A> window, FList<Open<A>> older)
        && time.isBefore(window.start())) {
      newer = newer.cons(window);
      rest = older;
    }
    if (rest instanceof Cons<Open<A>>(Open<A> window, FList<Open<A>> older)
        && time.isBefore(window.end())) {
      return seen(time, relinked(newer, older.cons(window.with(element))), firstEnd);
    }
    Instant start = startOf(time);
    Instant end = start.plus(size);
    if (watermark.hasReached(end, latest)) {
      return new Placed<>(this, List.of(new Windowed.Late<>(start, end, element)));
    }
    Open<A> opened = new Open<>(start, end, new Nil<A>().cons(element));
    return seen(time, relinked(newer, rest.cons(opened)), end.isBefore(firstEnd) ? end : firstEnd);
  }

  /** Every open window, oldest first. */
  List<Windowed<A>> all() {
    return closed(newestFirst.toList());
  }

  /** The given windows once a time has been seen, closing those the watermark has now reached. */
  private Placed<A> seen(Instant time, FList<Open<A>> windows, Instant oldestEnd) {
    Instant latestNow = time.isAfter(latest) ? time : latest;
    if (!watermark.hasReached(oldestEnd, latestNow)) {
      return new Placed<>(
          new OpenWindows<>(size, watermark, latestNow, windows, oldestEnd), List.of());
    }
    List<Open<A>> oldestFirst = windows.toList();
    int closing = 1;
    // The element's own window ends after the watermark, so this stops at it or before
    while (watermark.hasReached(oldestFirst.get(closing).end(), latestNow)) {
      closing++;
    }
    FList<Open<A>> kept = new Nil<>();
    for (Open<A> window : oldestFirst.subList(closing, oldestFirst.size())) {
      kept = kept.cons(window);
    }
    return new Placed<>(
        new OpenWindows<>(size, watermark, latestNow, kept, oldestFirst.get(closing).end()),
        closed(oldestFirst.subList(0, closing)));
  }

  /**
   * The start of the window a time falls in. Windows are counted from 1970-01-01T00:00Z, and a time
   * before that is in a window that starts at or before it, as any other is.
   *
   * <p>It is found from how far into its window the time is, since a long cannot count the windows
   * from 1970 if they are short and the time is far from it.
   */
  private Instant startOf(Instant time) {
    // Unlike a remainder, mod is never negative, so a time before 1970 needs no correction
    BigInteger[] intoWindow =
        nanos(time.getEpochSecond(), time.getNano())
            .mod(nanos(size.getSeconds(), size.getNano()))
            .divideAndRemainder(NANOS_PER_SECOND);
    return time.minus(Duration.ofSeconds(intoWindow[0].longValue(), intoWindow[1].longValue()));
  }

  private static BigInteger nanos(long seconds, int nanos) {
    return BigInteger.valueOf(seconds).multiply(NANOS_PER_SECOND).add(BigInteger.valueOf(nanos));
  }

  /** Links windows taken off the front of a list back onto it, in the order they were in. */
  private static <A> FList<Open<A>> relinked(FList<Open<A>> taken, FList<Open<A>> onto) {
    FList<Open<A>> linked = onto;
    FList<Open<A>> left = taken;
    while (left instanceof Cons<Open<A>>(Open<A> window, FList<Open<A>> others)) {
      linked = linked.cons(window);
      left = others;
    }
    return linked;
  }

  private static <A> List<Windowed<A>> closed(List<Open<A>> windows) {
    return windows.stream().map(Open::closed).toList();
  }

  /**
   * A window that is still open.
   *
   * @param start its start, which it includes
   * @param end its end, which it does not include
   * @param lastFirst its elements, the last to arrive first
   */
  private record Open<A>(Instant start, Instant end, FList<A> lastFirst) {

    Open<A> with(A element) {
      return new Open<>(start, end, lastFirst.cons(element));
    }

    Windowed<A> closed() {
      List<A> elements = lastFirst.toList();
      return new Windowed.Window<>(
          start, end, NonEmptyList.of(elements.getFirst(), elements.subList(1, elements.size())));
    }
  }
}
