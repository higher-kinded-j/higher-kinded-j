// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics;

import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A minimal, package-private identity applicative used internally by {@link
 * Traversal#modify(Function, Object)} when a traversal does not override {@code modify}.
 *
 * <p>It wraps a single value with no additional effect context so that traversals implementing only
 * {@link Traversal#modifyF(Function, Object, Applicative)} keep working through the default {@code
 * modify} implementation.
 *
 * @param value The wrapped value, which may be null where the type permits it.
 * @param <A> The type of the wrapped value.
 */
@NullMarked
record IdForTraversal<A extends @Nullable Object>(A value)
    implements Kind<IdForTraversal.Witness, A> {

  /** Witness type for the package-private identity applicative. */
  static final class Witness implements WitnessArity<TypeArity.Unary> {
    private Witness() {}
  }

  /** Singleton {@link Applicative} instance for {@link IdForTraversal.Witness}. */
  static final Applicative<Witness> APPLICATIVE =
      new Applicative<>() {
        @Override
        @SuppressWarnings("NullAway") // Applicative.of admits null, and IdForTraversal carries it
        public <A> Kind<Witness, A> of(@Nullable A value) {
          return new IdForTraversal<>(value);
        }

        @Override
        public <A, B> Kind<Witness, B> map(
            Function<? super A, ? extends B> f, Kind<Witness, A> fa) {
          return new IdForTraversal<>(f.apply(narrow(fa).value()));
        }

        @Override
        public <A, B> Kind<Witness, B> ap(
            Kind<Witness, ? extends Function<A, B>> ff, Kind<Witness, A> fa) {
          return new IdForTraversal<>(narrow(ff).value().apply(narrow(fa).value()));
        }
      };

  @SuppressWarnings("unchecked") // IdForTraversal is the sole implementation of Witness
  static <A extends @Nullable Object> IdForTraversal<A> narrow(Kind<Witness, A> kind) {
    return (IdForTraversal<A>) Objects.requireNonNull(kind);
  }
}
