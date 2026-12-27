// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.time.Instant;
import java.util.Objects;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;

/**
 * What {@link VStream#windowByTime} gives: a {@link Window} of the elements whose times fall in one
 * span, or an element that came {@link Late}, after its window had closed.
 *
 * <p>Both say which window they are about, from its {@link #start()} up to but not including its
 * {@link #end()}. A {@code switch} handles the two, so what happens to a late element is written
 * down where the windows are used. This one leaves late elements out:
 *
 * <pre>{@code
 * VStream<Average> averages =
 *     windows.flatMap(
 *         windowed ->
 *             switch (windowed) {
 *               case Windowed.Window<Reading> window -> VStream.of(Average.of(window));
 *               case Windowed.Late<Reading> _ -> VStream.empty();
 *             });
 * }</pre>
 *
 * @param <A> The type of the elements.
 * @see VStream#windowByTime
 */
public sealed interface Windowed<A> permits Windowed.Window, Windowed.Late {

  /**
   * The first instant of the window.
   *
   * @return The window's start, which it includes. Never null.
   */
  Instant start();

  /**
   * The instant the window ends at.
   *
   * @return The window's end, which it does not include. Never null.
   */
  Instant end();

  /**
   * A window that has closed, with every element that arrived for it in time. A window that no
   * element arrived for is not given, so there is always at least one. The constructor throws
   * {@code NullPointerException} if a component is null.
   *
   * @param start The window's start, which it includes. Must not be null.
   * @param end The window's end, which it does not include. Must not be null.
   * @param elements The window's elements, in the order they arrived. Must not be null.
   * @param <A> The type of the elements.
   */
  record Window<A>(Instant start, Instant end, NonEmptyList<A> elements) implements Windowed<A> {
    public Window {
      Objects.requireNonNull(start, "start must not be null");
      Objects.requireNonNull(end, "end must not be null");
      Objects.requireNonNull(elements, "elements must not be null");
    }
  }

  /**
   * An element that arrived after its window had closed, with the window it was too late for. That
   * window has already been given without it, or was not given, if no element arrived for it in
   * time. The constructor throws {@code NullPointerException} if a component is null.
   *
   * @param start The start of the window the element belongs to. Must not be null.
   * @param end The end of the window the element belongs to. Must not be null.
   * @param element The late element. Must not be null.
   * @param <A> The type of the element.
   */
  record Late<A>(Instant start, Instant end, A element) implements Windowed<A> {
    public Late {
      Objects.requireNonNull(start, "start must not be null");
      Objects.requireNonNull(end, "end must not be null");
      Objects.requireNonNull(element, "element must not be null");
    }
  }
}
