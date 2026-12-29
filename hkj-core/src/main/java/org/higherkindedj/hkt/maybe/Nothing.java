// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.maybe;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.util.validation.Validation;
import org.jspecify.annotations.Nullable;

/**
 * Concrete implementation of Maybe representing the absence of a value (singleton).
 *
 * <p>As part of the HKT pattern, {@link Maybe} extends {@link MaybeKind}, so this type is already a
 * {@code Kind<MaybeKind.Witness, T>} and can be used with typeclasses expecting it.
 */
final class Nothing<T> implements Maybe<T> {
  // Singleton instance
  private static final Nothing<?> INSTANCE = new Nothing<>();

  // Private constructor to enforce singleton pattern
  private Nothing() {}

  /** Factory method to get the singleton instance */
  @SuppressWarnings("unchecked")
  static <T> Nothing<T> instance() {
    return (Nothing<T>) INSTANCE;
  }

  @Override
  public boolean isJust() {
    return false;
  }

  @Override
  public boolean isNothing() {
    return true;
  }

  // get() throws, return type annotation isn't critical but technically should match Maybe<T>
  @Override
  public T get() {
    throw new NoSuchElementException("Cannot call get() on Nothing");
  }

  @Override
  public T orElse(T other) {
    return Validation.function().require(other, "other", OR_ELSE);
  }

  @Override
  public T orElseGet(Supplier<? extends T> otherSupplier) {
    Validation.function().require(otherSupplier, "otherSupplier", OR_ELSE_GET);
    return Objects.requireNonNull(otherSupplier.get(), "otherSupplier must not return null");
  }

  @Override
  public <U> Maybe<U> map(Function<? super T, ? extends @Nullable U> mapper) {
    Validation.function().require(mapper, "mapper", MAP);
    return instance(); // Mapping Nothing always results in Nothing
  }

  @Override
  public <U> Maybe<U> flatMap(Function<? super T, ? extends Maybe<? extends U>> mapper) {
    Validation.function().require(mapper, "mapper", FLAT_MAP);
    return instance(); // FlatMapping Nothing always results in Nothing
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return obj instanceof Nothing<?>;
  }

  @Override
  public int hashCode() {
    return 0;
  }

  @Override
  public String toString() {
    return "Nothing";
  }
}
