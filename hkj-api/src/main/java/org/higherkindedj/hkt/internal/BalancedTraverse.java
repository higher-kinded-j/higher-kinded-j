// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.RandomAccess;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.jspecify.annotations.Nullable;

/**
 * The traversal the library's list, stream, fetch and setter traversals share: it applies an
 * effectful function to each element of a list and gathers the results into one effect holding a
 * list.
 *
 * <p>It folds each run of {@value #RUN} elements left to right, as a plain left fold would, and
 * joins the runs as a balanced tree. A left fold joins each element's effect to everything gathered
 * so far, so under an applicative that combines what it gathers, such as {@code Validated} with a
 * concatenating semigroup, {@code n} failures copy about n²/2 elements. Joined as a tree, each
 * failure is copied about log<sub>2</sub>(n) times, plus at most {@value #RUN} times inside its
 * run. Nothing nests deeper than about log<sub>2</sub>(n / {@value #RUN}) + {@value #RUN} calls,
 * under any applicative.
 *
 * <p>The function is applied to the elements in order, and every join puts the earlier effect
 * first, so errors and effects keep the elements' order. The joins are grouped as a tree rather
 * than one after another. For a lawful {@code Applicative} over an associative semigroup that gives
 * the same result as a left fold; a combine that is not associative, such as floating-point
 * addition in a {@code Writer}'s log, can give a different one.
 *
 * <p>Every join is a {@link Applicative#map2Lazy}, the earlier effect given and the later one asked
 * for. So under an applicative that stops at a failure, such as {@code Either}'s, the function does
 * not run on the elements after the first one that fails.
 *
 * <p>The results are written into a new array inside the final {@code map}, so an applicative that
 * runs that function more than once, each branch of {@code List} or each run of {@code IO}, gives
 * each its own list.
 *
 * <p>Not part of the API: this package is exported to hkj-core alone.
 */
public final class BalancedTraverse {

  /** How many elements each run folds left to right before the runs are joined as a tree. */
  static final int RUN = 32;

  private BalancedTraverse() {}

  /** The results of a range of runs, joined in constant time and written out once at the end. */
  private sealed interface Tree<B extends @Nullable Object> permits Run, Join {}

  /** A run's results, last first, and how many there are. */
  private record Run<B extends @Nullable Object>(Cell<B> last, int size) implements Tree<B> {}

  private record Join<B extends @Nullable Object>(Tree<B> left, Tree<B> right) implements Tree<B> {}

  /**
   * One result in front of the ones before it. Each join makes a new cell, so the branches of an
   * applicative that calls a join more than once share a tail without seeing each other's results.
   */
  private record Cell<B extends @Nullable Object>(B head, @Nullable Cell<B> tail) {}

  /**
   * Applies {@code f} to each element of {@code list}, in order, and gathers the results.
   *
   * @param list the elements; not null
   * @param f the effectful function; not null
   * @param applicative the applicative that joins the effects; not null
   * @param <G> the applicative's witness type
   * @param <A> the element type
   * @param <B> the result element type
   * @return one effect holding the results in element order, in an unmodifiable list
   */
  public static <
          G extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<G, List<B>> traverse(
          final List<? extends A> list,
          final Function<? super A, ? extends Kind<G, ? extends B>> f,
          final Applicative<G> applicative) {
    final int size = list.size();
    if (size == 0) {
      return applicative.of(Collections.emptyList());
    }
    // The runs read by index, which walks a LinkedList from one end each time, so copy such a list
    final List<? extends A> elements = list instanceof RandomAccess ? list : new ArrayList<>(list);
    final int runs = (size + RUN - 1) / RUN;
    return applicative.map(tree -> toList(tree, size), join(elements, 0, runs, f, applicative));
  }

  /** Joins the effects of runs {@code [fromRun, toRun)} as a balanced tree, left half first. */
  private static <
          G extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<G, Tree<B>> join(
          final List<? extends A> list,
          final int fromRun,
          final int toRun,
          final Function<? super A, ? extends Kind<G, ? extends B>> f,
          final Applicative<G> applicative) {
    if (toRun - fromRun == 1) {
      return run(list, fromRun * RUN, Math.min(fromRun * RUN + RUN, list.size()), f, applicative);
    }
    final int middle = (fromRun + toRun) >>> 1;
    final Kind<G, Tree<B>> left = join(list, fromRun, middle, f, applicative);
    return applicative.map2Lazy(left, () -> join(list, middle, toRun, f, applicative), Join::new);
  }

  /** Folds the effects of {@code list[from, to)} left to right into one run. */
  @SuppressWarnings("unchecked") // f produces G of (? extends B); B is the result element
  private static <
          G extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<G, Tree<B>> run(
          final List<? extends A> list,
          final int from,
          final int to,
          final Function<? super A, ? extends Kind<G, ? extends B>> f,
          final Applicative<G> applicative) {
    final int size = to - from;
    final Kind<G, B> first = (Kind<G, B>) f.apply(list.get(from));
    if (size == 1) {
      return applicative.map(b -> new Run<>(new Cell<>(b, null), 1), first);
    }
    Kind<G, Cell<B>> gathered = applicative.map(b -> new Cell<>(b, null), first);
    for (int i = from + 1; i < to - 1; i++) {
      final A element = list.get(i);
      gathered =
          applicative.map2Lazy(
              gathered, () -> (Kind<G, B>) f.apply(element), (cell, b) -> new Cell<>(b, cell));
    }
    final A last = list.get(to - 1);
    return applicative.map2Lazy(
        gathered,
        () -> (Kind<G, B>) f.apply(last),
        (cell, b) -> new Run<>(new Cell<>(b, cell), size));
  }

  /** Writes the tree's results, in order, into a list of {@code size}; nests log2(runs) deep. */
  @SuppressWarnings("unchecked") // the array holds only the tree's B values
  private static <B extends @Nullable Object> List<B> toList(final Tree<B> tree, final int size) {
    final Object[] values = new Object[size];
    fill(tree, values, 0);
    return (List<B>) Collections.unmodifiableList(Arrays.asList(values));
  }

  /** Writes {@code tree}'s results into {@code values} from {@code offset}; returns the end. */
  private static <B extends @Nullable Object> int fill(
      final Tree<B> tree, final Object[] values, final int offset) {
    return switch (tree) {
      case Run<B> run -> {
        int i = offset + run.size();
        for (Cell<B> cell = run.last(); cell != null; cell = cell.tail()) {
          values[--i] = cell.head();
        }
        yield offset + run.size();
      }
      case Join<B> join -> fill(join.right(), values, fill(join.left(), values, offset));
    };
  }
}
