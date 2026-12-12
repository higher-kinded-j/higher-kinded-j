// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import java.util.concurrent.StructuredTaskScope;
import org.higherkindedj.hkt.vtask.ScopeJoiner;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.jspecify.annotations.Nullable;

/** Gives a {@link ScopeJoiner} to code that opens a {@link StructuredTaskScope} of its own. */
@SuppressWarnings("preview") // StructuredTaskScope is a preview API in JDK 25
public final class StructuredJoiners {

  private StructuredJoiners() {}

  /**
   * A {@code StructuredTaskScope} joiner that decides as the given {@code ScopeJoiner} does. Each
   * call gives a new joiner, for one scope: a {@code StructuredTaskScope} needs one that no other
   * scope has used.
   *
   * @param joiner the joiner to follow
   * @param <T> the type of values the subtasks produce
   * @param <R> the type of the joined result
   * @return a joiner for {@code StructuredTaskScope.open}
   */
  public static <T, R> StructuredTaskScope.Joiner<T, R> of(ScopeJoiner<T, R> joiner) {
    return new Adapted<>(joiner.joiner());
  }

  static final class Adapted<T extends @Nullable Object, R extends @Nullable Object>
      implements StructuredTaskScope.Joiner<T, R> {

    private final ScopeEngine.Joiner<? super T, ? extends R> joiner;

    Adapted(ScopeEngine.Joiner<? super T, ? extends R> joiner) {
      this.joiner = joiner;
    }

    @Override
    public boolean onFork(StructuredTaskScope.Subtask<? extends T> subtask) {
      return joiner.onFork(new Forked<>(subtask));
    }

    @Override
    public boolean onComplete(StructuredTaskScope.Subtask<? extends T> subtask) {
      return joiner.onComplete(new Forked<>(subtask));
    }

    @Override
    public R result() throws Throwable {
      return joiner.result();
    }
  }

  record Forked<T extends @Nullable Object>(StructuredTaskScope.Subtask<T> subtask)
      implements ScopeEngine.Subtask<T> {

    @Override
    public ScopeEngine.Status status() {
      return switch (subtask.state()) {
        case UNAVAILABLE -> ScopeEngine.Status.UNAVAILABLE;
        case SUCCESS -> ScopeEngine.Status.SUCCESS;
        case FAILED -> ScopeEngine.Status.FAILED;
      };
    }

    @Override
    public T get() {
      return subtask.get();
    }

    @Override
    public Throwable exception() {
      return subtask.exception();
    }
  }
}
