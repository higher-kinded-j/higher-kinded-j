// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.focus;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Iso;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Implementation of {@link FocusPath} backed by a {@link Lens}.
 *
 * <p>This class is package-private and should be created via {@link FocusPath#of(Lens)}.
 *
 * @param <S> the source type
 * @param <A> the focused type
 */
@NullMarked
record LensFocusPath<S extends @Nullable Object, A extends @Nullable Object>(
    Lens<S, A> lens, List<String> segments) implements FocusPath<S, A> {

  LensFocusPath {
    Objects.requireNonNull(lens, "lens must not be null");
    Objects.requireNonNull(segments, "segments must not be null");
    segments = Segments.immutable(segments);
  }

  @Override
  public A get(S source) {
    return lens.get(source);
  }

  @Override
  public S set(A value, S source) {
    return lens.set(value, source);
  }

  @Override
  public S modify(Function<A, A> f, S source) {
    return lens.modify(f, source);
  }

  // ===== Composition Methods =====

  @Override
  public <B extends @Nullable Object> FocusPath<S, B> via(Lens<A, B> other) {
    return new LensFocusPath<>(lens.andThen(other), segments);
  }

  @Override
  public <B extends @Nullable Object> FocusPath<S, B> via(Iso<A, B> iso) {
    return new LensFocusPath<>(lens.andThen(iso), segments);
  }

  @Override
  public <B extends @Nullable Object> AffinePath<S, B> via(Prism<A, B> prism) {
    return new AffineFocusPath<>(lens.andThen(prism), segments);
  }

  @Override
  public <B extends @Nullable Object> AffinePath<S, B> via(Affine<A, B> affine) {
    return new AffineFocusPath<>(lens.andThen(affine), segments);
  }

  @Override
  public <B extends @Nullable Object> TraversalPath<S, B> via(Traversal<A, B> traversal) {
    return new TraversalFocusPath<>(lens.andThen(traversal), segments);
  }

  // ===== Conversion =====

  @Override
  public Lens<S, A> toLens() {
    return lens;
  }
}
