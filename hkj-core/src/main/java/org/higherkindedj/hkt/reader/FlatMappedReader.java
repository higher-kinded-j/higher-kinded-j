// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.reader;

import static org.higherkindedj.hkt.util.validation.Operation.FLAT_MAP;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * A flatMap step, which {@link Reader#map} also builds. A chain of them runs in one loop, so a long
 * chain does not overflow the stack.
 */
final class FlatMappedReader<R, A, B> implements Reader<R, B> {
  private final Reader<R, A> source;
  private final Function<? super A, ? extends Reader<R, ? extends B>> f;

  FlatMappedReader(Reader<R, A> source, Function<? super A, ? extends Reader<R, ? extends B>> f) {
    this.source = source;
    this.f = f;
  }

  @Override
  @SuppressWarnings("unchecked") // each function takes the value of the step before it
  public B run(R environment) {
    Reader<R, ?> current = this;
    Deque<Function<Object, Reader<R, ?>>> continuations = new ArrayDeque<>();

    while (true) {
      if (current instanceof FlatMappedReader<R, ?, ?> step) {
        continuations.push((Function<Object, Reader<R, ?>>) (Function<?, ?>) step.f);
        current = step.source;
      } else {
        Object value = current.run(environment);
        if (continuations.isEmpty()) {
          return (B) value;
        }
        Reader<R, ?> next = continuations.pop().apply(value);
        Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
        current = next;
      }
    }
  }
}
