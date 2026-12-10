// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.edit;

import java.util.List;
import java.util.Objects;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.Nullable;

/**
 * One field that differs between two values: the path it sits at, what it was, and what it became.
 *
 * <p>{@link Edits#diff(Object, Object, FocusPath[]) Edits.diff} compares two full values field by
 * field and returns one {@code Change} per field that differs. A change is two things at once:
 *
 * <ul>
 *   <li>a <em>record of what changed</em>: {@link #pathString()}, {@link #before()} and {@link
 *       #after()} are the line an audit history keeps;
 *   <li>a <em>pure {@link Edit}</em> that writes {@link #after()} at {@link #path()}, so a list of
 *       changes goes straight to {@link Edits#combine(List)} or {@link Edits#accumulate(List)}.
 * </ul>
 *
 * <pre>{@code
 * List<Change<LineItem, ?>> changes = Edits.diff(stored, submitted, SKU, QUANTITY, PRICE);
 *
 * changes.forEach(change -> history.add(change.toString()));   // "quantity: 1 -> 4"
 * LineItem saved = Edits.combine(changes).apply(stored);
 * }</pre>
 *
 * <p>The write is unconditional: it sets {@code after} whatever the source holds at the path, and
 * never looks at {@code before}. A focus that is nullable can change to {@code null}, and the edit
 * then clears it: a comparison of two full values has no absent field, unlike the {@code
 * …IfPresent} factories.
 *
 * <p>Two changes are equal when their values are equal and their paths are the same object. A
 * generated companion builds a new path on each call, so compare changes by {@link #pathString()}
 * and their values rather than by {@code equals}.
 *
 * @param path where the field sits; never null
 * @param before the field's value in the prior value
 * @param after the field's value in the next value, which the edit writes
 * @param <S> the type of the value being edited
 * @param <A> the type at the path
 * @see Edits#diff(Object, Object, FocusPath[])
 */
public record Change<S, A extends @Nullable Object>(FocusPath<S, A> path, A before, A after)
    implements Edit<S> {

  /**
   * Canonical constructor; validates.
   *
   * @throws NullPointerException if {@code path} is null
   */
  public Change {
    Objects.requireNonNull(path, "path must not be null");
  }

  /**
   * The write this change performs: {@link #after()} set at {@link #path()}.
   *
   * @return the update (non-null)
   */
  @Override
  public Update<S> toUpdate() {
    return source -> path.set(after, source);
  }

  /**
   * The path's field-name segments, outermost first; empty when the path is unlabelled.
   *
   * @return the segments (never null, possibly empty, immutable)
   * @see FocusPath#segments()
   */
  public List<String> segments() {
    return path.segments();
  }

  /**
   * The dot-joined segments, such as {@code "customer.email"}; empty when the path is unlabelled.
   *
   * <p>The rendering matches {@link org.higherkindedj.hkt.validated.FieldError#pathString()}, so a
   * change and a located validation error name a field the same way.
   *
   * @return the rendered path
   * @see FocusPath#pathString()
   */
  public String pathString() {
    return path.pathString();
  }

  /**
   * The change as one line: {@code "quantity: 1 -> 4"}, or {@code "1 -> 4"} for an unlabelled path.
   *
   * @return the rendered change
   */
  @Override
  public String toString() {
    String values = before + " -> " + after;
    return segments().isEmpty() ? values : pathString() + ": " + values;
  }
}
