// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.trampoline;

import java.util.List;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.internal.BalancedTraverse;
import org.jspecify.annotations.NullMarked;

/**
 * Utility methods for traversing and sequencing large lists of effects without overflowing the
 * stack, whatever the {@code Applicative}.
 *
 * <p>A left fold with {@code map2} would nest one call per element, so running the result of a lazy
 * effect such as {@code IO} would recurse once per element. These methods join runs of 32 effects
 * and join the runs as a balanced tree instead, as {@link org.higherkindedj.hkt.list.ListTraverse}
 * and the library's other traversals do, so neither building the effect nor running it nests deeper
 * than about log<sub>2</sub>(n / 32) + 32 calls. {@link #traverseListStackSafe} is the same
 * traversal as {@code ListTraverse.traverse}, for a plain {@code List} rather than a {@code Kind}.
 *
 * <h2>Use Cases</h2>
 *
 * <p><b>1. Stack-Safe List Traversal:</b>
 *
 * <pre>{@code
 * // For very large lists under a lazy or custom applicative
 * List<Integer> largeList = IntStream.range(0, 100000).boxed().collect(Collectors.toList());
 *
 * Kind<MyApplicative.Witness, List<String>> result =
 *     TrampolineUtils.traverseListStackSafe(
 *         largeList,
 *         i -> myApplicative.of("item-" + i),
 *         myApplicative
 *     );
 * }</pre>
 *
 * <p><b>2. Stack-Safe Sequencing:</b>
 *
 * <pre>{@code
 * // Collapse many effects into one, without growing the stack
 * List<Kind<MyApplicative.Witness, Integer>> effects = ...;
 *
 * Kind<MyApplicative.Witness, List<Integer>> result =
 *     TrampolineUtils.sequenceStackSafe(effects, myApplicative);
 * }</pre>
 *
 * <h2>When to Use</h2>
 *
 * <p>Use {@link #traverseListStackSafe} when the list is a plain {@code List} and the result should
 * be one, and {@link #sequenceStackSafe} when the effects are already built. A {@code Kind} of a
 * list needs no help: {@code ListTraverse.traverse} is as safe, under any {@code Applicative}.
 *
 * <h2>Performance Considerations</h2>
 *
 * <p>Building the result takes time linear in the size of the list. Under an applicative that
 * combines what it accumulates, such as {@code Validated} with a concatenating semigroup, the tree
 * also does less work than a left fold would: each value is combined about log<sub>2</sub>(n) times
 * rather than once per later element.
 *
 * @see Applicative
 */
@NullMarked
public final class TrampolineUtils {
  /** Private constructor to prevent instantiation. */
  private TrampolineUtils() {}

  /**
   * Traverses a list using an applicative function in a stack-safe manner.
   *
   * <p>The effects are joined as {@link org.higherkindedj.hkt.list.ListTraverse#traverse} joins
   * them, runs of 32 left to right and the runs as a balanced tree, so traversing a large list (a
   * million elements or more) does not cause a {@code StackOverflowError}, whatever the {@code
   * Applicative}. The function is applied to the elements in order, and the effects are combined
   * left to right, so an {@code Either} reports the earliest failure and a {@code Validated}
   * accumulates its errors in element order.
   *
   * <p>{@code f} runs on the elements in order. Under an applicative whose {@link
   * Applicative#map2Lazy} stops at a failure, such as {@code Either}'s or {@code Maybe}'s, it does
   * not run on the elements after the first one that fails. Under any other, such as {@code
   * Validated}'s or a transformer's, it runs on every element.
   *
   * <p>The combinations are grouped as a tree rather than one after another. For a lawful {@code
   * Applicative} over an associative semigroup or monoid that gives the same result as a left fold.
   * A combine that is not associative, such as floating-point addition in a {@code Writer}'s log,
   * can give a different one.
   *
   * <p>The result list keeps the order of the elements. It is unmodifiable, so no run of the effect
   * can change the list another run returns.
   *
   * <h3>Example:</h3>
   *
   * <pre>{@code
   * List<Integer> numbers = IntStream.range(0, 1_000_000).boxed().toList();
   *
   * // Under IO, a left fold would overflow the stack long before a million elements
   * Kind<IOKind.Witness, List<String>> labels =
   *     TrampolineUtils.traverseListStackSafe(
   *         numbers, n -> IO_OP.widen(IO.delay(() -> "item-" + n)), Instances.monad(io()));
   * }</pre>
   *
   * @param <F> The applicative effect type witness
   * @param <A> The element type of the input list
   * @param <B> The element type of the output list
   * @param list The list to traverse
   * @param f The effectful function to apply to each element
   * @param applicative The applicative instance
   * @return The traversed list wrapped in the applicative effect
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A, B>
      Kind<F, List<B>> traverseListStackSafe(
          final List<A> list,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    return BalancedTraverse.traverse(list, f, applicative);
  }

  /**
   * Sequences a list of applicative effects into an applicative of a list in a stack-safe manner.
   *
   * <p>This is the stack-safe version of the standard {@code sequence} operation. It converts
   * {@code List<Kind<F, A>>} into {@code Kind<F, List<A>>}.
   *
   * <h3>Example:</h3>
   *
   * <pre>{@code
   * List<Kind<Optional.Witness, Integer>> optionals = List.of(
   *     Optional.of(1),
   *     Optional.of(2),
   *     Optional.of(3),
   *     // ... 50,000 more elements
   * );
   *
   * Kind<Optional.Witness, List<Integer>> result =
   *     TrampolineUtils.sequenceStackSafe(optionals, optionalApplicative);
   * // Result: Optional.of(List.of(1, 2, 3, ...))
   * }</pre>
   *
   * @param <F> The applicative effect type witness
   * @param <A> The element type
   * @param effects The list of effectful values
   * @param applicative The applicative instance
   * @return All effects sequenced into a single effect containing a list, unmodifiable as {@link
   *     #traverseListStackSafe} returns it
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> Kind<F, List<A>> sequenceStackSafe(
      final List<Kind<F, A>> effects, final Applicative<F> applicative) {

    return traverseListStackSafe(effects, Function.identity(), applicative);
  }
}
