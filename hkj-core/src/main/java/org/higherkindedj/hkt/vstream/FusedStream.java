// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * A run of maps and filters over one upstream. Each extension shares the preceding operations
 * without changing them, so streams can branch from the same run.
 *
 * @param <A> the upstream element type
 * @param <B> the output element type
 */
final class FusedStream<A, B> extends SteppedStream.Derived<A, B> {

  private final Operation operation;

  private FusedStream(VStream<A> upstream, Operation operation) {
    super(upstream);
    this.operation = operation;
  }

  static <A, B> FusedStream<A, B> mapped(VStream<A> upstream, Function<? super A, ? extends B> f) {
    return new FusedStream<>(upstream, new Mapping<>(f));
  }

  static <A> FusedStream<A, A> filtered(VStream<A> upstream, Predicate<? super A> predicate) {
    return new FusedStream<>(upstream, new Keeping<>(predicate));
  }

  @Override
  public <C> VStream<C> map(Function<? super B, ? extends C> f) {
    Objects.requireNonNull(f, "f must not be null");
    return new FusedStream<>(upstream, new Run(operation, new Mapping<>(f)));
  }

  @Override
  public VStream<B> filter(Predicate<? super B> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    return new FusedStream<>(upstream, new Run(operation, new Keeping<>(predicate)));
  }

  @Override
  Step<B> step() throws Throwable {
    return switch (Executing.pulled(upstream)) {
      case Step.Emit<A> e -> {
        @Nullable Object result;
        try {
          result = operation.apply(e.value());
        } catch (Throwable failure) {
          Closing.closeAfterFailure(e.tail(), failure);
          throw failure;
        }
        FusedStream<A, B> tail = new FusedStream<>(e.tail(), operation);
        yield result == null ? new Step.Skip<>(tail) : new Step.Emit<>(cast(result), tail);
      }
      case Step.Skip<A> s -> new Step.Skip<>(new FusedStream<>(s.tail(), operation));
      case Step.Fail<A> failed ->
          new Step.Fail<>(failed.error(), new FusedStream<>(failed.tail(), operation));
      case Step.Done<A> _ -> new Step.Done<>();
    };
  }

  // The public map and filter signatures ensure that each operation receives its input type.
  @SuppressWarnings("unchecked")
  private static <T> T cast(Object value) {
    return (T) value;
  }

  /** One call, or a run of them. A null result means the element was dropped. */
  private sealed interface Operation permits Mapping, Keeping, Run {
    @Nullable Object apply(Object element);
  }

  private record Mapping<T, R>(Function<? super T, ? extends R> f) implements Operation {
    @Override
    public Object apply(Object element) {
      return Objects.requireNonNull(f.apply(cast(element)), "f must not return null");
    }
  }

  private record Keeping<T>(Predicate<? super T> predicate) implements Operation {
    @Override
    public @Nullable Object apply(Object element) {
      return predicate.test(cast(element)) ? element : null;
    }
  }

  /**
   * An immutable link to the preceding operations. The oldest-first list is built on demand and
   * safely published for concurrent readers. Each branch has its own list.
   */
  private static final class Run implements Operation {
    private final Operation before;
    private final Operation stage;
    private volatile @Nullable List<Operation> chain;

    Run(Operation before, Operation stage) {
      this.before = before;
      this.stage = stage;
    }

    @Override
    public @Nullable Object apply(Object element) {
      List<Operation> operations = chain;
      if (operations == null) {
        operations = flatten();
        chain = operations;
      }
      Object result = element;
      for (Operation operation : operations) {
        @Nullable Object next = operation.apply(result);
        if (next == null) {
          return null;
        }
        result = next;
      }
      return result;
    }

    private List<Operation> flatten() {
      Deque<Operation> operations = new ArrayDeque<>();
      Operation link = this;
      while (link instanceof Run run) {
        operations.push(run.stage);
        link = run.before;
      }
      operations.push(link);
      return List.copyOf(operations);
    }
  }
}
